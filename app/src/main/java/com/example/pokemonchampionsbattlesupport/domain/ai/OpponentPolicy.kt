package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import kotlin.math.floor

enum class OpponentIntentCategory(val label: String) {
    EFFECTIVE_HIT("有効打"),
    ADVANTAGEOUS_SWITCH("有利交代"),
    SWITCH_PREDICTION("交代読み"),
    FORCED_SWITCH("死に出し"),
}

data class OpponentPolicyProfile(
    val tierKey: String,
    val displayLabel: String,
    val name: String,
    val effectiveHitWeight: Double = 0.55,
    val advantageousSwitchWeight: Double = 0.28,
    val predictionWeight: Double = 0.17,
    val statusMoveAwareness: Double = 0.55,
    val switchSensitivity: Double = 0.55,
    val unrevealedSwitchFactor: Double = 0.75,
) {
    companion object {
        val BEGINNER = OpponentPolicyProfile(
            tierKey = "beginner",
            displayLabel = "Beginner",
            name = "Beginner (レートなし)",
            effectiveHitWeight = 0.80,
            advantageousSwitchWeight = 0.15,
            predictionWeight = 0.05,
            statusMoveAwareness = 0.25,
            switchSensitivity = 0.25,
            unrevealedSwitchFactor = 0.50,
        )
        val EXPERT = OpponentPolicyProfile(
            tierKey = "expert",
            displayLabel = "Expert",
            name = "Expert (~1600)",
            effectiveHitWeight = 0.62,
            advantageousSwitchWeight = 0.25,
            predictionWeight = 0.13,
            statusMoveAwareness = 0.50,
            switchSensitivity = 0.50,
            unrevealedSwitchFactor = 0.72,
        )
        val MASTER = OpponentPolicyProfile(
            tierKey = "master",
            displayLabel = "Master",
            name = "Master (1601~2000)",
            effectiveHitWeight = 0.46,
            advantageousSwitchWeight = 0.31,
            predictionWeight = 0.23,
            statusMoveAwareness = 0.76,
            switchSensitivity = 0.76,
            unrevealedSwitchFactor = 0.88,
        )
        val CHAMPION = OpponentPolicyProfile(
            tierKey = "champion",
            displayLabel = "Champion",
            name = "Champion (2001~2200)",
            effectiveHitWeight = 0.37,
            advantageousSwitchWeight = 0.33,
            predictionWeight = 0.30,
            statusMoveAwareness = 0.92,
            switchSensitivity = 0.92,
            unrevealedSwitchFactor = 0.96,
        )
        val LEGEND = OpponentPolicyProfile(
            tierKey = "legend",
            displayLabel = "Legend",
            name = "Legend (2201~)",
            effectiveHitWeight = 0.31,
            advantageousSwitchWeight = 0.34,
            predictionWeight = 0.35,
            statusMoveAwareness = 1.00,
            switchSensitivity = 1.00,
            unrevealedSwitchFactor = 1.00,
        )

        val ALL_TIERS: List<OpponentPolicyProfile> = listOf(
            BEGINNER, EXPERT, MASTER, CHAMPION, LEGEND,
        )

        // 既存コードとの互換エイリアス
        val LOW_RATE: OpponentPolicyProfile = EXPERT
        val STANDARD: OpponentPolicyProfile = MASTER
        val HIGH_RATE: OpponentPolicyProfile = CHAMPION

        fun fromRating(rate: Double?): OpponentPolicyProfile {
            if (rate == null) return BEGINNER
            val r = rate.toInt()
            return when {
                r >= 2201 -> LEGEND
                r >= 2001 -> CHAMPION
                r >= 1601 -> MASTER
                else -> EXPERT
            }
        }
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
     * 現在の盤面と5段階レート帯プロファイルから、相手の行動確率分布（合計1.0）を推定する。
     */
    fun predictActions(state: BattleState): List<WeightedAction> {
        val legalActions = state.opponent.legalActions()
        if (legalActions.isEmpty()) return emptyList()

        val opponentActive = state.opponent.active
        val playerActive = state.player.active

        if (opponentActive.isFainted) {
            val switches = legalActions.filterIsInstance<BattleAction.SwitchTo>()
            return distributeSwitchProbabilities(
                switches = switches,
                state = state,
                targetPlayerPokemon = playerActive,
                totalWeight = 1.0,
                category = OpponentIntentCategory.FORCED_SWITCH,
            )
        }

        val moveActions = legalActions.filterIsInstance<BattleAction.UseMove>()
        val switchActions = legalActions.filterIsInstance<BattleAction.SwitchTo>()

        val rawCandidates = mutableListOf<WeightedAction>()

        val activeMatchup = scoreMatchup(
            attacker = opponentActive,
            defender = playerActive,
            state = state,
            attackerTeam = state.opponent,
            defenderTeam = state.player,
        )

        var effectiveHitWeight = profile.effectiveHitWeight
        var switchWeight = if (switchActions.isNotEmpty()) profile.advantageousSwitchWeight else 0.0
        var predictionWeight = profile.predictionWeight

        if (switchActions.isEmpty()) {
            effectiveHitWeight += profile.advantageousSwitchWeight
        } else {
            val avgBacklinePresence = switchActions
                .map { state.opponent.team[it.targetIndex].presenceProbability.coerceIn(0.2, 1.0) }
                .average()
            val presenceScale = 0.55 + 0.45 * avgBacklinePresence

            val adjustedSwitch = when {
                activeMatchup < -0.25 -> {
                    val boost = 1.0 + ((-activeMatchup - 0.25) * 0.75 * profile.switchSensitivity).coerceAtMost(0.65)
                    (switchWeight * boost * presenceScale).coerceAtMost(0.62)
                }
                activeMatchup > 0.40 -> {
                    val suppress = (1.0 - 0.45 * profile.switchSensitivity).coerceAtLeast(0.45)
                    switchWeight * suppress * presenceScale
                }
                else -> switchWeight * presenceScale
            }
            val diff = switchWeight - adjustedSwitch
            switchWeight = adjustedSwitch
            effectiveHitWeight = (effectiveHitWeight + diff).coerceAtLeast(0.15)
        }

        val bestHitMove = selectBestMoveAgainst(
            attacker = opponentActive,
            defender = playerActive,
            moveActions = moveActions,
            state = state,
            attackerTeam = state.opponent,
            defenderTeam = state.player,
            activeMatchup = activeMatchup,
        )

        val predictedPlayerSwitchTarget = predictLikelyPlayerSwitch(state)
        val predictionAction = if (predictedPlayerSwitchTarget != null) {
            selectBestMoveAgainst(
                attacker = opponentActive,
                defender = predictedPlayerSwitchTarget,
                moveActions = moveActions,
                state = state,
                attackerTeam = state.opponent,
                defenderTeam = state.player,
                activeMatchup = 0.0,
            ) ?: selectBestSwitchAgainst(switchActions, state, predictedPlayerSwitchTarget)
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

        if (switchWeight > 0.0 && switchActions.isNotEmpty()) {
            rawCandidates.addAll(
                distributeSwitchProbabilities(
                    switches = switchActions,
                    state = state,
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
        state: BattleState,
        attackerTeam: TeamState,
        defenderTeam: TeamState,
        activeMatchup: Double,
    ): BattleAction.UseMove? {
        if (moveActions.isEmpty()) return null
        return moveActions.maxByOrNull { action ->
            val move = action.move
            if ((move.power ?: 0) > 0 && !move.category.contains("変化")) {
                val dmg = turnResolver.calculateDamage(
                    attacker = attacker,
                    defender = defender,
                    move = move,
                    field = state.field,
                    defenderTeam = defenderTeam,
                )
                val median = dmg.rolls[dmg.rolls.size / 2]
                val accuracy = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
                val ratio = (median.toDouble() / defender.maxHp.toDouble()) * accuracy
                val koBonus = if (median >= defender.currentHp) {
                    0.35 + if (move.priority > 0) 0.15 else 0.0
                } else {
                    0.0
                }
                ratio + koBonus
            } else {
                scoreStatusMove(
                    move = move,
                    attacker = attacker,
                    defender = defender,
                    state = state,
                    attackerTeam = attackerTeam,
                    defenderTeam = defenderTeam,
                    activeMatchup = activeMatchup,
                ) * profile.statusMoveAwareness
            }
        }
    }

    private fun scoreStatusMove(
        move: MoveEntity,
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        state: BattleState,
        attackerTeam: TeamState,
        defenderTeam: TeamState,
        activeMatchup: Double,
    ): Double {
        val name = move.moveName
        return when {
            name == "ステルスロック" -> {
                if (!defenderTeam.hasStealthRock && defenderTeam.aliveCount >= 2) 0.62 else 0.05
            }
            name == "まきびし" -> {
                if (defenderTeam.spikesLayers < 3 && defenderTeam.aliveCount >= 2) 0.56 else 0.05
            }
            name == "どくびし" -> {
                if (defenderTeam.toxicSpikesLayers < 2 && defenderTeam.aliveCount >= 2) 0.50 else 0.05
            }
            name == "みがわり" -> {
                if (!attacker.hasSubstitute && attacker.hpRatio > 0.35 && activeMatchup >= -0.10) 0.52 else 0.05
            }
            name in HEAL_MOVES -> {
                if (attacker.hpRatio <= 0.58) 0.72 else 0.08
            }
            name in SETUP_MOVES -> {
                if (attacker.hpRatio >= 0.55 && activeMatchup >= -0.15) 0.66 else 0.12
            }
            name in STATUS_INFLICT_MOVES -> {
                if (!defender.hasSubstitute && defender.participant.statusCondition.isNullOrBlank()) 0.56 else 0.04
            }
            name == "リフレクター" -> {
                if (!attackerTeam.hasPhysicalScreen) 0.54 else 0.04
            }
            name == "ひかりのかべ" -> {
                if (!attackerTeam.hasSpecialScreen) 0.54 else 0.04
            }
            name == "オーロラベール" -> {
                if (!attackerTeam.hasPhysicalScreen || !attackerTeam.hasSpecialScreen) 0.64 else 0.04
            }
            name == "おいかぜ" -> {
                if (attackerTeam.tailwindTurns <= 0) 0.58 else 0.04
            }
            name == "トリックルーム" -> {
                if (state.field.trickRoomTurns <= 0) 0.55 else 0.05
            }
            name == "ちょうはつ" || name == "アンコール" -> 0.46
            name in PROTECT_MOVES -> 0.34
            else -> 0.22
        }
    }

    private fun predictLikelyPlayerSwitch(state: BattleState): BattlePokemonState? {
        val switchIndices = state.player.availableSwitchIndices()
        if (switchIndices.isEmpty()) return null
        val oppActive = state.opponent.active
        return switchIndices
            .map { state.player.team[it] }
            .maxByOrNull { candidate ->
                scoreMatchup(
                    attacker = candidate,
                    defender = oppActive,
                    state = state,
                    attackerTeam = state.player,
                    defenderTeam = state.opponent,
                ) - estimateHazardEntryPenalty(candidate, state.player, state)
            }
    }

    private fun selectBestSwitchAgainst(
        switches: List<BattleAction.SwitchTo>,
        state: BattleState,
        target: BattlePokemonState,
    ): BattleAction.SwitchTo? {
        return switches.maxByOrNull { sw ->
            val candidate = state.opponent.team[sw.targetIndex]
            val presenceFactor = if (candidate.isRevealedInMatch) {
                1.0
            } else {
                candidate.presenceProbability.coerceIn(0.2, 1.0) * profile.unrevealedSwitchFactor
            }
            val hazardPenalty = estimateHazardEntryPenalty(candidate, state.opponent, state)
            (scoreMatchup(
                attacker = candidate,
                defender = target,
                state = state,
                attackerTeam = state.opponent,
                defenderTeam = state.player,
            ) - hazardPenalty) * presenceFactor
        }
    }

    private fun distributeSwitchProbabilities(
        switches: List<BattleAction.SwitchTo>,
        state: BattleState,
        targetPlayerPokemon: BattlePokemonState,
        totalWeight: Double,
        category: OpponentIntentCategory,
    ): List<WeightedAction> {
        if (switches.isEmpty() || totalWeight <= 0.0) return emptyList()

        val scored = switches.map { sw ->
            val candidate = state.opponent.team[sw.targetIndex]
            val hazardPenalty = estimateHazardEntryPenalty(candidate, state.opponent, state)
            val baseMatchup = (scoreMatchup(
                attacker = candidate,
                defender = targetPlayerPokemon,
                state = state,
                attackerTeam = state.opponent,
                defenderTeam = state.player,
            ) - hazardPenalty + 2.0).coerceAtLeast(0.1)

            val presenceWeight = if (candidate.isRevealedInMatch) {
                1.0
            } else {
                (candidate.presenceProbability.coerceIn(0.2, 1.0) * profile.unrevealedSwitchFactor)
                    .coerceAtLeast(0.15)
            }
            sw to (baseMatchup * presenceWeight)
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

    private fun estimateHazardEntryPenalty(
        incoming: BattlePokemonState,
        team: TeamState,
        state: BattleState,
    ): Double {
        val ability = incoming.participant.abilityName.orEmpty()
        val item = incoming.participant.itemName.orEmpty()
        val hasBoots = item.contains("ブーツ")
        val ignoresDamage = hasBoots || ability == "マジックガード"
        val isGrounded = incoming.isGroundedOn(state.field)
        val types = setOfNotNull(incoming.participant.pokemon.type1Id, incoming.participant.pokemon.type2Id)

        var hpLossRatio = 0.0
        if (team.hasStealthRock && !ignoresDamage) {
            val eff = typeChart.getMultiplier(
                moveTypeId = TYPE_ROCK,
                defenderType1Id = incoming.participant.pokemon.type1Id,
                defenderType2Id = incoming.participant.pokemon.type2Id,
            )
            hpLossRatio += (floor(incoming.maxHp * eff / 8.0).toInt().coerceAtLeast(1)).toDouble() / incoming.maxHp
        }
        if (team.spikesLayers > 0 && isGrounded && !ignoresDamage) {
            val divisor = when (team.spikesLayers) {
                1 -> 8
                2 -> 6
                else -> 4
            }
            hpLossRatio += (incoming.maxHp / divisor).coerceAtLeast(1).toDouble() / incoming.maxHp
        }

        var statusPenalty = 0.0
        if (team.toxicSpikesLayers > 0 && isGrounded && !hasBoots && TYPE_POISON !in types) {
            if (incoming.participant.statusCondition.isNullOrBlank()) {
                statusPenalty = if (ability == "ポイズンヒール") -0.10 else 0.14
            }
        }

        return (hpLossRatio * 0.65) + statusPenalty
    }

    private fun scoreMatchup(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        state: BattleState,
        attackerTeam: TeamState,
        defenderTeam: TeamState,
    ): Double {
        val bestOffense = attacker.moves
            .filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
            .maxOfOrNull { move ->
                val dmg = turnResolver.calculateDamage(
                    attacker = attacker,
                    defender = defender,
                    move = move,
                    field = state.field,
                    defenderTeam = defenderTeam,
                )
                val median = dmg.rolls[dmg.rolls.size / 2]
                (median.toDouble() / defender.maxHp.toDouble()).coerceAtMost(1.25)
            } ?: (typeChart.getMultiplier(
            moveTypeId = attacker.participant.pokemon.type1Id,
            defenderType1Id = defender.participant.pokemon.type1Id,
            defenderType2Id = defender.participant.pokemon.type2Id,
        ) * 0.25)

        val worstDefense = defender.moves
            .filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
            .maxOfOrNull { move ->
                val dmg = turnResolver.calculateDamage(
                    attacker = defender,
                    defender = attacker,
                    move = move,
                    field = state.field,
                    defenderTeam = attackerTeam,
                )
                val median = dmg.rolls[dmg.rolls.size / 2]
                (median.toDouble() / attacker.maxHp.toDouble()).coerceAtMost(1.25)
            } ?: (typeChart.getMultiplier(
            moveTypeId = defender.participant.pokemon.type1Id,
            defenderType1Id = attacker.participant.pokemon.type1Id,
            defenderType2Id = attacker.participant.pokemon.type2Id,
        ) * 0.25)

        val atkSpeed = attacker.computeEffectiveSpeed(state.field, attackerTeam)
        val defSpeed = defender.computeEffectiveSpeed(state.field, defenderTeam)
        val trickRoom = state.field.trickRoomTurns > 0
        val speedFactor = when {
            atkSpeed == defSpeed -> 0.0
            (if (trickRoom) atkSpeed < defSpeed else atkSpeed > defSpeed) -> 0.12
            else -> -0.12
        }

        return bestOffense - worstDefense + speedFactor + (attacker.hpRatio * 0.2)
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

    private companion object {
        const val TYPE_POISON = 400007
        const val TYPE_ROCK = 400012

        val HEAL_MOVES = setOf(
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり",
            "あさのひざし", "こうごうせい", "ねむる", "ミルクのみ", "タマゴうみ",
        )
        val SETUP_MOVES = setOf(
            "つるぎのまい", "わるだくみ", "りゅうのまい", "めいそう",
            "ビルドアップ", "てっぺき", "こうそくいどう", "からをやぶる",
            "ちょうのまい", "のろい", "はらだいこ", "コスモパワー",
        )
        val STATUS_INFLICT_MOVES = setOf(
            "おにび", "でんじは", "どくどく", "あくび", "きのこのほうし", "さいみんじゅつ", "ねむりごな",
        )
        val PROTECT_MOVES = setOf(
            "まもる", "みきり", "ニードルガード", "キングシールド", "トーチカ",
        )
    }
}