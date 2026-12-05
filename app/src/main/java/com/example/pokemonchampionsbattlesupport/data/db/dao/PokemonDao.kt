package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.PokemonHeader
import com.example.pokemonchampionsbattlesupport.data.db.PokemonSummary
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PokemonDao {
    @Query("SELECT * FROM pokemon ORDER BY pokemon_id")
    fun observeAll(): Flow<List<PokemonEntity>>

    @Query("SELECT * FROM pokemon WHERE pokemon_id = :pokemonId")
    fun observeById(pokemonId: Int): Flow<PokemonEntity?>

    @Query(
        """
        SELECT
            p.pokemon_id AS pokemon_id,
            p.pokemon_name AS pokemon_name,
            t1.type_name AS type1_name,
            t2.type_name AS type2_name
        FROM pokemon AS p
        INNER JOIN types AS t1 ON t1.type_id = p.type1_id
        LEFT JOIN types AS t2 ON t2.type_id = p.type2_id
        ORDER BY p.pokemon_id
        """,
    )
    fun observeSummaries(): Flow<List<PokemonSummary>>

    @Query(
        """
        SELECT
            p.pokemon_id AS pokemon_id,
            p.pokemon_name AS pokemon_name,
            t1.type_name AS type1_name,
            t2.type_name AS type2_name,
            p.base_hp AS base_hp,
            p.base_atk AS base_atk,
            p.base_def AS base_def,
            p.base_spa AS base_spa,
            p.base_spd AS base_spd,
            p.base_spe AS base_spe
        FROM pokemon AS p
        INNER JOIN types AS t1 ON t1.type_id = p.type1_id
        LEFT JOIN types AS t2 ON t2.type_id = p.type2_id
        WHERE p.pokemon_id = :pokemonId
        """,
    )
    fun observeHeader(pokemonId: Int): Flow<PokemonHeader?>
}
