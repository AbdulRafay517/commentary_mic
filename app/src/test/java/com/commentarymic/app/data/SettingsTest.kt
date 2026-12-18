package com.commentarymic.app.data

import android.media.AudioDeviceInfo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.DeviceKey
import com.commentarymic.app.data.settings.HapticPrefs
import com.commentarymic.app.data.settings.SettingsRepository
import com.commentarymic.app.data.settings.ThemeMode
import com.commentarymic.app.data.settings.matchDevice
import com.commentarymic.app.session.InteractionMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun repo(scope: TestScope) = SettingsRepository(
        PreferenceDataStoreFactory.create(scope = TestScope(UnconfinedTestDispatcher(scope.testScheduler))) {
            tmp.newFile("s.preferences_pb").also { it.delete() }
        },
    )

    private fun opt(id: Int, type: Int, name: String, address: String) =
        AudioDeviceOption(id, type, name, isInput = true, productName = name, address = address)

    @Test fun defaultsWhenEmpty() = runTest { assertEquals(AppSettings(), repo(this).settings.first()) }

    @Test fun roundTripsEveryField() = runTest {
        val repo = repo(this)
        val custom = AppSettings(
            onboardingDone = true,
            interactionMode = InteractionMode.TOGGLE,
            folderUri = "content://tree/primary%3AMusic",
            bitrate = 256_000,
            processing = ProcessingConfig(noiseSuppression = true, echoCancellation = true, autoGain = true, raw = true, gainDb = 6.5f),
            keepScreenOn = false,
            haptics = HapticPrefs(master = false, activation = false, deactivation = false, warnings = false, completion = false),
            theme = ThemeMode.DARK,
            preferredInput = DeviceKey(AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=1"),
            preferredOutput = DeviceKey(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "", ""),
        )
        repo.update { custom }
        assertEquals(custom, repo.settings.first())
    }

    @Test fun reconnectedDeviceWithNewIdIsMatched() {
        val saved = DeviceKey(AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=1")
        val now = listOf(opt(id = 41, type = AudioDeviceInfo.TYPE_USB_DEVICE, name = "Rode NT-USB", address = "card=1"))
        assertEquals(41, matchDevice(saved, now)?.id)
    }

    @Test fun addressChangeFallsBackToTypeAndName() {
        val saved = DeviceKey(AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=1")
        val now = listOf(
            opt(7, AudioDeviceInfo.TYPE_BUILTIN_MIC, "Pixel 6", ""),
            opt(42, AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=2"),
        )
        assertEquals(42, matchDevice(saved, now)?.id)
    }

    @Test fun missingDeviceIsNull() {
        val saved = DeviceKey(AudioDeviceInfo.TYPE_USB_DEVICE, "Rode NT-USB", "card=1")
        assertNull(matchDevice(saved, listOf(opt(7, AudioDeviceInfo.TYPE_BUILTIN_MIC, "Pixel 6", ""))))
    }
}
