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

    @ColumnInfo(name = "target")
    val target: String,

    @ColumnInfo(name = "duration")
    val duration: String,

    @ColumnInfo(name = "default_turns")
    val defaultTurns: Int?,

    @ColumnInfo(name = "reset_on_switch", defaultValue = "0")
    val resetOnSwitch: Boolean,

    @ColumnInfo(name = "is_major_ailment", defaultValue = "0")
    val isMajorAilment: Boolean,

    @ColumnInfo(name = "management_type")
    val managementType: String,

    @ColumnInfo(name = "color_hex")
    val colorHex: String,

    @ColumnInfo(name = "effect")
    val effect: String,

    @ColumnInfo(name = "clear_condition")
    val clearCondition: String?
)