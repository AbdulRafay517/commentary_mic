package com.commentarymic.app

import android.app.Application
import android.os.Environment
import androidx.core.net.toUri
import com.commentarymic.app.data.db.buildDatabase
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.settingsRepository
import com.commentarymic.app.haptics.HapticEvent
import com.commentarymic.app.haptics.HapticManager
import com.commentarymic.app.haptics.hapticFor
import com.commentarymic.app.haptics.shouldPlay
import com.commentarymic.app.platform.safExporter
import com.commentarymic.app.recording.RecordingStore
import com.commentarymic.app.session.SessionController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/** Process-wide singletons. The session outlives any activity or view model, so it lives here. */
class AppGraph(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db by lazy { buildDatabase(app) }
    val settings by lazy { settingsRepository(app) }
    val store by lazy {
        RecordingStore(File(app.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "recordings"), db.recordings()) {
            settings.settings.first().folderUri?.let { safExporter(app, it.toUri()) }
        }
    }
    val recovery = CompletableDeferred<Unit>()
    val controller by lazy { SessionController(app, appScope, db.sessions(), store, recoveryDone = { recovery.await() }) }
    val haptics by lazy { HapticManager(app) }
    private val currentSettings by lazy { settings.settings.stateIn(appScope, SharingStarted.Eagerly, AppSettings()) }

    fun playIfEnabled(event: HapticEvent) {
        if (shouldPlay(event, currentSettings.value.haptics)) haptics.play(event)
    }

    /** Session transitions become haptics here, off the audio path; each one mirrors a visible change. */
    fun startHapticFeedback() {
        appScope.launch {
            var before = controller.ui.value.state
            controller.ui.collect { ui ->
                hapticFor(before, ui.state, ui.mode)?.let(::playIfEnabled)
                before = ui.state
            }
        }
    }
}
