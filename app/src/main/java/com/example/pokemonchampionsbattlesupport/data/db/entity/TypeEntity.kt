package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "types")
data class TypeEntity(
    @PrimaryKey
    @ColumnInfo(name = "type_id")
    val typeId: Int,
    @ColumnInfo(name = "type_name")
    val typeName: String,
)
