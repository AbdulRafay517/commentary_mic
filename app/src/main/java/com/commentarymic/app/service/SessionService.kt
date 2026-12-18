package com.commentarymic.app.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.commentarymic.app.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the microphone alive while a toggle session runs in the background. Android only lets a
 * backgrounded app capture through a microphone-type foreground service, started while visible.
 */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var seenLive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = graph.controller
        if (intent?.action == ACTION_STOP) {
            controller.stop()
            return START_NOT_STICKY
        }
        val first = notificationContent(controller.ui.value)
            ?: NotificationContent("Starting…", "", "", null, warning = false, showStop = false)
        startForeground(NOTIFICATION_ID, buildSessionNotification(this, first), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (watcher == null) {
            watcher = scope.launch { follow() }
            // A start the controller rejects never goes live; don't hold the foreground forever.
            scope.launch {
                delay(START_WATCHDOG_MS)
                if (!seenLive && notificationContent(controller.ui.value) == null) finish()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun follow() {
        graph.controller.ui.map(::notificationContent).distinctUntilChanged().collect { content ->
            if (content == null) {
                // Only a terminal state after this session went live ends the service: the previous
                // session's COMPLETED, still showing when we start, must not.
                if (seenLive) finish()
            } else {
                seenLive = true
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildSessionNotification(this, content))
            }
        }
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.commentarymic.app.action.STOP"
        const val NOTIFICATION_ID = 1
        private const val START_WATCHDOG_MS = 5_000L

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
    }
}
