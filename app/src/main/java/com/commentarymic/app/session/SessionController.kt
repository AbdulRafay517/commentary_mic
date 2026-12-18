package com.commentarymic.app.session

import android.content.Context
import android.media.AudioManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.EngineStats
import com.commentarymic.app.audio.InputEffects
import com.commentarymic.app.audio.NativeEngine
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.audio.inputPresetFor
import com.commentarymic.app.audio.needsSession
import com.commentarymic.app.audio.removedDeviceIds
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.data.db.SessionDao
import com.commentarymic.app.data.db.SessionEntity
import com.commentarymic.app.platform.STOP_FREE_BYTES
import com.commentarymic.app.platform.canStartRecording
import com.commentarymic.app.platform.freeBytes
import com.commentarymic.app.recording.AacRecorder
import com.commentarymic.app.recording.EncodeResult
import com.commentarymic.app.recording.PendingTake
import com.commentarymic.app.recording.RECORDING_CHUNK_FRAMES
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.recording.RecordingStore
import com.commentarymic.app.recording.SAVED_IN_APP_STORAGE
import com.commentarymic.app.recording.TakeIntegrity
import com.commentarymic.app.recording.floatToPcm16
import com.commentarymic.app.recording.probeM4a
import com.commentarymic.app.recording.recordingStatus
import com.commentarymic.app.recording.runRecordingLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "SessionController"
private const val POLL_MS = 100L
private const val RECORDER_JOIN_MS = 10_000L
private const val STORAGE_CHECK_TICKS = 10  // once a second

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

/** While live, the recorder thread only exits on failure (NFR-03: surface it, don't keep "recording"). */
fun recorderDied(error: Throwable?, threadAlive: Boolean): Boolean = error != null || !threadAlive

data class SessionRequest(
    val input: AudioDeviceOption,
    val output: AudioDeviceOption,
    val processing: ProcessingConfig,
    val mode: InteractionMode,
    val bitrate: Int,
    val test: Boolean = false,  // onboarding route check: monitored, never kept
)

data class SessionUi(
    val state: SessionState = SessionState.IDLE,
    val input: AudioDeviceOption? = null,
    val output: AudioDeviceOption? = null,
    val route: RouteCheck? = null,
    val stats: EngineStats? = null,
    val elapsedMs: Long = 0,
    val message: String? = null,
    val lastRecordingId: String? = null,
    val lastStatus: RecordingStatus? = null,
    val activeSinceWall: Long? = null,
    val sessionId: String? = null,
    val mode: InteractionMode = InteractionMode.HOLD,
)

private class Recording(val take: PendingTake, val recorder: AacRecorder) {
    val stop = AtomicBoolean(false)
    @Volatile var result: EncodeResult? = null
    @Volatile var error: Throwable? = null
    lateinit var thread: Thread

    /** False if the recorder is still running after [ms]; it is interrupted so it can't outlive the session. */
    fun joinWithin(ms: Long): Boolean {
        thread.join(ms)
        if (thread.isAlive) thread.interrupt()
        return !thread.isAlive
    }
}

class SessionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sessions: SessionDao,
    private val store: RecordingStore,
    private val recoveryDone: suspend () -> Unit = {},
    private val interruptions: Flow<Interruption> = InterruptionMonitor(context).events(),
    private val freeSpace: (File) -> Long = ::freeBytes,
) {
    // Every mutation runs on this one thread, and each whole operation holds [lock]: the dispatcher alone
    // would let a stop run while a start is suspended in a DB write, leaking a live recorder.
    private val confined = Dispatchers.Default.limitedParallelism(1)
    private val lock = Mutex()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val _ui = MutableStateFlow(SessionUi())
    val ui: StateFlow<SessionUi> = _ui.asStateFlow()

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
    private var interruptionJob: Job? = null
    private var silenced = false
    private var stopReason: String? = null
    private var ticks = 0
    private var testSession = false
    private var startRequestedAt = 0L
    private var stopRequestedAt: Long? = null
    private var startupMs: Long? = null
    private var recording: Recording? = null

    fun start(request: SessionRequest) {
        scope.launch(confined) { lock.withLock { doStart(request) } }
    }

    /** One-off notices, such as the launch recovery result; shown until the next session replaces them. */
    fun showMessage(message: String) {
        scope.launch(confined) { _ui.update { it.copy(message = message) } }
    }

    fun stop() {
        scope.launch(confined) { lock.withLock { if (dispatch(SessionEvent.StopRequested)) finishSession() } }
    }

    /** Decided on the confined thread, not from the UI's last frame, so a fast double tap still stops. */
    fun toggle(request: SessionRequest) {
        scope.launch(confined) {
            lock.withLock { if (dispatch(SessionEvent.StopRequested)) finishSession() else doStart(request) }
        }
    }

    private fun dispatch(event: SessionEvent): Boolean {
        val before = _ui.value.state
        val after = reduce(before, event)
        if (after != before) {
            // NFR-05/06 clocks: every start and every stop path goes through here.
            when (event) {
                SessionEvent.StartRequested -> startRequestedAt = SystemClock.elapsedRealtime()
                SessionEvent.StopRequested -> stopRequestedAt = SystemClock.elapsedRealtime()
                else -> Unit
            }
            _ui.update { it.copy(state = after) }
        }
        return after != before
    }

    private suspend fun doStart(request: SessionRequest) {
        // A take recovered at launch must not race a new one for the library; recovery takes milliseconds.
        recoveryDone()
        if (!dispatch(SessionEvent.StartRequested)) return
        val (input, output, processing) = request
        appliedEffects = emptySet()
        testSession = request.test
        startedAtWall = System.currentTimeMillis()
        outputLostAt = null
        inputLostAt = null
        passedInputLost = false
        silenced = false
        stopReason = null
        stopRequestedAt = null
        startupMs = null
        ticks = 0
        lastLiveStats = null
        removedIds.clear()
        recording = null
        _ui.update {
            it.copy(
                input = input, output = output, route = null, stats = null, elapsedMs = 0, message = null,
                lastStatus = null, activeSinceWall = null, sessionId = UUID.randomUUID().toString(), mode = request.mode,
            )
        }

        if (!canStartRecording(freeSpace(store.dir))) return failSetup("Not enough free storage to record (need 50 MB)")

        // The take's row is written before the engine starts: the DB write then can't sit between the
        // first captured audio and the recorder thread that drains the 2 s ring.
        val take = store.begin(System.currentTimeMillis(), request.bitrate)
        NativeEngine.nativeSetGainDb(processing.gainDb)
        val preset = inputPresetFor(processing, unprocessedSupported())
        val code = NativeEngine.nativeStart(input.id, output.id, preset.oboe, needsSession(processing))
        if (code != 0) return failSetup("Could not open the selected audio devices (Oboe error $code)", take)

        val stats = readStats()
        val route = verifyRoute(input.id, output.id, stats.actualInputId, stats.actualOutputId)
        _ui.update { it.copy(route = route, stats = stats) }
        if (route is RouteCheck.Mismatch) {
            NativeEngine.nativeStop()
            return failSetup("Android routed to a different device than selected", take)
        }

        effects = InputEffects.attach(NativeEngine.nativeInputSessionId(), processing).also {
            appliedEffects = it.applied.mapTo(sortedSetOf()) { e -> e.name }
        }
        recording = startRecording(take, request.bitrate)
        dispatch(SessionEvent.StreamsReady)
        activeSince = SystemClock.elapsedRealtime()
        startupMs = activeSince - startRequestedAt
        _ui.update { it.copy(activeSinceWall = System.currentTimeMillis()) }
        removedJob = scope.launch(confined) { removedDeviceIds(audioManager).collect { removedIds += it } }
        // Each interruption is handled in its own coroutine: finishSession cancels this collector,
        // and a stop running inside it would be cancelled halfway through finalizing.
        interruptionJob = scope.launch(confined) {
            interruptions.collect { i -> scope.launch(confined) { lock.withLock { handleInterruption(i) } } }
        }
        scope.launch(confined) { pollWhileLive() }
    }

    private fun unprocessedSupported(): Boolean =
        audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

    private suspend fun failSetup(message: String, take: PendingTake? = null) {
        take?.let { store.discard(it) }
        val final = reduce(_ui.value.state, SessionEvent.SetupFailed)
        persistSession(final, null, finalizeMs = null)
        _ui.update { it.copy(state = final, message = message) }
    }

    // The RECORDING row (see doStart) is in before any audio is encoded, so a crash from here on is recoverable.
    private fun startRecording(take: PendingTake, bitrate: Int): Recording {
        val rec = Recording(take, AacRecorder(take.file, 48_000, requestedBitRate = bitrate, sidecar = take.sidecar))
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
        while (scope.isActive) {
            delay(POLL_MS)
            if (!lock.withLock { pollOnce() }) return
        }
    }

    /** One tick of live monitoring; false once the session is no longer live. */
    private suspend fun pollOnce(): Boolean {
        if (_ui.value.state !in setOf(SessionState.ACTIVE, SessionState.OUTPUT_LOST)) return false
        val stats = readStats()
        lastLiveStats = stats
        _ui.update { it.copy(stats = stats, elapsedMs = SystemClock.elapsedRealtime() - activeSince) }
        val ui = _ui.value
        lossEvents(ui.input?.id ?: 0, ui.output?.id ?: 0, removedIds, stats).forEach { handleLoss(it) }
        if (++ticks % STORAGE_CHECK_TICKS == 0) {
            val free = freeSpace(store.dir)
            if (free < STOP_FREE_BYTES) handleInterruption(Interruption.LowStorage(free))
        }
        val rec = recording
        if (rec != null && recorderDied(rec.error, rec.thread.isAlive) && dispatch(SessionEvent.StopRequested)) {
            finishSession()
        }
        return true
    }

    private suspend fun handleInterruption(i: Interruption) {
        if (_ui.value.state !in setOf(SessionState.ACTIVE, SessionState.OUTPUT_LOST)) return
        _ui.update { it.copy(message = messageFor(i)) }
        when (actionFor(i)) {
            InterruptionAction.STOP_AND_FINALIZE -> if (dispatch(SessionEvent.StopRequested)) {
                stopReason = messageFor(i)
                finishSession()
            }
            InterruptionAction.MARK_INCOMPLETE -> silenced = true
            InterruptionAction.WARN_AND_CONTINUE -> Unit
        }
    }

    private suspend fun handleLoss(event: SessionEvent) {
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

    private suspend fun finishSession() {
        // Input loss finishes without a StopRequested; its clock starts here.
        val stopAt = stopRequestedAt ?: SystemClock.elapsedRealtime()
        removedJob?.cancel()
        interruptionJob?.cancel()
        NativeEngine.nativeStop()
        effects?.release()
        effects = null
        val finalStats = readStats()
        dispatch(SessionEvent.StreamsStopped)

        val rec = recording
        rec?.stop?.set(true)
        if (rec != null && !rec.joinWithin(RECORDER_JOIN_MS)) rec.error = rec.error ?: IOException("Recorder did not stop in time")
        val frames = rec?.result?.framesEncoded ?: 0L
        val error = rec?.error
        val integrity = TakeIntegrity(finalStats.recordOverflowFrames, finalStats.inputXRuns, passedInputLost, silenced)
        val encodedStatus = recordingStatus(frames, integrity, error)
        val saved = rec?.let { settle(it.take, encodedStatus, error) }
        // A salvaged encoder failure comes back INCOMPLETE; everything else keeps the encoded status.
        val status = saved?.status ?: encodedStatus
        val event = if (status == RecordingStatus.FAILED) SessionEvent.FinalizeFailed else SessionEvent.Finalized

        val message = when {
            status == RecordingStatus.FAILED && error == null -> "Recording too short — nothing was saved"
            status == RecordingStatus.FAILED -> "Recording failed: ${error?.message}"
            error != null -> "Recording hit an error — the audio up to it was saved"
            finalStats.recordOverflowFrames > 0 || finalStats.inputXRuns > 0 -> "Recording incomplete — audio was dropped"
            stopReason != null -> stopReason
            saved?.exported == false -> SAVED_IN_APP_STORAGE
            else -> _ui.value.message
        }
        val final = reduce(_ui.value.state, event)
        _ui.update { it.copy(stats = finalStats) }
        // An onboarding route test is not a session: no history row, no "last recording".
        if (testSession) {
            _ui.update { it.copy(state = final, message = "Route test finished — nothing was saved", lastRecordingId = null, lastStatus = null) }
            return
        }
        persistSession(final, saved?.id, finalizeMs = SystemClock.elapsedRealtime() - stopAt)
        // Publish the end state last and in one update: observers of COMPLETED/FAILED always
        // find its recording, status and session row already in place.
        _ui.update { it.copy(state = final, message = message, lastRecordingId = saved?.id, lastStatus = status) }
    }

    private fun readStats(): EngineStats =
        EngineStats.from(LongArray(EngineStats.SIZE).also { NativeEngine.nativeStats(it) })

    /** Test and too-short takes vanish; failed ones are salvaged from the sidecar or kept as FAILED rows. */
    private suspend fun settle(take: PendingTake, status: RecordingStatus, error: Throwable?): RecordingEntity? = try {
        when {
            testSession -> null.also { store.discard(take) }
            status != RecordingStatus.FAILED -> store.complete(take, status, probeM4a(take.file))
            error == null -> null.also { store.discard(take) }
            else -> store.salvage(take, error.message ?: error.javaClass.simpleName)
        }
    } catch (e: Exception) {
        Log.e(TAG, "could not update the library for take ${take.id}", e)
        null
    }

    private suspend fun persistSession(finalState: SessionState, recordingId: String?, finalizeMs: Long?) {
        val ui = _ui.value
        val live = lastLiveStats ?: ui.stats
        val counters = ui.stats
        val row = SessionEntity(
            id = ui.sessionId ?: UUID.randomUUID().toString(),
            startedAt = startedAtWall,
            endedAt = System.currentTimeMillis(),
            inputType = ui.input?.type ?: 0,
            inputName = ui.input?.productName.orEmpty(),
            outputType = ui.output?.type ?: 0,
            outputName = ui.output?.productName.orEmpty(),
            interactionMode = ui.mode.name,
            finalState = finalState.name,
            route = ui.route?.toString(),
            outputLostAt = outputLostAt,
            inputLostAt = inputLostAt,
            recordingId = recordingId,
            estimatedLatencyMs = live?.estimatedLatencyMs,
            underrunFrames = counters?.underrunFrames ?: 0,
            trimmedFrames = counters?.trimmedFrames ?: 0,
            recordOverflowFrames = counters?.recordOverflowFrames ?: 0,
            recordRingPeakFrames = counters?.recordRingPeakFrames ?: 0,
            inputXRuns = live?.inputXRuns ?: 0,
            appliedEffects = appliedEffects.joinToString(","),
            startupMs = startupMs,
            finalizeMs = finalizeMs,
        )
        try {
            sessions.upsert(row)
        } catch (e: Exception) {
            Log.e(TAG, "session history write failed", e)
        }
    }
}
