package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "items")
data class ItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "item_id")
    val itemId: Int,
    @ColumnInfo(name = "item_name")
    val itemName: String,
    @ColumnInfo(name = "effect_code")
    val effectCode: String,
    @ColumnInfo(name = "fling_power")
    val flingPower: Int,
    @ColumnInfo(name = "fling_effect")
    val flingEffect: String,
    val description: String?,
)
