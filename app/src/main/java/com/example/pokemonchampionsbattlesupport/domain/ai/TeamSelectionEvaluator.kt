package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.overlay.OverlaySelectionPlan
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * 選出画面（6体 → 3体）の最適選出を評価するエンジン。
 * 先発が異なるパターン、または1匹でも構成が異なるパターンを別プランとして許容し、
 * 最大3件（3通り未満の場合は作れた分だけ）を返して速やかに終了する。
 */
class TeamSelectionEvaluator(
    private val turnResolver: TurnResolver,
) {
    suspend fun evaluateSelectionPlans(
        playerRoster: List<BattlePokemonState>,
        opponentRoster: List<BattlePokemonState>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<OverlaySelectionPlan> {
        if (playerRoster.isEmpty()) return emptyList()

        if (opponentRoster.isEmpty()) {
            return buildRosterFallbackPlans(playerRoster)
        }

        val result = withTimeoutOrNull(timeoutMs) {
            computePlansInternal(playerRoster.take(6), opponentRoster.take(6))
        }
        return result ?: buildRosterFallbackPlans(playerRoster)
    }

    private fun computePlansInternal(
        players: List<BattlePokemonState>,
        opponents: List<BattlePokemonState>,
    ): List<OverlaySelectionPlan> {
        // 1. 事前計算: 自分 i vs 相手 j の 1対1 対面有利度マトリクス（-1.0 ～ +1.0）
        val matchup = Array(players.size) { i ->
            DoubleArray(opponents.size) { j ->
                scoreOneOnOne(players[i], opponents[j])
            }
        }

        // 2. 3体選出の組み合わせを生成（3体未満の場合は手持ち全員）
        val combos = generateCombinations(players.size, minOf(3, players.size))
        if (combos.isEmpty()) return emptyList()

        data class ScoredPlan(
            val orderedIndices: List<Int>,
            val totalScore: Double,
            val leadIndex: Int,
            val bestOppName: String,
        )

        // 各3体組み合わせ × 先発候補（最大 20 × 3 = 60 通り）を評価
        val scoredPlans = ArrayList<ScoredPlan>(combos.size * 3)
        for (trio in combos) {
            var coverageSum = 0.0
            var worstMatchup = Double.POSITIVE_INFINITY
            for (j in opponents.indices) {
                val bestAgainstJ = trio.maxOf { i -> matchup[i][j] }
                coverageSum += bestAgainstJ
                if (bestAgainstJ < worstMatchup) {
                    worstMatchup = bestAgainstJ
                }
            }
            val avgCoverage = coverageSum / opponents.size.toDouble()

            for (leadIdx in trio) {
                val leadAvg = opponents.indices.sumOf { j -> matchup[leadIdx][j] } / opponents.size.toDouble()

                // 総合スコア = 3体の補完カバー力(60%) + 初手安定性(25%) + 明確な穴のなさ(15%)
                val totalScore = avgCoverage * 0.60 + leadAvg * 0.25 + worstMatchup * 0.15
                val ordered = listOf(leadIdx) + trio.filter { it != leadIdx }
                val bestOppIdx = opponents.indices.maxByOrNull { j -> matchup[leadIdx][j] } ?: 0

                scoredPlans.add(
                    ScoredPlan(
                        orderedIndices = ordered,
                        totalScore = totalScore,
                        leadIndex = leadIdx,
                        bestOppName = opponents[bestOppIdx].displayName,
                    ),
                )
            }
        }

        // 候補が3通り未満の場合は作れた分だけを返して終了
        return scoredPlans
            .sortedByDescending { it.totalScore }
            .take(3)
            .mapIndexed { rankIdx, plan ->
                val names = plan.orderedIndices.map { players[it].displayName }
                val ids = plan.orderedIndices.map { players[it].participant.pokemon.pokemonId }
                val winPct = (50.0 + plan.totalScore * 35.0).roundToInt().coerceIn(25, 85)
                val leadName = players[plan.leadIndex].displayName

                OverlaySelectionPlan(
                    rank = rankIdx + 1,
                    pokemonNames = names,
                    pokemonIds = ids,
                    scoreText = "勝率期待 ${winPct}%",
                    reason = "初手${leadName}（対${plan.bestOppName}有利）・3体補完◎",
                )
            }
    }

    private fun scoreOneOnOne(
        player: BattlePokemonState,
        opponent: BattlePokemonState,
    ): Double {
        val myBestDmgRatio = player.moves.maxOfOrNull { move ->
            val dmg = turnResolver.calculateDamage(player, opponent, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            (median.toDouble() / opponent.maxHp.toDouble()) * acc
        } ?: 0.25

        val oppBestDmgRatio = opponent.moves.maxOfOrNull { move ->
            val dmg = turnResolver.calculateDamage(opponent, player, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            (median.toDouble() / player.maxHp.toDouble()) * acc
        } ?: 0.25

        val speedBonus = when {
            player.effectiveSpeed > opponent.effectiveSpeed -> 0.12
            player.effectiveSpeed < opponent.effectiveSpeed -> -0.12
            else -> 0.0
        }

        val koBonus = when {
            myBestDmgRatio >= 1.0 && speedBonus >= 0.0 -> 0.30
            oppBestDmgRatio >= 1.0 && speedBonus < 0.0 -> -0.30
            else -> 0.0
        }

        return (myBestDmgRatio.coerceAtMost(1.2) - oppBestDmgRatio.coerceAtMost(1.2) + speedBonus + koBonus)
            .coerceIn(-1.0, 1.0)
    }

    private fun generateCombinations(n: Int, k: Int): List<List<Int>> {
        val result = mutableListOf<List<Int>>()
        fun dfs(start: Int, current: MutableList<Int>) {
            if (current.size == k) {
                result.add(current.toList())
                return
            }
            for (i in start until n) {
                current.add(i)
                dfs(i + 1, current)
                current.removeAt(current.lastIndex)
            }
        }
        if (k > 0 && n >= k) dfs(0, mutableListOf())
        return result
    }

    private fun buildRosterFallbackPlans(
        playerRoster: List<BattlePokemonState>,
    ): List<OverlaySelectionPlan> {
        val top3 = playerRoster.take(3)
        return listOf(
            OverlaySelectionPlan(
                rank = 1,
                pokemonNames = top3.map { it.displayName },
                pokemonIds = top3.map { it.participant.pokemon.pokemonId },
                scoreText = "基本選出",
                reason = "相手6体を認識すると相性ベースで自動再計算します",
            ),
        )
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 45_000L
    }
}