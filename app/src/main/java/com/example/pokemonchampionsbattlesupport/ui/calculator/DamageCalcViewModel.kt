package com.example.pokemonchampionsbattlesupport.ui.calculator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.repository.BattleCalculationRepository
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.DamageResult
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.math.floor
import kotlin.math.max

enum class EvPreset(
    val label: String,
    val ev: StatSet,
) {
    NONE("無振り", StatSet.ZERO_EV),
    AS_252("AS252 H4", StatSet(hp = 4, attack = 252, defense = 0, spAttack = 0, spDefense = 0, speed = 252)),
    CS_252("CS252 H4", StatSet(hp = 4, attack = 0, defense = 0, spAttack = 252, spDefense = 0, speed = 252)),
    HB_252("HB252 D4", StatSet(hp = 252, attack = 0, defense = 252, spAttack = 0, spDefense = 4, speed = 0)),
    HD_252("HD252 B4", StatSet(hp = 252, attack = 0, defense = 4, spAttack = 0, spDefense = 252, speed = 0)),
    HA_252("HA252 B4", StatSet(hp = 252, attack = 252, defense = 4, spAttack = 0, spDefense = 0, speed = 0)),
    HC_252("HC252 B4", StatSet(hp = 252, attack = 0, defense = 4, spAttack = 252, spDefense = 0, speed = 0)),
}

data class CombatantConfig(
    val userPokemonId: Long? = null,
    val pokemonId: Int? = null,
    val natureId: Int? = null,
    val evPreset: EvPreset = EvPreset.NONE,
    val customEv: StatSet? = null,
    val customIv: StatSet = StatSet.MAX_IV,
    val attackRank: Int = 0,
    val defenseRank: Int = 0,
    val spAttackRank: Int = 0,
    val spDefenseRank: Int = 0,
    val speedRank: Int = 0,
    val isBurned: Boolean = false,
)

data class CalcInputState(
    val attacker: CombatantConfig = CombatantConfig(),
    val defender: CombatantConfig = CombatantConfig(),
    val moveId: Int? = null,
    val isCritical: Boolean = false,
    val hasReflectOrLightScreen: Boolean = false,
    val extraMultiplier: Double = 1.0,
)

data class ResolvedCombatant(
    val label: String,
    val participant: BattleParticipant,
    val natureName: String,
    val itemName: String?,
    val abilityName: String?,
    val registeredMoveIds: List<Int>,
    val effectiveSpeed: Int,
)

data class KoEvaluation(
    val summaryText: String,
    val detailText: String,
)

data class DamageCalcUiState(
    val input: CalcInputState = CalcInputState(),
    val userPokemonList: List<UserPokemonEntity> = emptyList(),
    val pokemonList: List<PokemonEntity> = emptyList(),
    val natureList: List<NatureEntity> = emptyList(),
    val moveList: List<MoveEntity> = emptyList(),
    val resolvedAttacker: ResolvedCombatant? = null,
    val resolvedDefender: ResolvedCombatant? = null,
    val selectedMove: MoveEntity? = null,
    val typeEffectiveness: Double = 1.0,
    val damageResult: DamageResult? = null,
    val koEvaluation: KoEvaluation? = null,
)

private data class CalcMasterData(
    val pokemonList: List<PokemonEntity>,
    val natureList: List<NatureEntity>,
    val moveList: List<MoveEntity>,
    val itemMap: Map<Int, String>,
    val abilityMap: Map<Int, String>,
)

class DamageCalcViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )
    private val calcRepository = BattleCalculationRepository(
        typeChartDao = masterDb.typeChartDao(),
        natureDao = masterDb.natureDao(),
    )

    private val _inputState = MutableStateFlow(CalcInputState())

    private val masterDataFlow: Flow<CalcMasterData> = combine(
        masterDb.pokemonDao().observeAll(),
        masterDb.natureDao().observeAll(),
        masterDb.moveDao().observeAll(),
        masterDb.itemDao().observeAll(),
        masterDb.abilityDao().observeAll(),
    ) { pokemon, natures, moves, items, abilities ->
        CalcMasterData(
            pokemonList = pokemon,
            natureList = natures,
            moveList = moves,
            itemMap = items.associate { it.itemId to it.itemName },
            abilityMap = abilities.associate { it.abilityId to it.abilityName },
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<DamageCalcUiState> = combine(
        _inputState,
        userRepository.observeUserPokemon(),
        masterDataFlow,
    ) { input, userPokemonList, master ->
        val pokemonMap = master.pokemonList.associateBy { it.pokemonId }
        val natureMap = master.natureList.associateBy { it.natureId }
        val userMap = userPokemonList.associateBy { it.userPokemonId }
        val moveMap = master.moveList.associateBy { it.moveId }

        val attacker = resolveCombatant(
            config = input.attacker,
            userMap = userMap,
            pokemonMap = pokemonMap,
            natureMap = natureMap,
            itemMap = master.itemMap,
            abilityMap = master.abilityMap,
        )
        val defender = resolveCombatant(
            config = input.defender,
            userMap = userMap,
            pokemonMap = pokemonMap,
            natureMap = natureMap,
            itemMap = master.itemMap,
            abilityMap = master.abilityMap,
        )
        val move = input.moveId?.let { moveMap[it] }

        Triple(
            CalcBaseBundle(input, userPokemonList, master),
            Pair(attacker, defender),
            move,
        )
    }.mapLatest { (bundle, combatants, move) ->
        val (input, userPokemonList, master) = bundle
        val (attacker, defender) = combatants

        var effectiveness = 1.0
        var result: DamageResult? = null
        var koEval: KoEvaluation? = null

        if (attacker != null && defender != null && move != null) {
            effectiveness = calcRepository.getTypeEffectiveness(
                moveTypeId = move.typeId,
                defenderType1Id = defender.participant.pokemon.type1Id,
                defenderType2Id = defender.participant.pokemon.type2Id,
            )
            val wallMultiplier = if (input.hasReflectOrLightScreen && !input.isCritical) 0.5 else 1.0
            val totalOtherMultiplier = input.extraMultiplier * wallMultiplier

            val calcResult = calcRepository.calculateMoveDamage(
                attacker = attacker.participant,
                defender = defender.participant,
                move = move,
                isCritical = input.isCritical,
                otherMultiplier = totalOtherMultiplier,
            )
            result = calcResult
            koEval = evaluateKo(calcResult, defender.participant.actualStats.hp)
        }

        DamageCalcUiState(
            input = input,
            userPokemonList = userPokemonList,
            pokemonList = master.pokemonList,
            natureList = master.natureList,
            moveList = master.moveList,
            resolvedAttacker = attacker,
            resolvedDefender = defender,
            selectedMove = move,
            typeEffectiveness = effectiveness,
            damageResult = result,
            koEvaluation = koEval,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DamageCalcUiState(),
    )

    fun selectUserPokemon(isAttacker: Boolean, userPokemon: UserPokemonEntity) {
        updateCombatant(isAttacker) { current ->
            current.copy(
                userPokemonId = userPokemon.userPokemonId,
                pokemonId = userPokemon.pokemonId,
                natureId = userPokemon.natureId,
                customEv = userPokemon.toEvStatSet(),
                customIv = userPokemon.toIvStatSet(),
            )
        }
        if (isAttacker) {
            val firstMove = userPokemon.moveIds().firstOrNull { it != null }
            if (firstMove != null) {
                _inputState.update { it.copy(moveId = firstMove) }
            }
        }
    }

    fun selectMasterPokemon(isAttacker: Boolean, pokemon: PokemonEntity) {
        val defaultNatureId = uiState.value.natureList.firstOrNull()?.natureId
        updateCombatant(isAttacker) { current ->
            current.copy(
                userPokemonId = null,
                pokemonId = pokemon.pokemonId,
                natureId = current.natureId ?: defaultNatureId,
                customEv = null,
                customIv = StatSet.MAX_IV,
            )
        }
    }

    fun selectNature(isAttacker: Boolean, natureId: Int) {
        updateCombatant(isAttacker) {
            it.copy(userPokemonId = null, natureId = natureId)
        }
    }

    fun selectEvPreset(isAttacker: Boolean, preset: EvPreset) {
        updateCombatant(isAttacker) {
            it.copy(
                userPokemonId = null,
                evPreset = preset,
                customEv = null,
            )
        }
    }

    fun updateRank(isAttacker: Boolean, isAttackOrSpAtk: Boolean, delta: Int) {
        updateCombatant(isAttacker) { current ->
            if (isAttackOrSpAtk) {
                val nextAtk = (current.attackRank + delta).coerceIn(-6, 6)
                val nextSpa = (current.spAttackRank + delta).coerceIn(-6, 6)
                current.copy(attackRank = nextAtk, spAttackRank = nextSpa)
            } else {
                val nextDef = (current.defenseRank + delta).coerceIn(-6, 6)
                val nextSpd = (current.spDefenseRank + delta).coerceIn(-6, 6)
                current.copy(defenseRank = nextDef, spDefenseRank = nextSpd)
            }
        }
    }

    fun updateSpeedRank(isAttacker: Boolean, delta: Int) {
        updateCombatant(isAttacker) { current ->
            current.copy(speedRank = (current.speedRank + delta).coerceIn(-6, 6))
        }
    }

    fun toggleBurned(isAttacker: Boolean) {
        updateCombatant(isAttacker) { it.copy(isBurned = !it.isBurned) }
    }

    fun swapCombatants() {
        _inputState.update { current ->
            current.copy(
                attacker = current.defender,
                defender = current.attacker,
            )
        }
    }

    fun selectMove(moveId: Int) {
        _inputState.update { it.copy(moveId = moveId) }
    }

    fun toggleCritical() {
        _inputState.update { it.copy(isCritical = !it.isCritical) }
    }

    fun toggleWall() {
        _inputState.update { it.copy(hasReflectOrLightScreen = !it.hasReflectOrLightScreen) }
    }

    fun setExtraMultiplier(multiplier: Double) {
        _inputState.update { it.copy(extraMultiplier = multiplier) }
    }

    private fun updateCombatant(
        isAttacker: Boolean,
        transform: (CombatantConfig) -> CombatantConfig,
    ) {
        _inputState.update { current ->
            if (isAttacker) {
                current.copy(attacker = transform(current.attacker))
            } else {
                current.copy(defender = transform(current.defender))
            }
        }
    }

    private fun resolveCombatant(
        config: CombatantConfig,
        userMap: Map<Long, UserPokemonEntity>,
        pokemonMap: Map<Int, PokemonEntity>,
        natureMap: Map<Int, NatureEntity>,
        itemMap: Map<Int, String>,
        abilityMap: Map<Int, String>,
    ): ResolvedCombatant? {
        val userEntity = config.userPokemonId?.let { userMap[it] }
        val pokemonId = userEntity?.pokemonId ?: config.pokemonId ?: return null
        val pokemon = pokemonMap[pokemonId] ?: return null

        val natureId = userEntity?.natureId ?: config.natureId
        val nature = natureId?.let { natureMap[it] }
        val ev = userEntity?.toEvStatSet() ?: config.customEv ?: config.evPreset.ev
        val iv = userEntity?.toIvStatSet() ?: config.customIv

        val participant = BattleParticipant(
            pokemon = pokemon,
            level = userEntity?.level ?: 50,
            iv = iv,
            ev = ev,
            nature = MasterDataMapper.toNatureModifier(nature),
            attackRank = config.attackRank,
            defenseRank = config.defenseRank,
            spAttackRank = config.spAttackRank,
            spDefenseRank = config.spDefenseRank,
            speedRank = config.speedRank,
            isBurned = config.isBurned,
        )

        val baseSpeed = participant.actualStats.speed
        val effectiveSpeed = max(
            1,
            floor(baseSpeed * DamageCalculator.getRankMultiplier(config.speedRank)).toInt(),
        )

        val label = if (userEntity != null) {
            if (userEntity.nickname.isNotBlank()) {
                "${userEntity.nickname}（${pokemon.pokemonName}）"
            } else {
                "${pokemon.pokemonName}（育成）"
            }
        } else {
            pokemon.pokemonName
        }

        return ResolvedCombatant(
            label = label,
            participant = participant,
            natureName = nature?.natureName ?: "無補正",
            itemName = userEntity?.itemId?.let { itemMap[it] },
            abilityName = userEntity?.abilityId?.let { abilityMap[it] },
            registeredMoveIds = userEntity?.moveIds()?.filterNotNull().orEmpty(),
            effectiveSpeed = effectiveSpeed,
        )
    }

    companion object {
        fun evaluateKo(result: DamageResult, targetMaxHp: Int): KoEvaluation {
            if (result.maxDamage <= 0 || targetMaxHp <= 0) {
                return KoEvaluation(
                    summaryText = "ダメージなし",
                    detailText = "変化技または無効タイプです",
                )
            }

            val oneHitCount = result.rolls.count { it >= targetMaxHp }
            if (oneHitCount == 16) {
                return KoEvaluation(
                    summaryText = "確定1発（100%）",
                    detailText = "最低乱数でも ${result.minDamage} / HP $targetMaxHp",
                )
            }
            if (oneHitCount > 0) {
                val pct = (oneHitCount / 16.0) * 100.0
                return KoEvaluation(
                    summaryText = "乱数1発（${"%.1f".format(pct)}%）",
                    detailText = "16通り中 $oneHitCount パターンで一撃（${result.minDamage}〜${result.maxDamage}）",
                )
            }

            var twoHitCount = 0
            for (r1 in result.rolls) {
                for (r2 in result.rolls) {
                    if (r1 + r2 >= targetMaxHp) twoHitCount++
                }
            }
            if (twoHitCount == 256) {
                return KoEvaluation(
                    summaryText = "確定2発（100%）",
                    detailText = "2発合計 ${result.minDamage * 2}〜${result.maxDamage * 2} / HP $targetMaxHp",
                )
            }
            if (twoHitCount > 0) {
                val pct = (twoHitCount / 256.0) * 100.0
                return KoEvaluation(
                    summaryText = "乱数2発（${"%.1f".format(pct)}%）",
                    detailText = "256通り中 $twoHitCount パターンで2発撃破",
                )
            }

            return if (result.hitsToKoMin == result.hitsToKoMax) {
                KoEvaluation(
                    summaryText = "確定${result.hitsToKoMin}発",
                    detailText = "1発あたり ${"%.1f".format(result.minPercentage)}〜${"%.1f".format(result.maxPercentage)}%",
                )
            } else {
                KoEvaluation(
                    summaryText = "乱数${result.hitsToKoMin}〜${result.hitsToKoMax}発",
                    detailText = "1発あたり ${"%.1f".format(result.minPercentage)}〜${"%.1f".format(result.maxPercentage)}%",
                )
            }
        }
    }
}

private data class CalcBaseBundle(
    val input: CalcInputState,
    val userPokemonList: List<UserPokemonEntity>,
    val master: CalcMasterData,
)