package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StatusDao {
    @Query("SELECT * FROM statuses ORDER BY status_id")
    fun observeAll(): Flow<List<StatusEntity>>

    @Query("SELECT * FROM statuses WHERE status_id = :statusId")
    suspend fun getById(statusId: Int): StatusEntity?
}
