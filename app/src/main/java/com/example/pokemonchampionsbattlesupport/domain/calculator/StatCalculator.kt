package com.example.pokemonchampionsbattlesupport.domain.calculator

import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import kotlin.math.floor

object StatCalculator {

    fun calculateActualStats(
        base: StatSet,
        iv: StatSet = StatSet.MAX_IV,
        ev: StatSet = StatSet.ZERO_EV,
        nature: NatureModifier = NatureModifier(null, null),
        level: Int = 50
    ): StatSet {
        return StatSet(
            hp = calculateHp(base.hp, iv.hp, ev.hp, level),
            attack = calculateOtherStat(base.attack, iv.attack, ev.attack, level, nature.getMultiplier(StatType.ATTACK)),
            defense = calculateOtherStat(base.defense, iv.defense, ev.defense, level, nature.getMultiplier(StatType.DEFENSE)),
            spAttack = calculateOtherStat(base.spAttack, iv.spAttack, ev.spAttack, level, nature.getMultiplier(StatType.SP_ATTACK)),
            spDefense = calculateOtherStat(base.spDefense, iv.spDefense, ev.spDefense, level, nature.getMultiplier(StatType.SP_DEFENSE)),
            speed = calculateOtherStat(base.speed, iv.speed, ev.speed, level, nature.getMultiplier(StatType.SPEED))
        )
    }

    fun calculateHp(base: Int, iv: Int, ev: Int, level: Int = 50): Int {
        if (base == 1) return 1
        return ((base * 2 + iv + ev / 4) * level) / 100 + level + 10
    }

    fun calculateOtherStat(
        base: Int,
        iv: Int,
        ev: Int,
        level: Int = 50,
        natureMultiplier: Double = 1.0
    ): Int {
        val raw = ((base * 2 + iv + ev / 4) * level) / 100 + 5
        return floor(raw * natureMultiplier).toInt()
    }
}