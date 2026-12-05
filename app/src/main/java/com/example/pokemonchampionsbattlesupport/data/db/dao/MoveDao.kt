package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MoveDao {
    @Query("SELECT * FROM moves ORDER BY move_id")
    fun observeAll(): Flow<List<MoveEntity>>

    @Query("SELECT * FROM moves WHERE move_id = :moveId")
    suspend fun getById(moveId: Int): MoveEntity?

    @Query(
        """
        SELECT
            m.move_id AS move_id,
            m.move_name AS move_name,
            t.type_name AS type_name,
            m.category AS category,
            m.power AS power,
            m.accuracy AS accuracy,
            m.pp AS pp
        FROM pokemon_moves AS pm
        INNER JOIN moves AS m ON m.move_id = pm.move_id
        INNER JOIN types AS t ON t.type_id = m.type_id
        WHERE pm.pokemon_id = :pokemonId
        ORDER BY m.move_id
        """,
    )
    fun observeForPokemon(pokemonId: Int): Flow<List<MoveSummary>>
}
