package com.example.pokemonchampionsbattlesupport.data.userdb.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "battle_matches")
data class BattleMatchEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "match_id")
    val matchId: Long = 0L,
    @ColumnInfo(name = "played_at_epoch_ms")
    val playedAtEpochMs: Long,
    @ColumnInfo(name = "player_name")
    val playerName: String,
    @ColumnInfo(name = "opponent_name")
    val opponentName: String,
    @ColumnInfo(name = "player_rate")
    val playerRate: Double,
    @ColumnInfo(name = "opponent_rate")
    val opponentRate: Double,
    @ColumnInfo(name = "is_win")
    val isWin: Boolean,
    @ColumnInfo(name = "total_turns")
    val totalTurns: Int,
    // 見せ合い6体（CSV形式: "149,645,..."）
    @ColumnInfo(name = "player_preview_ids_csv")
    val playerPreviewIdsCsv: String,
    @ColumnInfo(name = "opponent_preview_ids_csv")
    val opponentPreviewIdsCsv: String,
    // 選出3体（開示順。未公開は null）
    @ColumnInfo(name = "player_selected_1_id")
    val playerSelected1Id: Int?,
    @ColumnInfo(name = "player_selected_2_id")
    val playerSelected2Id: Int?,
    @ColumnInfo(name = "player_selected_3_id")
    val playerSelected3Id: Int?,
    @ColumnInfo(name = "opponent_selected_1_id")
    val opponentSelected1Id: Int?,
    @ColumnInfo(name = "opponent_selected_2_id")
    val opponentSelected2Id: Int?,
    @ColumnInfo(name = "opponent_selected_3_id")
    val opponentSelected3Id: Int?,
) {
    fun playerPreviewIds(): List<Int> = parseIdsCsv(playerPreviewIdsCsv)
    fun opponentPreviewIds(): List<Int> = parseIdsCsv(opponentPreviewIdsCsv)

    fun playerSelectedIds(): List<Int?> = listOf(playerSelected1Id, playerSelected2Id, playerSelected3Id)
    fun opponentSelectedIds(): List<Int?> = listOf(opponentSelected1Id, opponentSelected2Id, opponentSelected3Id)

    companion object {
        fun encodeIdsCsv(ids: List<Int>): String = ids.joinToString(",")

        private fun parseIdsCsv(csv: String): List<Int> {
            if (csv.isBlank()) return emptyList()
            return csv.split(",").mapNotNull { it.trim().toIntOrNull() }
        }
    }
}