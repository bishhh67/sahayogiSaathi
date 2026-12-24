package com.sahayogisathi.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactAliasDao {
    @Query("SELECT * FROM contact_aliases ORDER BY aliasSpoken ASC")
    fun observeAll(): Flow<List<ContactAliasEntity>>

    @Query("SELECT * FROM contact_aliases ORDER BY aliasSpoken ASC")
    suspend fun getAll(): List<ContactAliasEntity>

    @Query("SELECT * FROM contact_aliases WHERE aliasNormalized = :normalized LIMIT 1")
    suspend fun findByNormalizedAlias(normalized: String): ContactAliasEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ContactAliasEntity): Long

    @Update
    suspend fun update(entity: ContactAliasEntity)

    @Delete
    suspend fun delete(entity: ContactAliasEntity)

    @Query("DELETE FROM contact_aliases WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface CommandHistoryDao {
    @Query("SELECT * FROM command_history ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<CommandHistoryEntity>>

    @Insert
    suspend fun insert(entity: CommandHistoryEntity): Long

    @Query("DELETE FROM command_history")
    suspend fun clearAll()
}
