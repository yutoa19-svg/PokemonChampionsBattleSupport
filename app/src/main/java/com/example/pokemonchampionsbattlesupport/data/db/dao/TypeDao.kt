package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.TypeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TypeDao {
    @Query("SELECT * FROM types ORDER BY type_id")
    fun observeAll(): Flow<List<TypeEntity>>

    @Query("SELECT * FROM types WHERE type_id = :typeId")
    suspend fun getById(typeId: Int): TypeEntity?
}
