package com.example.pokemonchampionsbattlesupport.data.userdb.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BattleHistoryDao {
    @Query("SELECT * FROM battle_matches ORDER BY played_at_epoch_ms DESC")
    fun observeAllMatches(): Flow<List<BattleMatchEntity>>

    @Query("SELECT * FROM battle_matches WHERE match_id = :matchId LIMIT 1")
    suspend fun getMatchById(matchId: Long): BattleMatchEntity?

    @Query(
        "SELECT * FROM battle_timeline_points WHERE match_id = :matchId ORDER BY sequence_index ASC",
    )
    fun observeTimelineForMatch(matchId: Long): Flow<List<BattleTimelinePointEntity>>

    @Query(
        "SELECT * FROM battle_timeline_points WHERE match_id = :matchId ORDER BY sequence_index ASC",
    )
    suspend fun getTimelineForMatch(matchId: Long): List<BattleTimelinePointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMatch(match: BattleMatchEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTimelinePoints(points: List<BattleTimelinePointEntity>)

    @Transaction
    suspend fun insertMatchWithTimeline(
        match: BattleMatchEntity,
        points: List<BattleTimelinePointEntity>,
    ): Long {
        val matchId = insertMatch(match)
        val boundPoints = points.mapIndexed { idx, pt ->
            pt.copy(pointId = 0L, matchId = matchId, sequenceIndex = idx)
        }
        insertTimelinePoints(boundPoints)
        return matchId
    }

    @Query("DELETE FROM battle_matches WHERE match_id = :matchId")
    suspend fun deleteMatchById(matchId: Long)

    @Query("DELETE FROM battle_matches")
    suspend fun deleteAllMatches()
}