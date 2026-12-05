package com.example.pokemonchampionsbattlesupport.domain.simulator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity

sealed interface BattleAction {
    val label: String

    data class UseMove(
        val moveIndex: Int,
        val move: MoveEntity,
    ) : BattleAction {
        override val label: String
            get() = move.moveName
    }

    data class SwitchTo(
        val targetIndex: Int,
        val targetName: String,
    ) : BattleAction {
        override val label: String
            get() = "交代: $targetName"
    }
}