package com.commentarymic.app.session

import com.commentarymic.app.session.SessionState.ACTIVE
import com.commentarymic.app.session.SessionState.COMPLETED
import com.commentarymic.app.session.SessionState.FAILED
import com.commentarymic.app.session.SessionState.FINALIZING
import com.commentarymic.app.session.SessionState.IDLE
import com.commentarymic.app.session.SessionState.INPUT_LOST
import com.commentarymic.app.session.SessionState.OUTPUT_LOST
import com.commentarymic.app.session.SessionState.PREPARING
import com.commentarymic.app.session.SessionState.STOPPING

enum class SessionState { IDLE, PREPARING, ACTIVE, OUTPUT_LOST, INPUT_LOST, STOPPING, FINALIZING, COMPLETED, FAILED }

sealed interface SessionEvent {
    data object StartRequested : SessionEvent
    data object StreamsReady : SessionEvent
    data object SetupFailed : SessionEvent
    data object OutputLost : SessionEvent
    data object InputLost : SessionEvent
    data object StopRequested : SessionEvent
    data object StreamsStopped : SessionEvent
    data object Finalized : SessionEvent
    data object FinalizeFailed : SessionEvent
}

// HLD §6 state machine. Undefined transitions leave the state unchanged.
fun reduce(state: SessionState, event: SessionEvent): SessionState = when (state to event) {
    IDLE to SessionEvent.StartRequested,
    COMPLETED to SessionEvent.StartRequested,
    FAILED to SessionEvent.StartRequested -> PREPARING
    PREPARING to SessionEvent.StreamsReady -> ACTIVE
    PREPARING to SessionEvent.SetupFailed -> FAILED
    PREPARING to SessionEvent.StopRequested,
    ACTIVE to SessionEvent.StopRequested,
    OUTPUT_LOST to SessionEvent.StopRequested -> STOPPING
    ACTIVE to SessionEvent.OutputLost -> OUTPUT_LOST
    ACTIVE to SessionEvent.InputLost,
    OUTPUT_LOST to SessionEvent.InputLost -> INPUT_LOST
    INPUT_LOST to SessionEvent.StreamsStopped,
    STOPPING to SessionEvent.StreamsStopped -> FINALIZING
    FINALIZING to SessionEvent.Finalized -> COMPLETED
    FINALIZING to SessionEvent.FinalizeFailed -> FAILED
    else -> state
}
