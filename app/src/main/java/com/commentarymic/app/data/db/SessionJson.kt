package com.commentarymic.app.data.db

import org.json.JSONObject

/** One JSONL line per session, keyed exactly like the entity so the report needs no legend. */
fun sessionToJson(s: SessionEntity): JSONObject = JSONObject()
    .put("id", s.id)
    .put("startedAt", s.startedAt)
    .put("endedAt", s.endedAt ?: JSONObject.NULL)
    .put("inputType", s.inputType)
    .put("inputName", s.inputName)
    .put("outputType", s.outputType)
    .put("outputName", s.outputName)
    .put("interactionMode", s.interactionMode)
    .put("finalState", s.finalState ?: JSONObject.NULL)
    .put("route", s.route ?: JSONObject.NULL)
    .put("outputLostAt", s.outputLostAt ?: JSONObject.NULL)
    .put("inputLostAt", s.inputLostAt ?: JSONObject.NULL)
    .put("recordingId", s.recordingId ?: JSONObject.NULL)
    .put("estimatedLatencyMs", s.estimatedLatencyMs ?: JSONObject.NULL)
    .put("underrunFrames", s.underrunFrames)
    .put("trimmedFrames", s.trimmedFrames)
    .put("recordOverflowFrames", s.recordOverflowFrames)
    .put("recordRingPeakFrames", s.recordRingPeakFrames)
    .put("inputXRuns", s.inputXRuns)
    .put("appliedEffects", s.appliedEffects)
    .put("startupMs", s.startupMs ?: JSONObject.NULL)
    .put("finalizeMs", s.finalizeMs ?: JSONObject.NULL)
