package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "moves")
data class MoveEntity(
    @PrimaryKey
    @ColumnInfo(name = "move_id")
    val moveId: Int,
    @ColumnInfo(name = "move_name")
    val moveName: String,
    @ColumnInfo(name = "type_id")
    val typeId: Int,
    val category: String,
    val power: Int?,
    val accuracy: Int?,
    val pp: Int,
    @ColumnInfo(name = "is_contact")
    val isContact: Boolean,
    val priority: Int,
    @ColumnInfo(name = "detail_tags")
    val detailTags: String?,
    @ColumnInfo(name = "effect_code")
    val effectCode: String,
    @ColumnInfo(name = "effect_category")
    val effectCategory: String,
)
