package com.commentarymic.app.session

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

sealed interface Interruption {
    data object FocusLost : Interruption
    data object FocusLostTransient : Interruption
    data object CallStarted : Interruption
    data object CaptureSilenced : Interruption
    data class LowStorage(val freeBytes: Long) : Interruption
}

enum class InterruptionAction { STOP_AND_FINALIZE, WARN_AND_CONTINUE, MARK_INCOMPLETE }

/** PRD §11: nothing ever auto-resumes; a lasting interruption ends the take and saves it. */
fun actionFor(i: Interruption): InterruptionAction = when (i) {
    Interruption.FocusLost, Interruption.CallStarted, is Interruption.LowStorage -> InterruptionAction.STOP_AND_FINALIZE
    Interruption.FocusLostTransient -> InterruptionAction.WARN_AND_CONTINUE
    Interruption.CaptureSilenced -> InterruptionAction.MARK_INCOMPLETE
}

fun messageFor(i: Interruption): String = when (i) {
    Interruption.FocusLost -> "Another app took over audio — recording stopped and saved"
    Interruption.CallStarted -> "Phone call — recording stopped and saved"
    is Interruption.LowStorage -> "Storage almost full — recording stopped and saved"
    Interruption.FocusLostTransient -> "Another app is playing sound — monitoring may be interrupted"
    Interruption.CaptureSilenced -> "Android muted the microphone — this part of the recording is silent"
}

/** Audio focus, call mode and system silencing, as one stream; listeners go away when collection stops. */
class InterruptionMonitor(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun events(): Flow<Interruption> = callbackFlow {
        val main = Handler(Looper.getMainLooper())
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> trySend(Interruption.FocusLost)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        trySend(Interruption.FocusLostTransient)
                }
            }, main)
            .build()
        audio.requestAudioFocus(focus)

        val modes = AudioManager.OnModeChangedListener { mode ->
            if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                trySend(Interruption.CallStarted)
            }
        }
        audio.addOnModeChangedListener({ main.post(it) }, modes)

        // Non-system apps only see their own recording configurations, which is exactly the one to watch.
        val recordings = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                if (configs.any { it.isClientSilenced }) trySend(Interruption.CaptureSilenced)
            }
        }
        audio.registerAudioRecordingCallback(recordings, main)

        awaitClose {
            audio.unregisterAudioRecordingCallback(recordings)
            audio.removeOnModeChangedListener(modes)
            audio.abandonAudioFocusRequest(focus)
        }
    }
}
