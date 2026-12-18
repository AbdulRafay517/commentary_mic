package com.commentarymic.app

import android.app.Application
import android.os.Environment
import androidx.core.net.toUri
import com.commentarymic.app.data.db.buildDatabase
import com.commentarymic.app.data.settings.settingsRepository
import com.commentarymic.app.platform.safExporter
import com.commentarymic.app.recording.RecordingStore
import com.commentarymic.app.session.SessionController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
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
}
