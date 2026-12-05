package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
    tableName = "pokemon_moves",
    primaryKeys = ["pokemon_id", "move_id"],
)
data class PokemonMoveEntity(
    @ColumnInfo(name = "pokemon_id")
    val pokemonId: Int,
    @ColumnInfo(name = "move_id")
    val moveId: Int,
)
