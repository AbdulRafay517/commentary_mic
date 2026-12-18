package com.commentarymic.app.haptics

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HapticManagerTest {
    private val manager = HapticManager(InstrumentationRegistry.getInstrumentation().targetContext)

    // HLD §8.2: haptics must never hold up session start/stop, so play() only hands off to the system.
    @Test fun everyEventReturnsFastAndNeverThrows() {
        // One warm-up call: first-call class loading in a debug build is a one-time cost, not the per-event one.
        manager.play(HapticEvent.TOGGLE_DEACTIVATED)
        Thread.sleep(300)
        for (event in HapticEvent.entries) {
            val start = SystemClock.elapsedRealtimeNanos()
            manager.play(event)
            val ms = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
            assertTrue("$event took $ms ms", ms < 5.0)
            Thread.sleep(300)
        }
    }
}
