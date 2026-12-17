package com.commentarymic.app

import android.Manifest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.commentarymic.app.session.SessionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundStopTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    // Without a foreground service Android silences a backgrounded app's mic (NFR-03): stop instead.
    @Test fun backgroundingEndsTheSession() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: Phase0ViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[Phase0ViewModel::class.java] }
            scenario.onActivity { vm.start() }
            runBlocking { withTimeout(2_000) { vm.controller.ui.first { it.state == SessionState.ACTIVE } } }

            scenario.moveToState(Lifecycle.State.CREATED)

            runBlocking {
                withTimeout(4_000) {
                    vm.controller.ui.first { it.state == SessionState.COMPLETED || it.state == SessionState.FAILED }
                }
            }
        }
    }
}
