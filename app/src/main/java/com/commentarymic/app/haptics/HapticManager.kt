package com.commentarymic.app.haptics

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors

/** Support check and composition both name the primitives as literal constants, so lint can verify each one. */
private class Pattern(
    val supported: (Vibrator) -> Boolean,
    val fallback: VibrationEffect?,
    val compose: (Composition) -> Composition,
)

// ponytail: starting values from the plan; tune on the device and change only these numbers.
private val patterns = mapOf(
    HapticEvent.MICROPHONE_ACTIVATED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_CLICK) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)) {
        it.addPrimitive(Composition.PRIMITIVE_CLICK, 1f)
    },
    HapticEvent.MICROPHONE_DEACTIVATED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_QUICK_FALL) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) {
        it.addPrimitive(Composition.PRIMITIVE_QUICK_FALL, 0.7f)
    },
    HapticEvent.TOGGLE_ACTIVATED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_THUD) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)) {
        it.addPrimitive(Composition.PRIMITIVE_THUD, 1f)
    },
    HapticEvent.TOGGLE_DEACTIVATED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_TICK) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) {
        it.addPrimitive(Composition.PRIMITIVE_TICK, 0.5f)
    },
    HapticEvent.OUTPUT_DISCONNECTED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_CLICK) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)) {
        it.addPrimitive(Composition.PRIMITIVE_CLICK, 1f).addPrimitive(Composition.PRIMITIVE_CLICK, 1f, 120)
    },
    // No predefined match: falls back to a 200 ms one-shot at full strength.
    HapticEvent.INPUT_DISCONNECTED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_THUD, Composition.PRIMITIVE_CLICK) }, null) {
        it.addPrimitive(Composition.PRIMITIVE_THUD, 1f)
            .addPrimitive(Composition.PRIMITIVE_CLICK, 1f, 80)
            .addPrimitive(Composition.PRIMITIVE_CLICK, 1f, 80)
    },
    HapticEvent.RECORDING_SAVED to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_QUICK_RISE) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) {
        it.addPrimitive(Composition.PRIMITIVE_QUICK_RISE, 0.4f)
    },
    HapticEvent.INVALID_OPERATION to Pattern({ v -> v.areAllPrimitivesSupported(Composition.PRIMITIVE_TICK) }, VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)) {
        it.addPrimitive(Composition.PRIMITIVE_TICK, 1f).addPrimitive(Composition.PRIMITIVE_TICK, 1f, 50)
    },
)

private const val ONE_SHOT_MS = 200L
private const val MAX_AMPLITUDE = 255

/**
 * Fire and forget (HLD §8.2): the binder call into the vibrator service can take several ms, so it runs on
 * a dedicated thread and session start/stop never waits for it.
 */
class HapticManager(context: Context) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "cm-haptics").apply { isDaemon = true } }
        .apply { execute {} }  // start the thread now, not on the first haptic
    private val manager = context.getSystemService(VibratorManager::class.java)
    private val vibrator = manager.defaultVibrator
    private val touch = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build()
    private val notification = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_NOTIFICATION).build()
    private val effects: Map<HapticEvent, VibrationEffect> = patterns.mapValues { (_, p) -> effectFor(p) }
    private val present = vibrator.hasVibrator()  // a binder call: ask once

    fun play(e: HapticEvent) {
        if (!present) return
        val effect = effects[e] ?: return
        val attrs = if (isUserAction(e)) touch else notification
        worker.execute { manager.vibrate(CombinedVibration.createParallel(effect), attrs) }
    }

    private fun isUserAction(e: HapticEvent) =
        e.category == HapticCategory.ACTIVATION || e.category == HapticCategory.DEACTIVATION || e == HapticEvent.INVALID_OPERATION

    private fun effectFor(p: Pattern): VibrationEffect {
        return when {
            p.supported(vibrator) -> p.compose(VibrationEffect.startComposition()).compose()
            p.fallback != null -> p.fallback
            else -> VibrationEffect.createOneShot(ONE_SHOT_MS, MAX_AMPLITUDE)
        }
    }
}
