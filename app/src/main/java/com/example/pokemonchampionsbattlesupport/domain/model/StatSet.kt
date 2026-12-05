package com.example.pokemonchampionsbattlesupport.domain.model

enum class StatType {
    HP, ATTACK, DEFENSE, SP_ATTACK, SP_DEFENSE, SPEED
}

data class StatSet(
    val hp: Int,
    val attack: Int,
    val defense: Int,
    val spAttack: Int,
    val spDefense: Int,
    val speed: Int
) {
    companion object {
        // 対戦用の標準個体値（6V: すべて31）
        val MAX_IV = StatSet(31, 31, 31, 31, 31, 31)
        // 無振り努力値（すべて0）
        val ZERO_EV = StatSet(0, 0, 0, 0, 0, 0)
    }
}
