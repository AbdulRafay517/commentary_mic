package com.commentarymic.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.commentarymic.app.MainActivity
import com.commentarymic.app.R
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi

const val SESSION_CHANNEL = "session"

data class NotificationContent(
    val title: String,
    val text: String,
    val shortCriticalText: String?,
    val chronometerBase: Long?,
    val warning: Boolean,
    val showStop: Boolean,
)

fun notificationContent(ui: SessionUi): NotificationContent? {
    val route = "${ui.input?.label.orEmpty()} → ${ui.output?.label.orEmpty()}"
    return when (ui.state) {
        SessionState.PREPARING -> NotificationContent("Starting…", route, "", null, warning = false, showStop = false)
        SessionState.ACTIVE -> NotificationContent("On air", route, null, ui.activeSinceWall, warning = false, showStop = true)
        SessionState.OUTPUT_LOST -> NotificationContent(
            "Recording — speaker disconnected", "Monitoring stopped. Recording continues.", "REC",
            ui.activeSinceWall, warning = true, showStop = true,
        )
        SessionState.INPUT_LOST, SessionState.STOPPING, SessionState.FINALIZING ->
            NotificationContent("Saving recording…", ui.output?.label.orEmpty(), "", null, warning = false, showStop = false)
        SessionState.IDLE, SessionState.COMPLETED, SessionState.FAILED -> null
    }
}

/**
 * A Live Update on Android 16+ (status-bar chip), an ordinary ongoing notification before that.
 * Promotion rules: standard style, ongoing, a title, never colorized, no custom view.
 */
fun buildSessionNotification(context: Context, content: NotificationContent): Notification {
    ensureChannel(context)
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Builder(context, SESSION_CHANNEL)
        .setSmallIcon(R.drawable.ic_mic)
        .setContentTitle(content.title)
        .setContentText(content.text)
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(if (content.warning) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_PROGRESS)
        .setRequestPromotedOngoing(true)
        .setShortCriticalText(content.shortCriticalText)
        .setUsesChronometer(content.chronometerBase != null)
        .apply { content.chronometerBase?.let { setWhen(it).setShowWhen(true) } }
        .apply {
            if (content.showStop) {
                val stop = PendingIntent.getService(
                    context, 1, Intent(context, SessionService::class.java).setAction(SessionService.ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE,
                )
                addAction(0, "Stop", stop)
            }
        }
        .build()
}

private fun ensureChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(SESSION_CHANNEL) != null) return
    manager.createNotificationChannel(
        NotificationChannel(SESSION_CHANNEL, "Live session", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Shows while the microphone is on air"
            setSound(null, null)
            enableVibration(false)
        },
    )
}
