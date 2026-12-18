package com.commentarymic.app.ui.recordings

import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.recording.SAVED_IN_APP_STORAGE
import java.util.Locale

private val UNITS = listOf("KB", "MB", "GB", "TB")

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < UNITS.lastIndex) {
        value /= 1024
        unit++
    }
    return "%.1f %s".format(Locale.US, value, UNITS[unit])
}

/** NFR-03: an imperfect take always says so; a clean, exported one needs no label. */
fun statusLabel(r: RecordingEntity): String? = when {
    isInProgress(r) -> "Recording…"
    r.status == RecordingStatus.INCOMPLETE -> "Incomplete — audio was dropped or interrupted"
    r.status == RecordingStatus.FAILED -> "Recording failed"
    !r.exported -> SAVED_IN_APP_STORAGE
    else -> null
}

/** The take being written right now: its file is unfinished, so nothing may play, share or delete it. */
fun isInProgress(r: RecordingEntity): Boolean =
    r.status == RecordingStatus.RECORDING || r.status == RecordingStatus.PREPARING
