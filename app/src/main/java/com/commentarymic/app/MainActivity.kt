package com.commentarymic.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.deviceChanges
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.key
import com.commentarymic.app.data.settings.matchDevice
import com.commentarymic.app.platform.folderName
import com.commentarymic.app.platform.persistFolder
import com.commentarymic.app.recording.probeM4a
import com.commentarymic.app.service.SessionService
import com.commentarymic.app.session.SessionRequest
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.ui.AppShell
import com.commentarymic.app.ui.Phase0Actions
import com.commentarymic.app.ui.Phase0Screen
import com.commentarymic.app.ui.RecordingItem
import com.commentarymic.app.ui.Selection
import com.commentarymic.app.ui.onboarding.OnboardingActions
import com.commentarymic.app.ui.onboarding.OnboardingScreen
import com.commentarymic.app.ui.onboarding.OnboardingState
import com.commentarymic.app.ui.theme.CommentaryMicTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

private const val TEST_SESSION_MS = 3_000L

private val busyStates = setOf(
    SessionState.PREPARING, SessionState.ACTIVE, SessionState.OUTPUT_LOST,
    SessionState.INPUT_LOST, SessionState.STOPPING, SessionState.FINALIZING,
)

class Phase0ViewModel(app: Application) : AndroidViewModel(app) {
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val controller = app.graph.controller
    private val settings = app.graph.settings
    private var saved = AppSettings()
    private val _selection = MutableStateFlow(Selection())
    val selection: StateFlow<Selection> = _selection.asStateFlow()
    private var player: MediaPlayer? = null

    init {
        refreshDevices()
        refreshRecordings()
        viewModelScope.launch { deviceChanges(audioManager).collect { refreshDevices() } }
        viewModelScope.launch {
            settings.settings.collect {
                saved = it
                _selection.update { s -> s.copy(mode = it.interactionMode) }
                refreshDevices()
            }
        }
        viewModelScope.launch {
            controller.ui.collect {
                if (it.state == SessionState.COMPLETED || it.state == SessionState.FAILED) refreshRecordings()
            }
        }
    }

    // The saved device is matched by what it is, not its runtime id; if it is absent, the first one stands in.
    private fun refreshDevices() = _selection.update { s ->
        val inputs = listDevices(audioManager, inputs = true)
        val outputs = listDevices(audioManager, inputs = false)
        s.copy(
            inputs = inputs,
            outputs = outputs,
            input = matchDevice(saved.preferredInput, inputs) ?: inputs.firstOrNull(),
            output = matchDevice(saved.preferredOutput, outputs) ?: outputs.firstOrNull(),
        )
    }

    private fun persist(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settings.update(transform) }
    }

    private fun refreshRecordings() {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_MUSIC), "recordings")
            val items = dir.listFiles { f -> f.extension == "m4a" }.orEmpty()
                .sortedByDescending { it.lastModified() }
                .map { RecordingItem(it, probeM4a(it)?.durationUs?.div(1000)) }
            _selection.update { it.copy(recordings = items) }
        }
    }

    fun selectInput(d: AudioDeviceOption) {
        _selection.update { it.copy(input = d) }
        persist { it.copy(preferredInput = d.key()) }
    }

    fun selectOutput(d: AudioDeviceOption) {
        _selection.update { it.copy(output = d) }
        persist { it.copy(preferredOutput = d.key()) }
    }

    fun selectMode(m: InteractionMode) {
        _selection.update { it.copy(mode = m) }
        persist { it.copy(interactionMode = m) }
    }

    fun setPermissionMessage(message: String?) = _selection.update { it.copy(permissionMessage = message) }

    fun start() = withRequest(controller::start)
    // A toggle session may outlive the screen, so it runs under the microphone foreground service,
    // which Android only lets the app start while it is visible: that is now, on this tap.
    fun toggle() = withRequest {
        SessionService.start(getApplication())
        controller.toggle(it)
    }

    private fun withRequest(go: (SessionRequest) -> Unit) {
        val s = _selection.value
        val input = s.input ?: return
        val output = s.output ?: return
        stopPlayback()
        go(SessionRequest(input, output, saved.processing, s.mode, saved.bitrate))
    }

    fun stop() = controller.stop()

    fun finishOnboarding() = persist { it.copy(onboardingDone = true) }

    fun saveFolder(uri: Uri) {
        persistFolder(getApplication(), uri)
        persist { it.copy(folderUri = uri.toString()) }
    }

    /** Onboarding's route check: 3 s of live monitoring, then the take is thrown away. */
    fun startTest() {
        withRequest { controller.start(it.copy(test = true)) }
        viewModelScope.launch {
            delay(TEST_SESSION_MS)
            controller.stop()
        }
    }

    fun play(file: File) {
        stopPlayback()
        try {
            player = MediaPlayer().apply {
                setDataSource(file.path)
                prepare()
                start()
            }
        } catch (e: IOException) {
            Log.e("Phase0ViewModel", "playback failed for ${file.name}", e)
        }
    }

    private fun stopPlayback() {
        player?.release()
        player = null
    }

    // The session lives in AppGraph and outlives this view model; only playback is ours to stop.
    override fun onCleared() = stopPlayback()
}

class MainActivity : ComponentActivity() {
    private val vm: Phase0ViewModel by viewModels()
    private val grants = mutableStateOf(false to false)
    private val micAsked = mutableStateOf(false)

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun currentGrants() = granted(Manifest.permission.RECORD_AUDIO) to
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS))

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    // Grants can change in system settings while we are away.
    override fun onResume() {
        super.onResume()
        grants.value = currentGrants()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        keepScreenOnWhileSessionRuns()
        setContent {
            val context = LocalContext.current
            // Null until DataStore answers, so a returning user never sees onboarding flash by.
            val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            val ui by vm.controller.ui.collectAsStateWithLifecycle()
            val sel by vm.selection.collectAsStateWithLifecycle()
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                vm.setPermissionMessage(if (granted) null else "Microphone permission is required to start a session.")
                micAsked.value = true
                grants.value = currentGrants()
            }
            val hasMic = {
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            }
            val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                grants.value = currentGrants()
            }
            val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                uri?.let(vm::saveFolder)
            }
            val current = settings ?: return@setContent
            CommentaryMicTheme(current.theme) {
                Surface(Modifier.fillMaxSize()) {
                    AppShell(
                        settings = current,
                        onboarding = {
                            val (mic, notify) = grants.value
                            val folderLabel = remember(current.folderUri) { current.folderUri?.let { folderName(context, it.toUri()) } }
                            OnboardingScreen(
                                state = OnboardingState(
                                    micGranted = mic, micDenied = micAsked.value && !mic, notificationsGranted = notify,
                                    inputs = sel.inputs, outputs = sel.outputs, input = sel.input, output = sel.output,
                                    folderName = folderLabel,
                                    mode = sel.mode, testRunning = ui.state in busyStates,
                                    inputLevel = ui.stats?.inputPeak ?: 0f,
                                ),
                                actions = OnboardingActions(
                                    requestMic = { permission.launch(Manifest.permission.RECORD_AUDIO) },
                                    requestNotifications = { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    openAppSettings = ::openAppSettings,
                                    pickFolder = { folder.launch(null) },
                                    selectInput = vm::selectInput,
                                    selectOutput = vm::selectOutput,
                                    selectMode = vm::selectMode,
                                    startTest = vm::startTest,
                                    stopTest = vm::stop,
                                    finish = vm::finishOnboarding,
                                ),
                            )
                        },
                        live = {
                            Phase0Screen(
                                ui = ui,
                                selection = sel,
                                actions = Phase0Actions(
                                    onSelectInput = vm::selectInput,
                                    onSelectOutput = vm::selectOutput,
                                    onModeChange = vm::selectMode,
                                    onStart = { if (hasMic()) vm.start() else permission.launch(Manifest.permission.RECORD_AUDIO) },
                                    onStop = vm::stop,
                                    onToggle = { if (hasMic()) vm.toggle() else permission.launch(Manifest.permission.RECORD_AUDIO) },
                                    onPlay = vm::play,
                                ),
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        recordings = { InterimScreen("Recordings", null) {} },
                        settingsScreen = { openDiagnostics -> InterimScreen("Settings", "Diagnostics", openDiagnostics) },
                        diagnostics = { back -> InterimScreen("Diagnostics", "Back", back) },
                    )
                }
            }
        }
    }

    // A hold session needs a finger on the screen and has no foreground service: leaving ends it,
    // or Android would feed it silence and the take would pass as COMPLETED (NFR-03).
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && vm.controller.ui.value.mode == InteractionMode.HOLD) vm.stop()
    }

    // FR-15: keep the screen on only while a session is running and this UI is visible.
    private fun keepScreenOnWhileSessionRuns() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.controller.ui.collect {
                    if (it.state in busyStates) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
    }
}

// ponytail: stands in for the screens Tasks 11, 13, 14 and 16 build; deleted with Phase0Screen in Task 12.
@Composable
private fun InterimScreen(title: String, action: String?, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        if (action != null) Button(onClick = onAction) { Text(action) }
    }
}
