package com.example.pokemonchampionsbattlesupport.domain.estimator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class StatEstimator(
    private val typeChart: TypeChartLookup,
) {
    /**
     * 同じ優先度の行動順から、相手の素早さ実数値の上限・下限を絞り込む。
     * @param playerEffectiveSpeed ランク補正込みの自分の実効S
     * @param opponentSpeedRank 相手の現在のSランク（-6〜+6）
     * @param opponentMovedFirst 相手が先制したなら true、自分が先制したなら false
     */
    fun updateFromTurnOrder(
        belief: PokemonStatBelief,
        playerEffectiveSpeed: Int,
        opponentSpeedRank: Int = 0,
        opponentMovedFirst: Boolean,
    ): PokemonStatBelief {
        val rankMult = DamageCalculator.getRankMultiplier(opponentSpeedRank).coerceAtLeast(0.01)

        return if (opponentMovedFirst) {
            // 相手が先制 → 相手実効S >= 自分実効S（同速勝ち含む）
            val inferredMinRaw = ceil(playerEffectiveSpeed / rankMult).toInt()
            val nextMin = max(belief.minSpeedStat, inferredMinRaw).coerceAtMost(belief.maxSpeedStat)
            belief.copy(
                minSpeedStat = nextMin,
                notes = belief.notes + "先制観測: 相手S >= $nextMin（自S=$playerEffectiveSpeed）",
            )
        } else {
            // 自分が先制 → 相手実効S <= 自分実効S（同速負け含む）
            val inferredMaxRaw = floor(playerEffectiveSpeed / rankMult).toInt()
            val nextMax = min(belief.maxSpeedStat, inferredMaxRaw).coerceAtLeast(belief.minSpeedStat)
            belief.copy(
                maxSpeedStat = nextMax,
                notes = belief.notes + "後攻観測: 相手S <= $nextMax（自S=$playerEffectiveSpeed）",
            )
        }
    }

    /**
     * 相手から受けた実ダメージから、相手のAまたはCの最小努力値を逆算し、
     * 残り努力値（510 - 使用EV）から素早さに割けるEV上限とS実数値上限を更新する。
     */
    fun updateFromDamageTaken(
        belief: PokemonStatBelief,
        opponentMove: MoveEntity,
        playerDefender: BattleParticipant,
        observedDamage: Int,
        opponentAttackRank: Int = 0,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
    ): PokemonStatBelief {
        val power = opponentMove.power ?: 0
        val category = opponentMove.category.trim().lowercase()
        if (power <= 0 || observedDamage <= 0 || category == "変化" || category == "status") {
            return belief.copy(revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId)
        }

        val isPhysical = category == "物理" || category == "physical"
        val defStat = if (isPhysical) playerDefender.actualStats.defense else playerDefender.actualStats.spDefense
        val defRank = if (isPhysical) playerDefender.defenseRank else playerDefender.spDefenseRank
        val isStab = (opponentMove.typeId == belief.pokemon.type1Id) ||
                (belief.pokemon.type2Id != null && opponentMove.typeId == belief.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = opponentMove.typeId,
            defenderType1Id = playerDefender.pokemon.type1Id,
            defenderType2Id = playerDefender.pokemon.type2Id,
        )

        val base = belief.toBaseStatSet()
        val atkType = if (isPhysical) StatType.ATTACK else StatType.SP_ATTACK

        // 上昇補正あり（最大火力条件）で観測ダメージに届く最小EVを探索
        val minEvWithBoost = findMinOffenseEv(
            base = base,
            level = belief.level,
            isPhysical = isPhysical,
            nature = NatureModifier(up = atkType, down = null),
            power = power,
            defStat = defStat,
            targetMaxHp = playerDefender.actualStats.hp,
            atkRank = opponentAttackRank,
            defRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            effectiveness = effectiveness,
            otherMultiplier = otherMultiplier,
            observedDamage = observedDamage,
        )

        // 無補正（S上昇補正と両立可能）で観測ダメージに届くか確認
        val minEvNeutral = findMinOffenseEv(
            base = base,
            level = belief.level,
            isPhysical = isPhysical,
            nature = NatureModifier(up = null, down = null),
            power = power,
            defStat = defStat,
            targetMaxHp = playerDefender.actualStats.hp,
            atkRank = opponentAttackRank,
            defRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            effectiveness = effectiveness,
            otherMultiplier = otherMultiplier,
            observedDamage = observedDamage,
        )

        // 無補正252でも届かない場合は火力上昇補正が必須 → S上昇補正は不可
        val speedNaturePossible = belief.speedNatureStillPossible && (minEvNeutral != null)
        val requiredEv = minEvWithBoost ?: 252

        val updated = if (isPhysical) {
            belief.copy(
                revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId,
                minAttackEv = max(belief.minAttackEv, requiredEv),
                speedNatureStillPossible = speedNaturePossible,
                notes = belief.notes + "被ダメ${observedDamage}(${opponentMove.moveName}): 相手A努力値 >= $requiredEv",
            )
        } else {
            belief.copy(
                revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId,
                minSpAttackEv = max(belief.minSpAttackEv, requiredEv),
                speedNatureStillPossible = speedNaturePossible,
                notes = belief.notes + "被ダメ${observedDamage}(${opponentMove.moveName}): 相手C努力値 >= $requiredEv",
            )
        }

        return recalculateSpeedCap(updated)
    }

    /**
     * 相手に与えたダメージ割合（0.0〜1.0）から、相手の耐久（H+B または H+D）に必要な最小EVを逆算し、
     * 素早さEV上限とS実数値上限を更新する。
     */
    fun updateFromDamageDealtPercent(
        belief: PokemonStatBelief,
        playerAttacker: BattleParticipant,
        playerMove: MoveEntity,
        observedPercent: Double,
        opponentDefenseRank: Int = 0,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
    ): PokemonStatBelief {
        val power = playerMove.power ?: 0
        val category = playerMove.category.trim().lowercase()
        if (power <= 0 || observedPercent <= 0.0 || observedPercent >= 1.0 || category == "変化" || category == "status") {
            return belief
        }

        val isPhysical = category == "物理" || category == "physical"
        val atkStat = if (isPhysical) playerAttacker.actualStats.attack else playerAttacker.actualStats.spAttack
        val atkRank = if (isPhysical) playerAttacker.attackRank else playerAttacker.spAttackRank
        val isStab = (playerMove.typeId == playerAttacker.pokemon.type1Id) ||
                (playerAttacker.pokemon.type2Id != null && playerMove.typeId == playerAttacker.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = playerMove.typeId,
            defenderType1Id = belief.pokemon.type1Id,
            defenderType2Id = belief.pokemon.type2Id,
        )

        val base = belief.toBaseStatSet()
        val defType = if (isPhysical) StatType.DEFENSE else StatType.SP_DEFENSE
        val targetPct = observedPercent * 100.0

        // HとB(or D)の合計EVが最小で、観測割合以下に抑えられる組み合わせを探索（8刻みで高速探索）
        var bestTotalBulkEv = Int.MAX_VALUE
        var bestHpEv = 0
        var bestDefEv = 0
        var canSurviveNeutralNature = false

        for (hpEv in 0..252 step 8) {
            for (defEv in 0..252 step 8) {
                val evSet = if (isPhysical) {
                    StatSet(hp = hpEv, attack = 0, defense = defEv, spAttack = 0, spDefense = 0, speed = 0)
                } else {
                    StatSet(hp = hpEv, attack = 0, defense = 0, spAttack = 0, spDefense = defEv, speed = 0)
                }

                // 防御上昇補正ありで判定
                val boostedStats = StatCalculator.calculateActualStats(
                    base = base,
                    iv = StatSet.MAX_IV,
                    ev = evSet,
                    nature = NatureModifier(up = defType, down = null),
                    level = belief.level,
                )
                val boostedDef = if (isPhysical) boostedStats.defense else boostedStats.spDefense
                val resBoosted = DamageCalculator.calculate(
                    level = playerAttacker.level,
                    power = power,
                    attackStat = atkStat,
                    defenseStat = boostedDef,
                    targetMaxHp = boostedStats.hp,
                    attackRank = atkRank,
                    defenseRank = opponentDefenseRank,
                    isCritical = isCritical,
                    isStab = isStab,
                    typeEffectiveness = effectiveness,
                    isBurnedPhysical = isPhysical && playerAttacker.isBurned,
                    otherMultiplier = otherMultiplier,
                )

                // 最小乱数割合 <= 観測割合（±1%の誤差許容）なら成立
                if (resBoosted.minPercentage <= targetPct + 1.0) {
                    val sumEv = hpEv + defEv
                    if (sumEv < bestTotalBulkEv) {
                        bestTotalBulkEv = sumEv
                        bestHpEv = hpEv
                        bestDefEv = defEv
                    }
                }

                // 無補正で成立するかチェック（S上昇補正と両立可能か）
                if (!canSurviveNeutralNature) {
                    val neutralStats = StatCalculator.calculateActualStats(
                        base = base,
                        iv = StatSet.MAX_IV,
                        ev = evSet,
                        nature = NatureModifier(up = null, down = null),
                        level = belief.level,
                    )
                    val neutralDef = if (isPhysical) neutralStats.defense else neutralStats.spDefense
                    val resNeutral = DamageCalculator.calculate(
                        level = playerAttacker.level,
                        power = power,
                        attackStat = atkStat,
                        defenseStat = neutralDef,
                        targetMaxHp = neutralStats.hp,
                        attackRank = atkRank,
                        defenseRank = opponentDefenseRank,
                        isCritical = isCritical,
                        isStab = isStab,
                        typeEffectiveness = effectiveness,
                        isBurnedPhysical = isPhysical && playerAttacker.isBurned,
                        otherMultiplier = otherMultiplier,
                    )
                    if (resNeutral.minPercentage <= targetPct + 1.0) {
                        canSurviveNeutralNature = true
                    }
                }
            }
        }

        if (bestTotalBulkEv == Int.MAX_VALUE) {
            return belief
        }

        val updated = if (isPhysical) {
            belief.copy(
                minHpEv = max(belief.minHpEv, bestHpEv),
                minDefenseEv = max(belief.minDefenseEv, bestDefEv),
                speedNatureStillPossible = belief.speedNatureStillPossible && canSurviveNeutralNature,
                notes = belief.notes + "与ダメ${"%.1f".format(targetPct)}%(${playerMove.moveName}): 耐久EV下限 H$bestHpEv/B$bestDefEv",
            )
        } else {
            belief.copy(
                minHpEv = max(belief.minHpEv, bestHpEv),
                minSpDefenseEv = max(belief.minSpDefenseEv, bestDefEv),
                speedNatureStillPossible = belief.speedNatureStillPossible && canSurviveNeutralNature,
                notes = belief.notes + "与ダメ${"%.1f".format(targetPct)}%(${playerMove.moveName}): 耐久EV下限 H$bestHpEv/D$bestDefEv",
            )
        }

        return recalculateSpeedCap(updated)
    }

    /**
     * 510 - (推定された非S努力値下限) から素早さに割けるEV上限とS実数値上限を再計算する。
     */
    private fun recalculateSpeedCap(belief: PokemonStatBelief): PokemonStatBelief {
        val remainingEv = (510 - belief.minUsedNonSpeedEv).coerceIn(0, 252)
        val maxSpeedEv = (remainingEv / 4) * 4

        val nature = if (belief.speedNatureStillPossible) {
            NatureModifier(up = StatType.SPEED, down = null)
        } else {
            NatureModifier(up = null, down = null)
        }

        val cappedMaxSpeed = StatCalculator.calculateActualStats(
            base = belief.toBaseStatSet(),
            iv = StatSet.MAX_IV,
            ev = StatSet(0, 0, 0, 0, 0, maxSpeedEv),
            nature = nature,
            level = belief.level,
        ).speed

        val nextMax = min(belief.maxSpeedStat, cappedMaxSpeed).coerceAtLeast(belief.minSpeedStat)
        return belief.copy(
            maxPossibleSpeedEv = min(belief.maxPossibleSpeedEv, maxSpeedEv),
            maxSpeedStat = nextMax,
        )
    }

    private fun findMinOffenseEv(
        base: StatSet,
        level: Int,
        isPhysical: Boolean,
        nature: NatureModifier,
        power: Int,
        defStat: Int,
        targetMaxHp: Int,
        atkRank: Int,
        defRank: Int,
        isCritical: Boolean,
        isStab: Boolean,
        effectiveness: Double,
        otherMultiplier: Double,
        observedDamage: Int,
    ): Int? {
        for (ev in 0..252 step 4) {
            val evSet = if (isPhysical) {
                StatSet(0, ev, 0, 0, 0, 0)
            } else {
                StatSet(0, 0, 0, ev, 0, 0)
            }
            val stats = StatCalculator.calculateActualStats(
                base = base,
                iv = StatSet.MAX_IV,
                ev = evSet,
                nature = nature,
                level = level,
            )
            val atkStat = if (isPhysical) stats.attack else stats.spAttack
            val dmg = DamageCalculator.calculate(
                level = level,
                power = power,
                attackStat = atkStat,
                defenseStat = defStat,
                targetMaxHp = targetMaxHp,
                attackRank = atkRank,
                defenseRank = defRank,
                isCritical = isCritical,
                isStab = isStab,
                typeEffectiveness = effectiveness,
                otherMultiplier = otherMultiplier,
            )
            if (dmg.maxDamage >= observedDamage) {
                return ev
            }
        }
        return null
    }

    private fun PokemonStatBelief.toBaseStatSet(): StatSet = StatSet(
        hp = pokemon.baseHp,
        attack = pokemon.baseAtk,
        defense = pokemon.baseDef,
        spAttack = pokemon.baseSpa,
        spDefense = pokemon.baseSpd,
        speed = pokemon.baseSpe,
    )
}