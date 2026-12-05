package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonMoveEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PokemonMoveDao {
    @Query("SELECT * FROM pokemon_moves ORDER BY pokemon_id, move_id")
    fun observeAll(): Flow<List<PokemonMoveEntity>>

    @Query("SELECT * FROM pokemon_moves WHERE pokemon_id = :pokemonId ORDER BY move_id")
    fun observeByPokemon(pokemonId: Int): Flow<List<PokemonMoveEntity>>
}
