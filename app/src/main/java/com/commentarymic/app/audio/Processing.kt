package com.commentarymic.app.audio

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log

data class ProcessingConfig(
    val noiseSuppression: Boolean = false,
    val echoCancellation: Boolean = false,
    val autoGain: Boolean = false,
    val raw: Boolean = false,
    val gainDb: Float = 0f,
)

enum class Effect { NOISE_SUPPRESSION, ECHO_CANCELLATION, AUTO_GAIN }

fun inputPresetFor(config: ProcessingConfig, unprocessedSupported: Boolean): InputPreset =
    if (config.raw && unprocessedSupported) InputPreset.UNPROCESSED else InputPreset.VOICE_RECOGNITION

/** A session id costs the low-latency path on some devices, so ask for one only when an effect needs it. */
fun needsSession(config: ProcessingConfig): Boolean =
    config.noiseSuppression || config.echoCancellation || config.autoGain

fun requestedEffects(config: ProcessingConfig): Set<Effect> = buildSet {
    if (config.noiseSuppression) add(Effect.NOISE_SUPPRESSION)
    if (config.echoCancellation) add(Effect.ECHO_CANCELLATION)
    if (config.autoGain) add(Effect.AUTO_GAIN)
}

/** What the device can actually apply; Settings disables the rest instead of letting them silently do nothing. */
fun availableEffects(): Set<Effect> = buildSet {
    if (NoiseSuppressor.isAvailable()) add(Effect.NOISE_SUPPRESSION)
    if (AcousticEchoCanceler.isAvailable()) add(Effect.ECHO_CANCELLATION)
    if (AutomaticGainControl.isAvailable()) add(Effect.AUTO_GAIN)
}

class InputEffects private constructor(private val effects: Map<Effect, AudioEffect>) {
    val applied: Set<Effect> get() = effects.keys

    fun release() = effects.values.forEach(AudioEffect::release)

    companion object {
        private const val TAG = "InputEffects"

        /** Effects the device lacks, or refuses to create, are left out of [applied] rather than failing the session. */
        fun attach(sessionId: Int, config: ProcessingConfig): InputEffects {
            if (sessionId <= 0) return InputEffects(emptyMap())
            val created = requestedEffects(config).mapNotNull { effect ->
                val fx = try {
                    create(effect, sessionId)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "could not create $effect", e)
                    null
                }
                fx?.takeIf { it.setEnabled(true) == AudioEffect.SUCCESS }?.let { effect to it }
                    ?: run { fx?.release(); null }
            }.toMap()
            return InputEffects(created)
        }

        private fun create(effect: Effect, sessionId: Int): AudioEffect? = when (effect) {
            Effect.NOISE_SUPPRESSION -> if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId) else null
            Effect.ECHO_CANCELLATION -> if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId) else null
            Effect.AUTO_GAIN -> if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(sessionId) else null
        }
    }
}
