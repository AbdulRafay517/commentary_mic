package com.commentarymic.app.data.db

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.commentarymic.app.recording.RecordingStatus

@Entity("recordings")
data class RecordingEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val fileUri: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val createdAt: Long,
    val sampleRate: Int,
    val channels: Int,
    val codec: String,
    val bitrate: Int,
    val status: RecordingStatus,
    val exported: Boolean,
)

@Entity("sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val endedAt: Long?,
    val inputType: Int,
    val inputName: String,
    val outputType: Int,
    val outputName: String,
    val interactionMode: String,
    val finalState: String?,
    val route: String?,
    val outputLostAt: Long?,
    val inputLostAt: Long?,
    val recordingId: String?,
    val estimatedLatencyMs: Double?,
    val underrunFrames: Long,
    val trimmedFrames: Long,
    val recordOverflowFrames: Long,
    val recordRingPeakFrames: Long,
    val inputXRuns: Long,
    val appliedEffects: String,
    val startupMs: Long?,
    val finalizeMs: Long?,
)
