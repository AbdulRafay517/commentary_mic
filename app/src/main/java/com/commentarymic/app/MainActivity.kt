package com.commentarymic.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.commentarymic.app.audio.availableEffects
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.platform.folderName
import com.commentarymic.app.platform.shareIntent
import com.commentarymic.app.platform.shareSessionReport
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.ui.AppShell
import com.commentarymic.app.ui.diagnostics.DiagnosticsScreen
import com.commentarymic.app.ui.live.LiveActions
import com.commentarymic.app.ui.live.LiveScreen
import com.commentarymic.app.ui.live.LiveViewModel
import com.commentarymic.app.ui.onboarding.OnboardingActions
import com.commentarymic.app.ui.onboarding.OnboardingScreen
import com.commentarymic.app.ui.onboarding.OnboardingState
import com.commentarymic.app.ui.recordings.RecordingsActions
import com.commentarymic.app.ui.recordings.RecordingsScreen
import com.commentarymic.app.ui.recordings.RecordingsViewModel
import com.commentarymic.app.ui.settings.SettingsActions
import com.commentarymic.app.ui.settings.SettingsScreen
import com.commentarymic.app.ui.theme.CommentaryMicTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val RECENT_SESSIONS = 50
private const val MIC_REQUIRED = "Microphone permission is required to start a session."

private val busyStates = setOf(
    SessionState.PREPARING, SessionState.ACTIVE, SessionState.OUTPUT_LOST,
    SessionState.INPUT_LOST, SessionState.STOPPING, SessionState.FINALIZING,
)

class MainActivity : ComponentActivity() {
    private val vm: LiveViewModel by viewModels()
    private val library: RecordingsViewModel by viewModels()
    private val grants = mutableStateOf(false to false)
    private val micAsked = mutableStateOf(false)

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun currentGrants() = granted(Manifest.permission.RECORD_AUDIO) to
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS))

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        keepScreenOnWhileSessionRuns()
        setContent {
            // Null until DataStore answers, so a returning user never sees onboarding flash by.
            val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            val current = settings ?: return@setContent
            CommentaryMicTheme(current.theme) {
                Surface(Modifier.fillMaxSize()) { Screens(current) }
            }
        }
    }

    @Composable
    private fun Screens(settings: AppSettings) {
        val context = LocalContext.current
        val live by vm.state.collectAsStateWithLifecycle()
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            vm.setBanner(if (ok) null else MIC_REQUIRED)
            micAsked.value = true
            grants.value = currentGrants()
        }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            grants.value = currentGrants()
        }
        val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let(vm::saveFolder)
        }
        val folderLabel = remember(settings.folderUri) { settings.folderUri?.let { folderName(context, it.toUri()) } }
        val effects = remember { availableEffects() }
        val withMic = { go: () -> Unit -> if (grants.value.first) go() else permission.launch(Manifest.permission.RECORD_AUDIO) }
        AppShell(
            settings = settings,
            onboarding = {
                val (mic, notify) = grants.value
                OnboardingScreen(
                    state = OnboardingState(
                        micGranted = mic, micDenied = micAsked.value && !mic, notificationsGranted = notify,
                        inputs = live.inputs, outputs = live.outputs, input = live.input, output = live.output,
                        folderName = folderLabel, mode = live.mode, testRunning = live.ui.state in busyStates,
                        inputLevel = live.ui.stats?.inputPeak ?: 0f,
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
            live = { bottomInset ->
                LiveScreen(
                    state = live,
                    actions = LiveActions(
                        onSelectInput = vm::selectInput,
                        onSelectOutput = vm::selectOutput,
                        onModeChange = vm::selectMode,
                        onStart = { withMic(vm::start) },
                        onStop = vm::stop,
                        onToggle = { withMic(vm::toggle) },
                        onInvalid = vm::invalid,
                    ),
                    modifier = Modifier.fillMaxSize(),
                    bottomInset = bottomInset,
                )
            },
            recordings = { bottomInset ->
                val items by library.items.collectAsStateWithLifecycle()
                val player by library.player.collectAsStateWithLifecycle()
                val message by library.message.collectAsStateWithLifecycle()
                LaunchedEffect(message) {
                    message?.let {
                        Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                        library.clearMessage()
                    }
                }
                RecordingsScreen(
                    items = items,
                    player = player,
                    actions = RecordingsActions(
                        onPlay = library::play,
                        onPause = library::pause,
                        onResume = library::resume,
                        onSeek = library::seek,
                        onClosePlayer = library::closePlayer,
                        onRename = { row, name -> library.rename(row, name) },
                        onDelete = { library.delete(it) },
                        onShare = { startActivity(Intent.createChooser(shareIntent(context, it), null)) },
                        onMove = { if (!library.moveToFolder(settings.folderUri != null)) folder.launch(null) },
                    ),
                    bottomInset = bottomInset,
                )
            },
            settingsScreen = { bottomInset, openDiagnostics ->
                SettingsScreen(
                    settings = settings,
                    folderName = folderLabel,
                    effectAvailability = effects,
                    rawSupported = vm.rawSupported,
                    live = live.ui.state in busyStates,
                    actions = SettingsActions(
                        update = vm::updateSettings,
                        setGain = { db -> vm.updateSettings { it.copy(processing = it.processing.copy(gainDb = db)) } },
                        changeFolder = { folder.launch(null) },
                        openDiagnostics = openDiagnostics,
                    ),
                    bottomInset = bottomInset,
                )
            },
            diagnostics = { back ->
                val recent by remember { graph.db.sessions().observeRecent(RECENT_SESSIONS) }.collectAsStateWithLifecycle(emptyList())
                DiagnosticsScreen(
                    ui = live.ui,
                    recent = recent,
                    onShare = {
                        lifecycleScope.launch {
                            val report = shareSessionReport(context, graph.db.sessions().all())
                            startActivity(Intent.createChooser(report, null))
                        }
                    },
                    back = back,
                )
            },
            // A hold needs its finger kept on the Live page; a second finger must not swipe that page away.
            swipeEnabled = !(live.mode == InteractionMode.HOLD && live.ui.state in busyStates),
        )
    }

    // Grants can change in system settings while we are away.
    override fun onResume() {
        super.onResume()
        grants.value = currentGrants()
    }

    // A hold session needs a finger on the screen and has no foreground service: leaving ends it,
    // or Android would feed it silence and the take would pass as COMPLETED (NFR-03). A rotation
    // recreates the activity and drops the press too, so it ends the session just the same.
    override fun onStop() {
        super.onStop()
        if (vm.controller.ui.value.mode == InteractionMode.HOLD) vm.stop()
    }

    // FR-15: keep the screen on only while a session runs, this UI is visible, and the setting allows it.
    private fun keepScreenOnWhileSessionRuns() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.controller.ui, graph.settings.settings) { ui, s -> s.keepScreenOn && ui.state in busyStates }
                    .collect { keepOn ->
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    }
            }
        }
    }
}
