package com.example.pokemonchampionsbattlesupport.data.userdb.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "battle_timeline_points",
    foreignKeys = [
        ForeignKey(
            entity = BattleMatchEntity::class,
            parentColumns = ["match_id"],
            childColumns = ["match_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["match_id"])],
)
data class BattleTimelinePointEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "point_id")
    val pointId: Long = 0L,
    @ColumnInfo(name = "match_id")
    val matchId: Long,
    @ColumnInfo(name = "sequence_index")
    val sequenceIndex: Int,
    /**
     * TEAM_PREVIEW / SELECTION_DECIDED / TURN_ZERO / TURN_ACTION / TURN_END
     */
    @ColumnInfo(name = "phase_type")
    val phaseType: String,
    @ColumnInfo(name = "turn_number")
    val turnNumber: Int,
    /** 自分視点の勝率（0.0 〜 1.0） */
    @ColumnInfo(name = "win_rate")
    val winRate: Double,
    @ColumnInfo(name = "player_active_pokemon_id")
    val playerActivePokemonId: Int?,
    @ColumnInfo(name = "opponent_active_pokemon_id")
    val opponentActivePokemonId: Int?,
    @ColumnInfo(name = "player_action_text")
    val playerActionText: String,
    @ColumnInfo(name = "opponent_action_text")
    val opponentActionText: String,
    /** 交代表現用（交代したときのみ交代前IDを保持） */
    @ColumnInfo(name = "player_switch_from_id")
    val playerSwitchFromId: Int?,
    @ColumnInfo(name = "opponent_switch_from_id")
    val opponentSwitchFromId: Int?,
    /** フィールド情報（ステロ・壁・天候・フィールド等） */
    @ColumnInfo(name = "field_summary")
    val fieldSummary: String,
    /** そのターンの詳細ログ・双方HP・相手判明情報・推定調整を格納する JSON */
    @ColumnInfo(name = "snapshot_json")
    val snapshotJson: String,
)