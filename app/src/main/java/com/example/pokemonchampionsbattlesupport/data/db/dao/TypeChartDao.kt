package com.example.pokemonchampionsbattlesupport.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.pokemonchampionsbattlesupport.data.db.entity.TypeChartEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TypeChartDao {
    @Query("SELECT * FROM type_chart ORDER BY attack_type_id, defense_type_id")
    fun observeAll(): Flow<List<TypeChartEntity>>

    @Query(
        """
        SELECT multiplier FROM type_chart
        WHERE attack_type_id = :attackTypeId AND defense_type_id = :defenseTypeId
        """,
    )
    suspend fun getMultiplier(attackTypeId: Int, defenseTypeId: Int): Double?
}
