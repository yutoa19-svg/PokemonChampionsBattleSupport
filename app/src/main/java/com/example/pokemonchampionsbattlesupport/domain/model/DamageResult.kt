package com.example.pokemonchampionsbattlesupport.domain.model

data class DamageResult(
    val rolls: List<Int>,
    val minDamage: Int,
    val maxDamage: Int,
    val minPercentage: Double,
    val maxPercentage: Double,
    val hitsToKoMin: Int,
    val hitsToKoMax: Int
)