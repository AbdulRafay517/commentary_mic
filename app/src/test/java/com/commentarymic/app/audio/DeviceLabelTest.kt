package com.commentarymic.app.audio

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLabelTest {
    @Test fun a2dpHasHumanName() =
        assertEquals("Bluetooth (media/A2DP)", deviceTypeName(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))

    @Test fun unknownTypeFallsBack() = assertEquals("Other (type 9999)", deviceTypeName(9999))

    @Test fun a2dpIsSupportedOutput() = assertTrue(isSupportedOutputType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))

    @Test fun a2dpIsNotAnInput() = assertFalse(isSupportedInputType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))

    @Test fun usbDeviceIsSupportedInput() = assertTrue(isSupportedInputType(AudioDeviceInfo.TYPE_USB_DEVICE))

    @Test fun telephonyIsNotAnOutput() = assertFalse(isSupportedOutputType(AudioDeviceInfo.TYPE_TELEPHONY))
}
