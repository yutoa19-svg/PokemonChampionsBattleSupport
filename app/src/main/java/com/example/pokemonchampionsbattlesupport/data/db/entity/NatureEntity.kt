package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "natures")
data class NatureEntity(
    @PrimaryKey
    @ColumnInfo(name = "nature_id")
    val natureId: Int,
    @ColumnInfo(name = "nature_name")
    val natureName: String,
    @ColumnInfo(name = "up_stat")
    val upStat: String,
    @ColumnInfo(name = "down_stat")
    val downStat: String,
    val description: String?,
)
