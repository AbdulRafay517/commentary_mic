package com.commentarymic.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.commentarymic.app.R
import com.commentarymic.app.data.settings.AppSettings

enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    LIVE("Live", R.drawable.ic_mic),
    RECORDINGS("Recordings", R.drawable.ic_library),
    SETTINGS("Settings", R.drawable.ic_settings),
}

// ponytail: three tabs and one overlay need no navigation library; add one when deep links arrive.
@Composable
fun AppShell(
    settings: AppSettings,
    onboarding: @Composable () -> Unit,
    live: @Composable () -> Unit,
    recordings: @Composable () -> Unit,
    settingsScreen: @Composable (openDiagnostics: () -> Unit) -> Unit,
    diagnostics: @Composable (back: () -> Unit) -> Unit,
) {
    if (!settings.onboardingDone) {
        onboarding()
        return
    }
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    val showDiagnostics = rememberSaveable { mutableStateOf(false) }
    if (showDiagnostics.value) {
        BackHandler { showDiagnostics.value = false }
        diagnostics { showDiagnostics.value = false }
        return
    }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.LIVE -> live()
                Tab.RECORDINGS -> recordings()
                Tab.SETTINGS -> settingsScreen { showDiagnostics.value = true }
            }
        }
    }
}
