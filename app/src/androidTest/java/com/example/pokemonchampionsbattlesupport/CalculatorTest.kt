package com.example.pokemonchampionsbattlesupport

import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import org.junit.Assert.assertEquals
import org.junit.Test

class CalculatorTest {

    @Test
    fun testGarchompStats() {
        // ガブリアス種族値: 108-130-95-80-85-102
        val base = StatSet(108, 130, 95, 80, 85, 102)
        // AS252, H4振り
        val ev = StatSet(4, 252, 0, 0, 0, 252)
        // ようき（素早さ↑ 特攻↓）
        val jolly = NatureModifier(up = StatType.SPEED, down = StatType.SP_ATTACK)

        val actual = StatCalculator.calculateActualStats(base = base, ev = ev, nature = jolly)

        // Lv50実数値: 184 - 182 - 115 - 90 - 105 - 169
        assertEquals(184, actual.hp)
        assertEquals(182, actual.attack)
        assertEquals(115, actual.defense)
        assertEquals(90, actual.spAttack)
        assertEquals(105, actual.spDefense)
        assertEquals(169, actual.speed)
    }

    @Test
    fun testDamageCalculation() {
        // A182ガブリアスの「じしん」(威力100・タイプ一致) -> B60 / H110 ピカチュウ(抜群2倍)
        val result = DamageCalculator.calculate(
            power = 100,
            attackStat = 182,
            defenseStat = 60,
            targetMaxHp = 110,
            isStab = true,
            typeEffectiveness = 2.0
        )

        // 確定1発 (hitsToKoMax == 1) になっているか確認
        assertEquals(1, result.hitsToKoMax)
        println("ダメージ幅: ${result.minDamage} 〜 ${result.maxDamage} (${result.rolls})")
    }
}