package com.commentarymic.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioDeviceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import com.commentarymic.app.service.SessionService
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.ui.live.LiveViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundSessionTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private fun awaitState(vm: LiveViewModel, timeoutMs: Long, vararg states: SessionState) =
        runBlocking { withTimeout(timeoutMs) { vm.controller.ui.first { it.state in states } } }

    private fun sessionNotification() = notifications.activeNotifications.firstOrNull { it.id == SessionService.NOTIFICATION_ID }

    private fun withVm(mode: InteractionMode, block: (LiveViewModel) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LiveViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LiveViewModel::class.java] }
            // Device lists arrive after DataStore answers; a tap before that would start nothing.
            runBlocking { withTimeout(3_000) { vm.state.first { it.input != null && it.outputs.isNotEmpty() } } }
            val speaker = vm.state.value.outputs.first { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            scenario.onActivity {
                vm.selectMode(mode)
                vm.selectOutput(speaker)
            }
            try {
                block(vm)
            } finally {
                vm.stop()
                awaitState(vm, 5_000, SessionState.IDLE, SessionState.COMPLETED, SessionState.FAILED)
            }
        }
    }

    @Test fun toggleSessionSurvivesBackground() = withVm(InteractionMode.TOGGLE) { vm ->
        vm.toggle()
        awaitState(vm, 3_000, SessionState.ACTIVE)
        device.pressHome()
        Thread.sleep(3_000)
        val before = checkNotNull(vm.controller.ui.value.stats).inputFrames
        Thread.sleep(500)
        val after = vm.controller.ui.value
        assertEquals(SessionState.ACTIVE, after.state)
        assertTrue("inputFrames $before → ${after.stats?.inputFrames}", checkNotNull(after.stats).inputFrames > before)
    }

    @Test fun notificationRequestsPromotion() = withVm(InteractionMode.TOGGLE) { vm ->
        vm.toggle()
        awaitState(vm, 3_000, SessionState.ACTIVE)
        Thread.sleep(300)
        val posted = assertNotNullAndGet(sessionNotification()).notification
        assertTrue(posted.extras.getBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) assertTrue(posted.hasPromotableCharacteristics())
    }

    @Test fun stopActionEndsSession() = withVm(InteractionMode.TOGGLE) { vm ->
        vm.toggle()
        awaitState(vm, 3_000, SessionState.ACTIVE)
        context.startService(Intent(context, SessionService::class.java).setAction(SessionService.ACTION_STOP))
        awaitState(vm, 3_000, SessionState.COMPLETED)
        Thread.sleep(500)
        assertNull(sessionNotification())
    }

    @Test fun holdSessionStillEndsInBackground() = withVm(InteractionMode.HOLD) { vm ->
        vm.start()
        awaitState(vm, 3_000, SessionState.ACTIVE)
        device.pressHome()
        awaitState(vm, 4_000, SessionState.COMPLETED, SessionState.FAILED)
    }

    private fun <T> assertNotNullAndGet(value: T?): T {
        assertNotNull("session notification not posted", value)
        return checkNotNull(value)
    }
}
