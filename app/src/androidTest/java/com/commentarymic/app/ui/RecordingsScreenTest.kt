package com.commentarymic.app.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.ui.recordings.RecordingsActions
import com.commentarymic.app.ui.recordings.RecordingsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingsScreenTest {
    @get:Rule val rule = createComposeRule()

    private val deleted = mutableListOf<String>()
    private val actions = RecordingsActions(
        onPlay = {}, onPause = {}, onResume = {}, onSeek = {}, onClosePlayer = {}, onRename = { _, _ -> },
        onDelete = { deleted += it.id }, onShare = {}, onMove = {},
    )

    private fun row(id: String, status: RecordingStatus) =
        RecordingEntity(id, "cm-$id", "file:///$id.m4a", 61_000, 1_572_864, 0, 48_000, 1, "AAC-LC", 192_000, status, true)

    @Test fun failedRowHasNoPlay() {
        rule.setContent { RecordingsScreen(listOf(row("f", RecordingStatus.FAILED)), null, actions) }
        rule.onNodeWithText("Recording failed").assertExists()
        rule.onNodeWithContentDescription("Play cm-f").assertDoesNotExist()
    }

    @Test fun takeInProgressHasNoActions() {
        rule.setContent { RecordingsScreen(listOf(row("r", RecordingStatus.RECORDING)), null, actions) }
        rule.onNodeWithText("Recording…").assertExists()
        rule.onNodeWithContentDescription("Play cm-r").assertDoesNotExist()
        rule.onNodeWithContentDescription("More actions for cm-r").assertDoesNotExist()
    }

    @Test fun deleteAsksForConfirmation() {
        rule.setContent { RecordingsScreen(listOf(row("a", RecordingStatus.COMPLETED)), null, actions) }
        rule.onNodeWithContentDescription("More actions for cm-a").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete recording?").assertExists()
        rule.onNodeWithText("Delete forever").performClick()
        assertEquals(listOf("a"), deleted)
    }

    @Test fun emptyStateShown() {
        rule.setContent { RecordingsScreen(emptyList(), null, actions) }
        rule.onNodeWithText("No recordings yet. Hold the mic on the Live tab to make one.").assertExists()
    }
}
