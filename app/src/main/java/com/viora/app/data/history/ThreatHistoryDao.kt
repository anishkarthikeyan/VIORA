package com.viora.app.data.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Room data-access object for the `threat_history` table. Room generates the
 * implementation at build time (KSP). Only the three queries the app uses exist:
 * insert one check, stream all checks newest-first, and load one by id.
 * The repository layer (ThreatHistoryRepositoryImpl) is the only caller.
 */
@Dao
interface ThreatHistoryDao {

    @Insert
    suspend fun insert(entity: ThreatHistoryEntity): Long

    @Query("SELECT * FROM threat_history ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<ThreatHistoryEntity>>

    @Query("SELECT * FROM threat_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ThreatHistoryEntity?
}
