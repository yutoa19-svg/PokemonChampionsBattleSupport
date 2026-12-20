package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleWeather
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleSide
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import kotlin.math.ceil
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
    val noAnswerPenaltyWeight: Double = 54.0,
    val soleStopperWeight: Double = 28.0,
    val sweepPotentialWeight: Double = 30.0,
    val switchInSafetyWeight: Double = 24.0,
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

        // 3. 現在の対面有利度（天候・フィールド・壁・トリル・タスキ/マルスケ/ばけのかわ込み）
        val pActive = state.player.active
        val oActive = state.opponent.active
        val activePlayerProfile: PairOffenseProfile?
        val activeOpponentProfile: PairOffenseProfile?
        val matchupScore = if (!pActive.isFainted && !oActive.isFainted) {
            val pProf = computeOffenseProfile(pActive, oActive, state, state.opponent)
            val oProf = computeOffenseProfile(oActive, pActive, state, state.player)
            activePlayerProfile = pProf
            activeOpponentProfile = oProf

            val playerOffense = pProf.bestDamageRatio.coerceAtMost(1.0)
            val opponentOffense = oProf.bestDamageRatio.coerceAtMost(1.0)

            val pSpeed = pActive.computeEffectiveSpeed(state.field, state.player)
            val oSpeed = oActive.computeEffectiveSpeed(state.field, state.opponent)
            val trickRoom = state.field.trickRoomTurns > 0
            val speedBonus = when {
                pSpeed == oSpeed -> 0.0
                (if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed) -> weights.speedAdvantageBonus
                else -> -weights.speedAdvantageBonus
            }
            val effectivePlayerOff = playerOffense.coerceAtMost(oActive.hpRatio * 1.15)
            val effectiveOppOff = opponentOffense.coerceAtMost(pActive.hpRatio * 1.15)

            val playerFaster = if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed
            val oppFaster = if (trickRoom) oSpeed < pSpeed else oSpeed > pSpeed
            val speedTie = pSpeed == oSpeed

            // タスキ・がんじょう・ばけのかわによる1撃耐えを対面リーサル判定にも反映
            val playerCanKo = isOneHitLethal(
                attacker = pActive,
                defender = oActive,
                startHp = oActive.hpRatio,
                isFullHpAtStart = oActive.hpRatio >= 0.999,
                rawDmg = pProf.bestDamageRatio,
                hazardStrippedFullHp = false,
            )
            val oppCanKo = isOneHitLethal(
                attacker = oActive,
                defender = pActive,
                startHp = pActive.hpRatio,
                isFullHpAtStart = pActive.hpRatio >= 0.999,
                rawDmg = oProf.bestDamageRatio,
                hazardStrippedFullHp = false,
            )
            val playerPrioKo = isOneHitLethal(
                attacker = pActive,
                defender = oActive,
                startHp = oActive.hpRatio,
                isFullHpAtStart = oActive.hpRatio >= 0.999,
                rawDmg = pProf.priorityDamageRatio,
                hazardStrippedFullHp = false,
            )
            val oppPrioKo = isOneHitLethal(
                attacker = oActive,
                defender = pActive,
                startHp = pActive.hpRatio,
                isFullHpAtStart = pActive.hpRatio >= 0.999,
                rawDmg = oProf.priorityDamageRatio,
                hazardStrippedFullHp = false,
            )

            val lethalDelta = when {
                oppPrioKo && !playerPrioKo -> -44.0
                playerPrioKo && !oppPrioKo -> 34.0
                oppCanKo && oppFaster -> -44.0
                oppCanKo && speedTie -> -30.0
                playerCanKo && playerFaster -> 34.0
                playerCanKo && !oppCanKo && opponentOffense < pActive.hpRatio * 0.50 -> 24.0
                opponentOffense >= pActive.hpRatio * 0.65 && (oppFaster || speedTie) && !playerCanKo -> -18.0
                else -> 0.0
            }

            (effectivePlayerOff - effectiveOppOff) * weights.activeMatchupWeight + speedBonus + lethalDelta
        } else {
            activePlayerProfile = null
            activeOpponentProfile = null
            0.0
        }

        // 4. 3x3 役割・ストッパー温存・後出し性能・回答ゼロ（詰み）・全抜き評価（対面プロファイルを再利用）
        val backlineScore = evaluateRoleAndStopperMatrix(state, activePlayerProfile, activeOpponentProfile)

        // 5. 場づくり・サイクル要素（ステルスロック・壁・おいかぜ）
        val sideConditionScore = evaluateSideConditions(state)

        // 6. 状態異常・ねむけ（あくび）・しおづけ・バインド評価
        val statusScore = evaluateTeamStatuses(state)

        // 7. 場のポケモンの能力ランク変化（積み技・いかく・すてゼリフ）
        val rankScore = evaluateActiveRanks(pActive) - evaluateActiveRanks(oActive)

        // 7b. みがわり・ちょうはつ・アンコールによる行動保証・即負け回避・縛り評価
        val controlScore = evaluateActiveControl(state)

        // 8. 自己対戦勝率に基づく生存ポケモンの温存・撃破価値補正
        val selfPlayScore = evaluateSelfPlayPrior(state)

        return aliveScore +
                hpScore +
                matchupScore +
                backlineScore +
                sideConditionScore +
                statusScore +
                rankScore +
                controlScore +
                selfPlayScore
    }

    private fun evaluateSideConditions(state: BattleState): Double {
        var score = 0.0

        // 設置技（ステルスロック・まきびし・どくびし）＋ ほえる/ふきとばし/あくびとの削りシナジー
        score += evaluateHazardPressure(
            defendingTeam = state.opponent,
            attackingTeam = state.player,
            usePresenceWeight = true,
        )
        score -= evaluateHazardPressure(
            defendingTeam = state.player,
            attackingTeam = state.opponent,
            usePresenceWeight = false,
        )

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

    private fun estimateSingleEntryHazardChip(
        pokemon: BattlePokemonState,
        team: TeamState,
    ): Double {
        val ability = pokemon.participant.abilityName.orEmpty()
        val item = pokemon.participant.itemName.orEmpty()
        if (ability == "マジックガード" || item.contains("ブーツ")) return 0.0
        val t1 = pokemon.participant.pokemon.type1Id
        val t2 = pokemon.participant.pokemon.type2Id
        val grounded = t1 != TYPE_FLYING && t2 != TYPE_FLYING && ability != "ふゆう" && !item.contains("ふうせん")

        var chip = 0.0
        if (team.hasStealthRock) {
            val rockEff = turnResolver.getTypeMultiplier(TYPE_ROCK, t1, t2)
            chip += 0.125 * rockEff
        }
        if (team.spikesLayers > 0 && grounded) {
            chip += when (team.spikesLayers) {
                1 -> 0.125
                2 -> 1.0 / 6.0
                else -> 0.25
            }
        }
        return chip.coerceAtMost(0.75)
    }

    private fun evaluateHazardPressure(
        defendingTeam: TeamState,
        attackingTeam: TeamState,
        usePresenceWeight: Boolean,
    ): Double {
        if (!defendingTeam.hasStealthRock && defendingTeam.spikesLayers <= 0 && defendingTeam.toxicSpikesLayers <= 0) {
            return 0.0
        }

        val bench = defendingTeam.availableSwitchIndices().map { defendingTeam.team[it] }
        var score = 0.0
        var totalBenchChip = 0.0
        var benchWeightSum = 0.0

        // 相手の控えにいる接地どくタイプ（どくびし回収要因）の有無
        val hasToxicAbsorber = bench.any { p ->
            val t1 = p.participant.pokemon.type1Id
            val t2 = p.participant.pokemon.type2Id
            val ab = p.participant.abilityName.orEmpty()
            val it = p.participant.itemName.orEmpty()
            val grounded = t1 != TYPE_FLYING && t2 != TYPE_FLYING && ab != "ふゆう" && !it.contains("ふうせん")
            grounded && (t1 == TYPE_POISON || t2 == TYPE_POISON)
        }

        for (p in bench) {
            val w = if (usePresenceWeight && !p.isRevealedInMatch) p.presenceProbability.coerceIn(0.25, 1.0) else 1.0
            val chip = estimateSingleEntryHazardChip(p, defendingTeam)
            if (chip > 0.0) {
                // サイクル制限圧(基礎) + 実着地ダメージ(岩2倍/4倍・まきびし反映)
                val sashBreakBonus = if (
                    p.hpRatio >= 0.99 &&
                    (p.participant.itemName.orEmpty().contains("タスキ") ||
                        p.participant.abilityName in setOf("マルチスケイル", "ファントムガード", "がんじょう"))
                ) 0.30 else 0.0
                score += weights.hazardWeight * (0.30 + chip * 3.2 + sashBreakBonus) * w
                totalBenchChip += chip * w
                benchWeightSum += w
            }

            if (defendingTeam.toxicSpikesLayers > 0) {
                val t1 = p.participant.pokemon.type1Id
                val t2 = p.participant.pokemon.type2Id
                val ab = p.participant.abilityName.orEmpty()
                val it = p.participant.itemName.orEmpty()
                val grounded = t1 != TYPE_FLYING && t2 != TYPE_FLYING && ab != "ふゆう" && !it.contains("ふうせん")
                val vulnerableToxic = grounded &&
                    t1 != TYPE_POISON && t2 != TYPE_POISON &&
                    t1 != TYPE_STEEL && t2 != TYPE_STEEL &&
                    ab != "マジックガード" && ab != "めんえき" &&
                    !it.contains("ブーツ") &&
                    p.participant.statusCondition.isNullOrBlank()
                if (vulnerableToxic) {
                    val absorbMult = if (hasToxicAbsorber) 0.5 else 1.0
                    score += weights.hazardWeight * (0.28 * defendingTeam.toxicSpikesLayers.coerceAtMost(2)) * absorbMult * w
                }
            }
        }

        // 設置技があるだけで場に出ている相手の交代自由度を奪う基礎圧
        if (bench.isNotEmpty() && defendingTeam.hasStealthRock) {
            score += weights.hazardWeight * 0.25
        }

        // 設置技 × 強制交代（ほえる/ふきとばし/ドラゴンテール/ともえなげ/あくび）の削りシナジー
        if (totalBenchChip > 0.0 && benchWeightSum > 0.0) {
            val aliveAttackers = attackingTeam.team.filter { !it.isFainted }
            val hasPhazerOrYawn = aliveAttackers.any { m ->
                m.moves.any { it.moveName in PHAZE_OR_FORCE_SWITCH_MOVES }
            }
            if (hasPhazerOrYawn) {
                val hasSweeperInBack = aliveAttackers.any { m ->
                    val st = m.participant.actualStats
                    maxOf(st.attack, st.spAttack) >= 150 && st.speed >= 120 ||
                        m.moves.any { it.moveName in SETUP_THREAT_MOVES }
                }
                val sweeperMult = if (hasSweeperInBack) 1.25 else 1.0
                score += (totalBenchChip * weights.hazardWeight * 1.45 * sweeperMult).coerceAtMost(32.0)
            }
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
            score -= evaluateNegativeStatusPenalty(
                pokemon = ally,
                ownTeam = state.player,
                opposingActive = state.opponent.active,
                state = state,
                isActive = isActive,
            )
        }
        for (enemy in state.opponent.team) {
            if (enemy.isFainted) continue
            val isActive = enemy === state.opponent.active
            val presence = if (enemy.isRevealedInMatch) 1.0 else enemy.presenceProbability.coerceIn(0.2, 1.0)
            score += evaluateNegativeStatusPenalty(
                pokemon = enemy,
                ownTeam = state.opponent,
                opposingActive = state.player.active,
                state = state,
                isActive = isActive,
            ) * presence
        }
        return score * weights.statusWeight
    }

    private fun evaluateNegativeStatusPenalty(
        pokemon: BattlePokemonState,
        ownTeam: TeamState,
        opposingActive: BattlePokemonState,
        state: BattleState,
        isActive: Boolean,
    ): Double {
        val ability = pokemon.participant.abilityName.orEmpty()
        val cond = pokemon.participant.statusCondition.orEmpty()
        val stats = pokemon.participant.actualStats
        val physMoves = pokemon.moves.count { (it.power ?: 0) > 0 && it.category.contains("物理") }
        val specMoves = pokemon.moves.count { (it.power ?: 0) > 0 && it.category.contains("特殊") }
        val isPhysicalAttacker = stats.attack >= stats.spAttack || (physMoves > 0 && physMoves >= specMoves)
        var penalty = 0.0

        when {
            cond == "ねむり" || pokemon.hasStatus(STATUS_SLEEP) -> penalty += 42.0
            cond == "こおり" || pokemon.hasStatus(STATUS_FREEZE) -> penalty += 38.0
            cond == "まひ" || pokemon.participant.effectivelyParalyzed || pokemon.hasStatus(STATUS_PARALYSIS) -> {
                if (ability == "はやあし") {
                    penalty += 4.0
                } else {
                    var paraPen = 24.0
                    // 高速個体ほど素早さ半減の影響が大きい
                    if (pokemon.participant.pokemon.baseSpe >= 85 || stats.speed >= 130) {
                        paraPen += 9.0
                    }
                    // 対面で素早さ順が逆転している場合は追加価値
                    if (isActive && !opposingActive.isFainted && state.field.trickRoomTurns <= 0) {
                        val oppTeam = if (ownTeam === state.player) state.opponent else state.player
                        val curSpe = pokemon.computeEffectiveSpeed(state.field, ownTeam)
                        val oppSpe = opposingActive.computeEffectiveSpeed(state.field, oppTeam)
                        if (curSpe < oppSpe && curSpe * 2 > oppSpe) {
                            paraPen += 11.0
                        }
                    }
                    penalty += paraPen
                }
            }
            cond == "やけど" || pokemon.participant.effectivelyBurned || pokemon.hasStatus(STATUS_BURN) -> {
                penalty += when {
                    ability == "こんじょう" -> -8.0
                    isPhysicalAttacker -> 38.0
                    else -> 13.0
                }
            }
            cond == "もうどく" || pokemon.hasStatus(STATUS_BAD_POISON) -> {
                penalty += if (ability == "ポイズンヒール") -18.0 else 25.0
            }
            cond == "どく" || pokemon.hasStatus(STATUS_POISON) -> {
                penalty += if (ability == "ポイズンヒール") -18.0 else 17.0
            }
        }

        // 場にいる間だけ有効なサイクル妨害状態（あくび・しおづけ・バインド）
        if (isActive) {
            if (pokemon.hasStatus(STATUS_DROWSY)) {
                val bench = ownTeam.availableSwitchIndices().map { ownTeam.team[it] }
                if (bench.isEmpty()) {
                    // 交代先なし：ねむり確定に近い強い居座りリスク
                    penalty += 36.0
                } else {
                    // 居座り＝眠り・起点化リスク ／ 交代＝設置技削り＋無償行動献上の二択圧
                    val avgSwitchChip = bench.map { estimateSingleEntryHazardChip(it, ownTeam) }.average()
                    val hazardTax = (avgSwitchChip * 60.0).coerceAtMost(18.0)
                    val oppHasSetupOrSub = !opposingActive.isFainted && opposingActive.moves.any {
                        it.moveName in SETUP_THREAT_MOVES || it.moveName == "みがわり"
                    }
                    penalty += 25.0 + hazardTax + (if (oppHasSetupOrSub) 8.0 else 0.0)
                }
            }
            if (pokemon.hasStatus(STATUS_SALT_CURE)) penalty += 16.0
            if (pokemon.hasStatus(STATUS_BIND)) penalty += 10.0
        }

        return penalty * (0.45 + 0.55 * pokemon.hpRatio)
    }

    private fun evaluateActiveControl(state: BattleState): Double {
        val pActive = state.player.active
        val oActive = state.opponent.active
        var score = 0.0

        // 1. みがわり残存価値（HP25%消費=-25点を上回る行動保証・変化技無効・様子見アド）
        if (!pActive.isFainted && pActive.substituteHp > 0) {
            score += evaluateSubstituteValue(pActive, oActive)
        }
        if (!oActive.isFainted && oActive.substituteHp > 0) {
            score -= evaluateSubstituteValue(oActive, pActive)
        }

        // 2. ちょうはつ（積み・回復・設置・あくび封じによる即負け回避）
        if (!oActive.isFainted && oActive.tauntTurns > 0) {
            score += evaluateTauntValue(oActive)
        }
        if (!pActive.isFainted && pActive.tauntTurns > 0) {
            score -= evaluateTauntValue(pActive)
        }

        // 3. アンコール（変化技・無効/低打点技への拘束による起点化・無償ターン創出）
        if (!oActive.isFainted && oActive.encoreTurns > 0) {
            score += evaluateEncoreValue(oActive, pActive, state, state.player)
        }
        if (!pActive.isFainted && pActive.encoreTurns > 0) {
            score -= evaluateEncoreValue(pActive, oActive, state, state.opponent)
        }

        return score
    }

    private fun evaluateSubstituteValue(
        holder: BattlePokemonState,
        opponent: BattlePokemonState,
    ): Double {
        var value = 34.0
        val oppHasStatusThreat = !opponent.isFainted && opponent.moves.any {
            it.moveName in STATUS_DISRUPTION_MOVES
        }
        if (oppHasStatusThreat) value += 8.0
        val holderHasSetupOrBaton = holder.moves.any {
            it.moveName in SETUP_THREAT_MOVES || it.moveName == "バトンタッチ"
        }
        if (holderHasSetupOrBaton) value += 6.0

        val oppPiercesSub = !opponent.isFainted && (
            opponent.participant.abilityName == "すりぬけ" ||
                opponent.moves.any { it.moveName in SOUND_PIERCE_MOVES }
            )
        if (oppPiercesSub) value *= 0.55
        return value
    }

    private fun evaluateTauntValue(taunted: BattlePokemonState): Double {
        val statusMoves = taunted.moves.filter { (it.power ?: 0) <= 0 || it.category.contains("変化") }
        if (statusMoves.isEmpty()) return 6.0
        val hasHighImpactStatus = statusMoves.any {
            it.moveName in SETUP_THREAT_MOVES ||
                it.moveName in RECOVERY_THREAT_MOVES ||
                it.moveName in HAZARD_OR_DISRUPT_THREAT_MOVES
        }
        return (10.0 + statusMoves.size.coerceAtMost(3) * 5.0 + if (hasHighImpactStatus) 12.0 else 0.0)
            .coerceAtMost(36.0)
    }

    private fun evaluateEncoreValue(
        encored: BattlePokemonState,
        opposingActive: BattlePokemonState,
        state: BattleState,
        opposingTeam: TeamState,
    ): Double {
        val lockedMove = encored.encoreMoveId?.let { id -> encored.moves.firstOrNull { it.moveId == id } }
            ?: return 14.0
        val isStatus = (lockedMove.power ?: 0) <= 0 || lockedMove.category.contains("変化")
        if (isStatus) {
            return 34.0
        }
        if (!opposingActive.isFainted) {
            val dmg = turnResolver.calculateDamage(
                attacker = encored,
                defender = opposingActive,
                move = lockedMove,
                field = state.field,
                defenderTeam = opposingTeam,
            )
            val ratio = dmg.rolls[dmg.rolls.size / 2].toDouble() / opposingActive.maxHp.coerceAtLeast(1)
            if (ratio <= 0.01) return 38.0
            if (ratio < 0.25) return 24.0
        }
        return 12.0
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

    private data class PairOffenseProfile(
        val bestDamageRatio: Double,
        val priorityDamageRatio: Double,
        val hasRecovery: Boolean,
        val hasSetupMove: Boolean,
    )

    private data class HitSimState(
        val hp: Double,
        val isFullHp: Boolean,
        val disguiseIntact: Boolean,
    )

    private fun computeOffenseProfile(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        state: BattleState,
        defenderTeam: TeamState,
    ): PairOffenseProfile {
        var bestDmg = 0.0
        var bestPrioDmg = 0.0
        var hasRecovery = false
        var hasSetup = false
        val defMaxHp = defender.maxHp.coerceAtLeast(1).toDouble()

        for (move in attacker.moves) {
            val moveName = move.moveName
            if (moveName in RECOVERY_THREAT_MOVES) hasRecovery = true
            if (moveName in SETUP_THREAT_MOVES) hasSetup = true
            if ((move.power ?: 0) <= 0 || move.category.contains("変化")) continue

            val dmg = turnResolver.calculateDamage(
                attacker = attacker,
                defender = defender,
                move = move,
                field = state.field,
                defenderTeam = defenderTeam,
            )
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            val needsSolarCharge = (moveName == "ソーラービーム" || moveName == "ソーラーブレード") &&
                state.field.weather != BattleWeather.SUN &&
                attacker.participant.abilityName != "メガソーラー" &&
                attacker.chargingMoveId != move.moveId &&
                !attacker.participant.itemName.orEmpty().contains("パワフルハーブ")
            val chargeFactor = if (needsSolarCharge) 0.5 else 1.0
            val ratio = ((median.toDouble() / defMaxHp) * acc * chargeFactor).coerceAtMost(1.50)
            if (ratio > bestDmg) bestDmg = ratio
            if (move.priority > 0 && ratio > bestPrioDmg) bestPrioDmg = ratio
        }
        return PairOffenseProfile(bestDmg, bestPrioDmg, hasRecovery, hasSetup)
    }

    private fun ignoresDefenseAbility(attacker: BattlePokemonState): Boolean {
        val ab = attacker.participant.abilityName.orEmpty()
        return ab == "かたやぶり" || ab == "テラボルテージ" || ab == "ターボブレイズ"
    }

    private fun hasIntactDisguise(attacker: BattlePokemonState, defender: BattlePokemonState): Boolean {
        if (ignoresDefenseAbility(attacker)) return false
        if (defender.participant.abilityName != "ばけのかわ") return false
        return !(defender.disguiseBroken)
    }

    private fun hasMultiscaleLike(attacker: BattlePokemonState, defender: BattlePokemonState): Boolean {
        if (ignoresDefenseAbility(attacker) || defender.substituteHp > 0) return false
        val ab = defender.participant.abilityName.orEmpty()
        return ab == "マルチスケイル" || ab == "ファントムガード"
    }

    private fun hasSashOrSturdy(attacker: BattlePokemonState, defender: BattlePokemonState): Boolean {
        val item = defender.participant.itemName.orEmpty()
        if (item.contains("タスキ")) return true
        return defender.participant.abilityName == "がんじょう" && !ignoresDefenseAbility(attacker)
    }

    private fun isIncapacitatedStatus(pokemon: BattlePokemonState): Boolean {
        val cond = pokemon.participant.statusCondition
        return cond == "ねむり" || cond == "こおり" ||
            pokemon.hasStatus(STATUS_SLEEP) || pokemon.hasStatus(STATUS_FREEZE)
    }

    /**
     * 1回の被弾をシミュレート（ばけのかわ → マルチスケイル/ファントムガード → タスキ/がんじょう）。
     * TurnResolver が満タン時マルチスケイル半減を既に適用済みかどうかを補正して2発目以降を正確に扱う。
     */
    private fun simulateSingleHit(
        cur: HitSimState,
        rawDmg: Double,
        normalDmg: Double,
        hasMultiscale: Boolean,
        hasSashOrSturdy: Boolean,
    ): HitSimState {
        if (cur.hp <= 0.005 || rawDmg <= 0.005) return cur
        if (cur.disguiseIntact) {
            return HitSimState(
                hp = (cur.hp - 0.125).coerceAtLeast(0.01),
                isFullHp = false,
                disguiseIntact = false,
            )
        }
        val hitDmg = if (hasMultiscale && cur.isFullHp) normalDmg * 0.5 else normalDmg
        var nextHp = cur.hp - hitDmg
        if (nextHp <= 0.0 && hasSashOrSturdy && cur.isFullHp) {
            nextHp = 0.01
        }
        return HitSimState(
            hp = nextHp.coerceAtLeast(0.0),
            isFullHp = false,
            disguiseIntact = false,
        )
    }

    private fun resolveNormalDamage(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        rawDmg: Double,
    ): Double {
        val rawAlreadyHalved = RESOLVER_HAS_MULTISCALE &&
            defender.hpRatio >= 0.999 &&
            hasMultiscaleLike(attacker, defender)
        return if (rawAlreadyHalved) (rawDmg * 2.0).coerceAtMost(2.5) else rawDmg
    }

    private fun isOneHitLethal(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        startHp: Double,
        isFullHpAtStart: Boolean,
        rawDmg: Double,
        hazardStrippedFullHp: Boolean,
    ): Boolean {
        if (rawDmg <= 0.01 || startHp <= 0.005) return false
        val normalDmg = resolveNormalDamage(attacker, defender, rawDmg)
        val after = simulateSingleHit(
            cur = HitSimState(
                hp = startHp,
                isFullHp = isFullHpAtStart && !hazardStrippedFullHp,
                disguiseIntact = hasIntactDisguise(attacker, defender),
            ),
            rawDmg = rawDmg,
            normalDmg = normalDmg,
            hasMultiscale = hasMultiscaleLike(attacker, defender),
            hasSashOrSturdy = hasSashOrSturdy(attacker, defender),
        )
        return after.hp <= 0.005
    }

    private fun simulateHitsToKo(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        startState: HitSimState,
        rawDmg: Double,
        defenderHasRecovery: Boolean,
        defenderAsleep: Boolean,
    ): Int {
        if (startState.hp <= 0.005) return 0
        if (rawDmg <= 0.01) return 8

        val normalDmg = resolveNormalDamage(attacker, defender, rawDmg)
        val multi = hasMultiscaleLike(attacker, defender)
        val sash = hasSashOrSturdy(attacker, defender)

        var sim = startState
        var hits = 0
        while (hits < 7 && sim.hp > 0.005) {
            sim = simulateSingleHit(sim, rawDmg, normalDmg, multi, sash)
            hits++
        }
        if (sim.hp > 0.005) hits = 8

        if (defenderHasRecovery && !defenderAsleep && hits >= 2 && normalDmg < 0.44 && startState.hp >= 0.48) {
            hits = (hits + 3).coerceAtMost(8)
        }
        return hits
    }

    /**
     * 指定された開始HP状態（対面または後出し1発被弾後）からの1対1勝敗スコア（0.0〜1.0）を算出する。
     */
    private fun scoreDuelFromStates(
        ally: BattlePokemonState,
        enemy: BattlePokemonState,
        allyStart: HitSimState,
        enemyStart: HitSimState,
        pProf: PairOffenseProfile,
        oProf: PairOffenseProfile,
        state: BattleState,
        allyFaster: Boolean,
        speedTie: Boolean,
    ): Double {
        if (allyStart.hp <= 0.005) return 0.02
        if (enemyStart.hp <= 0.005) return 0.98

        // 先制技で1発リーサル（タスキ・ばけのかわ・マルスケ考慮）
        val pPrioKills = pProf.priorityDamageRatio > 0.01 &&
            simulateSingleHit(
                cur = enemyStart,
                rawDmg = pProf.priorityDamageRatio,
                normalDmg = resolveNormalDamage(ally, enemy, pProf.priorityDamageRatio),
                hasMultiscale = hasMultiscaleLike(ally, enemy),
                hasSashOrSturdy = hasSashOrSturdy(ally, enemy),
            ).hp <= 0.005
        val oPrioKills = oProf.priorityDamageRatio > 0.01 &&
            simulateSingleHit(
                cur = allyStart,
                rawDmg = oProf.priorityDamageRatio,
                normalDmg = resolveNormalDamage(enemy, ally, oProf.priorityDamageRatio),
                hasMultiscale = hasMultiscaleLike(enemy, ally),
                hasSashOrSturdy = hasSashOrSturdy(enemy, ally),
            ).hp <= 0.005

        if (pPrioKills && !oPrioKills) return 0.94
        if (oPrioKills && !pPrioKills) return 0.06

        val pAsleep = isIncapacitatedStatus(ally)
        val oAsleep = isIncapacitatedStatus(enemy)

        var hitsToKoEnemy = simulateHitsToKo(
            attacker = ally,
            defender = enemy,
            startState = enemyStart,
            rawDmg = pProf.bestDamageRatio,
            defenderHasRecovery = oProf.hasRecovery,
            defenderAsleep = oAsleep,
        )
        var hitsToKoAlly = simulateHitsToKo(
            attacker = enemy,
            defender = ally,
            startState = allyStart,
            rawDmg = oProf.bestDamageRatio,
            defenderHasRecovery = pProf.hasRecovery,
            defenderAsleep = pAsleep,
        )
        if (pAsleep) hitsToKoEnemy = (hitsToKoEnemy + 2).coerceAtMost(8)
        if (oAsleep) hitsToKoAlly = (hitsToKoAlly + 2).coerceAtMost(8)

        val pNormalDmg = resolveNormalDamage(ally, enemy, pProf.bestDamageRatio)
        val oNormalDmg = resolveNormalDamage(enemy, ally, oProf.bestDamageRatio)
        val pNormalPrio = resolveNormalDamage(ally, enemy, pProf.priorityDamageRatio)
        val oNormalPrio = resolveNormalDamage(enemy, ally, oProf.priorityDamageRatio)

        // 最終1手を先制技で縛れる場合は被弾回数を1回減らせる
        val allyFinishesWithPriority = hitsToKoEnemy in 2..6 &&
            pNormalPrio > 0.05 &&
            !enemyStart.disguiseIntact &&
            pNormalDmg * (hitsToKoEnemy - 1) + pNormalPrio >= enemyStart.hp * 0.98
        val enemyFinishesWithPriority = hitsToKoAlly in 2..6 &&
            oNormalPrio > 0.05 &&
            !allyStart.disguiseIntact &&
            oNormalDmg * (hitsToKoAlly - 1) + oNormalPrio >= allyStart.hp * 0.98

        val hitsAllyTakes = when {
            allyFaster || allyFinishesWithPriority -> (hitsToKoEnemy - 1).coerceAtLeast(0)
            else -> hitsToKoEnemy
        }
        val hitsEnemyTakes = when {
            (!allyFaster && !speedTie) || enemyFinishesWithPriority -> (hitsToKoAlly - 1).coerceAtLeast(0)
            else -> hitsToKoAlly
        }

        return when {
            hitsAllyTakes < hitsToKoAlly && hitsEnemyTakes >= hitsToKoEnemy -> {
                val turnMargin = (hitsToKoAlly - hitsAllyTakes).coerceIn(1, 4)
                val hpLeftRatio = if (oNormalDmg <= 0.01) allyStart.hp else (allyStart.hp - oNormalDmg * hitsAllyTakes).coerceIn(0.0, 1.0)
                (0.68 + turnMargin * 0.06 + hpLeftRatio * 0.14).coerceAtMost(0.97)
            }
            hitsEnemyTakes < hitsToKoEnemy && hitsAllyTakes >= hitsToKoAlly -> {
                val turnDeficit = (hitsToKoEnemy - hitsEnemyTakes).coerceIn(1, 4)
                val dmgProgress = (pNormalDmg * (hitsToKoAlly - if (allyFaster) 0 else 1) / enemyStart.hp.coerceAtLeast(0.05))
                    .coerceIn(0.0, 0.95)
                (0.30 - turnDeficit * 0.05 + dmgProgress * 0.10).coerceIn(0.03, 0.36)
            }
            else -> {
                val rel = (pNormalDmg / enemyStart.hp.coerceAtLeast(0.05)) - (oNormalDmg / allyStart.hp.coerceAtLeast(0.05))
                (0.50 + (rel * 0.10).coerceIn(-0.14, 0.14))
            }
        }
    }

    /**
     * 生存味方(最大3体) × 生存相手(最大3体)の役割マトリクスから、
     * 「回答ゼロ（詰み）」「唯一ストッパーのHP温存」「後出し受け出し安定度」「全抜き（スイープ）」を統合評価する。
     */
    private fun evaluateRoleAndStopperMatrix(
        state: BattleState,
        activePlayerProfile: PairOffenseProfile?,
        activeOpponentProfile: PairOffenseProfile?,
    ): Double {
        val aliveAllies = state.player.team.filter { !it.isFainted }
        val aliveEnemies = state.opponent.team.filter { !it.isFainted }
        if (aliveAllies.isEmpty() || aliveEnemies.isEmpty()) return 0.0

        val nA = aliveAllies.size
        val nE = aliveEnemies.size
        val duelMatrix = Array(nA) { DoubleArray(nE) }
        val switchInMatrix = Array(nA) { DoubleArray(nE) }
        val trickRoom = state.field.trickRoomTurns > 0

        val allySpeeds = IntArray(nA) { i -> aliveAllies[i].computeEffectiveSpeed(state.field, state.player) }
        val enemySpeeds = IntArray(nE) { j -> aliveEnemies[j].computeEffectiveSpeed(state.field, state.opponent) }
        val allyHazards = DoubleArray(nA) { i ->
            if (aliveAllies[i] === state.player.active) 0.0 else estimateSingleEntryHazardChip(aliveAllies[i], state.player)
        }
        val enemyHazards = DoubleArray(nE) { j ->
            if (aliveEnemies[j] === state.opponent.active) 0.0 else estimateSingleEntryHazardChip(aliveEnemies[j], state.opponent)
        }

        var activeAllyIdx = -1
        var activeEnemyIdx = -1

        for (i in 0 until nA) {
            val ally = aliveAllies[i]
            val allyActive = ally === state.player.active
            if (allyActive) activeAllyIdx = i
            val allyEffHp = (ally.hpRatio - allyHazards[i]).coerceAtLeast(0.0)
            val allyFullOnEntry = ally.hpRatio >= 0.999 && allyHazards[i] <= 0.0

            for (j in 0 until nE) {
                val enemy = aliveEnemies[j]
                val enemyActive = enemy === state.opponent.active
                if (enemyActive) activeEnemyIdx = j
                val enemyEffHp = (enemy.hpRatio - enemyHazards[j]).coerceAtLeast(0.0)
                val enemyFullOnEntry = enemy.hpRatio >= 0.999 && enemyHazards[j] <= 0.0

                // 場の対面ペアはステップ3の計算結果をそのまま再利用し、重複計算をゼロにする
                val pProf: PairOffenseProfile
                val oProf: PairOffenseProfile
                if (allyActive && enemyActive && activePlayerProfile != null && activeOpponentProfile != null) {
                    pProf = activePlayerProfile
                    oProf = activeOpponentProfile
                } else {
                    pProf = computeOffenseProfile(ally, enemy, state, state.opponent)
                    oProf = computeOffenseProfile(enemy, ally, state, state.player)
                }

                val allyFaster = if (trickRoom) allySpeeds[i] < enemySpeeds[j] else allySpeeds[i] > enemySpeeds[j]
                val speedTie = allySpeeds[i] == enemySpeeds[j]

                val allyStart = HitSimState(
                    hp = allyEffHp,
                    isFullHp = allyFullOnEntry,
                    disguiseIntact = hasIntactDisguise(enemy, ally),
                )
                val enemyStart = HitSimState(
                    hp = enemyEffHp,
                    isFullHp = enemyFullOnEntry,
                    disguiseIntact = hasIntactDisguise(ally, enemy),
                )

                val duelScore = scoreDuelFromStates(
                    ally = ally,
                    enemy = enemy,
                    allyStart = allyStart,
                    enemyStart = enemyStart,
                    pProf = pProf,
                    oProf = oProf,
                    state = state,
                    allyFaster = allyFaster,
                    speedTie = speedTie,
                )
                duelMatrix[i][j] = duelScore

                // 後出し（受け出し）性能：控え味方が相手の攻撃を1発無償被弾してから勝てるか（ダメージ再計算なし）
                switchInMatrix[i][j] = if (allyActive) {
                    duelScore
                } else {
                    val afterFreeHit = simulateSingleHit(
                        cur = allyStart,
                        rawDmg = oProf.bestDamageRatio,
                        normalDmg = resolveNormalDamage(enemy, ally, oProf.bestDamageRatio),
                        hasMultiscale = hasMultiscaleLike(enemy, ally),
                        hasSashOrSturdy = hasSashOrSturdy(enemy, ally),
                    )
                    if (afterFreeHit.hp <= 0.005) {
                        0.03
                    } else {
                        var swScore = scoreDuelFromStates(
                            ally = ally,
                            enemy = enemy,
                            allyStart = afterFreeHit,
                            enemyStart = enemyStart,
                            pProf = pProf,
                            oProf = oProf,
                            state = state,
                            allyFaster = allyFaster,
                            speedTie = speedTie,
                        )
                        // 相手が積み技持ちで後出しターンに起点化されるリスクを微減点
                        if (oProf.hasSetupMove && !allyFaster && pProf.bestDamageRatio < 0.45) {
                            swScore = (swScore - 0.12).coerceAtLeast(0.05)
                        }
                        swScore
                    }
                }
            }
        }

        var total = 0.0

        // 1. 相手の各ポケモンに対する「回答力（詰み検知＋唯一ストッパー保護＋後出し耐性）」
        for (j in 0 until nE) {
            val enemy = aliveEnemies[j]
            val presence = if (enemy.isRevealedInMatch) 1.0 else enemy.presenceProbability.coerceIn(0.45, 1.0)

            var bestScore = 0.0
            var secondScore = 0.0
            var bestIdx = 0
            for (i in 0 until nA) {
                // 対面・死に出し力80% + 後出し受け性能20%（場に出ている相手へは後出し性能をやや重視）
                val swWeight = if (j == activeEnemyIdx && i != activeAllyIdx) 0.30 else 0.15
                val s = duelMatrix[i][j] * (1.0 - swWeight) + switchInMatrix[i][j] * swWeight
                if (s > bestScore) {
                    secondScore = bestScore
                    bestScore = s
                    bestIdx = i
                } else if (s > secondScore) {
                    secondScore = s
                }
            }

            // 回答ゼロ（詰み）
            if (bestScore < 0.48) {
                val deficit = (0.48 - bestScore) / 0.48
                total -= weights.noAnswerPenaltyWeight * (0.45 + 0.55 * deficit) * presence
            } else {
                total += weights.backlinePressureWeight * ((bestScore - 0.50) * 1.1) * presence
            }

            // 唯一ストッパー保護
            if (nA >= 2 && secondScore < 0.46) {
                val dependency = ((0.46 - secondScore) / 0.46).coerceIn(0.0, 1.0)
                val stopper = aliveAllies[bestIdx]
                if (bestScore >= 0.55) {
                    total += weights.soleStopperWeight * dependency * (0.35 + 0.65 * stopper.hpRatio) * presence
                } else {
                    total -= weights.soleStopperWeight * dependency * 0.90 * presence
                }
            }
        }

        // 1b. 現在対面が不利なときの「控えの後出し（受け出し）安全度」を評価
        if (activeAllyIdx >= 0 && activeEnemyIdx >= 0 && nA >= 2) {
            val activeDuel = duelMatrix[activeAllyIdx][activeEnemyIdx]
            if (activeDuel < 0.45) {
                var bestBenchSwitchIn = 0.0
                for (i in 0 until nA) {
                    if (i == activeAllyIdx) continue
                    if (switchInMatrix[i][activeEnemyIdx] > bestBenchSwitchIn) {
                        bestBenchSwitchIn = switchInMatrix[i][activeEnemyIdx]
                    }
                }
                val urgency = ((0.45 - activeDuel) / 0.45).coerceIn(0.0, 1.0)
                if (bestBenchSwitchIn >= 0.52) {
                    // 不利対面から安全に引ける受け先（HP余裕あり）を保持している加点
                    total += weights.switchInSafetyWeight * urgency * ((bestBenchSwitchIn - 0.45) / 0.55)
                } else {
                    // 不利対面なのに後出しできる味方がいない（誰かを切るしかない）減点
                    total -= weights.switchInSafetyWeight * urgency * ((0.52 - bestBenchSwitchIn) / 0.52)
                }
            }
        }

        // 2. 自分の各ポケモンに対する相手側の回答状況（勝ち筋駒・全抜きエース評価）
        for (i in 0 until nA) {
            var worstVsEnemy = 1.0
            var oppBestAnswer = 0.0
            for (j in 0 until nE) {
                val s = duelMatrix[i][j]
                if (s < worstVsEnemy) worstVsEnemy = s
                val oppS = 1.0 - s
                if (oppS > oppBestAnswer) oppBestAnswer = oppS
            }
            if (oppBestAnswer < 0.46) {
                val edge = (0.46 - oppBestAnswer) / 0.46
                total += weights.noAnswerPenaltyWeight * 0.72 * (0.40 + 0.60 * edge) * (0.4 + 0.6 * aliveAllies[i].hpRatio)
            }
            if (nE >= 2 && worstVsEnemy >= 0.60) {
                total += weights.sweepPotentialWeight * (0.60 + 0.40 * ((worstVsEnemy - 0.60) / 0.40))
            }
        }

        // 3. 相手側の全抜き（スイープ）脅威チェック
        if (nA >= 2) {
            for (j in 0 until nE) {
                val enemy = aliveEnemies[j]
                val presence = if (enemy.isRevealedInMatch) 1.0 else enemy.presenceProbability.coerceIn(0.45, 1.0)
                var enemyWorstVsAlly = 1.0
                for (i in 0 until nA) {
                    val oppWin = 1.0 - duelMatrix[i][j]
                    if (oppWin < enemyWorstVsAlly) enemyWorstVsAlly = oppWin
                }
                if (enemyWorstVsAlly >= 0.60) {
                    total -= weights.sweepPotentialWeight * 1.15 *
                        (0.60 + 0.40 * ((enemyWorstVsAlly - 0.60) / 0.40)) * presence
                }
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
        return computeOffenseProfile(attacker, defender, state, defenderTeam).bestDamageRatio.coerceAtMost(1.0)
    }

    companion object {
        private const val RESOLVER_HAS_MULTISCALE = true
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
        private const val TYPE_ROCK = 400012
        private const val TYPE_FLYING = 400009
        private const val TYPE_POISON = 400007
        private const val TYPE_STEEL = 400016

        private val PHAZE_OR_FORCE_SWITCH_MOVES = setOf(
            "ほえる", "ふきとばし", "ドラゴンテール", "ともえなげ", "あくび",
        )
        private val SETUP_THREAT_MOVES = setOf(
            "つるぎのまい", "わるだくみ", "りゅうのまい", "めいそう", "ビルドアップ",
            "からをやぶる", "ちょうのまい", "てっぺき", "ドわすれ", "コスモパワー",
            "こうそくいどう", "ロックカット", "はらだいこ", "のろい", "とぐろをまく", "ギアチェンジ",
        )
        private val RECOVERY_THREAT_MOVES = setOf(
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし",
            "こうごうせい", "ねがいごと", "ねむる", "ミルクのみ", "たまごうみ", "ちからをすいとる",
        )
        private val HAZARD_OR_DISRUPT_THREAT_MOVES = setOf(
            "ステルスロック", "まきびし", "どくびし", "あくび", "キノコのほうし",
            "おにび", "でんじは", "どくどく", "バトンタッチ", "みがわり", "トリックルーム",
        )
        private val STATUS_DISRUPTION_MOVES = setOf(
            "おにび", "でんじは", "へびにらみ", "しびれごな", "どくどく", "あくび",
            "キノコのほうし", "ねむりごな", "さいみんじゅつ", "やどりぎのタネ",
            "ちょうはつ", "トリック", "すりかえ", "でんじふゆう", "しおづけ",
        )
        private val SOUND_PIERCE_MOVES = setOf(
            "ハイパーボイス", "フレアソング", "むしのさざめき", "ばくおんぱ",
            "うたかたのアリア", "オーバードライブ", "チャームボイス", "バークアウト", "ほえる",
        )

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