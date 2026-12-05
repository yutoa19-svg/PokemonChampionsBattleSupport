package com.example.pokemonchampionsbattlesupport.data.userdb.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UserPokemonDao {
    @Query("SELECT * FROM user_pokemon ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<UserPokemonEntity>>

    @Query("SELECT * FROM user_pokemon WHERE user_pokemon_id = :id")
    suspend fun getById(id: Long): UserPokemonEntity?

    @Query("SELECT * FROM user_pokemon WHERE user_pokemon_id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<UserPokemonEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserPokemonEntity): Long

    @Query("DELETE FROM user_pokemon WHERE user_pokemon_id = :id")
    suspend fun deleteById(id: Long)
}