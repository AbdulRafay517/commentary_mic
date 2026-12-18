package com.commentarymic.app

import android.app.Application
import com.commentarymic.app.data.db.buildDatabase
import com.commentarymic.app.data.settings.settingsRepository
import com.commentarymic.app.session.SessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Process-wide singletons. The session outlives any activity or view model, so it lives here. */
class AppGraph(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db by lazy { buildDatabase(app) }
    val settings by lazy { settingsRepository(app) }
    val controller by lazy { SessionController(app, appScope, db.sessions()) }
}
