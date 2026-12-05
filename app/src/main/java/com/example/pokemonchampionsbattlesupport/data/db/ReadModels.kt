package com.example.pokemonchampionsbattlesupport.data.db

import androidx.room.ColumnInfo

data class PokemonSummary(
    @ColumnInfo(name = "pokemon_id") val pokemonId: Int,
    @ColumnInfo(name = "pokemon_name") val pokemonName: String,
    @ColumnInfo(name = "type1_name") val type1Name: String,
    @ColumnInfo(name = "type2_name") val type2Name: String?,
)

data class PokemonHeader(
    @ColumnInfo(name = "pokemon_id") val pokemonId: Int,
    @ColumnInfo(name = "pokemon_name") val pokemonName: String,
    @ColumnInfo(name = "type1_name") val type1Name: String,
    @ColumnInfo(name = "type2_name") val type2Name: String?,
    @ColumnInfo(name = "base_hp") val baseHp: Int,
    @ColumnInfo(name = "base_atk") val baseAtk: Int,
    @ColumnInfo(name = "base_def") val baseDef: Int,
    @ColumnInfo(name = "base_spa") val baseSpa: Int,
    @ColumnInfo(name = "base_spd") val baseSpd: Int,
    @ColumnInfo(name = "base_spe") val baseSpe: Int,
)

data class MoveSummary(
    @ColumnInfo(name = "move_id") val moveId: Int,
    @ColumnInfo(name = "move_name") val moveName: String,
    @ColumnInfo(name = "type_name") val typeName: String,
    val category: String,
    val power: Int?,
    val accuracy: Int?,
    val pp: Int,
)
