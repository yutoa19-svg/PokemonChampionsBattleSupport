package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NatureDao {
    @Query("SELECT * FROM natures ORDER BY nature_id")
    fun observeAll(): Flow<List<NatureEntity>>

    @Query("SELECT * FROM natures WHERE nature_id = :natureId")
    suspend fun getById(natureId: Int): NatureEntity?
}
