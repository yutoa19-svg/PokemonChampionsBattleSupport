package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AbilityDao {
    @Query("SELECT * FROM abilities ORDER BY ability_id")
    fun observeAll(): Flow<List<AbilityEntity>>

    @Query("SELECT * FROM abilities WHERE ability_id = :abilityId")
    suspend fun getById(abilityId: Int): AbilityEntity?

    @Query(
        """
        SELECT a.ability_name
        FROM (
            SELECT ability1_id AS ability_id, 1 AS sort_order
            FROM pokemon
            WHERE pokemon_id = :pokemonId
            UNION ALL
            SELECT ability2_id, 2
            FROM pokemon
            WHERE pokemon_id = :pokemonId AND ability2_id IS NOT NULL
            UNION ALL
            SELECT ability3_id, 3
            FROM pokemon
            WHERE pokemon_id = :pokemonId AND ability3_id IS NOT NULL
        ) AS slots
        INNER JOIN abilities AS a ON a.ability_id = slots.ability_id
        ORDER BY slots.sort_order
        """,
    )
    fun observeNamesForPokemon(pokemonId: Int): Flow<List<String>>
}
