package com.commentarymic.app.ui

import android.media.AudioDeviceInfo
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.ui.live.pickDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PickDeviceTest {
    private val earpiece = AudioDeviceOption(1, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "Earpiece", isInput = false)
    private val speaker = AudioDeviceOption(2, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Built-in speaker", isInput = false)

    // Android lists the earpiece first; nobody monitoring live sound means it.
    @Test fun defaultOutputIsBuiltInSpeaker() = assertEquals(speaker, pickDevice(null, false, listOf(earpiece, speaker)))

    @Test fun savedDeviceWins() = assertEquals(earpiece, pickDevice(earpiece, true, listOf(earpiece, speaker)))

    @Test fun missingSavedDeviceStaysUnselected() = assertNull(pickDevice(null, true, listOf(earpiece, speaker)))
}
