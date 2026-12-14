package com.example.pokemonchampionsbattlesupport.domain.calculator

import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import kotlin.math.floor

object StatCalculator {

    /**
     * 個体値31固定 ＋ 能力ポイント制（各0〜32・合計66・1ポイントにつき実数値+1）で実数値を計算する。
     */
    fun calculateActualStats(
        base: StatSet,
        iv: StatSet = StatSet.MAX_IV,
        ev: StatSet = StatSet.ZERO_EV,
        nature: NatureModifier = NatureModifier(null, null),
        level: Int = 50
    ): StatSet {
        val points = StatSet.normalizePoints(ev)
        return StatSet(
            hp = calculateHp(base.hp, StatSet.FIXED_IV, points.hp, level),
            attack = calculateOtherStat(base.attack, StatSet.FIXED_IV, points.attack, level, nature.getMultiplier(StatType.ATTACK)),
            defense = calculateOtherStat(base.defense, StatSet.FIXED_IV, points.defense, level, nature.getMultiplier(StatType.DEFENSE)),
            spAttack = calculateOtherStat(base.spAttack, StatSet.FIXED_IV, points.spAttack, level, nature.getMultiplier(StatType.SP_ATTACK)),
            spDefense = calculateOtherStat(base.spDefense, StatSet.FIXED_IV, points.spDefense, level, nature.getMultiplier(StatType.SP_DEFENSE)),
            speed = calculateOtherStat(base.speed, StatSet.FIXED_IV, points.speed, level, nature.getMultiplier(StatType.SPEED))
        )
    }

    fun calculateHp(base: Int, iv: Int = StatSet.FIXED_IV, ev: Int, level: Int = 50): Int {
        if (base == 1) return 1
        val point = if (ev > StatSet.MAX_STAT_POINTS) ((ev + 4) / 8).coerceIn(0, StatSet.MAX_STAT_POINTS) else ev.coerceIn(0, StatSet.MAX_STAT_POINTS)
        val baseVal = ((base * 2 + StatSet.FIXED_IV) * level) / 100 + level + 10
        return baseVal + point
    }

    fun calculateOtherStat(
        base: Int,
        iv: Int = StatSet.FIXED_IV,
        ev: Int,
        level: Int = 50,
        natureMultiplier: Double = 1.0
    ): Int {
        val point = if (ev > StatSet.MAX_STAT_POINTS) ((ev + 4) / 8).coerceIn(0, StatSet.MAX_STAT_POINTS) else ev.coerceIn(0, StatSet.MAX_STAT_POINTS)
        val raw = ((base * 2 + StatSet.FIXED_IV) * level) / 100 + 5
        return floor(raw * natureMultiplier).toInt() + point
    }
}