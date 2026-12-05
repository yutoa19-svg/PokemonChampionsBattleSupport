package com.example.pokemonchampionsbattlesupport.domain.calculator

import com.example.pokemonchampionsbattlesupport.domain.model.DamageResult
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

object DamageCalculator {

    fun getRankMultiplier(rank: Int): Double {
        val clamped = rank.coerceIn(-6, 6)
        return if (clamped >= 0) {
            (2.0 + clamped) / 2.0
        } else {
            2.0 / (2.0 - clamped)
        }
    }

    fun calculate(
        level: Int = 50,
        power: Int,
        attackStat: Int,
        defenseStat: Int,
        targetMaxHp: Int,
        attackRank: Int = 0,
        defenseRank: Int = 0,
        isCritical: Boolean = false,
        isStab: Boolean = false,
        typeEffectiveness: Double = 1.0,
        isBurnedPhysical: Boolean = false,
        otherMultiplier: Double = 1.0
    ): DamageResult {
        if (power <= 0 || typeEffectiveness == 0.0) {
            val zeroRolls = List(16) { 0 }
            return DamageResult(zeroRolls, 0, 0, 0.0, 0.0, Int.MAX_VALUE, Int.MAX_VALUE)
        }

        val effectiveAtkRank = if (isCritical && attackRank < 0) 0 else attackRank
        val effectiveDefRank = if (isCritical && defenseRank > 0) 0 else defenseRank

        val finalAtk = max(1, floor(attackStat * getRankMultiplier(effectiveAtkRank)).toInt())
        val finalDef = max(1, floor(defenseStat * getRankMultiplier(effectiveDefRank)).toInt())

        val levelFactor = (level * 2) / 5 + 2
        var baseDamage = ((levelFactor * power * finalAtk) / finalDef) / 50 + 2

        if (isCritical) {
            baseDamage = floor(baseDamage * 1.5).toInt()
        }

        val stabMultiplier = if (isStab) 1.5 else 1.0
        val burnMultiplier = if (isBurnedPhysical) 0.5 else 1.0

        val rolls = (85..100).map { roll ->
            var dmg = (baseDamage * roll) / 100
            dmg = floor(dmg * stabMultiplier).toInt()
            dmg = floor(dmg * typeEffectiveness).toInt()
            dmg = floor(dmg * burnMultiplier).toInt()
            dmg = floor(dmg * otherMultiplier).toInt()
            max(1, dmg)
        }

        val minDmg = rolls.first()
        val maxDmg = rolls.last()
        val minPct = (minDmg.toDouble() / targetMaxHp) * 100.0
        val maxPct = (maxDmg.toDouble() / targetMaxHp) * 100.0

        val hitsMin = if (maxDmg > 0) ceil(targetMaxHp.toDouble() / maxDmg).toInt() else Int.MAX_VALUE
        val hitsMax = if (minDmg > 0) ceil(targetMaxHp.toDouble() / minDmg).toInt() else Int.MAX_VALUE

        return DamageResult(
            rolls = rolls,
            minDamage = minDmg,
            maxDamage = maxDmg,
            minPercentage = minPct,
            maxPercentage = maxPct,
            hitsToKoMin = hitsMin,
            hitsToKoMax = hitsMax
        )
    }
}