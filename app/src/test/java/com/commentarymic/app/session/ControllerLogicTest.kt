package com.commentarymic.app.session

import com.commentarymic.app.audio.EngineStats
import org.junit.Assert.assertEquals
import org.junit.Test

class ControllerLogicTest {
    private fun statsWithFlags(flags: Long) = EngineStats.from(LongArray(EngineStats.SIZE).also { it[13] = flags })

    @Test fun matchingRouteIsVerified() = assertEquals(RouteCheck.Verified, verifyRoute(5, 7, 5, 7))
    @Test fun defaultRequestAcceptsAnyActual() = assertEquals(RouteCheck.Verified, verifyRoute(0, 0, 3, 4))
    @Test fun wrongOutputIsMismatch() = assertEquals(RouteCheck.Mismatch(inputOk = true, outputOk = false), verifyRoute(5, 7, 5, 9))
    @Test fun unknownActualIsUnconfirmed() = assertEquals(RouteCheck.Unconfirmed, verifyRoute(5, 7, 0, 7))

    @Test fun removedOutputIsOutputLost() =
        assertEquals(listOf(SessionEvent.OutputLost), lossEvents(5, 7, setOf(7), null))

    @Test fun inputLossWinsOverOutputLoss() =
        assertEquals(listOf(SessionEvent.InputLost), lossEvents(5, 7, setOf(5, 7), null))

    @Test fun engineOutputLostFlagIsOutputLost() =
        assertEquals(listOf(SessionEvent.OutputLost), lossEvents(5, 7, emptySet(), statsWithFlags(2)))

    @Test fun engineInputLostFlagIsInputLost() =
        assertEquals(listOf(SessionEvent.InputLost), lossEvents(5, 7, emptySet(), statsWithFlags(1)))

    private fun statsRoutedTo(actualIn: Long, actualOut: Long) =
        EngineStats.from(LongArray(EngineStats.SIZE).also { it[7] = actualIn; it[8] = actualOut })

    @Test fun outputReroutedMidSessionIsOutputLost() =
        assertEquals(listOf(SessionEvent.OutputLost), lossEvents(5, 7, emptySet(), statsRoutedTo(5, 9)))

    @Test fun inputReroutedMidSessionIsInputLost() =
        assertEquals(listOf(SessionEvent.InputLost), lossEvents(5, 7, emptySet(), statsRoutedTo(6, 7)))

    @Test fun defaultRequestIgnoresReroute() =
        assertEquals(emptyList<SessionEvent>(), lossEvents(0, 0, emptySet(), statsRoutedTo(6, 9)))

    @Test fun unrelatedRemovalIsIgnored() =
        assertEquals(emptyList<SessionEvent>(), lossEvents(5, 7, setOf(99), statsWithFlags(4)))
}

class RecordingOutcomeTest {
    private val file: java.io.File = java.io.File.createTempFile("cm-take", ".m4a").apply { deleteOnExit() }

    @Test fun failedRecordingIsNotPublished() =
        assertEquals(null, publishableRecording(com.commentarymic.app.recording.RecordingStatus.FAILED, file))

    @Test fun incompleteRecordingIsPublished() =
        assertEquals(file, publishableRecording(com.commentarymic.app.recording.RecordingStatus.INCOMPLETE, file))

    @Test fun missingFileIsNotPublished() = assertEquals(
        null, publishableRecording(com.commentarymic.app.recording.RecordingStatus.COMPLETED, java.io.File("/nope.m4a")),
    )

    @Test fun recorderErrorEndsSession() = assertEquals(true, recorderDied(RuntimeException("disk full"), threadAlive = true))

    @Test fun recorderThreadExitEndsSession() = assertEquals(true, recorderDied(null, threadAlive = false))

    @Test fun healthyRecorderKeepsSession() = assertEquals(false, recorderDied(null, threadAlive = true))
}
