package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
    tableName = "type_chart",
    primaryKeys = ["attack_type_id", "defense_type_id"],
)
data class TypeChartEntity(
    @ColumnInfo(name = "attack_type_id")
    val attackTypeId: Int,
    @ColumnInfo(name = "defense_type_id")
    val defenseTypeId: Int,
    val multiplier: Double,
)
