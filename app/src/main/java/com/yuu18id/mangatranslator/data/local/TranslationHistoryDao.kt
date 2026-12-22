package com.yuu18id.mangatranslator.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranslationHistoryDao {
    @Query("SELECT * FROM translation_history ORDER BY timestamp DESC")
    fun getAllUnbounded(): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT * FROM translation_history ORDER BY timestamp DESC LIMIT :limit")
    fun getAll(limit: Int = 50): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT * FROM translation_history WHERE id = :id")
    suspend fun getById(id: Long): TranslationHistoryEntity?

    @Query("SELECT * FROM translation_history WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<TranslationHistoryEntity>

    @Query("SELECT * FROM translation_history WHERE id IN (:ids)")
    fun observeByIds(ids: List<Long>): Flow<List<TranslationHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOne(entity: TranslationHistoryEntity): Long

    @androidx.room.Update
    suspend fun updateOne(entity: TranslationHistoryEntity)

    @Query("UPDATE translation_history SET batchName = :newName WHERE batchId = :batchId")
    suspend fun updateBatchName(batchId: String, newName: String)

    @Query("UPDATE translation_history SET batchName = :newName WHERE id IN (:ids)")
    suspend fun updateBatchNameByIds(ids: List<Long>, newName: String)

    @Query("SELECT DISTINCT batchName FROM translation_history WHERE batchName IS NOT NULL AND batchName != ''")
    suspend fun getDistinctBatchNames(): List<String>

    @Query("DELETE FROM translation_history WHERE id = :id")
    suspend fun deleteOne(id: Long)

    @Query("DELETE FROM translation_history WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM translation_history")
    suspend fun clearAll()
}
