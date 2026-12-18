package com.commentarymic.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.NativeEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeLoadTest {
    @Test
    fun oboeVersionIsReported() {
        assertTrue(NativeEngine.nativeOboeVersion().endsWith("1.11.2"))
    }
}
