package com.example.pokemonchampionsbattlesupport.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
    tableName = "mega_evolutions",
    primaryKeys = ["item_id", "base_pokemon_id"],
)
data class MegaEvolutionEntity(
    @ColumnInfo(name = "item_id")
    val itemId: Int,

    @ColumnInfo(name = "base_pokemon_id")
    val basePokemonId: Int,

    @ColumnInfo(name = "mega_pokemon_id")
    val megaPokemonId: Int,
)