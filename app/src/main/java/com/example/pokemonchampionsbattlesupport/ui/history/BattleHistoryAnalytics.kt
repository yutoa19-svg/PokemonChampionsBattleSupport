package com.example.pokemonchampionsbattlesupport.ui.history

import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import kotlin.math.roundToInt

data class PartyWinRateStat(
    val partyName: String,
    val wins: Int,
    val losses: Int,
) {
    val total: Int get() = wins + losses
    val winRatePercent: Int
        get() = if (total == 0) 0 else ((wins * 100.0) / total).roundToInt()
}

data class SelectionRateStat(
    val pokemonId: Int,
    val selectedCount: Int,
    val leadCount: Int,
    val winsWhenSelected: Int,
    val totalMatches: Int,
) {
    val selectionRatePercent: Int
        get() = if (totalMatches == 0) 0 else ((selectedCount * 100.0) / totalMatches).roundToInt()
    val winRatePercent: Int
        get() = if (selectedCount == 0) 0 else ((winsWhenSelected * 100.0) / selectedCount).roundToInt()
}

data class OpponentMatchupStat(
    val pokemonId: Int,
    val encounters: Int,
    val wins: Int,
    val losses: Int,
) {
    val winRatePercent: Int
        get() = if (encounters == 0) 0 else ((wins * 100.0) / encounters).roundToInt()
}

data class BattleHistoryAnalyticsSummary(
    val totalMatches: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val averageTurns: Double = 0.0,
    val partyStats: List<PartyWinRateStat> = emptyList(),
    val selectionStats: List<SelectionRateStat> = emptyList(),
    val toughOpponents: List<OpponentMatchupStat> = emptyList(),
    val favorableOpponents: List<OpponentMatchupStat> = emptyList(),
) {
    val winRatePercent: Int
        get() = if (totalMatches == 0) 0 else ((wins * 100.0) / totalMatches).roundToInt()
}

object BattleHistoryAnalyticsCalculator {

    fun compute(
        matches: List<BattleMatchEntity>,
        parties: List<PartyEntity>,
        userPokemonById: Map<Long, UserPokemonEntity>,
    ): BattleHistoryAnalyticsSummary {
        if (matches.isEmpty()) return BattleHistoryAnalyticsSummary()

        val total = matches.size
        val wins = matches.count { it.isWin }
        val losses = total - wins
        val avgTurns = matches.map { it.totalTurns }.average()

        // 登録パーティごとの構成ポケモンID集合を作成
        val partyRosterMap: List<Pair<String, Set<Int>>> = parties.map { party ->
            val ids = party.slotIds()
                .mapNotNull { uid -> uid?.let { userPokemonById[it]?.pokemonId } }
                .toSet()
            party.partyName to ids
        }

        // 1. パーティ別勝率（試合の自分見せ合い/選出と最も一致する登録パーティへ紐付け）
        val partyBuckets = linkedMapOf<String, Pair<Int, Int>>() // name -> (wins, losses)
        for (match in matches) {
            val matchIds = (match.playerPreviewIds() + match.playerSelectedIds().filterNotNull()).toSet()
            val matchedPartyName = partyRosterMap
                .map { (name, ids) -> name to matchIds.count { it in ids } }
                .filter { it.second >= 2 }
                .maxByOrNull { it.second }
                ?.first
                ?: "未分類パーティ"

            val (w, l) = partyBuckets[matchedPartyName] ?: (0 to 0)
            partyBuckets[matchedPartyName] = if (match.isWin) (w + 1 to l) else (w to l + 1)
        }
        val partyStats = partyBuckets.entries
            .map { (name, wl) -> PartyWinRateStat(name, wl.first, wl.second) }
            .sortedWith(compareByDescending<PartyWinRateStat> { it.total }.thenByDescending { it.winRatePercent })

        // 2. 自分の選出率・先発数・選出時勝率
        data class SelAcc(var selected: Int = 0, var lead: Int = 0, var wins: Int = 0)
        val selMap = linkedMapOf<Int, SelAcc>()
        for (match in matches) {
            val selected = match.playerSelectedIds().filterNotNull().distinct()
            val leadId = match.playerSelected1Id
            for (pid in selected) {
                val acc = selMap.getOrPut(pid) { SelAcc() }
                acc.selected += 1
                if (pid == leadId) acc.lead += 1
                if (match.isWin) acc.wins += 1
            }
        }
        val selectionStats = selMap.entries
            .map { (pid, acc) ->
                SelectionRateStat(
                    pokemonId = pid,
                    selectedCount = acc.selected,
                    leadCount = acc.lead,
                    winsWhenSelected = acc.wins,
                    totalMatches = total,
                )
            }
            .sortedWith(compareByDescending<SelectionRateStat> { it.selectedCount }.thenByDescending { it.winRatePercent })

        // 3. 相手ポケモン別勝率（苦手相手・得意相手）
        data class OppAcc(var wins: Int = 0, var losses: Int = 0)
        val oppMap = linkedMapOf<Int, OppAcc>()
        for (match in matches) {
            // 選出された相手を優先、未記録なら見せ合いから集計
            val oppIds = match.opponentSelectedIds().filterNotNull().ifEmpty { match.opponentPreviewIds() }.distinct()
            for (pid in oppIds) {
                val acc = oppMap.getOrPut(pid) { OppAcc() }
                if (match.isWin) acc.wins += 1 else acc.losses += 1
            }
        }
        val allOppStats = oppMap.entries.map { (pid, acc) ->
            OpponentMatchupStat(
                pokemonId = pid,
                encounters = acc.wins + acc.losses,
                wins = acc.wins,
                losses = acc.losses,
            )
        }

        val toughOpponents = allOppStats
            .filter { it.losses > 0 }
            .sortedWith(
                compareBy<OpponentMatchupStat> { it.winRatePercent }
                    .thenByDescending { it.losses }
                    .thenByDescending { it.encounters },
            )
            .take(8)

        val favorableOpponents = allOppStats
            .filter { it.wins > 0 }
            .sortedWith(
                compareByDescending<OpponentMatchupStat> { it.winRatePercent }
                    .thenByDescending { it.wins }
                    .thenByDescending { it.encounters },
            )
            .take(8)

        return BattleHistoryAnalyticsSummary(
            totalMatches = total,
            wins = wins,
            losses = losses,
            averageTurns = avgTurns,
            partyStats = partyStats,
            selectionStats = selectionStats,
            toughOpponents = toughOpponents,
            favorableOpponents = favorableOpponents,
        )
    }
}