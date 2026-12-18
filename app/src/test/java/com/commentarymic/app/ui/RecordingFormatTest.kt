package com.commentarymic.app.ui

import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.platform.validRecordingName
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.ui.recordings.formatSize
import com.commentarymic.app.ui.recordings.statusLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RecordingFormatTest {
    private fun row(status: RecordingStatus, exported: Boolean) =
        RecordingEntity("id", "cm-1", "file:///x.m4a", 1_000, 10, 0, 48_000, 1, "AAC-LC", 192_000, status, exported)

    @Test fun sizes() {
        assertEquals("0 B", formatSize(0))
        assertEquals("1.5 MB", formatSize(1_572_864))
        assertEquals("2.0 GB", formatSize(2_147_483_648))
    }

    @Test fun incompleteIsDistinct() =
        assertEquals("Incomplete — audio was dropped or interrupted", statusLabel(row(RecordingStatus.INCOMPLETE, exported = true)))

    @Test fun failedLabel() = assertEquals("Recording failed", statusLabel(row(RecordingStatus.FAILED, exported = false)))

    @Test fun notExportedLabel() =
        assertEquals("Saved in app storage — choose a folder to move it", statusLabel(row(RecordingStatus.COMPLETED, exported = false)))

    @Test fun takeInProgressSaysRecording() {
        assertEquals("Recording…", statusLabel(row(RecordingStatus.RECORDING, exported = false)))
        assertEquals("Recording…", statusLabel(row(RecordingStatus.PREPARING, exported = false)))
    }

    @Test fun completedExportedHasNoLabel() = assertNull(statusLabel(row(RecordingStatus.COMPLETED, exported = true)))

    @Test fun renameRejectsSlash() {
        assertThrows(IllegalArgumentException::class.java) { validRecordingName("a/b") }
        assertThrows(IllegalArgumentException::class.java) { validRecordingName("   ") }
        assertEquals("Final", validRecordingName("  Final  "))
    }
}
