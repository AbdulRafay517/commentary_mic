package com.commentarymic.app.diagnostics

import org.json.JSONObject
import java.io.File

object RouteReport {
    const val FILE_NAME = "route-report.jsonl"

    /** Appends one JSON object per line; pull with `adb pull` for the Phase 0 report. */
    fun append(dir: File, line: JSONObject) {
        File(dir, FILE_NAME).appendText(line.toString() + "\n")
    }
}
