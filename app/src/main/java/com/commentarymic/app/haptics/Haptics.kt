package com.commentarymic.app.haptics

import com.commentarymic.app.data.settings.HapticPrefs
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionState

/** HLD §8.1, verbatim. */
enum class HapticEvent {
    MICROPHONE_ACTIVATED,
    MICROPHONE_DEACTIVATED,
    TOGGLE_ACTIVATED,
    TOGGLE_DEACTIVATED,
    OUTPUT_DISCONNECTED,
    INPUT_DISCONNECTED,
    RECORDING_SAVED,
    INVALID_OPERATION,
}

enum class HapticCategory { ACTIVATION, DEACTIVATION, WARNING, COMPLETION }

val HapticEvent.category: HapticCategory
    get() = when (this) {
        HapticEvent.MICROPHONE_ACTIVATED, HapticEvent.TOGGLE_ACTIVATED -> HapticCategory.ACTIVATION
        HapticEvent.MICROPHONE_DEACTIVATED, HapticEvent.TOGGLE_DEACTIVATED -> HapticCategory.DEACTIVATION
        HapticEvent.OUTPUT_DISCONNECTED, HapticEvent.INPUT_DISCONNECTED, HapticEvent.INVALID_OPERATION -> HapticCategory.WARNING
        HapticEvent.RECORDING_SAVED -> HapticCategory.COMPLETION
    }

fun shouldPlay(e: HapticEvent, prefs: HapticPrefs): Boolean = prefs.master && when (e.category) {
    HapticCategory.ACTIVATION -> prefs.activation
    HapticCategory.DEACTIVATION -> prefs.deactivation
    HapticCategory.WARNING -> prefs.warnings
    HapticCategory.COMPLETION -> prefs.completion
}

private val startable = setOf(SessionState.IDLE, SessionState.COMPLETED, SessionState.FAILED)
private val live = setOf(SessionState.ACTIVE, SessionState.OUTPUT_LOST)

/** Every haptic mirrors a visible state change, so none of them is the only signal (HLD §8.2). */
fun hapticFor(before: SessionState, after: SessionState, mode: InteractionMode): HapticEvent? {
    val hold = mode == InteractionMode.HOLD
    return when {
        before in startable && after == SessionState.PREPARING ->
            if (hold) HapticEvent.MICROPHONE_ACTIVATED else HapticEvent.TOGGLE_ACTIVATED
        before in live && after == SessionState.STOPPING ->
            if (hold) HapticEvent.MICROPHONE_DEACTIVATED else HapticEvent.TOGGLE_DEACTIVATED
        before == SessionState.ACTIVE && after == SessionState.OUTPUT_LOST -> HapticEvent.OUTPUT_DISCONNECTED
        before != SessionState.INPUT_LOST && after == SessionState.INPUT_LOST -> HapticEvent.INPUT_DISCONNECTED
        before == SessionState.FINALIZING && after == SessionState.COMPLETED -> HapticEvent.RECORDING_SAVED
        else -> null
    }
}
