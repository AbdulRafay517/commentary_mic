package com.commentarymic.app.session

import com.commentarymic.app.session.SessionEvent.FinalizeFailed
import com.commentarymic.app.session.SessionEvent.Finalized
import com.commentarymic.app.session.SessionEvent.InputLost
import com.commentarymic.app.session.SessionEvent.OutputLost
import com.commentarymic.app.session.SessionEvent.SetupFailed
import com.commentarymic.app.session.SessionEvent.StartRequested
import com.commentarymic.app.session.SessionEvent.StopRequested
import com.commentarymic.app.session.SessionEvent.StreamsReady
import com.commentarymic.app.session.SessionEvent.StreamsStopped
import com.commentarymic.app.session.SessionState.ACTIVE
import com.commentarymic.app.session.SessionState.COMPLETED
import com.commentarymic.app.session.SessionState.FAILED
import com.commentarymic.app.session.SessionState.FINALIZING
import com.commentarymic.app.session.SessionState.IDLE
import com.commentarymic.app.session.SessionState.INPUT_LOST
import com.commentarymic.app.session.SessionState.OUTPUT_LOST
import com.commentarymic.app.session.SessionState.PREPARING
import com.commentarymic.app.session.SessionState.STOPPING
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionReducerTest {
    @Test fun idleStartGoesPreparing() = assertEquals(PREPARING, reduce(IDLE, StartRequested))
    @Test fun preparingReadyGoesActive() = assertEquals(ACTIVE, reduce(PREPARING, StreamsReady))
    @Test fun preparingSetupFailedGoesFailed() = assertEquals(FAILED, reduce(PREPARING, SetupFailed))
    @Test fun activeOutputLostGoesOutputLost() = assertEquals(OUTPUT_LOST, reduce(ACTIVE, OutputLost))
    @Test fun activeInputLostGoesInputLost() = assertEquals(INPUT_LOST, reduce(ACTIVE, InputLost))
    @Test fun activeStopGoesStopping() = assertEquals(STOPPING, reduce(ACTIVE, StopRequested))
    @Test fun outputLostStopGoesStopping() = assertEquals(STOPPING, reduce(OUTPUT_LOST, StopRequested))
    @Test fun outputLostInputLostGoesInputLost() = assertEquals(INPUT_LOST, reduce(OUTPUT_LOST, InputLost))
    @Test fun inputLostStreamsStoppedGoesFinalizing() = assertEquals(FINALIZING, reduce(INPUT_LOST, StreamsStopped))
    @Test fun stoppingStreamsStoppedGoesFinalizing() = assertEquals(FINALIZING, reduce(STOPPING, StreamsStopped))
    @Test fun finalizingFinalizedGoesCompleted() = assertEquals(COMPLETED, reduce(FINALIZING, Finalized))
    @Test fun finalizingFailedGoesFailed() = assertEquals(FAILED, reduce(FINALIZING, FinalizeFailed))
    @Test fun completedStartGoesPreparing() = assertEquals(PREPARING, reduce(COMPLETED, StartRequested))
    @Test fun failedStartGoesPreparing() = assertEquals(PREPARING, reduce(FAILED, StartRequested))
    @Test fun preparingStopGoesStopping() = assertEquals(STOPPING, reduce(PREPARING, StopRequested))
    @Test fun activeRepeatedStartIsIgnored() = assertEquals(ACTIVE, reduce(ACTIVE, StartRequested))
    @Test fun outputLostDoesNotResumeOnReady() = assertEquals(OUTPUT_LOST, reduce(OUTPUT_LOST, StreamsReady))
    @Test fun idleStopIsIgnored() = assertEquals(IDLE, reduce(IDLE, StopRequested))
}
