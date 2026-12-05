package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleSide
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver

data class EvaluationWeights(
    val winScore: Double = 1000.0,
    val aliveDiffWeight: Double = 120.0,
    val hpRatioDiffWeight: Double = 100.0,
    val activeMatchupWeight: Double = 35.0,
    val speedAdvantageBonus: Double = 10.0,
)

class MatchEvaluator(
    private val turnResolver: TurnResolver,
    private val weights: EvaluationWeights = EvaluationWeights(),
) {
    /**
     * 自分視点での盤面評価値を返す（正が大きいほど有利、負が大きいほど不利）。
     */
    fun evaluate(state: BattleState): Double {
        if (state.isTerminal) {
            return when (state.winner) {
                BattleSide.PLAYER -> weights.winScore
                BattleSide.OPPONENT -> -weights.winScore
                null -> 0.0
            }
        }

        // 1. 残数差（3vs3で最も重要）
        val aliveDiff = (state.player.aliveCount - state.opponent.aliveCount).toDouble()
        val aliveScore = aliveDiff * weights.aliveDiffWeight

        // 2. パーティ全体の残HP割合の差
        val playerHpSum = state.player.team.sumOf { it.hpRatio }
        val opponentHpSum = state.opponent.team.sumOf { it.hpRatio }
        val hpScore = (playerHpSum - opponentHpSum) * weights.hpRatioDiffWeight

        // 3. 現在の対面有利度（与ダメ期待値 vs 被ダメ期待値）
        val pActive = state.player.active
        val oActive = state.opponent.active
        val matchupScore = if (!pActive.isFainted && !oActive.isFainted) {
            val playerOffense = bestExpectedDamageRatio(pActive, oActive)
            val opponentOffense = bestExpectedDamageRatio(oActive, pActive)
            val speedBonus = when {
                pActive.effectiveSpeed > oActive.effectiveSpeed -> weights.speedAdvantageBonus
                pActive.effectiveSpeed < oActive.effectiveSpeed -> -weights.speedAdvantageBonus
                else -> 0.0
            }
            (playerOffense - opponentOffense) * weights.activeMatchupWeight + speedBonus
        } else {
            0.0
        }

        return aliveScore + hpScore + matchupScore
    }

    private fun bestExpectedDamageRatio(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
    ): Double {
        if (attacker.moves.isEmpty()) return 0.0
        return attacker.moves.maxOf { move ->
            val dmg = turnResolver.calculateDamage(attacker, defender, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            ((median.toDouble() / defender.maxHp.toDouble()) * acc).coerceAtMost(1.0)
        }
    }
}