package com.example.pokemonchampionsbattlesupport.ui.party

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormSpec
import com.example.pokemonchampionsbattlesupport.data.repository.FavoritePartyExporter
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.ai.PartyScoreReport
import com.example.pokemonchampionsbattlesupport.domain.ai.PartyScorer
import com.example.pokemonchampionsbattlesupport.domain.ai.PartyScoringConfig
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import com.example.pokemonchampionsbattlesupport.ui.common.MegaStoneHelper
import com.example.pokemonchampionsbattlesupport.ui.userpokemon.UserPokemonViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PartyPokemonBrief(
    val userPokemonId: Long,
    val pokemonId: Int,
    val nickname: String,
    val displayName: String,
    val pokemonName: String,
    val type1Id: Int?,
    val type2Id: Int?,
    val natureName: String,
    val abilityName: String?,
    val itemId: Int?,
    val itemName: String?,
    val moveNames: List<String>,
    val actualStats: StatSet?,
    val statPoints: StatSet,
    val evSummary: String,
)

data class PartyListItem(
    val entity: PartyEntity,
    val slots: List<PartyPokemonBrief?>,
) {
    val memberCount: Int
        get() = slots.count { it != null }
}

data class PartyEditorState(
    val editingId: Long = 0L,
    val partyName: String = "",
    val slots: List<Long?> = List(6) { null },
    val memo: String = "",
    val isFavorite: Boolean = false,
    val saveError: String? = null,
) {
    val canSave: Boolean
        get() = partyName.isNotBlank()
}

data class PartyUiState(
    val parties: List<PartyListItem> = emptyList(),
    val availablePokemon: List<PartyPokemonBrief> = emptyList(),
    val editor: PartyEditorState? = null,
    val isScoring: Boolean = false,
    val scoreReport: PartyScoreReport? = null,
    val showActualStatsInCard: Boolean = true,
    val favoriteNotice: String? = null,
)

private data class PartyMasterLookup(
    val pokemonList: List<PokemonEntity>,
    val pokemonMap: Map<Int, PokemonEntity>,
    val natureMap: Map<Int, NatureEntity>,
    val abilityMap: Map<Int, AbilityEntity>,
    val itemMap: Map<Int, ItemEntity>,
    val moveMap: Map<Int, MoveEntity>,
)

private data class PartyScoringUiState(
    val isScoring: Boolean = false,
    val report: PartyScoreReport? = null,
)

private data class PartyUiControls(
    val editor: PartyEditorState?,
    val scoring: PartyScoringUiState,
    val showActualStatsInCard: Boolean,
    val favoriteNotice: String?,
)

class PartyViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val settingsRepo = AppSettingsRepository.getInstance(application)
    private val metaPriorRegistry = MetaPriorRegistry(application)
    private val megaFormRegistry = MegaFormRegistry(application)
    private val _megaForms = MutableStateFlow<List<MegaFormSpec>>(emptyList())
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    private val _editorState = MutableStateFlow<PartyEditorState?>(null)
    private val _scoringState = MutableStateFlow(PartyScoringUiState())
    private val _favoriteNotice = MutableStateFlow<String?>(null)
    private var scoringJob: Job? = null

    private var cachedTypeChart: Map<Pair<Int, Int>, Double>? = null

    init {
        viewModelScope.launch {
            megaFormRegistry.preload()
            _megaForms.value = megaFormRegistry.allForms()
            FavoritePartyExporter.export(getApplication())
        }
    }

    private val masterLookupFlow: Flow<PartyMasterLookup> = combine(
        masterDb.pokemonDao().observeAll(),
        masterDb.natureDao().observeAll(),
        masterDb.abilityDao().observeAll(),
        masterDb.itemDao().observeAll(),
        masterDb.moveDao().observeAll(),
    ) { pokemon, natures, abilities, items, moves ->
        PartyMasterLookup(
            pokemonList = pokemon,
            pokemonMap = pokemon.associateBy { it.pokemonId },
            natureMap = natures.associateBy { it.natureId },
            abilityMap = abilities.associateBy { it.abilityId },
            itemMap = items.associateBy { it.itemId },
            moveMap = moves.associateBy { it.moveId },
        )
    }

    private val controlsFlow: Flow<PartyUiControls> = combine(
        _editorState,
        _scoringState,
        settingsRepo.settings,
        _favoriteNotice,
    ) { editor, scoring, appSettings, favNotice ->
        PartyUiControls(
            editor = editor,
            scoring = scoring,
            showActualStatsInCard = appSettings.showActualStatsInCard,
            favoriteNotice = favNotice,
        )
    }

    val uiState: StateFlow<PartyUiState> = combine(
        userRepository.observeParties(),
        userRepository.observeUserPokemon(),
        masterLookupFlow,
        controlsFlow,
        _megaForms,
    ) { partyEntities, userPokemonEntities, lookup, controls, megaForms ->
        val sortedEntities = userPokemonEntities.sortedWith(
            compareBy<UserPokemonEntity>(
                { lookup.pokemonMap[it.pokemonId]?.type1Id ?: Int.MAX_VALUE },
                { it.pokemonId % 10000 },
                { it.pokemonId },
            ),
        )
        val briefs = sortedEntities.map { entity ->
            val master = lookup.pokemonMap[entity.pokemonId]
            val nature = lookup.natureMap[entity.natureId]
            val itemName = entity.itemId?.let { lookup.itemMap[it]?.itemName }
            val pokemonName = master?.pokemonName ?: "ID:${entity.pokemonId}"
            val displayName = if (entity.nickname.isNotBlank()) {
                "${entity.nickname}（$pokemonName）"
            } else {
                pokemonName
            }
            val points = StatSet.normalizePoints(entity.toEvStatSet())
            val actualStats = master?.let { p ->
                StatCalculator.calculateActualStats(
                    base = StatSet(p.baseHp, p.baseAtk, p.baseDef, p.baseSpa, p.baseSpd, p.baseSpe),
                    iv = StatSet.MAX_IV,
                    ev = points,
                    nature = MasterDataMapper.toNatureModifier(nature),
                    level = entity.level,
                )
            }
            val moveNames = entity.moveIds().mapNotNull { id -> id?.let { lookup.moveMap[it]?.moveName } }

            // 育成画面と同じロジックでメガシンカ姿を解決（DBのmega_evolutions優先＋名前フォールバック）
            val dbMegaSpec = if (master != null && entity.itemId != null) {
                megaForms.firstOrNull {
                    it.basePokemonId == master.pokemonId && it.megaStoneItemId == entity.itemId
                } ?: itemName?.let { raw ->
                    val clean = raw.replace(" ", "").replace("　", "")
                    megaForms.firstOrNull {
                        it.basePokemonId == master.pokemonId &&
                            it.megaStoneName?.replace(" ", "")?.replace("　", "") == clean
                    }
                }
            } else {
                null
            }
            val megaForm = dbMegaSpec?.let { spec ->
                lookup.pokemonMap[spec.formPokemonId] ?: master?.let { spec.applyTo(it) }
            } ?: MegaStoneHelper.resolveMegaFormEntity(
                basePokemon = master,
                itemName = itemName,
                pokemonList = lookup.pokemonList,
            )

            PartyPokemonBrief(
                userPokemonId = entity.userPokemonId,
                pokemonId = megaForm?.pokemonId ?: entity.pokemonId,
                nickname = entity.nickname,
                displayName = displayName,
                pokemonName = pokemonName,
                type1Id = megaForm?.type1Id ?: master?.type1Id,
                type2Id = megaForm?.type2Id ?: master?.type2Id,
                natureName = nature?.natureName ?: "不明",
                abilityName = (megaForm?.ability1Id ?: entity.abilityId)?.let { lookup.abilityMap[it]?.abilityName },
                itemId = entity.itemId,
                itemName = itemName,
                moveNames = moveNames,
                actualStats = actualStats,
                statPoints = points,
                evSummary = UserPokemonViewModel.formatEvSummary(points),
            )
        }
        val briefMap = briefs.associateBy { it.userPokemonId }

        val partyItems = partyEntities.map { party ->
            PartyListItem(
                entity = party,
                slots = party.slotIds().map { id -> id?.let { briefMap[it] } },
            )
        }

        PartyUiState(
            parties = partyItems,
            availablePokemon = briefs,
            editor = controls.editor,
            isScoring = controls.scoring.isScoring,
            scoreReport = controls.scoring.report,
            showActualStatsInCard = controls.showActualStatsInCard,
            favoriteNotice = controls.favoriteNotice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PartyUiState(),
    )

    fun startCreate() {
        _editorState.value = PartyEditorState()
    }

    fun startEdit(entity: PartyEntity) {
        _editorState.value = PartyEditorState(
            editingId = entity.partyId,
            partyName = entity.partyName,
            slots = entity.slotIds(),
            memo = entity.memo,
            isFavorite = entity.isFavorite,
        )
    }

    /**
     * 編成画面で登録済みパーティを △(-1) / ▽(+1) で切り替える。
     */
    fun switchEditorParty(delta: Int) {
        val currentEditor = _editorState.value ?: return
        val parties = uiState.value.parties
        if (parties.size < 2) return
        val currentIndex = parties.indexOfFirst { it.entity.partyId == currentEditor.editingId }
        val nextIndex = if (currentIndex < 0) {
            0
        } else {
            (currentIndex + delta + parties.size) % parties.size
        }
        startEdit(parties[nextIndex].entity)
    }

    fun closeEditor() {
        _editorState.value = null
    }

    fun clearSaveError() {
        _editorState.update { it?.copy(saveError = null) }
    }

    fun updatePartyName(value: String) {
        _editorState.update { it?.copy(partyName = value) }
    }

    fun updateMemo(value: String) {
        _editorState.update { it?.copy(memo = value) }
    }

    fun assignSlot(slotIndex: Int, userPokemonId: Long?) {
        if (slotIndex !in 0..5) return
        _editorState.update { current ->
            if (current == null) return@update null
            val updated = current.slots.toMutableList()
            if (userPokemonId != null) {
                for (i in updated.indices) {
                    if (updated[i] == userPokemonId) {
                        updated[i] = null
                    }
                }
            }
            updated[slotIndex] = userPokemonId
            current.copy(slots = updated)
        }
    }

    fun saveCurrent() {
        val editor = _editorState.value ?: return
        val trimmedName = editor.partyName.trim()
        if (trimmedName.isEmpty()) return

        viewModelScope.launch {
            val duplicatePartyName = withContext(Dispatchers.IO) {
                val userPokemonMap = userDb.userPokemonDao().observeAll().first()
                    .associateBy { it.userPokemonId }
                val targetPokemonIds = editor.slots
                    .mapNotNull { uid -> uid?.let { userPokemonMap[it]?.pokemonId } }
                    .sorted()

                if (targetPokemonIds.size == 6) {
                    val existingParties = userRepository.observeParties().first()
                    existingParties.firstOrNull { existing ->
                        if (existing.partyId == editor.editingId) return@firstOrNull false
                        val existingIds = existing.slotIds()
                            .mapNotNull { uid -> uid?.let { userPokemonMap[it]?.pokemonId } }
                            .sorted()
                        existingIds.size == 6 && existingIds == targetPokemonIds
                    }?.partyName
                } else {
                    null
                }
            }

            if (duplicatePartyName != null) {
                _editorState.update {
                    it?.copy(saveError = "同様の編成のパーティ（$duplicatePartyName）がすでに存在します")
                }
                return@launch
            }

            val entity = PartyEntity(
                partyId = editor.editingId,
                partyName = trimmedName,
                slot1UserPokemonId = editor.slots.getOrNull(0),
                slot2UserPokemonId = editor.slots.getOrNull(1),
                slot3UserPokemonId = editor.slots.getOrNull(2),
                slot4UserPokemonId = editor.slots.getOrNull(3),
                slot5UserPokemonId = editor.slots.getOrNull(4),
                slot6UserPokemonId = editor.slots.getOrNull(5),
                memo = editor.memo.trim(),
                isFavorite = editor.isFavorite,
            )
            userRepository.saveParty(entity)
            FavoritePartyExporter.export(getApplication())
            _editorState.value = null
        }
    }

    fun deleteParty(partyId: Long) {
        viewModelScope.launch {
            userRepository.deleteParty(partyId)
            FavoritePartyExporter.export(getApplication())
        }
    }

    fun clearFavoriteNotice() {
        _favoriteNotice.value = null
    }

    fun toggleFavorite(party: PartyListItem) {
        viewModelScope.launch {
            val target = !party.entity.isFavorite
            if (target) {
                val currentCount = withContext(Dispatchers.IO) { userRepository.countFavoriteParties() }
                if (currentCount >= FavoritePartyExporter.MAX_FAVORITE_PARTIES) {
                    _favoriteNotice.value = "お気に入りパーティは最大${FavoritePartyExporter.MAX_FAVORITE_PARTIES}件までです。他の★を解除してから設定してください。"
                    return@launch
                }
            }
            withContext(Dispatchers.IO) {
                userRepository.setPartyFavorite(party.entity.partyId, target)
            }
            FavoritePartyExporter.export(getApplication())
            if (target && party.memberCount < 6) {
                _favoriteNotice.value = "★登録しました（現在${party.memberCount}/6体）。自己対戦シミュレーションの10%枠では6体揃った★パーティが対象になります。"
            }
        }
    }

    fun scoreParty(party: PartyListItem) {
        runScoring(
            partyName = party.entity.partyName,
            slotUserPokemonIds = party.entity.slotIds(),
        )
    }

    fun scoreEditor() {
        val editor = _editorState.value ?: return
        runScoring(
            partyName = editor.partyName.ifBlank { "編成中のパーティ" },
            slotUserPokemonIds = editor.slots,
        )
    }

    fun dismissScoreReport() {
        scoringJob?.cancel()
        _scoringState.value = PartyScoringUiState(isScoring = false, report = null)
    }

    private fun runScoring(
        partyName: String,
        slotUserPokemonIds: List<Long?>,
        config: PartyScoringConfig = PartyScoringConfig.DEFAULT,
    ) {
        scoringJob?.cancel()
        _scoringState.value = PartyScoringUiState(isScoring = true, report = null)

        scoringJob = viewModelScope.launch {
            val report = withContext(Dispatchers.Default) {
                val data = withContext(Dispatchers.IO) {
                    metaPriorRegistry.ensureLoaded()
                    val pokemonList = masterDb.pokemonDao().observeAll().first()
                    val moveList = masterDb.moveDao().observeAll().first()
                    val natureMap = masterDb.natureDao().observeAll().first().associateBy { it.natureId }
                    val abilityMap = masterDb.abilityDao().observeAll().first().associateBy { it.abilityId }
                    val itemMap = masterDb.itemDao().observeAll().first().associateBy { it.itemId }
                    val userPokemonMap = userDb.userPokemonDao().observeAll().first()
                        .associateBy { it.userPokemonId }

                    val typeChart = cachedTypeChart ?: buildTypeChartCache(pokemonList, moveList).also {
                        cachedTypeChart = it
                    }

                    ScoringLoadedData(
                        pokemonList = pokemonList,
                        pokemonById = pokemonList.associateBy { it.pokemonId },
                        pokemonByName = pokemonList.associateBy { it.pokemonName.trim() },
                        moveList = moveList,
                        moveById = moveList.associateBy { it.moveId },
                        moveByName = moveList.associateBy { it.moveName },
                        natureMap = natureMap,
                        abilityNameById = abilityMap.mapValues { it.value.abilityName },
                        itemNameById = itemMap.mapValues { it.value.itemName },
                        userPokemonMap = userPokemonMap,
                        metaPriors = metaPriorRegistry.allEntries(),
                        typeChart = typeChart,
                    )
                }

                val members = slotUserPokemonIds
                    .mapNotNull { id -> id?.let { data.userPokemonMap[it] } }
                    .mapNotNull { userEntity -> buildBattlePokemonState(userEntity, data) }

                val typeLookup = TypeChartLookup { moveTypeId, defType1Id, defType2Id ->
                    val m1 = data.typeChart[moveTypeId to defType1Id] ?: 1.0
                    val m2 = if (defType2Id != null && defType2Id != defType1Id) {
                        data.typeChart[moveTypeId to defType2Id] ?: 1.0
                    } else {
                        1.0
                    }
                    m1 * m2
                }

                val scorer = PartyScorer(typeChart = typeLookup, config = config)
                scorer.scoreParty(
                    partyName = partyName,
                    members = members,
                    metaPriors = data.metaPriors,
                    pokemonById = data.pokemonById,
                    pokemonByName = data.pokemonByName,
                    moveByName = data.moveByName,
                    abilityNameById = data.abilityNameById,
                    moveCatalog = data.moveList,
                )
            }

            _scoringState.value = PartyScoringUiState(isScoring = false, report = report)
        }
    }

    private suspend fun buildTypeChartCache(
        pokemonList: List<PokemonEntity>,
        moveList: List<MoveEntity>,
    ): Map<Pair<Int, Int>, Double> {
        val typeIds = buildSet {
            pokemonList.forEach {
                add(it.type1Id)
                it.type2Id?.let(::add)
            }
            moveList.forEach { add(it.typeId) }
        }
        val dao = masterDb.typeChartDao()
        val chart = HashMap<Pair<Int, Int>, Double>(typeIds.size * typeIds.size)
        for (atk in typeIds) {
            for (def in typeIds) {
                chart[atk to def] = dao.getMultiplier(atk, def) ?: 1.0
            }
        }
        return chart
    }

    private fun buildBattlePokemonState(
        userEntity: UserPokemonEntity,
        data: ScoringLoadedData,
    ): BattlePokemonState? {
        val rawPokemon = data.pokemonById[userEntity.pokemonId] ?: return null
        val pokemon = MegaStoneHelper.findBaseFormEntity(rawPokemon, data.pokemonList)
        val itemName = userEntity.itemId?.let { data.itemNameById[it] }
        val abilityName = (userEntity.abilityId ?: pokemon.ability1Id)?.let { data.abilityNameById[it] }
        val participant = BattleParticipant(
            pokemon = pokemon,
            level = userEntity.level,
            iv = StatSet.MAX_IV,
            ev = StatSet.normalizePoints(userEntity.toEvStatSet()),
            nature = MasterDataMapper.toNatureModifier(data.natureMap[userEntity.natureId]),
            itemName = itemName,
            abilityName = abilityName,
        )
        val registeredMoves = userEntity.moveIds().mapNotNull { it?.let(data.moveById::get) }
        val moves = if (registeredMoves.isNotEmpty()) {
            registeredMoves
        } else {
            val preferPhysical = pokemon.baseAtk >= pokemon.baseSpa
            val preferredCat = if (preferPhysical) "物理" else "特殊"
            val stabTypes = setOfNotNull(pokemon.type1Id, pokemon.type2Id)
            data.moveList
                .filter { it.typeId in stabTypes && (it.power ?: 0) in 60..120 && it.category.contains(preferredCat) }
                .sortedByDescending { it.power ?: 0 }
                .take(4)
                .ifEmpty { data.moveList.filter { (it.power ?: 0) > 0 }.take(4) }
        }
        val label = if (userEntity.nickname.isNotBlank()) {
            "${userEntity.nickname}（${pokemon.pokemonName}）"
        } else {
            pokemon.pokemonName
        }
        return BattlePokemonState(
            displayName = label,
            participant = participant,
            currentHp = participant.actualStats.hp.coerceAtLeast(1),
            moves = moves,
            isRevealedInMatch = true,
        )
    }

    private data class ScoringLoadedData(
        val pokemonList: List<PokemonEntity>,
        val pokemonById: Map<Int, PokemonEntity>,
        val pokemonByName: Map<String, PokemonEntity>,
        val moveList: List<MoveEntity>,
        val moveById: Map<Int, MoveEntity>,
        val moveByName: Map<String, MoveEntity>,
        val natureMap: Map<Int, NatureEntity>,
        val abilityNameById: Map<Int, String>,
        val itemNameById: Map<Int, String>,
        val userPokemonMap: Map<Long, UserPokemonEntity>,
        val metaPriors: List<com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior>,
        val typeChart: Map<Pair<Int, Int>, Double>,
    )
}