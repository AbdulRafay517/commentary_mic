package com.commentarymic.app.ui

import com.commentarymic.app.data.db.SessionEntity
import com.commentarymic.app.data.db.sessionToJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsFormatTest {
    private val sample = SessionEntity(
        id = "s1", startedAt = 1_000, endedAt = null, inputType = 15, inputName = "Mic", outputType = 2,
        outputName = "Speaker", interactionMode = "HOLD", finalState = "COMPLETED", route = "Verified",
        outputLostAt = null, inputLostAt = null, recordingId = "r1", estimatedLatencyMs = 12.5, underrunFrames = 3,
        trimmedFrames = 4, recordOverflowFrames = 0, recordRingPeakFrames = 960, inputXRuns = 0,
        appliedEffects = "NOISE_SUPPRESSION", startupMs = 180, finalizeMs = null,
    )

    @Test fun keysAreTheEntityFields() {
        val keys = sessionToJson(sample).keys().asSequence().toSet()
        assertEquals(
            setOf(
                "id", "startedAt", "endedAt", "inputType", "inputName", "outputType", "outputName", "interactionMode",
                "finalState", "route", "outputLostAt", "inputLostAt", "recordingId", "estimatedLatencyMs",
                "underrunFrames", "trimmedFrames", "recordOverflowFrames", "recordRingPeakFrames", "inputXRuns",
                "appliedEffects", "startupMs", "finalizeMs",
            ),
            keys,
        )
    }

    @Test fun nullTimestampsAreJsonNull() {
        val json = sessionToJson(sample)
        assertEquals(JSONObject.NULL, json.get("endedAt"))
        assertEquals(JSONObject.NULL, json.get("outputLostAt"))
        assertEquals(180L, json.getLong("startupMs"))
    }
}
