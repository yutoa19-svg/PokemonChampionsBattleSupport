package com.example.pokemonchampionsbattlesupport.domain.model

data class NatureModifier(
    val up: StatType?,
    val down: StatType?
) {
    fun getMultiplier(stat: StatType): Double {
        if (up == null || down == null || up == down) return 1.0
        return when (stat) {
            up -> 1.1
            down -> 0.9
            else -> 1.0
        }
    }
}