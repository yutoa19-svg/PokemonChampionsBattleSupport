package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "abilities")
data class AbilityEntity(
    @PrimaryKey
    @ColumnInfo(name = "ability_id")
    val abilityId: Int,

    @ColumnInfo(name = "ability_name")
    val abilityName: String,

    @ColumnInfo(name = "effect_code", defaultValue = "NONE")
    val effectCode: String = "NONE",

    @ColumnInfo(name = "effect_category", defaultValue = "NONE")
    val effectCategory: String = "NONE",

    @ColumnInfo(name = "trigger_timing", defaultValue = "PASSIVE")
    val triggerTiming: String = "PASSIVE",
)