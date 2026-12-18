package com.commentarymic.app.session

import android.content.Context
import android.media.AudioManager
import android.os.Environment
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.EngineStats
import com.commentarymic.app.audio.InputEffects
import com.commentarymic.app.audio.InputPreset
import com.commentarymic.app.audio.NativeEngine
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.audio.needsSession
import com.commentarymic.app.audio.removedDeviceIds
import com.commentarymic.app.diagnostics.RouteReport
import com.commentarymic.app.recording.AacRecorder
import com.commentarymic.app.recording.EncodeResult
import com.commentarymic.app.recording.RECORDING_CHUNK_FRAMES
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.recording.floatToPcm16
import com.commentarymic.app.recording.probeM4a
import com.commentarymic.app.recording.recordingStatus
import com.commentarymic.app.recording.runRecordingLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "SessionController"
private const val POLL_MS = 100L

sealed interface RouteCheck {
    data object Verified : RouteCheck
    data object Unconfirmed : RouteCheck
    data class Mismatch(val inputOk: Boolean, val outputOk: Boolean) : RouteCheck
}

/** Requested id 0 means "system default". An actual id <= 0 means Android did not report the device. */
fun verifyRoute(requestedIn: Int, requestedOut: Int, actualIn: Int, actualOut: Int): RouteCheck {
    if (actualIn <= 0 || actualOut <= 0) return RouteCheck.Unconfirmed
    val inputOk = requestedIn == 0 || requestedIn == actualIn
    val outputOk = requestedOut == 0 || requestedOut == actualOut
    return if (inputOk && outputOk) RouteCheck.Verified else RouteCheck.Mismatch(inputOk, outputOk)
}

/**
 * Input loss wins over output loss. Reconnects are not events, so nothing ever resumes.
 * A stream that Android moved to another device counts as lost too (FR-11: never another route).
 */
fun lossEvents(selectedIn: Int, selectedOut: Int, removedIds: Set<Int>, stats: EngineStats?): List<SessionEvent> = when {
    selectedIn in removedIds || stats?.inputLost == true || rerouted(selectedIn, stats?.actualInputId) ->
        listOf(SessionEvent.InputLost)
    selectedOut in removedIds || stats?.outputLost == true || rerouted(selectedOut, stats?.actualOutputId) ->
        listOf(SessionEvent.OutputLost)
    else -> emptyList()
}

private fun rerouted(selected: Int, actual: Int?): Boolean =
    selected != 0 && actual != null && actual > 0 && actual != selected

/** A FAILED take is deleted, never offered as the last recording. */
fun publishableRecording(status: RecordingStatus, file: File?): File? =
    file?.takeIf { status != RecordingStatus.FAILED && it.exists() }

/** While live, the recorder thread only exits on failure (NFR-03: surface it, don't keep "recording"). */
fun recorderDied(error: Throwable?, threadAlive: Boolean): Boolean = error != null || !threadAlive

data class SessionUi(
    val state: SessionState = SessionState.IDLE,
    val input: AudioDeviceOption? = null,
    val output: AudioDeviceOption? = null,
    val route: RouteCheck? = null,
    val stats: EngineStats? = null,
    val elapsedMs: Long = 0,
    val message: String? = null,
    val lastRecording: File? = null,
    val lastStatus: RecordingStatus? = null,
)

private class Recording(val file: File, val recorder: AacRecorder) {
    val stop = AtomicBoolean(false)
    @Volatile var result: EncodeResult? = null
    @Volatile var error: Throwable? = null
    lateinit var thread: Thread
}

class SessionController(private val context: Context, private val scope: CoroutineScope) {
    // Every mutation runs on this one thread, so start/stop/poll never interleave.
    private val confined = Dispatchers.Default.limitedParallelism(1)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val _ui = MutableStateFlow(SessionUi())
    val ui: StateFlow<SessionUi> = _ui.asStateFlow()

    private var preset = InputPreset.VOICE_RECOGNITION
    private var effects: InputEffects? = null
    private var appliedEffects: Set<String> = emptySet()
    private var startedAtWall = 0L
    private var activeSince = 0L
    private var outputLostAt: Long? = null
    private var inputLostAt: Long? = null
    private var passedInputLost = false
    private var lastLiveStats: EngineStats? = null
    private val removedIds = mutableSetOf<Int>()
    private var removedJob: Job? = null
    private var recording: Recording? = null

    fun start(
        input: AudioDeviceOption,
        output: AudioDeviceOption,
        preset: InputPreset,
        processing: ProcessingConfig = ProcessingConfig(),
    ) {
        scope.launch(confined) { doStart(input, output, preset, processing) }
    }

    fun stop() {
        scope.launch(confined) { if (dispatch(SessionEvent.StopRequested)) finishSession() }
    }

    /** Decided on the confined thread, not from the UI's last frame, so a fast double tap still stops. */
    fun toggle(
        input: AudioDeviceOption,
        output: AudioDeviceOption,
        preset: InputPreset,
        processing: ProcessingConfig = ProcessingConfig(),
    ) {
        scope.launch(confined) {
            if (dispatch(SessionEvent.StopRequested)) finishSession() else doStart(input, output, preset, processing)
        }
    }

    private fun dispatch(event: SessionEvent): Boolean {
        val before = _ui.value.state
        val after = reduce(before, event)
        if (after != before) _ui.update { it.copy(state = after) }
        return after != before
    }

    private fun doStart(
        input: AudioDeviceOption,
        output: AudioDeviceOption,
        preset: InputPreset,
        processing: ProcessingConfig,
    ) {
        if (!dispatch(SessionEvent.StartRequested)) return
        this.preset = preset
        appliedEffects = emptySet()
        startedAtWall = System.currentTimeMillis()
        outputLostAt = null
        inputLostAt = null
        passedInputLost = false
        lastLiveStats = null
        removedIds.clear()
        recording = null
        _ui.update {
            it.copy(input = input, output = output, route = null, stats = null, elapsedMs = 0, message = null, lastStatus = null)
        }

        NativeEngine.nativeSetGainDb(processing.gainDb)
        val code = NativeEngine.nativeStart(input.id, output.id, preset.oboe, needsSession(processing))
        if (code != 0) return failSetup("Could not open the selected audio devices (Oboe error $code)")

        val stats = readStats()
        val route = verifyRoute(input.id, output.id, stats.actualInputId, stats.actualOutputId)
        _ui.update { it.copy(route = route, stats = stats) }
        if (route is RouteCheck.Mismatch) {
            NativeEngine.nativeStop()
            return failSetup("Android routed to a different device than selected")
        }

        effects = InputEffects.attach(NativeEngine.nativeInputSessionId(), processing).also {
            appliedEffects = it.applied.mapTo(sortedSetOf()) { e -> e.name }
        }
        recording = startRecording()
        dispatch(SessionEvent.StreamsReady)
        activeSince = SystemClock.elapsedRealtime()
        removedJob = scope.launch(confined) { removedDeviceIds(audioManager).collect { removedIds += it } }
        scope.launch(confined) { pollWhileLive() }
    }

    private fun failSetup(message: String) {
        val final = reduce(_ui.value.state, SessionEvent.SetupFailed)
        appendReport(final, null, null)
        _ui.update { it.copy(state = final, message = message) }
    }

    private fun startRecording(): Recording {
        val file = newRecordingFile()
        val rec = Recording(file, AacRecorder(file, 48_000))
        rec.thread = Thread({ recordOn(rec) }, "cm-recorder").apply { start() }
        return rec
    }

    private fun recordOn(rec: Recording) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val pcm = ByteArray(RECORDING_CHUNK_FRAMES * 2)
        try {
            rec.recorder.start()
            runRecordingLoop(
                read = { NativeEngine.nativeReadRecording(it, it.size) },
                write = { buffer, frames ->
                    floatToPcm16(buffer, frames, pcm)
                    rec.recorder.encode(pcm, frames * 2)
                },
                isStopping = rec.stop::get,
                idleSleep = { Thread.sleep(5) },
            )
            rec.result = rec.recorder.finish()
        } catch (e: Exception) {
            Log.e(TAG, "recording failed", e)
            rec.error = e
            runCatching { rec.recorder.abort() }.onFailure { Log.e(TAG, "recorder cleanup failed", it) }
        }
    }

    private suspend fun pollWhileLive() {
        while (scope.isActive && _ui.value.state in setOf(SessionState.ACTIVE, SessionState.OUTPUT_LOST)) {
            delay(POLL_MS)
            if (_ui.value.state !in setOf(SessionState.ACTIVE, SessionState.OUTPUT_LOST)) return
            val stats = readStats()
            lastLiveStats = stats
            _ui.update { it.copy(stats = stats, elapsedMs = SystemClock.elapsedRealtime() - activeSince) }
            val ui = _ui.value
            lossEvents(ui.input?.id ?: 0, ui.output?.id ?: 0, removedIds, stats).forEach(::handleLoss)
            val rec = recording
            if (rec != null && recorderDied(rec.error, rec.thread.isAlive) && dispatch(SessionEvent.StopRequested)) {
                finishSession()
            }
        }
    }

    private fun handleLoss(event: SessionEvent) {
        if (!dispatch(event)) return
        if (event == SessionEvent.OutputLost) {
            // Close explicitly too: some routes reroute instead of disconnecting the stream.
            NativeEngine.nativeCloseOutput()
            outputLostAt = System.currentTimeMillis()
            _ui.update { it.copy(message = "Output disconnected — recording continues, monitoring stopped") }
        } else {
            inputLostAt = System.currentTimeMillis()
            passedInputLost = true
            _ui.update { it.copy(message = "Input disconnected — recording saved up to the disconnect") }
            finishSession()
        }
    }

    private fun finishSession() {
        removedJob?.cancel()
        NativeEngine.nativeStop()
        effects?.release()
        effects = null
        val finalStats = readStats()
        dispatch(SessionEvent.StreamsStopped)

        val rec = recording
        rec?.stop?.set(true)
        rec?.thread?.join()
        val frames = rec?.result?.framesEncoded ?: 0L
        val error = rec?.error
        val status = recordingStatus(frames, finalStats.recordOverflowFrames, finalStats.inputXRuns, passedInputLost, error)
        val file = rec?.file
        // A too-short take is finished but still FAILED: delete it like the other failures.
        if (status == RecordingStatus.FAILED && file != null && !file.delete() && file.exists()) {
            Log.e(TAG, "could not delete failed take ${file.name}")
        }
        val event = if (status == RecordingStatus.FAILED) SessionEvent.FinalizeFailed else SessionEvent.Finalized

        val message = when {
            status == RecordingStatus.FAILED && error == null -> "Recording too short — nothing was saved"
            status == RecordingStatus.FAILED -> "Recording failed: ${error?.message}"
            finalStats.recordOverflowFrames > 0 || finalStats.inputXRuns > 0 -> "Recording incomplete — audio was dropped"
            else -> _ui.value.message
        }
        val saved = publishableRecording(status, file)
        val final = reduce(_ui.value.state, event)
        _ui.update { it.copy(stats = finalStats) }
        appendReport(final, status, saved)
        // Publish the end state last and in one update: observers of COMPLETED/FAILED always
        // find its recording, status and route-report line already in place.
        _ui.update { it.copy(state = final, message = message, lastRecording = saved, lastStatus = status) }
    }

    private fun readStats(): EngineStats =
        EngineStats.from(LongArray(EngineStats.SIZE).also { NativeEngine.nativeStats(it) })

    private fun newRecordingFile(): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "recordings").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return generateSequence(0) { it + 1 }
            .map { n -> File(dir, if (n == 0) "cm-$stamp.m4a" else "cm-$stamp-$n.m4a") }
            .first { !it.exists() }
    }

    private fun appendReport(finalState: SessionState, status: RecordingStatus?, file: File?) {
        val ui = _ui.value
        val live = lastLiveStats ?: ui.stats
        val counters = ui.stats
        val probe = file?.let(::probeM4a)
        val line = JSONObject()
            .put("startedAt", startedAtWall)
            .put("endedAt", System.currentTimeMillis())
            .put("inputType", ui.input?.type)
            .put("inputLabel", ui.input?.label)
            .put("outputType", ui.output?.type)
            .put("outputLabel", ui.output?.label)
            .put("requestedInputId", ui.input?.id)
            .put("requestedOutputId", ui.output?.id)
            .put("actualInputId", counters?.actualInputId)
            .put("actualOutputId", counters?.actualOutputId)
            .put("route", ui.route?.toString() ?: JSONObject.NULL)
            .put("preset", preset.name)
            .put("appliedEffects", JSONArray(appliedEffects))
            .put("sampleRate", counters?.sampleRate)
            .put("inputLatencyMs", live?.inputLatencyMs ?: JSONObject.NULL)
            .put("outputLatencyMs", live?.outputLatencyMs ?: JSONObject.NULL)
            .put("estimatedLatencyMs", live?.estimatedLatencyMs ?: JSONObject.NULL)
            .put("underrunFrames", counters?.underrunFrames)
            .put("trimmedFrames", counters?.trimmedFrames)
            .put("recordOverflowFrames", counters?.recordOverflowFrames)
            .put("inputXRuns", live?.inputXRuns)
            .put("outputXRuns", live?.outputXRuns)
            .put("outputLostAt", outputLostAt ?: JSONObject.NULL)
            .put("inputLostAt", inputLostAt ?: JSONObject.NULL)
            .put("finalState", finalState.name)
            .put("recordingStatus", status?.name ?: JSONObject.NULL)
            .put("file", file?.name ?: JSONObject.NULL)
            .put("probeDurationMs", probe?.durationUs?.div(1000) ?: JSONObject.NULL)
            .put("bitRate", recording?.recorder?.actualBitRate ?: JSONObject.NULL)
        try {
            RouteReport.append(checkNotNull(context.getExternalFilesDir(null)), line)
        } catch (e: Exception) {
            Log.e(TAG, "route report write failed", e)
        }
    }
}
