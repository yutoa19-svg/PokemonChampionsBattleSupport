package com.example.pokemonchampionsbattlesupport.domain.simulator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import kotlin.math.floor
import kotlin.math.max

enum class BattleSide {
    PLAYER,
    OPPONENT,
}

enum class BattleWeather(val label: String) {
    NONE("なし"),
    SUN("晴れ"),
    RAIN("雨"),
    SANDSTORM("砂あらし"),
    SNOW("雪"),
}

enum class BattleTerrain(val label: String) {
    NONE("なし"),
    ELECTRIC("エレキフィールド"),
    GRASSY("グラスフィールド"),
    PSYCHIC("サイコフィールド"),
    MISTY("ミストフィールド"),
}

data class BattleFieldState(
    val weather: BattleWeather = BattleWeather.NONE,
    val weatherTurns: Int = 0,
    val terrain: BattleTerrain = BattleTerrain.NONE,
    val terrainTurns: Int = 0,
    val trickRoomTurns: Int = 0,
) {
    fun tickTurn(): BattleFieldState {
        val nextWeatherTurns = (weatherTurns - 1).coerceAtLeast(0)
        val nextTerrainTurns = (terrainTurns - 1).coerceAtLeast(0)
        return copy(
            weather = if (nextWeatherTurns > 0) weather else BattleWeather.NONE,
            weatherTurns = nextWeatherTurns,
            terrain = if (nextTerrainTurns > 0) terrain else BattleTerrain.NONE,
            terrainTurns = nextTerrainTurns,
            trickRoomTurns = (trickRoomTurns - 1).coerceAtLeast(0),
        )
    }
}

data class BattlePokemonState(
    val displayName: String,
    val participant: BattleParticipant,
    val currentHp: Int = participant.actualStats.hp,
    val moves: List<MoveEntity> = emptyList(),
    val revealedMoveIds: Set<Int> = emptySet(),
    val isRevealedInMatch: Boolean = true,
) {
    val maxHp: Int
        get() = participant.actualStats.hp.coerceAtLeast(1)

    val isFainted: Boolean
        get() = currentHp <= 0

    val hpRatio: Double
        get() = (currentHp.coerceAtLeast(0).toDouble() / maxHp.toDouble()).coerceIn(0.0, 1.0)

    val isGrounded: Boolean
        get() {
            val pk = participant.pokemon
            if (pk.type1Id == TYPE_FLYING || pk.type2Id == TYPE_FLYING) return false
            if (participant.abilityName == "ふゆう") return false
            if (participant.itemName == "ふうせん") return false
            return true
        }

    /**
     * ランク・まひ・こだわりスカーフを反映した基本実効素早さ（既存参照との互換用）。
     */
    val effectiveSpeed: Int
        get() = computeEffectiveSpeed(BattleFieldState(), null)

    /**
     * 天候特性（すいすい・ようりょくそ・すなかき・ゆきかき）やおいかぜまで含めた実効素早さ。
     */
    fun computeEffectiveSpeed(
        field: BattleFieldState,
        team: TeamState? = null,
    ): Int {
        var speed = participant.actualStats.speed *
                DamageCalculator.getRankMultiplier(participant.speedRank)

        val ability = participant.abilityName.orEmpty()
        val item = participant.itemName.orEmpty()

        if ((ability == "すいすい" && field.weather == BattleWeather.RAIN) ||
            (ability == "ようりょくそ" && field.weather == BattleWeather.SUN) ||
            (ability == "すなかき" && field.weather == BattleWeather.SANDSTORM) ||
            (ability == "ゆきかき" && field.weather == BattleWeather.SNOW)
        ) {
            speed *= 2.0
        }
        if (ability == "はやあし" && (participant.effectivelyBurned || participant.effectivelyParalyzed || !participant.statusCondition.isNullOrBlank())) {
            speed *= 1.5
        }
        if (item.contains("スカーフ")) {
            speed *= 1.5
        }
        if (team != null && team.tailwindTurns > 0) {
            speed *= 2.0
        }
        if (participant.effectivelyParalyzed && ability != "はやあし") {
            speed *= 0.5
        }
        return max(1, floor(speed).toInt())
    }

    fun takeDamage(amount: Int): BattlePokemonState {
        val nextHp = (currentHp - amount.coerceAtLeast(0)).coerceAtLeast(0)
        return copy(currentHp = nextHp)
    }

    fun heal(amount: Int): BattlePokemonState {
        if (isFainted) return this
        val nextHp = (currentHp + amount.coerceAtLeast(0)).coerceAtMost(maxHp)
        return copy(currentHp = nextHp)
    }

    fun resetRanksOnSwitchOut(): BattlePokemonState {
        return copy(
            participant = participant.copy(
                attackRank = 0,
                defenseRank = 0,
                spAttackRank = 0,
                spDefenseRank = 0,
                speedRank = 0,
            ),
        )
    }

    fun markMoveRevealed(moveId: Int): BattlePokemonState {
        return copy(revealedMoveIds = revealedMoveIds + moveId)
    }

    private companion object {
        const val TYPE_FLYING = 400009
    }
}

data class TeamState(
    val team: List<BattlePokemonState>,
    val activeIndex: Int = 0,
    val previewPokemonIds: List<Int> = emptyList(),
    val hasStealthRock: Boolean = false,
    val reflectTurns: Int = 0,
    val lightScreenTurns: Int = 0,
    val auroraVeilTurns: Int = 0,
    val tailwindTurns: Int = 0,
) {
    val active: BattlePokemonState
        get() = team[activeIndex]

    val aliveCount: Int
        get() = team.count { !it.isFainted }

    val isDefeated: Boolean
        get() = aliveCount == 0

    val hasPhysicalScreen: Boolean
        get() = reflectTurns > 0 || auroraVeilTurns > 0

    val hasSpecialScreen: Boolean
        get() = lightScreenTurns > 0 || auroraVeilTurns > 0

    fun availableSwitchIndices(): List<Int> {
        return team.indices.filter { idx -> idx != activeIndex && !team[idx].isFainted }
    }

    fun legalActions(): List<BattleAction> {
        if (isDefeated) return emptyList()

        // 場のポケモンが倒れている場合は死に出し（交代のみ）
        if (active.isFainted) {
            return availableSwitchIndices().map { idx ->
                BattleAction.SwitchTo(idx, team[idx].displayName)
            }
        }

        val moveActions = active.moves.mapIndexed { idx, move ->
            BattleAction.UseMove(moveIndex = idx, move = move)
        }
        val switchActions = availableSwitchIndices().map { idx ->
            BattleAction.SwitchTo(targetIndex = idx, targetName = team[idx].displayName)
        }
        return moveActions + switchActions
    }

    fun updateActive(transform: (BattlePokemonState) -> BattlePokemonState): TeamState {
        val updated = team.toMutableList()
        updated[activeIndex] = transform(updated[activeIndex])
        return copy(team = updated)
    }

    fun switchTo(targetIndex: Int): TeamState {
        if (targetIndex !in team.indices || targetIndex == activeIndex || team[targetIndex].isFainted) {
            return this
        }
        val updated = team.toMutableList()
        updated[activeIndex] = updated[activeIndex].resetRanksOnSwitchOut()
        updated[targetIndex] = updated[targetIndex].copy(isRevealedInMatch = true)
        return copy(team = updated, activeIndex = targetIndex)
    }

    fun tickTurn(): TeamState = copy(
        reflectTurns = (reflectTurns - 1).coerceAtLeast(0),
        lightScreenTurns = (lightScreenTurns - 1).coerceAtLeast(0),
        auroraVeilTurns = (auroraVeilTurns - 1).coerceAtLeast(0),
        tailwindTurns = (tailwindTurns - 1).coerceAtLeast(0),
    )
}

data class BattleState(
    val player: TeamState,
    val opponent: TeamState,
    val turn: Int = 1,
    val field: BattleFieldState = BattleFieldState(),
) {
    val isTerminal: Boolean
        get() = player.isDefeated || opponent.isDefeated

    val winner: BattleSide?
        get() = when {
            player.isDefeated && opponent.isDefeated -> null
            opponent.isDefeated -> BattleSide.PLAYER
            player.isDefeated -> BattleSide.OPPONENT
            else -> null
        }

    fun getTeam(side: BattleSide): TeamState = when (side) {
        BattleSide.PLAYER -> player
        BattleSide.OPPONENT -> opponent
    }

    fun updateTeam(side: BattleSide, transform: (TeamState) -> TeamState): BattleState = when (side) {
        BattleSide.PLAYER -> copy(player = transform(player))
        BattleSide.OPPONENT -> copy(opponent = transform(opponent))
    }
}