package com.commentarymic.app.haptics

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.VibratorManager

private data class Step(val primitive: Int, val scale: Float, val delayMs: Int = 0)

private data class Pattern(val steps: List<Step>, val fallback: Int?)

// ponytail: starting values from the plan; tune on the device and change only these numbers.
private val patterns = mapOf(
    HapticEvent.MICROPHONE_ACTIVATED to Pattern(listOf(Step(Composition.PRIMITIVE_CLICK, 1f)), VibrationEffect.EFFECT_CLICK),
    HapticEvent.MICROPHONE_DEACTIVATED to Pattern(listOf(Step(Composition.PRIMITIVE_QUICK_FALL, 0.7f)), VibrationEffect.EFFECT_TICK),
    HapticEvent.TOGGLE_ACTIVATED to Pattern(listOf(Step(Composition.PRIMITIVE_THUD, 1f)), VibrationEffect.EFFECT_HEAVY_CLICK),
    HapticEvent.TOGGLE_DEACTIVATED to Pattern(listOf(Step(Composition.PRIMITIVE_TICK, 0.5f)), VibrationEffect.EFFECT_TICK),
    HapticEvent.OUTPUT_DISCONNECTED to Pattern(
        listOf(Step(Composition.PRIMITIVE_CLICK, 1f), Step(Composition.PRIMITIVE_CLICK, 1f, 120)),
        VibrationEffect.EFFECT_DOUBLE_CLICK,
    ),
    HapticEvent.INPUT_DISCONNECTED to Pattern(
        listOf(Step(Composition.PRIMITIVE_THUD, 1f), Step(Composition.PRIMITIVE_CLICK, 1f, 80), Step(Composition.PRIMITIVE_CLICK, 1f, 80)),
        null,  // no predefined match: a 200 ms one-shot at full strength
    ),
    HapticEvent.RECORDING_SAVED to Pattern(listOf(Step(Composition.PRIMITIVE_QUICK_RISE, 0.4f)), VibrationEffect.EFFECT_TICK),
    HapticEvent.INVALID_OPERATION to Pattern(
        listOf(Step(Composition.PRIMITIVE_TICK, 1f), Step(Composition.PRIMITIVE_TICK, 1f, 50)),
        VibrationEffect.EFFECT_DOUBLE_CLICK,
    ),
)

private const val ONE_SHOT_MS = 200L
private const val MAX_AMPLITUDE = 255

/** Fire and forget: the system vibrator service plays it, so session start/stop never waits (HLD §8.2). */
class HapticManager(context: Context) {
    private val manager = context.getSystemService(VibratorManager::class.java)
    private val vibrator = manager.defaultVibrator
    private val touch = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build()
    private val notification = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_NOTIFICATION).build()
    private val effects: Map<HapticEvent, VibrationEffect> = patterns.mapValues { (_, p) -> effectFor(p) }

    fun play(e: HapticEvent) {
        if (!vibrator.hasVibrator()) return
        val effect = effects[e] ?: return
        manager.vibrate(CombinedVibration.createParallel(effect), if (isUserAction(e)) touch else notification)
    }

    private fun isUserAction(e: HapticEvent) =
        e.category == HapticCategory.ACTIVATION || e.category == HapticCategory.DEACTIVATION || e == HapticEvent.INVALID_OPERATION

    private fun effectFor(p: Pattern): VibrationEffect {
        val primitives = p.steps.map { it.primitive }.toIntArray()
        return when {
            vibrator.areAllPrimitivesSupported(*primitives) ->
                p.steps.fold(VibrationEffect.startComposition()) { c, s -> c.addPrimitive(s.primitive, s.scale, s.delayMs) }.compose()
            p.fallback != null -> VibrationEffect.createPredefined(p.fallback)
            else -> VibrationEffect.createOneShot(ONE_SHOT_MS, MAX_AMPLITUDE)
        }
    }
}
