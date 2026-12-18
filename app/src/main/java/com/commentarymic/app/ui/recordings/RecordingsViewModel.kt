package com.commentarymic.app.ui.recordings

import android.app.Application
import android.media.MediaPlayer
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.graph
import com.commentarymic.app.platform.deleteRecording
import com.commentarymic.app.platform.renameRecording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val TAG = "RecordingsViewModel"
private const val POSITION_POLL_MS = 200L

class RecordingsViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = app.graph.db.recordings()
    private val store = app.graph.store
    val items: StateFlow<List<RecordingEntity>> = dao.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _player = MutableStateFlow<PlayerState?>(null)
    val player: StateFlow<PlayerState?> = _player.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private var media: MediaPlayer? = null
    private var ticker: Job? = null

    /** One take at a time: starting another releases the current player. */
    fun play(row: RecordingEntity) {
        closePlayer()
        viewModelScope.launch {
            // SAF documents can be slow to open, and a revoked folder throws SecurityException, not IOException.
            val mp = withContext(Dispatchers.IO) { openPlayer(row) }
            if (mp == null) {
                _message.value = "This recording can't be played"
                return@launch
            }
            mp.setOnCompletionListener { _player.value = _player.value?.copy(playing = false, positionMs = 0) }
            mp.start()
            media = mp
            _player.value = PlayerState(row.id, row.displayName, 0, mp.duration.toLong(), playing = true)
            ticker = launch {
                while (isActive) {
                    delay(POSITION_POLL_MS)
                    media?.let { m -> _player.value = _player.value?.copy(positionMs = m.currentPosition.toLong(), playing = m.isPlaying) }
                }
            }
        }
    }

    private fun openPlayer(row: RecordingEntity): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setDataSource(getApplication(), row.fileUri.toUri())
            mp.prepare()
            mp
        } catch (e: Exception) {
            Log.w(TAG, "cannot play ${row.id}", e)
            mp.release()
            null
        }
    }

    fun pause() {
        media?.pause()
        _player.value = _player.value?.copy(playing = false)
    }

    fun resume() {
        media?.start()
        _player.value = _player.value?.copy(playing = true)
    }

    fun seek(ms: Long) {
        media?.seekTo(ms.toInt())
        _player.value = _player.value?.copy(positionMs = ms)
    }

    fun closePlayer() {
        ticker?.cancel()
        media?.release()
        media = null
        _player.value = null
    }

    fun rename(row: RecordingEntity, name: String) = viewModelScope.launch {
        try {
            dao.upsert(renameRecording(getApplication(), row, name))
        } catch (e: IOException) {
            Log.w(TAG, "rename failed", e)
            _message.value = "Could not rename: ${e.message}"
        } catch (e: IllegalArgumentException) {
            _message.value = e.message
        }
    }

    fun delete(row: RecordingEntity) = viewModelScope.launch {
        if (_player.value?.id == row.id) closePlayer()
        try {
            deleteRecording(getApplication(), row)
            dao.delete(row.id)
        } catch (e: IOException) {
            Log.w(TAG, "delete failed", e)
            _message.value = "Could not delete: ${e.message}"
        }
    }

    /** Returns false when there is no folder yet, so the caller can open the folder picker. */
    fun moveToFolder(hasFolder: Boolean): Boolean {
        if (!hasFolder) return false
        viewModelScope.launch {
            val moved = store.retryExports()
            _message.value = if (moved > 0) "Moved $moved recording(s) to your folder" else "Could not reach the folder"
        }
        return true
    }

    fun clearMessage() {
        _message.value = null
    }

    override fun onCleared() = closePlayer()
}
