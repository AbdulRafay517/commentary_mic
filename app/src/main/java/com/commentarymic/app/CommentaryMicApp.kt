package com.commentarymic.app

import android.app.Application
import android.content.Context
import android.util.Log
import com.commentarymic.app.recording.recoverInterrupted
import com.commentarymic.app.recording.recoveryMessage
import kotlinx.coroutines.launch

class CommentaryMicApp : Application() {
    val graph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        graph.startHapticFeedback()
        graph.appScope.launch {
            try {
                val report = recoverInterrupted(graph.db.recordings(), graph.store)
                recoveryMessage(report)?.let(graph.controller::showMessage)
            } catch (e: Exception) {
                Log.e("CommentaryMicApp", "recovery of unfinished takes failed", e)
            } finally {
                graph.recovery.complete(Unit)
            }
        }
    }
}

val Context.graph: AppGraph get() = (applicationContext as CommentaryMicApp).graph
