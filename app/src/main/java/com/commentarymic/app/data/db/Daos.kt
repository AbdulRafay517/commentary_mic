package com.commentarymic.app.data.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.commentarymic.app.recording.RecordingStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Upsert suspend fun upsert(recording: RecordingEntity)

    @Query("SELECT * FROM recordings ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun get(id: String): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE status IN (:statuses) ORDER BY createdAt")
    suspend fun inStatus(statuses: List<RecordingStatus>): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE exported = 0 AND status IN ('COMPLETED', 'INCOMPLETE') ORDER BY createdAt")
    suspend fun notExported(): List<RecordingEntity>

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SessionDao {
    @Upsert suspend fun upsert(session: SessionEntity)

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY startedAt")
    suspend fun all(): List<SessionEntity>

    @Query(
        "SELECT finalState FROM sessions WHERE inputType = :inputType AND inputName = :inputName " +
            "AND outputType = :outputType AND outputName = :outputName ORDER BY startedAt DESC",
    )
    suspend fun outcomes(inputType: Int, inputName: String, outputType: Int, outputName: String): List<String?>
}
