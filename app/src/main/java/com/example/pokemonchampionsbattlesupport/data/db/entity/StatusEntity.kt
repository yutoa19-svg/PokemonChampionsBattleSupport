package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "statuses")
data class StatusEntity(
    @PrimaryKey
    @ColumnInfo(name = "status_id")
    val statusId: Int,
    @ColumnInfo(name = "status_name")
    val statusName: String,
)
