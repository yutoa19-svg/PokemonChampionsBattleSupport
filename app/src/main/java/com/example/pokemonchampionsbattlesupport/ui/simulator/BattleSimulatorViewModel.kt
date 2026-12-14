package com.example.pokemonchampionsbattlesupport.ui.simulator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.ai.ActionEvaluation
import com.example.pokemonchampionsbattlesupport.domain.ai.ExpectimaxEngine
import com.example.pokemonchampionsbattlesupport.domain.ai.MatchEvaluator
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicy
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicyProfile
import com.example.pokemonchampionsbattlesupport.domain.estimator.PokemonStatBelief
import com.example.pokemonchampionsbattlesupport.domain.estimator.StatEstimator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.MegaEvolutionLookup
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SimSlotDraft(
    val userPokemonId: Long? = null,
    val pokemonId: Int? = null,
    val displayName: String = "未選択",
)

data class BattleSimulatorUiState(
    val userPokemonList: List<UserPokemonEntity> = emptyList(),
    val pokemonList: List<PokemonEntity> = emptyList(),
    val moveList: List<MoveEntity> = emptyList(),
    val natureMap: Map<Int, NatureEntity> = emptyMap(),
    val playerSlots: List<SimSlotDraft> = List(3) { SimSlotDraft() },
    val opponentSlots: List<SimSlotDraft> = List(3) { SimSlotDraft() },
    val selectedProfile: OpponentPolicyProfile = OpponentPolicyProfile.STANDARD,
    val battleState: BattleState? = null,
    val recommendations: List<ActionEvaluation> = emptyList(),
    val opponentBeliefs: List<PokemonStatBelief> = emptyList(),
    val battleLogs: List<String> = emptyList(),
    val isReadyToStart: Boolean = false,
)

class BattleSimulatorViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val megaFormRegistry = MegaFormRegistry(application)
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    private val _uiState = MutableStateFlow(BattleSimulatorUiState())
    val uiState: StateFlow<BattleSimulatorUiState> = _uiState.asStateFlow()

    private var cachedTypeChart: Map<Pair<Int, Int>, Double> = emptyMap()
    private var cachedStatusById: Map<Int, StatusEntity> = emptyMap()
    private var cachedAbilityById: Map<Int, AbilityEntity> = emptyMap()
    private var cachedItemById: Map<Int, ItemEntity> = emptyMap()

    init {
        viewModelScope.launch {
            combine(
                userRepository.observeUserPokemon(),
                masterDb.pokemonDao().observeAll(),
                masterDb.moveDao().observeAll(),
                masterDb.natureDao().observeAll(),
            ) { userList, pokemonList, moveList, natureList ->
                QuadData(userList, pokemonList, moveList, natureList)
            }.collect { (userList, pokemonList, moveList, natureList) ->
                _uiState.update { current ->
                    current.copy(
                        userPokemonList = userList,
                        pokemonList = pokemonList,
                        moveList = moveList,
                        natureMap = natureList.associateBy { it.natureId },
                    )
                }
            }
        }
    }

    fun selectPlayerSlotUserPokemon(slotIndex: Int, userPokemon: UserPokemonEntity) {
        val pokemonName = _uiState.value.pokemonList
            .firstOrNull { it.pokemonId == userPokemon.pokemonId }
            ?.pokemonName ?: "ID:${userPokemon.pokemonId}"
        val label = if (userPokemon.nickname.isNotBlank()) {
            "${userPokemon.nickname}（$pokemonName）"
        } else {
            pokemonName
        }
        updateSlot(isPlayer = true, slotIndex = slotIndex) {
            SimSlotDraft(
                userPokemonId = userPokemon.userPokemonId,
                pokemonId = userPokemon.pokemonId,
                displayName = label,
            )
        }
    }

    fun selectSlotMasterPokemon(isPlayer: Boolean, slotIndex: Int, pokemon: PokemonEntity) {
        updateSlot(isPlayer = isPlayer, slotIndex = slotIndex) {
            SimSlotDraft(
                userPokemonId = null,
                pokemonId = pokemon.pokemonId,
                displayName = pokemon.pokemonName,
            )
        }
    }

    fun selectPolicyProfile(profile: OpponentPolicyProfile) {
        _uiState.update { it.copy(selectedProfile = profile) }
        val currentBattle = _uiState.value.battleState ?: return
        recomputeRecommendations(currentBattle, profile)
    }

    fun startBattle() {
        val current = _uiState.value
        val pokemonMap = current.pokemonList.associateBy { it.pokemonId }
        val userMap = current.userPokemonList.associateBy { it.userPokemonId }
        val moveMap = current.moveList.associateBy { it.moveId }

        viewModelScope.launch(Dispatchers.Default) {
            ensureMasterCachesLoaded(current.pokemonList, current.moveList)

            val playerTeam = current.playerSlots.mapNotNull { slot ->
                buildBattlePokemon(slot, userMap, pokemonMap, current.natureMap, moveMap, current.moveList)
            }
            val opponentTeam = current.opponentSlots.mapNotNull { slot ->
                buildBattlePokemon(slot, userMap, pokemonMap, current.natureMap, moveMap, current.moveList)
            }
            if (playerTeam.isEmpty() || opponentTeam.isEmpty()) return@launch

            val initialState = BattleState(
                player = TeamState(team = playerTeam, activeIndex = 0),
                opponent = TeamState(team = opponentTeam, activeIndex = 0),
                turn = 1,
            )
            val initialBeliefs = opponentTeam.map { opp ->
                PokemonStatBelief.initial(opp.participant.pokemon, opp.participant.level)
            }

            _uiState.update {
                it.copy(
                    battleState = initialState,
                    opponentBeliefs = initialBeliefs,
                    battleLogs = listOf("対戦開始: ${playerTeam[0].displayName} vs ${opponentTeam[0].displayName}"),
                )
            }
            recomputeRecommendations(initialState, _uiState.value.selectedProfile)
        }
    }

    fun resetBattle() {
        _uiState.update {
            it.copy(
                battleState = null,
                recommendations = emptyList(),
                opponentBeliefs = emptyList(),
                battleLogs = emptyList(),
            )
        }
    }

    /**
     * 自分の選択行動と相手の予測最有力行動（または指定行動）で1ターン進める。
     */
    fun executeTurn(playerAction: BattleAction, opponentAction: BattleAction? = null) {
        val current = _uiState.value
        val state = current.battleState ?: return
        if (state.isTerminal) return

        viewModelScope.launch(Dispatchers.Default) {
            val lookup = createTypeLookup()
            val resolver = createTurnResolver(lookup)
            val policy = OpponentPolicy(resolver, lookup, current.selectedProfile)

            val resolvedOppAction = opponentAction
                ?: policy.predictActions(state).firstOrNull()?.action
                ?: state.opponent.legalActions().firstOrNull()
                ?: return@launch

            val outcomes = resolver.resolveTurn(state, playerAction, resolvedOppAction)
            val mostLikely = outcomes.maxByOrNull { it.probability } ?: return@launch

            _uiState.update {
                it.copy(
                    battleState = mostLikely.state,
                    battleLogs = (it.battleLogs + "--- Turn ${state.turn} ---" + mostLikely.log).takeLast(30),
                )
            }
            recomputeRecommendations(mostLikely.state, _uiState.value.selectedProfile)
        }
    }

    /**
     * 行動順の観測から、場の相手ポケモンのS実数値範囲を絞り込む。
     */
    fun recordTurnOrderObservation(opponentMovedFirst: Boolean) {
        val current = _uiState.value
        val state = current.battleState ?: return
        val oppIdx = state.opponent.activeIndex
        val belief = current.opponentBeliefs.getOrNull(oppIdx) ?: return

        val estimator = StatEstimator(createTypeLookup())
        val updatedBelief = estimator.updateFromTurnOrder(
            belief = belief,
            playerEffectiveSpeed = state.player.active.effectiveSpeed,
            opponentSpeedRank = state.opponent.active.participant.speedRank,
            opponentMovedFirst = opponentMovedFirst,
        )

        val updatedList = current.opponentBeliefs.toMutableList()
        updatedList[oppIdx] = updatedBelief
        _uiState.update { it.copy(opponentBeliefs = updatedList) }
    }

    /**
     * 相手から受けた実ダメージから、相手火力EV下限とS努力値上限を更新する。
     */
    fun recordDamageTakenObservation(move: MoveEntity, observedDamage: Int) {
        val current = _uiState.value
        val state = current.battleState ?: return
        val oppIdx = state.opponent.activeIndex
        val belief = current.opponentBeliefs.getOrNull(oppIdx) ?: return

        viewModelScope.launch(Dispatchers.Default) {
            val estimator = StatEstimator(createTypeLookup())
            val updatedBelief = estimator.updateFromDamageTaken(
                belief = belief,
                opponentMove = move,
                playerDefender = state.player.active.participant,
                observedDamage = observedDamage,
                opponentAttackRank = state.opponent.active.participant.attackRank,
            )
            val updatedList = _uiState.value.opponentBeliefs.toMutableList()
            if (oppIdx in updatedList.indices) {
                updatedList[oppIdx] = updatedBelief
                _uiState.update { it.copy(opponentBeliefs = updatedList) }
            }
        }
    }

    private fun recomputeRecommendations(
        state: BattleState,
        profile: OpponentPolicyProfile,
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            val lookup = createTypeLookup()
            val resolver = createTurnResolver(lookup)
            val policy = OpponentPolicy(resolver, lookup, profile)
            val evaluator = MatchEvaluator(resolver)
            val engine = ExpectimaxEngine(resolver, policy, evaluator)

            val recs = if (state.isTerminal) {
                emptyList()
            } else {
                engine.evaluatePlayerActions(state, depth = 1)
            }
            _uiState.update { it.copy(recommendations = recs) }
        }
    }

    private fun updateSlot(
        isPlayer: Boolean,
        slotIndex: Int,
        transform: (SimSlotDraft) -> SimSlotDraft,
    ) {
        _uiState.update { current ->
            val nextPlayer = if (isPlayer) {
                current.playerSlots.mapIndexed { idx, s -> if (idx == slotIndex) transform(s) else s }
            } else {
                current.playerSlots
            }
            val nextOpponent = if (!isPlayer) {
                current.opponentSlots.mapIndexed { idx, s -> if (idx == slotIndex) transform(s) else s }
            } else {
                current.opponentSlots
            }
            val ready = nextPlayer.any { it.pokemonId != null } && nextOpponent.any { it.pokemonId != null }
            current.copy(
                playerSlots = nextPlayer,
                opponentSlots = nextOpponent,
                isReadyToStart = ready,
            )
        }
    }

    private fun buildBattlePokemon(
        slot: SimSlotDraft,
        userMap: Map<Long, UserPokemonEntity>,
        pokemonMap: Map<Int, PokemonEntity>,
        natureMap: Map<Int, NatureEntity>,
        moveMap: Map<Int, MoveEntity>,
        allMoves: List<MoveEntity>,
    ): BattlePokemonState? {
        val pokemonId = slot.pokemonId ?: return null
        val pokemon = pokemonMap[pokemonId] ?: return null
        val userEntity = slot.userPokemonId?.let { userMap[it] }

        val participant = if (userEntity != null) {
            val itemName = userEntity.itemId?.let { cachedItemById[it]?.itemName }
            val abilityName = (userEntity.abilityId ?: pokemon.ability1Id)
                ?.let { cachedAbilityById[it]?.abilityName }
            BattleParticipant(
                pokemon = pokemon,
                level = userEntity.level,
                iv = userEntity.toIvStatSet(),
                ev = StatSet.normalizePoints(userEntity.toEvStatSet()),
                nature = MasterDataMapper.toNatureModifier(natureMap[userEntity.natureId]),
                itemName = itemName,
                abilityName = abilityName,
            )
        } else {
            val isPhysical = pokemon.baseAtk >= pokemon.baseSpa
            val ev = if (isPhysical) {
                StatSet(hp = 4, attack = 252, defense = 0, spAttack = 0, spDefense = 0, speed = 252)
            } else {
                StatSet(hp = 4, attack = 0, defense = 0, spAttack = 252, spDefense = 0, speed = 252)
            }
            val abilityName = pokemon.ability1Id?.let { cachedAbilityById[it]?.abilityName }
            BattleParticipant(
                pokemon = pokemon,
                level = 50,
                iv = StatSet.MAX_IV,
                ev = StatSet.normalizePoints(ev),
                nature = NatureModifier(null, null),
                abilityName = abilityName,
            )
        }

        val registeredMoves = userEntity?.moveIds()?.mapNotNull { it?.let(moveMap::get) }.orEmpty()
        val moves = if (registeredMoves.isNotEmpty()) {
            registeredMoves
        } else {
            pickDefaultMovesForPokemon(pokemon, allMoves)
        }

        return BattlePokemonState(
            displayName = slot.displayName,
            participant = participant,
            moves = moves,
        )
    }

    private fun pickDefaultMovesForPokemon(
        pokemon: PokemonEntity,
        allMoves: List<MoveEntity>,
    ): List<MoveEntity> {
        val preferPhysical = pokemon.baseAtk >= pokemon.baseSpa
        val preferredCategory = if (preferPhysical) "物理" else "特殊"
        val stabTypes = setOfNotNull(pokemon.type1Id, pokemon.type2Id)

        val stabMoves = allMoves
            .filter { it.typeId in stabTypes && (it.power ?: 0) in 60..120 && it.category.contains(preferredCategory) }
            .sortedByDescending { it.power ?: 0 }
            .take(2)

        val coverageMoves = allMoves
            .filter { it.typeId !in stabTypes && (it.power ?: 0) in 75..100 && it.category.contains(preferredCategory) }
            .sortedByDescending { it.power ?: 0 }
            .take(2)

        val combined = (stabMoves + coverageMoves).distinctBy { it.moveId }
        return if (combined.isNotEmpty()) {
            combined
        } else {
            allMoves.filter { (it.power ?: 0) > 0 }.take(4)
        }
    }

    private suspend fun ensureMasterCachesLoaded(
        pokemonList: List<PokemonEntity>,
        moveList: List<MoveEntity>,
    ) {
        megaFormRegistry.preload()
        if (cachedStatusById.isEmpty()) {
            cachedStatusById = masterDb.statusDao().getAllStatuses().associateBy { it.statusId }
        }
        if (cachedAbilityById.isEmpty()) {
            cachedAbilityById = masterDb.abilityDao().observeAll().first().associateBy { it.abilityId }
        }
        if (cachedItemById.isEmpty()) {
            cachedItemById = masterDb.itemDao().observeAll().first().associateBy { it.itemId }
        }
        if (cachedTypeChart.isNotEmpty()) return

        val typeIds = buildSet {
            pokemonList.forEach {
                add(it.type1Id)
                it.type2Id?.let(::add)
            }
            moveList.forEach { add(it.typeId) }
        }
        val dao = masterDb.typeChartDao()
        val map = HashMap<Pair<Int, Int>, Double>(typeIds.size * typeIds.size)
        for (atk in typeIds) {
            for (def in typeIds) {
                map[atk to def] = dao.getMultiplier(atk, def) ?: 1.0
            }
        }
        cachedTypeChart = map
    }

    private fun createTurnResolver(lookup: TypeChartLookup = createTypeLookup()): TurnResolver {
        return TurnResolver(
            typeChart = lookup,
            statusCatalog = cachedStatusById,
            megaEvolutionLookup = createMegaLookup(),
        )
    }

    private fun createMegaLookup(): MegaEvolutionLookup {
        return MegaEvolutionLookup { pokemon ->
            val spec = megaFormRegistry.findMegaForm(
                basePokemonId = pokemon.participant.pokemon.pokemonId,
                pokemonName = pokemon.displayName,
                megaStoneName = pokemon.participant.itemName,
            ) ?: return@MegaEvolutionLookup null

            val megaEntity = spec.applyTo(pokemon.participant.pokemon)
            val megaAbilityName = spec.ability1Id?.let { cachedAbilityById[it]?.abilityName }
                ?: pokemon.participant.abilityName
            pokemon.copy(
                displayName = spec.formName,
                participant = pokemon.participant.copy(
                    pokemon = megaEntity,
                    abilityName = megaAbilityName,
                ),
            )
        }
    }

    private fun createTypeLookup(): TypeChartLookup {
        val chart = cachedTypeChart
        return TypeChartLookup { moveTypeId, defType1Id, defType2Id ->
            val m1 = chart[moveTypeId to defType1Id] ?: 1.0
            val m2 = if (defType2Id != null && defType2Id != defType1Id) {
                chart[moveTypeId to defType2Id] ?: 1.0
            } else {
                1.0
            }
            m1 * m2
        }
    }
}

private data class QuadData(
    val userPokemonList: List<UserPokemonEntity>,
    val pokemonList: List<PokemonEntity>,
    val moveList: List<MoveEntity>,
    val natureList: List<NatureEntity>,
)