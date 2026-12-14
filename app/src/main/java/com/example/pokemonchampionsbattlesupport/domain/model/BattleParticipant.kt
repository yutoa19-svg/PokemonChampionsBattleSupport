package com.example.pokemonchampionsbattlesupport.domain.model

import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator

data class BattleParticipant(
    val pokemon: PokemonEntity,
    val level: Int = 50,
    val iv: StatSet = StatSet.MAX_IV,
    val ev: StatSet = StatSet.ZERO_EV,
    val nature: NatureModifier = NatureModifier(null, null),
    val attackRank: Int = 0,
    val defenseRank: Int = 0,
    val spAttackRank: Int = 0,
    val spDefenseRank: Int = 0,
    val speedRank: Int = 0,
    val isBurned: Boolean = false,
    val isParalyzed: Boolean = false,
    val statusCondition: String? = null,
    val itemName: String? = null,
    val abilityName: String? = null,
) {
    val effectivelyBurned: Boolean
        get() = isBurned || statusCondition == "やけど"

    val effectivelyParalyzed: Boolean
        get() = isParalyzed || statusCondition == "まひ"

    val baseStats: StatSet
        get() = StatSet(
            hp = pokemon.baseHp,
            attack = pokemon.baseAtk,
            defense = pokemon.baseDef,
            spAttack = pokemon.baseSpa,
            spDefense = pokemon.baseSpd,
            speed = pokemon.baseSpe,
        )

    val actualStats: StatSet
        get() = StatCalculator.calculateActualStats(
            base = baseStats,
            iv = StatSet.MAX_IV,
            ev = ev,
            nature = nature,
            level = level,
        )

    fun withRankDelta(
        attack: Int = 0,
        defense: Int = 0,
        spAttack: Int = 0,
        spDefense: Int = 0,
        speed: Int = 0,
    ): BattleParticipant = copy(
        attackRank = (attackRank + attack).coerceIn(-6, 6),
        defenseRank = (defenseRank + defense).coerceIn(-6, 6),
        spAttackRank = (spAttackRank + spAttack).coerceIn(-6, 6),
        spDefenseRank = (spDefenseRank + spDefense).coerceIn(-6, 6),
        speedRank = (speedRank + speed).coerceIn(-6, 6),
    )
}