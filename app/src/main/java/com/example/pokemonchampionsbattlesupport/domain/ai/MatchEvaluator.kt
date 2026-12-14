package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleSide
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import kotlin.math.exp

data class EvaluationWeights(
    val winScore: Double = 1000.0,
    val aliveDiffWeight: Double = 120.0,
    val hpRatioDiffWeight: Double = 100.0,
    val activeMatchupWeight: Double = 35.0,
    val speedAdvantageBonus: Double = 10.0,
    val backlinePressureWeight: Double = 18.0,
    val selfPlayPriorWeight: Double = 25.0,
    val hazardWeight: Double = 22.0,
    val screenWeight: Double = 14.0,
    val tailwindWeight: Double = 16.0,
    val rankBoostWeight: Double = 9.0,
    val statusWeight: Double = 1.0,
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

        // 3. 現在の対面有利度（天候・フィールド・壁・トリル込み）
        val pActive = state.player.active
        val oActive = state.opponent.active
        val matchupScore = if (!pActive.isFainted && !oActive.isFainted) {
            val playerOffense = bestExpectedDamageRatio(pActive, oActive, state, state.opponent)
            val opponentOffense = bestExpectedDamageRatio(oActive, pActive, state, state.player)

            val pSpeed = pActive.computeEffectiveSpeed(state.field, state.player)
            val oSpeed = oActive.computeEffectiveSpeed(state.field, state.opponent)
            val trickRoom = state.field.trickRoomTurns > 0
            val speedBonus = when {
                pSpeed == oSpeed -> 0.0
                (if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed) -> weights.speedAdvantageBonus
                else -> -weights.speedAdvantageBonus
            }
            (playerOffense - opponentOffense) * weights.activeMatchupWeight + speedBonus
        } else {
            0.0
        }

        // 4. 裏ポケモン（確定控え＋選出予測した未登場枠）の詰め筋・圧力評価
        val backlineScore = evaluateBacklinePressure(state)

        // 5. 場づくり・サイクル要素（ステルスロック・壁・おいかぜ）
        val sideConditionScore = evaluateSideConditions(state)

        // 6. 状態異常・ねむけ（あくび）・しおづけ・バインド評価
        val statusScore = evaluateTeamStatuses(state)

        // 7. 場のポケモンの能力ランク変化（積み技・いかく・すてゼリフ）
        val rankScore = evaluateActiveRanks(pActive) - evaluateActiveRanks(oActive)

        // 8. 自己対戦勝率に基づく生存ポケモンの温存・撃破価値補正
        val selfPlayScore = evaluateSelfPlayPrior(state)

        return aliveScore +
                hpScore +
                matchupScore +
                backlineScore +
                sideConditionScore +
                statusScore +
                rankScore +
                selfPlayScore
    }

    private fun evaluateSideConditions(state: BattleState): Double {
        var score = 0.0

        // ステルスロック: 相手の控えが生きているほど価値が高い
        if (state.opponent.hasStealthRock) {
            val vulnerableBench = state.opponent.availableSwitchIndices()
                .map { state.opponent.team[it] }
                .count { p ->
                    p.participant.abilityName != "マジックガード" &&
                            !p.participant.itemName.orEmpty().contains("ブーツ")
                }
            score += weights.hazardWeight * (0.4 + 0.6 * vulnerableBench)
        }
        if (state.player.hasStealthRock) {
            val vulnerableBench = state.player.availableSwitchIndices()
                .map { state.player.team[it] }
                .count { p ->
                    p.participant.abilityName != "マジックガード" &&
                            !p.participant.itemName.orEmpty().contains("ブーツ")
                }
            score -= weights.hazardWeight * (0.4 + 0.6 * vulnerableBench)
        }

        // 壁（リフレクター / ひかりのかべ / オーロラベール）
        score += evaluateScreens(state.player) - evaluateScreens(state.opponent)

        // おいかぜ
        if (state.player.tailwindTurns > 0) {
            score += weights.tailwindWeight * (0.5 + 0.15 * state.player.tailwindTurns.coerceAtMost(4))
        }
        if (state.opponent.tailwindTurns > 0) {
            score -= weights.tailwindWeight * (0.5 + 0.15 * state.opponent.tailwindTurns.coerceAtMost(4))
        }

        return score
    }

    private fun evaluateScreens(team: TeamState): Double {
        var total = 0.0
        val physTurns = maxOf(team.reflectTurns, team.auroraVeilTurns)
        val specTurns = maxOf(team.lightScreenTurns, team.auroraVeilTurns)
        if (physTurns > 0) {
            total += weights.screenWeight * (0.5 + 0.1 * physTurns.coerceAtMost(5))
        }
        if (specTurns > 0) {
            total += weights.screenWeight * (0.5 + 0.1 * specTurns.coerceAtMost(5))
        }
        return total
    }

    private fun evaluateTeamStatuses(state: BattleState): Double {
        var score = 0.0
        for (ally in state.player.team) {
            if (ally.isFainted) continue
            val isActive = ally === state.player.active
            score -= evaluateNegativeStatusPenalty(ally, isActive)
        }
        for (enemy in state.opponent.team) {
            if (enemy.isFainted) continue
            val isActive = enemy === state.opponent.active
            val presence = if (enemy.isRevealedInMatch) 1.0 else enemy.presenceProbability.coerceIn(0.2, 1.0)
            score += evaluateNegativeStatusPenalty(enemy, isActive) * presence
        }
        return score * weights.statusWeight
    }

    private fun evaluateNegativeStatusPenalty(pokemon: BattlePokemonState, isActive: Boolean): Double {
        val ability = pokemon.participant.abilityName.orEmpty()
        val cond = pokemon.participant.statusCondition.orEmpty()
        val stats = pokemon.participant.actualStats
        val isPhysicalAttacker = stats.attack >= stats.spAttack
        var penalty = 0.0

        when {
            cond == "ねむり" || pokemon.hasStatus(STATUS_SLEEP) -> penalty += 38.0
            cond == "こおり" || pokemon.hasStatus(STATUS_FREEZE) -> penalty += 36.0
            cond == "まひ" || pokemon.participant.effectivelyParalyzed || pokemon.hasStatus(STATUS_PARALYSIS) -> {
                penalty += if (ability == "はやあし") 4.0 else 24.0
            }
            cond == "やけど" || pokemon.participant.effectivelyBurned || pokemon.hasStatus(STATUS_BURN) -> {
                penalty += when {
                    ability == "こんじょう" -> -8.0
                    isPhysicalAttacker -> 28.0
                    else -> 12.0
                }
            }
            cond == "もうどく" || pokemon.hasStatus(STATUS_BAD_POISON) -> {
                penalty += if (ability == "ポイズンヒール") -18.0 else 22.0
            }
            cond == "どく" || pokemon.hasStatus(STATUS_POISON) -> {
                penalty += if (ability == "ポイズンヒール") -18.0 else 16.0
            }
        }

        // 場にいる間だけ有効なサイクル妨害状態（あくび・しおづけ・バインド）
        if (isActive) {
            if (pokemon.hasStatus(STATUS_DROWSY)) penalty += 22.0
            if (pokemon.hasStatus(STATUS_SALT_CURE)) penalty += 16.0
            if (pokemon.hasStatus(STATUS_BIND)) penalty += 10.0
        }

        return penalty * (0.45 + 0.55 * pokemon.hpRatio)
    }

    private fun evaluateActiveRanks(pokemon: BattlePokemonState): Double {
        if (pokemon.isFainted) return 0.0
        val p = pokemon.participant
        val isPhys = p.actualStats.attack >= p.actualStats.spAttack
        val mainOffRank = if (isPhys) p.attackRank else p.spAttackRank
        val subOffRank = if (isPhys) p.spAttackRank else p.attackRank

        val weightedRankSum =
            mainOffRank * 1.15 +
                    subOffRank * 0.25 +
                    p.defenseRank * 0.85 +
                    p.spDefenseRank * 0.85 +
                    p.speedRank * 1.10

        return (weightedRankSum * weights.rankBoostWeight * (0.35 + 0.65 * pokemon.hpRatio))
            .coerceIn(-65.0, 65.0)
    }

    private fun evaluateSelfPlayPrior(state: BattleState): Double {
        if (weights.selfPlayPriorWeight == 0.0) return 0.0

        var total = 0.0
        for (ally in state.player.team) {
            if (ally.isFainted) continue
            val delta = calcSelfPlayDelta(ally.participant.pokemon.pokemonId)
            val bonus = (delta * weights.selfPlayPriorWeight)
                .coerceIn(-SELF_PLAY_MAX_PER_POKEMON, SELF_PLAY_MAX_PER_POKEMON)
            total += bonus * ally.hpRatio
        }

        for (enemy in state.opponent.team) {
            if (enemy.isFainted) continue
            val presence = if (enemy.isRevealedInMatch) 1.0 else enemy.presenceProbability.coerceIn(0.2, 1.0)
            val delta = calcSelfPlayDelta(enemy.participant.pokemon.pokemonId)
            val bonus = (delta * weights.selfPlayPriorWeight)
                .coerceIn(-SELF_PLAY_MAX_PER_POKEMON, SELF_PLAY_MAX_PER_POKEMON)
            total -= bonus * enemy.hpRatio * presence
        }

        return total
    }

    private fun calcSelfPlayDelta(pokemonId: Int): Double {
        val winRate = MetaPriorRegistry.getSelfPlayWinRate(
            pokemonId = pokemonId,
            minGames = SELF_PLAY_MIN_GAMES,
        ) ?: return 0.0
        return winRate - 0.5
    }

    private fun evaluateBacklinePressure(state: BattleState): Double {
        val pActive = state.player.active
        val oActive = state.opponent.active
        var total = 0.0

        // 自分の場のポケモン vs 相手の控え（予測裏ポケモンは presenceProbability で重み付け）
        if (!pActive.isFainted) {
            val oppBackline = state.opponent.availableSwitchIndices().map { state.opponent.team[it] }
            if (oppBackline.isNotEmpty()) {
                var weightedSum = 0.0
                var weightTotal = 0.0
                for (oppBench in oppBackline) {
                    val w = if (oppBench.isRevealedInMatch) 1.0 else oppBench.presenceProbability.coerceIn(0.2, 1.0)
                    val pOff = bestExpectedDamageRatio(pActive, oppBench, state, state.opponent)
                    val oOff = bestExpectedDamageRatio(oppBench, pActive, state, state.player)
                    weightedSum += (pOff - oOff) * w
                    weightTotal += w
                }
                if (weightTotal > 0.0) {
                    total += (weightedSum / weightTotal) * weights.backlinePressureWeight
                }
            }
        }

        // 相手の場のポケモン vs 自分の控え（受け出し先の安定度）
        if (!oActive.isFainted) {
            val playerBackline = state.player.availableSwitchIndices().map { state.player.team[it] }
            if (playerBackline.isNotEmpty()) {
                val bestCheck = playerBackline.maxOf { pBench ->
                    val pOff = bestExpectedDamageRatio(pBench, oActive, state, state.opponent)
                    val oOff = bestExpectedDamageRatio(oActive, pBench, state, state.player)
                    pOff - oOff
                }
                total += bestCheck * (weights.backlinePressureWeight * 0.5)
            }
        }

        return total
    }

    private fun bestExpectedDamageRatio(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        state: BattleState,
        defenderTeam: TeamState,
    ): Double {
        val attackMoves = attacker.moves.filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
        if (attackMoves.isEmpty()) return 0.0
        return attackMoves.maxOf { move ->
            val dmg = turnResolver.calculateDamage(
                attacker = attacker,
                defender = defender,
                move = move,
                field = state.field,
                defenderTeam = defenderTeam,
            )
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            ((median.toDouble() / defender.maxHp.toDouble()) * acc).coerceAtMost(1.0)
        }
    }

    companion object {
        // 残数1体差(+220)が約80%になるスケール係数
        private const val WIN_RATE_SIGMOID_K = 160.0
        private const val TERMINAL_SCORE_THRESHOLD = 900.0
        private const val SELF_PLAY_MIN_GAMES = 50
        private const val SELF_PLAY_MAX_PER_POKEMON = 6.0

        private const val STATUS_POISON = 300001
        private const val STATUS_BAD_POISON = 300002
        private const val STATUS_PARALYSIS = 300003
        private const val STATUS_BURN = 300004
        private const val STATUS_SLEEP = 300005
        private const val STATUS_FREEZE = 300006
        private const val STATUS_BIND = 300035
        private const val STATUS_SALT_CURE = 300037
        private const val STATUS_DROWSY = 300071

        /**
         * 盤面評価値（score）を推定勝率（0.0 〜 1.0）へ変換する。
         */
        fun scoreToWinRate(score: Double): Double {
            if (score >= TERMINAL_SCORE_THRESHOLD) return 1.0
            if (score <= -TERMINAL_SCORE_THRESHOLD) return 0.0
            return (1.0 / (1.0 + exp(-score / WIN_RATE_SIGMOID_K))).coerceIn(0.0, 1.0)
        }
    }
}