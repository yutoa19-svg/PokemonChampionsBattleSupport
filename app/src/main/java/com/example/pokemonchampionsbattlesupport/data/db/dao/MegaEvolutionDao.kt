package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.MegaEvolutionEntity

data class MegaEvolutionJoinRow(
    @ColumnInfo(name = "item_id")
    val itemId: Int,

    @ColumnInfo(name = "item_name")
    val itemName: String,

    @ColumnInfo(name = "base_pokemon_id")
    val basePokemonId: Int,

    @ColumnInfo(name = "base_pokemon_name")
    val basePokemonName: String,

    @ColumnInfo(name = "mega_pokemon_id")
    val megaPokemonId: Int,

    @ColumnInfo(name = "mega_pokemon_name")
    val megaPokemonName: String,

    @ColumnInfo(name = "implemented")
    val implemented: Boolean,

    @ColumnInfo(name = "type1_id")
    val type1Id: Int,

    @ColumnInfo(name = "type2_id")
    val type2Id: Int?,

    @ColumnInfo(name = "ability1_id")
    val ability1Id: Int,

    @ColumnInfo(name = "weight_kg")
    val weightKg: Double,

    @ColumnInfo(name = "base_hp")
    val baseHp: Int,

    @ColumnInfo(name = "base_atk")
    val baseAtk: Int,

    @ColumnInfo(name = "base_def")
    val baseDef: Int,

    @ColumnInfo(name = "base_spa")
    val baseSpa: Int,

    @ColumnInfo(name = "base_spd")
    val baseSpd: Int,

    @ColumnInfo(name = "base_spe")
    val baseSpe: Int,
)

@Dao
interface MegaEvolutionDao {

    @Query("SELECT * FROM mega_evolutions ORDER BY item_id ASC, base_pokemon_id ASC")
    suspend fun getAll(): List<MegaEvolutionEntity>

    @Query(
        """
        SELECT
            me.item_id,
            i.item_name,
            me.base_pokemon_id,
            bp.pokemon_name AS base_pokemon_name,
            me.mega_pokemon_id,
            mp.pokemon_name AS mega_pokemon_name,
            mp.implemented,
            mp.type1_id,
            mp.type2_id,
            mp.ability1_id,
            mp.weight_kg,
            mp.base_hp,
            mp.base_atk,
            mp.base_def,
            mp.base_spa,
            mp.base_spd,
            mp.base_spe
        FROM mega_evolutions me
        INNER JOIN items i ON i.item_id = me.item_id
        INNER JOIN pokemon bp ON bp.pokemon_id = me.base_pokemon_id
        INNER JOIN pokemon mp ON mp.pokemon_id = me.mega_pokemon_id
        ORDER BY me.item_id ASC, me.base_pokemon_id ASC
        """,
    )
    suspend fun getAllWithDetails(): List<MegaEvolutionJoinRow>

    @Query(
        """
        SELECT mega_pokemon_id
        FROM mega_evolutions
        WHERE item_id = :itemId AND base_pokemon_id = :basePokemonId
        LIMIT 1
        """,
    )
    suspend fun findMegaPokemonId(itemId: Int, basePokemonId: Int): Int?

    @Query(
        """
        SELECT *
        FROM mega_evolutions
        WHERE item_id = :itemId AND base_pokemon_id = :basePokemonId
        LIMIT 1
        """,
    )
    suspend fun findMegaEvolution(itemId: Int, basePokemonId: Int): MegaEvolutionEntity?

    @Query("SELECT * FROM mega_evolutions WHERE base_pokemon_id = :basePokemonId ORDER BY item_id ASC")
    suspend fun getByBasePokemonId(basePokemonId: Int): List<MegaEvolutionEntity>

    @Query("SELECT * FROM mega_evolutions WHERE item_id = :itemId ORDER BY base_pokemon_id ASC")
    suspend fun getByItemId(itemId: Int): List<MegaEvolutionEntity>

    @Query("SELECT * FROM mega_evolutions WHERE mega_pokemon_id = :megaPokemonId ORDER BY base_pokemon_id ASC")
    suspend fun getByMegaPokemonId(megaPokemonId: Int): List<MegaEvolutionEntity>
}