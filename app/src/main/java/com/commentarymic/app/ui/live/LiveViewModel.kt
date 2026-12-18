package com.commentarymic.app.ui.live

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.deviceChanges
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.key
import com.commentarymic.app.data.settings.matchDevice
import com.commentarymic.app.graph
import com.commentarymic.app.haptics.HapticEvent
import com.commentarymic.app.platform.persistFolder
import com.commentarymic.app.service.SessionService
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionRequest
import com.commentarymic.app.session.SessionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TEST_SESSION_MS = 3_000L

private data class Picks(
    val inputs: List<AudioDeviceOption> = emptyList(),
    val outputs: List<AudioDeviceOption> = emptyList(),
    val input: AudioDeviceOption? = null,
    val output: AudioDeviceOption? = null,
    val mode: InteractionMode = InteractionMode.HOLD,
    val pairHistory: PairHistory = PairHistory(0, 0),
    val banner: String? = null,
)

/**
 * A saved device that is not connected stays unselected ("Not connected") instead of silently
 * falling back to another one (FR-11). With nothing saved, the built-in speaker is the output default
 * (Android lists the earpiece first); otherwise the first available device stands in.
 */
fun pickDevice(saved: AudioDeviceOption?, savedKeyExists: Boolean, options: List<AudioDeviceOption>): AudioDeviceOption? = when {
    saved != null -> saved
    savedKeyExists -> null
    else -> options.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: options.firstOrNull()
}

class LiveViewModel(app: Application) : AndroidViewModel(app) {
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val graph = app.graph
    val controller = graph.controller
    private val settings = graph.settings
    private val sessions = graph.db.sessions()
    private val store = graph.store
    private var saved = AppSettings()
    private val picks = MutableStateFlow(Picks())

    val state: StateFlow<LiveState> = combine(controller.ui, picks) { ui, p ->
        LiveState(ui, p.inputs, p.outputs, p.input, p.output, p.mode, p.pairHistory, p.banner)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LiveState(controller.ui.value, emptyList(), emptyList(), null, null, InteractionMode.HOLD, PairHistory(0, 0), null))

    init {
        viewModelScope.launch { deviceChanges(audioManager).collect { refreshDevices() } }
        viewModelScope.launch {
            settings.settings.collect {
                saved = it
                picks.update { p -> p.copy(mode = it.interactionMode) }
                refreshDevices()
            }
        }
        viewModelScope.launch {
            controller.ui.collect { if (it.state == SessionState.COMPLETED || it.state == SessionState.FAILED) refreshHistory() }
        }
    }

    private fun refreshDevices() {
        val inputs = listDevices(audioManager, inputs = true)
        val outputs = listDevices(audioManager, inputs = false)
        picks.update {
            it.copy(
                inputs = inputs,
                outputs = outputs,
                input = pickDevice(matchDevice(saved.preferredInput, inputs), saved.preferredInput != null, inputs),
                output = pickDevice(matchDevice(saved.preferredOutput, outputs), saved.preferredOutput != null, outputs),
            )
        }
        refreshHistory()
    }

    private fun refreshHistory() {
        val p = picks.value
        val input = p.input ?: return
        val output = p.output ?: return
        viewModelScope.launch {
            val outcomes = sessions.outcomes(input.type, input.productName, output.type, output.productName)
            picks.update { it.copy(pairHistory = PairHistory(outcomes.size, outcomes.count { s -> s == SessionState.FAILED.name })) }
        }
    }

    private fun persist(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settings.update(transform) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = persist(transform)

    val rawSupported: Boolean =
        audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

    fun selectInput(d: AudioDeviceOption) {
        picks.update { it.copy(input = d) }
        persist { it.copy(preferredInput = d.key()) }
    }

    fun selectOutput(d: AudioDeviceOption) {
        picks.update { it.copy(output = d) }
        persist { it.copy(preferredOutput = d.key()) }
    }

    fun selectMode(m: InteractionMode) {
        picks.update { it.copy(mode = m) }
        persist { it.copy(interactionMode = m) }
    }

    fun setBanner(message: String?) = picks.update { it.copy(banner = message) }

    // The onboarding test's auto-stop; any other start or stop must disarm it or it ends the wrong session.
    private var testTimer: Job? = null

    fun start() {
        testTimer?.cancel()
        withRequest(controller::start)
    }

    // A toggle session may outlive the screen, so it runs under the microphone foreground service,
    // which Android only lets the app start while it is visible: that is now, on this tap.
    fun toggle() = withRequest {
        testTimer?.cancel()
        SessionService.start(getApplication())
        controller.toggle(it)
    }

    fun stop() {
        testTimer?.cancel()
        controller.stop()
    }

    /** A tap that cannot start anything (a device is missing) still answers, with a warning buzz. */
    fun invalid() = graph.playIfEnabled(HapticEvent.INVALID_OPERATION)

    fun finishOnboarding() = persist { it.copy(onboardingDone = true) }

    /** A new folder also takes every take still waiting in app storage. */
    fun saveFolder(uri: Uri) {
        persistFolder(getApplication(), uri)
        viewModelScope.launch {
            settings.update { it.copy(folderUri = uri.toString()) }
            store.retryExports()
        }
    }

    /** Onboarding's route check: 3 s of live monitoring, then the take is thrown away. */
    fun startTest() {
        testTimer?.cancel()
        withRequest { controller.start(it.copy(test = true)) }
        testTimer = viewModelScope.launch {
            delay(TEST_SESSION_MS)
            controller.stop()
        }
    }

    private fun withRequest(go: (SessionRequest) -> Unit) {
        val p = picks.value
        val input = p.input ?: return
        val output = p.output ?: return
        go(SessionRequest(input, output, saved.processing, p.mode, saved.bitrate))
    }
}
