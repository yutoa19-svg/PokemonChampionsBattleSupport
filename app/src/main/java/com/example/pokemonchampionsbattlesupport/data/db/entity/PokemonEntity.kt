package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pokemon")
data class PokemonEntity(
    @PrimaryKey
    @ColumnInfo(name = "pokemon_id")
    val pokemonId: Int,
    @ColumnInfo(name = "pokemon_name")
    val pokemonName: String,
    val implemented: Boolean,
    @ColumnInfo(name = "type1_id")
    val type1Id: Int,
    @ColumnInfo(name = "type2_id")
    val type2Id: Int?,
    @ColumnInfo(name = "ability1_id")
    val ability1Id: Int,
    @ColumnInfo(name = "ability2_id")
    val ability2Id: Int?,
    @ColumnInfo(name = "ability3_id")
    val ability3Id: Int?,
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
