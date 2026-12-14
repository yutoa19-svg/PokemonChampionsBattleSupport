package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StatusDao {

    @Query("SELECT * FROM statuses ORDER BY status_id ASC")
    suspend fun getAllStatuses(): List<StatusEntity>

    @Query("SELECT * FROM statuses WHERE management_type = 'UI手動設定' ORDER BY status_id ASC")
    fun observeUiStatuses(): Flow<List<StatusEntity>>

    @Query("SELECT * FROM statuses WHERE target = :target AND management_type = 'UI手動設定' ORDER BY status_id ASC")
    suspend fun getUiStatusesByTarget(target: String): List<StatusEntity>

    @Query("SELECT * FROM statuses WHERE status_id = :statusId LIMIT 1")
    suspend fun getStatusById(statusId: Int): StatusEntity?
}