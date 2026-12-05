package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup

enum class OpponentIntentCategory(val label: String) {
    EFFECTIVE_HIT("有効打"),
    ADVANTAGEOUS_SWITCH("有利交代"),
    SWITCH_PREDICTION("交代読み"),
    FORCED_SWITCH("死に出し"),
}

data class OpponentPolicyProfile(
    val name: String,
    val effectiveHitWeight: Double = 0.50,
    val advantageousSwitchWeight: Double = 0.30,
    val predictionWeight: Double = 0.20,
) {
    companion object {
        val STANDARD = OpponentPolicyProfile(
            name = "標準 (50/30/20)",
            effectiveHitWeight = 0.50,
            advantageousSwitchWeight = 0.30,
            predictionWeight = 0.20,
        )
        val LOW_RATE = OpponentPolicyProfile(
            name = "低レート想定 (70/20/10)",
            effectiveHitWeight = 0.70,
            advantageousSwitchWeight = 0.20,
            predictionWeight = 0.10,
        )
        val HIGH_RATE = OpponentPolicyProfile(
            name = "高レート想定 (40/30/30)",
            effectiveHitWeight = 0.40,
            advantageousSwitchWeight = 0.30,
            predictionWeight = 0.30,
        )
    }
}

data class WeightedAction(
    val action: BattleAction,
    val probability: Double,
    val category: OpponentIntentCategory,
)

class OpponentPolicy(
    private val turnResolver: TurnResolver,
    private val typeChart: TypeChartLookup,
    val profile: OpponentPolicyProfile = OpponentPolicyProfile.STANDARD,
) {
    /**
     * 現在の盤面から、相手の行動とその確率分布（合計1.0）を推定する。
     */
    fun predictActions(state: BattleState): List<WeightedAction> {
        val legalActions = state.opponent.legalActions()
        if (legalActions.isEmpty()) return emptyList()

        val opponentActive = state.opponent.active
        val playerActive = state.player.active

        // 相手の場が倒れている場合は死に出し（有利度が高い控えに確率を配分）
        if (opponentActive.isFainted) {
            val switches = legalActions.filterIsInstance<BattleAction.SwitchTo>()
            return distributeSwitchProbabilities(
                switches = switches,
                opponentTeam = state.opponent.team,
                targetPlayerPokemon = playerActive,
                totalWeight = 1.0,
                category = OpponentIntentCategory.FORCED_SWITCH,
            )
        }

        val moveActions = legalActions.filterIsInstance<BattleAction.UseMove>()
        val switchActions = legalActions.filterIsInstance<BattleAction.SwitchTo>()

        val rawCandidates = mutableListOf<WeightedAction>()

        // 1. 有効打 (デフォルト 50%)
        val bestHitMove = selectBestMoveAgainst(opponentActive, playerActive, moveActions)
        var effectiveHitWeight = profile.effectiveHitWeight
        var switchWeight = if (switchActions.isNotEmpty()) profile.advantageousSwitchWeight else 0.0
        var predictionWeight = profile.predictionWeight

        // 交代先がいない場合は有利交代分の重みを有効打へ寄せる
        if (switchActions.isEmpty()) {
            effectiveHitWeight += profile.advantageousSwitchWeight
        }

        // 2. 交代読み (デフォルト 20%)
        // 自分が「相手の場のポケモンに対して最も有利な控え」へ交代すると予測
        val predictedPlayerSwitchTarget = predictLikelyPlayerSwitch(state)
        val predictionAction = if (predictedPlayerSwitchTarget != null) {
            selectBestMoveAgainst(opponentActive, predictedPlayerSwitchTarget, moveActions)
                ?: selectBestSwitchAgainst(switchActions, state.opponent.team, predictedPlayerSwitchTarget)
        } else {
            null
        }

        if (predictionAction != null) {
            rawCandidates.add(
                WeightedAction(
                    action = predictionAction,
                    probability = predictionWeight,
                    category = OpponentIntentCategory.SWITCH_PREDICTION,
                ),
            )
        } else {
            effectiveHitWeight += predictionWeight
        }

        // 有効打の追加
        if (bestHitMove != null) {
            rawCandidates.add(
                WeightedAction(
                    action = bestHitMove,
                    probability = effectiveHitWeight,
                    category = OpponentIntentCategory.EFFECTIVE_HIT,
                ),
            )
        } else if (switchActions.isNotEmpty()) {
            switchWeight += effectiveHitWeight
        }

        // 3. 有利交代 (デフォルト 30%)
        if (switchWeight > 0.0 && switchActions.isNotEmpty()) {
            rawCandidates.addAll(
                distributeSwitchProbabilities(
                    switches = switchActions,
                    opponentTeam = state.opponent.team,
                    targetPlayerPokemon = playerActive,
                    totalWeight = switchWeight,
                    category = OpponentIntentCategory.ADVANTAGEOUS_SWITCH,
                ),
            )
        }

        return mergeAndNormalize(rawCandidates, legalActions)
    }

    private fun selectBestMoveAgainst(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        moveActions: List<BattleAction.UseMove>,
    ): BattleAction.UseMove? {
        if (moveActions.isEmpty()) return null
        return moveActions.maxByOrNull { action ->
            val dmg = turnResolver.calculateDamage(attacker, defender, action.move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            val accuracy = (action.move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            (median.toDouble() / defender.maxHp.toDouble()) * accuracy
        }
    }

    private fun predictLikelyPlayerSwitch(state: BattleState): BattlePokemonState? {
        val switchIndices = state.player.availableSwitchIndices()
        if (switchIndices.isEmpty()) return null
        val oppActive = state.opponent.active
        return switchIndices
            .map { state.player.team[it] }
            .maxByOrNull { candidate -> scoreMatchup(candidate, oppActive) }
    }

    private fun selectBestSwitchAgainst(
        switches: List<BattleAction.SwitchTo>,
        opponentTeam: List<BattlePokemonState>,
        target: BattlePokemonState,
    ): BattleAction.SwitchTo? {
        return switches.maxByOrNull { sw ->
            scoreMatchup(opponentTeam[sw.targetIndex], target)
        }
    }

    private fun distributeSwitchProbabilities(
        switches: List<BattleAction.SwitchTo>,
        opponentTeam: List<BattlePokemonState>,
        targetPlayerPokemon: BattlePokemonState,
        totalWeight: Double,
        category: OpponentIntentCategory,
    ): List<WeightedAction> {
        if (switches.isEmpty() || totalWeight <= 0.0) return emptyList()

        val scored = switches.map { sw ->
            val candidate = opponentTeam[sw.targetIndex]
            val score = (scoreMatchup(candidate, targetPlayerPokemon) + 2.0).coerceAtLeast(0.1)
            sw to score
        }
        val scoreSum = scored.sumOf { it.second }.coerceAtLeast(1e-6)
        return scored.map { (sw, score) ->
            WeightedAction(
                action = sw,
                probability = totalWeight * (score / scoreSum),
                category = category,
            )
        }
    }

    /**
     * attacker が defender に対してどれだけ有利かを簡易スコア化する。
     */
    private fun scoreMatchup(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
    ): Double {
        val bestOffense = attacker.moves.maxOfOrNull { move ->
            val dmg = turnResolver.calculateDamage(attacker, defender, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            median.toDouble() / defender.maxHp.toDouble()
        } ?: typeChart.getMultiplier(
            moveTypeId = attacker.participant.pokemon.type1Id,
            defenderType1Id = defender.participant.pokemon.type1Id,
            defenderType2Id = defender.participant.pokemon.type2Id,
        ) * 0.25

        val worstDefense = defender.moves.maxOfOrNull { move ->
            val dmg = turnResolver.calculateDamage(defender, attacker, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            median.toDouble() / attacker.maxHp.toDouble()
        } ?: typeChart.getMultiplier(
            moveTypeId = defender.participant.pokemon.type1Id,
            defenderType1Id = attacker.participant.pokemon.type1Id,
            defenderType2Id = attacker.participant.pokemon.type2Id,
        ) * 0.25

        return bestOffense - worstDefense + (attacker.hpRatio * 0.2)
    }

    private fun mergeAndNormalize(
        candidates: List<WeightedAction>,
        fallbackActions: List<BattleAction>,
    ): List<WeightedAction> {
        if (candidates.isEmpty()) {
            val uniform = 1.0 / fallbackActions.size.toDouble()
            return fallbackActions.map {
                WeightedAction(it, uniform, OpponentIntentCategory.EFFECTIVE_HIT)
            }
        }

        // 同じ行動が「有効打」と「交代読み」で重複した場合は確率を合算
        val merged = linkedMapOf<BattleAction, WeightedAction>()
        for (item in candidates) {
            if (item.probability <= 0.0) continue
            val existing = merged[item.action]
            if (existing == null) {
                merged[item.action] = item
            } else {
                val dominantCategory = if (item.probability > existing.probability) {
                    item.category
                } else {
                    existing.category
                }
                merged[item.action] = existing.copy(
                    probability = existing.probability + item.probability,
                    category = dominantCategory,
                )
            }
        }

        val total = merged.values.sumOf { it.probability }.coerceAtLeast(1e-9)
        return merged.values
            .map { it.copy(probability = it.probability / total) }
            .sortedByDescending { it.probability }
    }
}