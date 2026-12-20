package com.example.pokemonchampionsbattlesupport.data.userdb.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PartyDao {
    @Query("SELECT * FROM parties ORDER BY is_favorite DESC, updated_at DESC")
    fun observeAll(): Flow<List<PartyEntity>>

    @Query("SELECT * FROM parties WHERE party_id = :partyId")
    suspend fun getById(partyId: Long): PartyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PartyEntity): Long

    @Query("DELETE FROM parties WHERE party_id = :partyId")
    suspend fun deleteById(partyId: Long)

    @Query("SELECT COUNT(*) FROM parties WHERE is_favorite = 1")
    suspend fun countFavorites(): Int

    @Query("UPDATE parties SET is_favorite = :isFavorite WHERE party_id = :partyId")
    suspend fun setFavorite(partyId: Long, isFavorite: Boolean)

    @Query("SELECT * FROM parties WHERE is_favorite = 1 ORDER BY updated_at DESC")
    suspend fun getFavorites(): List<PartyEntity>

    @Query(
        """
        UPDATE parties
        SET
            slot1_user_pokemon_id = CASE WHEN slot1_user_pokemon_id = :userPokemonId THEN NULL ELSE slot1_user_pokemon_id END,
            slot2_user_pokemon_id = CASE WHEN slot2_user_pokemon_id = :userPokemonId THEN NULL ELSE slot2_user_pokemon_id END,
            slot3_user_pokemon_id = CASE WHEN slot3_user_pokemon_id = :userPokemonId THEN NULL ELSE slot3_user_pokemon_id END,
            slot4_user_pokemon_id = CASE WHEN slot4_user_pokemon_id = :userPokemonId THEN NULL ELSE slot4_user_pokemon_id END,
            slot5_user_pokemon_id = CASE WHEN slot5_user_pokemon_id = :userPokemonId THEN NULL ELSE slot5_user_pokemon_id END,
            slot6_user_pokemon_id = CASE WHEN slot6_user_pokemon_id = :userPokemonId THEN NULL ELSE slot6_user_pokemon_id END
        """,
    )
    suspend fun clearPokemonReferences(userPokemonId: Long)
}