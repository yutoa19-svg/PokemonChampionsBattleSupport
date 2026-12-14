package com.example.pokemonchampionsbattlesupport.ui.userpokemon

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormSpec
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.ui.common.MegaStoneHelper
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MasterCatalog(
    val pokemonList: List<PokemonEntity> = emptyList(),
    val natureList: List<NatureEntity> = emptyList(),
    val abilityList: List<AbilityEntity> = emptyList(),
    val itemList: List<ItemEntity> = emptyList(),
    val moveList: List<MoveEntity> = emptyList(),
    val megaForms: List<MegaFormSpec> = emptyList(),
) {
    val megaFormPokemonIds: Set<Int> by lazy {
        megaForms.map { it.formPokemonId }.toSet()
    }
    val megaStoneItemIds: Set<Int> by lazy {
        megaForms.mapNotNull { it.megaStoneItemId }.toSet()
    }
}

data class UserPokemonListItem(
    val entity: UserPokemonEntity,
    val displayPokemonId: Int,
    val pokemonName: String,
    val natureName: String,
    val abilityName: String?,
    val itemName: String?,
    val moveNames: List<String>,
    val actualStats: StatSet?,
    val statPoints: StatSet,
    val evSummary: String,
)

data class UserPokemonEditorState(
    val editingId: Long = 0L,
    val pokemonId: Int? = null,
    val nickname: String = "",
    val level: Int = 50,
    val natureId: Int? = null,
    val abilityId: Int? = null,
    val itemId: Int? = null,
    // 能力ポイント（各0〜32・合計66）
    val ptHp: Int = 0,
    val ptAtk: Int = 0,
    val ptDef: Int = 0,
    val ptSpa: Int = 0,
    val ptSpd: Int = 0,
    val ptSpe: Int = 0,
    val move1Id: Int? = null,
    val move2Id: Int? = null,
    val move3Id: Int? = null,
    val move4Id: Int? = null,
    val memo: String = "",
) {
    val pointTotal: Int
        get() = ptHp + ptAtk + ptDef + ptSpa + ptSpd + ptSpe

    val pointRemaining: Int
        get() = (StatSet.MAX_TOTAL_STAT_POINTS - pointTotal).coerceAtLeast(0)

    val canSave: Boolean
        get() = pokemonId != null && natureId != null && pointTotal <= StatSet.MAX_TOTAL_STAT_POINTS

    fun toStatPointSet(): StatSet = StatSet(ptHp, ptAtk, ptDef, ptSpa, ptSpd, ptSpe)

    fun getStatPoint(stat: StatType): Int = when (stat) {
        StatType.HP -> ptHp
        StatType.ATTACK -> ptAtk
        StatType.DEFENSE -> ptDef
        StatType.SP_ATTACK -> ptSpa
        StatType.SP_DEFENSE -> ptSpd
        StatType.SPEED -> ptSpe
    }

    fun getMoveId(slotIndex: Int): Int? = when (slotIndex) {
        0 -> move1Id
        1 -> move2Id
        2 -> move3Id
        3 -> move4Id
        else -> null
    }
}

data class UserPokemonUiState(
    val savedList: List<UserPokemonListItem> = emptyList(),
    val catalog: MasterCatalog = MasterCatalog(),
    val editor: UserPokemonEditorState? = null,
    val learnableMoves: List<MoveSummary> = emptyList(),
    val selectedMetaPrior: PokemonMetaPrior? = null,
    val showActualStatsInCard: Boolean = true,
)

class UserPokemonViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val settingsRepo = AppSettingsRepository.getInstance(application)
    private val metaPriorRegistry = MetaPriorRegistry(application)
    private val megaFormRegistry = MegaFormRegistry(application)
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    private val _editorState = MutableStateFlow<UserPokemonEditorState?>(null)
    private val _metaPriorList = MutableStateFlow<List<PokemonMetaPrior>>(emptyList())
    private val _megaForms = MutableStateFlow<List<MegaFormSpec>>(emptyList())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            metaPriorRegistry.ensureLoaded()
            _metaPriorList.value = metaPriorRegistry.allEntries()
        }
        viewModelScope.launch(Dispatchers.IO) {
            megaFormRegistry.preload()
            _megaForms.value = megaFormRegistry.allForms()
        }
    }

    private val rawCatalogFlow: Flow<MasterCatalog> = combine(
        masterDb.pokemonDao().observeAll(),
        masterDb.natureDao().observeAll(),
        masterDb.abilityDao().observeAll(),
        masterDb.itemDao().observeAll(),
        masterDb.moveDao().observeAll(),
    ) { pokemon, natures, abilities, items, moves ->
        MasterCatalog(
            pokemonList = pokemon,
            natureList = natures,
            abilityList = abilities,
            itemList = items,
            moveList = moves,
        )
    }

    private val masterCatalogFlow: Flow<MasterCatalog> = combine(
        rawCatalogFlow,
        _megaForms,
    ) { catalog, megaForms ->
        catalog.copy(megaForms = megaForms)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val learnableMovesFlow: Flow<List<MoveSummary>> = _editorState
        .map { it?.pokemonId }
        .distinctUntilChanged()
        .flatMapLatest { pokemonId ->
            if (pokemonId == null) {
                flowOf(emptyList())
            } else {
                masterDb.moveDao().observeForPokemon(pokemonId)
            }
        }

    private val baseDataFlow = combine(
        userRepository.observeUserPokemon(),
        masterCatalogFlow,
        _editorState,
        learnableMovesFlow,
    ) { savedEntities, catalog, editor, learnableMoves ->
        Quad(savedEntities, catalog, editor, learnableMoves)
    }

    val uiState: StateFlow<UserPokemonUiState> = combine(
        baseDataFlow,
        _metaPriorList,
        settingsRepo.settings,
    ) { (savedEntities, catalog, editor, learnableMoves), metaPriors, appSettings ->
        val pokemonMap = catalog.pokemonList.associateBy { it.pokemonId }
        val natureMap = catalog.natureList.associateBy { it.natureId }
        val abilityMap = catalog.abilityList.associateBy { it.abilityId }
        val itemMap = catalog.itemList.associateBy { it.itemId }
        val moveMap = catalog.moveList.associateBy { it.moveId }

        val items = savedEntities.map { entity ->
            val pokemon = pokemonMap[entity.pokemonId]
            val nature = natureMap[entity.natureId]
            val itemName = entity.itemId?.let { itemMap[it]?.itemName }
            val points = StatSet.normalizePoints(entity.toEvStatSet())
            val megaForm = resolveMegaFormEntity(
                basePokemon = pokemon,
                itemId = entity.itemId,
                itemName = itemName,
                catalog = catalog,
                pokemonMap = pokemonMap,
            )
            val statTarget = megaForm ?: pokemon
            val actualStats = statTarget?.let { p ->
                StatCalculator.calculateActualStats(
                    base = StatSet(p.baseHp, p.baseAtk, p.baseDef, p.baseSpa, p.baseSpd, p.baseSpe),
                    iv = StatSet.MAX_IV,
                    ev = points,
                    nature = MasterDataMapper.toNatureModifier(nature),
                    level = entity.level,
                )
            }
            val moves = entity.moveIds().mapNotNull { id -> id?.let { moveMap[it]?.moveName } }

            val resolvedAbilityId = megaForm?.ability1Id ?: entity.abilityId
            UserPokemonListItem(
                entity = entity,
                displayPokemonId = megaForm?.pokemonId ?: entity.pokemonId,
                pokemonName = pokemon?.pokemonName ?: "ID:${entity.pokemonId}",
                natureName = nature?.natureName ?: "不明",
                abilityName = resolvedAbilityId?.let { abilityMap[it]?.abilityName },
                itemName = itemName,
                moveNames = moves,
                actualStats = actualStats,
                statPoints = points,
                evSummary = formatEvSummary(points),
            )
        }.sortedWith(
            compareBy<UserPokemonListItem>(
                { pokemonMap[it.entity.pokemonId]?.type1Id ?: Int.MAX_VALUE },
                { it.entity.pokemonId % 10000 },
                { it.entity.pokemonId },
            ),
        )

        val selectedPokemon = editor?.pokemonId?.let { pokemonMap[it] }
        val selectedPrior = selectedPokemon?.let { findMetaPriorForPokemon(it, metaPriors) }

        UserPokemonUiState(
            savedList = items,
            catalog = catalog,
            editor = editor,
            learnableMoves = learnableMoves,
            selectedMetaPrior = selectedPrior,
            showActualStatsInCard = appSettings.showActualStatsInCard,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = UserPokemonUiState(),
    )

    fun startCreate() {
        val defaultNatureId = uiState.value.catalog.natureList.firstOrNull()?.natureId
        _editorState.value = UserPokemonEditorState(natureId = defaultNatureId)
    }

    fun startEdit(entity: UserPokemonEntity) {
        val points = StatSet.normalizePoints(entity.toEvStatSet())
        _editorState.value = UserPokemonEditorState(
            editingId = entity.userPokemonId,
            pokemonId = entity.pokemonId,
            nickname = entity.nickname,
            level = entity.level,
            natureId = entity.natureId,
            abilityId = entity.abilityId,
            itemId = entity.itemId,
            ptHp = points.hp,
            ptAtk = points.attack,
            ptDef = points.defense,
            ptSpa = points.spAttack,
            ptSpd = points.spDefense,
            ptSpe = points.speed,
            move1Id = entity.move1Id,
            move2Id = entity.move2Id,
            move3Id = entity.move3Id,
            move4Id = entity.move4Id,
            memo = entity.memo,
        )
    }

    fun closeEditor() {
        _editorState.value = null
    }

    fun selectPokemon(pokemon: PokemonEntity) {
        val catalog = uiState.value.catalog
        _editorState.update { current ->
            if (current == null) return@update null
            val changed = current.pokemonId != pokemon.pokemonId
            val currentItem = current.itemId?.let { id -> catalog.itemList.find { it.itemId == id } }
            val isCurrentMegaStone = currentItem != null && (
                    currentItem.itemId in catalog.megaStoneItemIds ||
                            MegaStoneHelper.isMegaStoneItem(currentItem)
                    )
            val nextItemId = if (changed && isCurrentMegaStone) {
                val dbOptionItemId = catalog.megaForms
                    .firstOrNull { it.basePokemonId == pokemon.pokemonId && it.megaStoneItemId != null }
                    ?.megaStoneItemId
                dbOptionItemId
                    ?: MegaStoneHelper.findMegaStoneOptionsForPokemon(
                        basePokemon = pokemon,
                        items = catalog.itemList,
                        pokemonList = catalog.pokemonList,
                    ).firstOrNull()?.item?.itemId
                    ?: MegaStoneHelper.findFallbackMegaStone(catalog.itemList)?.itemId
            } else {
                current.itemId
            }
            current.copy(
                pokemonId = pokemon.pokemonId,
                abilityId = if (changed) pokemon.ability1Id else current.abilityId,
                itemId = nextItemId,
                move1Id = if (changed) null else current.move1Id,
                move2Id = if (changed) null else current.move2Id,
                move3Id = if (changed) null else current.move3Id,
                move4Id = if (changed) null else current.move4Id,
            )
        }
    }

    fun updateNickname(value: String) {
        _editorState.update { it?.copy(nickname = value) }
    }

    fun selectNature(natureId: Int) {
        _editorState.update { it?.copy(natureId = natureId) }
    }

    fun selectAbility(abilityId: Int?) {
        _editorState.update { it?.copy(abilityId = abilityId) }
    }

    fun selectItem(itemId: Int?) {
        val catalog = uiState.value.catalog
        val pokemonMap = catalog.pokemonList.associateBy { it.pokemonId }
        val itemMap = catalog.itemList.associateBy { it.itemId }
        _editorState.update { current ->
            if (current == null) return@update null
            val basePokemon = current.pokemonId?.let { pokemonMap[it] }
            val itemName = itemId?.let { itemMap[it]?.itemName }
            val megaForm = resolveMegaFormEntity(
                basePokemon = basePokemon,
                itemId = itemId,
                itemName = itemName,
                catalog = catalog,
                pokemonMap = pokemonMap,
            )
            val baseAbilityIds = listOfNotNull(
                basePokemon?.ability1Id,
                basePokemon?.ability2Id,
                basePokemon?.ability3Id,
            )
            val nextAbilityId = when {
                megaForm != null -> megaForm.ability1Id
                current.abilityId != null && baseAbilityIds.isNotEmpty() && current.abilityId !in baseAbilityIds ->
                    basePokemon?.ability1Id
                else -> current.abilityId
            }
            current.copy(
                itemId = itemId,
                abilityId = nextAbilityId,
            )
        }
    }

    fun selectMove(slotIndex: Int, moveId: Int?) {
        _editorState.update { current ->
            if (current == null) return@update null
            when (slotIndex) {
                0 -> current.copy(move1Id = moveId)
                1 -> current.copy(move2Id = moveId)
                2 -> current.copy(move3Id = moveId)
                3 -> current.copy(move4Id = moveId)
                else -> current
            }
        }
    }

    fun updateStatPoint(stat: StatType, rawValue: Int) {
        _editorState.update { current ->
            if (current == null) return@update null
            val otherTotal = current.pointTotal - current.getStatPoint(stat)
            val maxAllowed = (StatSet.MAX_TOTAL_STAT_POINTS - otherTotal)
                .coerceIn(0, StatSet.MAX_STAT_POINTS)
            val clamped = rawValue.coerceIn(0, maxAllowed)
            when (stat) {
                StatType.HP -> current.copy(ptHp = clamped)
                StatType.ATTACK -> current.copy(ptAtk = clamped)
                StatType.DEFENSE -> current.copy(ptDef = clamped)
                StatType.SP_ATTACK -> current.copy(ptSpa = clamped)
                StatType.SP_DEFENSE -> current.copy(ptSpd = clamped)
                StatType.SPEED -> current.copy(ptSpe = clamped)
            }
        }
    }

    fun adjustStatPoint(stat: StatType, delta: Int) {
        val current = _editorState.value ?: return
        updateStatPoint(stat, current.getStatPoint(stat) + delta)
    }

    fun resetAllStatPoints() {
        _editorState.update {
            it?.copy(ptHp = 0, ptAtk = 0, ptDef = 0, ptSpa = 0, ptSpd = 0, ptSpe = 0)
        }
    }

    fun updateMemo(value: String) {
        _editorState.update { it?.copy(memo = value) }
    }

    fun saveCurrent() {
        val editor = _editorState.value ?: return
        val pokemonId = editor.pokemonId ?: return
        val natureId = editor.natureId ?: return
        if (editor.pointTotal > StatSet.MAX_TOTAL_STAT_POINTS) return

        viewModelScope.launch {
            val entity = UserPokemonEntity(
                userPokemonId = editor.editingId,
                pokemonId = pokemonId,
                nickname = editor.nickname.trim(),
                level = editor.level,
                natureId = natureId,
                abilityId = editor.abilityId,
                itemId = editor.itemId,
                ivHp = StatSet.FIXED_IV,
                ivAtk = StatSet.FIXED_IV,
                ivDef = StatSet.FIXED_IV,
                ivSpa = StatSet.FIXED_IV,
                ivSpd = StatSet.FIXED_IV,
                ivSpe = StatSet.FIXED_IV,
                evHp = editor.ptHp,
                evAtk = editor.ptAtk,
                evDef = editor.ptDef,
                evSpa = editor.ptSpa,
                evSpd = editor.ptSpd,
                evSpe = editor.ptSpe,
                move1Id = editor.move1Id,
                move2Id = editor.move2Id,
                move3Id = editor.move3Id,
                move4Id = editor.move4Id,
                memo = editor.memo.trim(),
            )
            userRepository.saveUserPokemon(entity)
            _editorState.value = null
        }
    }

    fun deleteUserPokemon(id: Long) {
        viewModelScope.launch {
            userRepository.deleteUserPokemon(id)
        }
    }

    private fun findMetaPriorForPokemon(
        pokemon: PokemonEntity,
        priors: List<PokemonMetaPrior>,
    ): PokemonMetaPrior? {
        if (priors.isEmpty()) return null
        val raw = pokemon.pokemonName.trim()
        val formatted = formatPokemonDisplayName(raw)
        priors.firstOrNull {
            it.pokemonName == raw || formatPokemonDisplayName(it.pokemonName) == formatted
        }?.let { return it }

        val baseOnly = MegaStoneHelper.extractBaseSpeciesName(raw)
        return priors.firstOrNull { it.pokemonName == baseOnly }
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    companion object {
        fun isMegaFormPokemon(pokemon: PokemonEntity, catalog: MasterCatalog): Boolean {
            if (pokemon.pokemonId in catalog.megaFormPokemonIds) return true
            if (MegaStoneHelper.isMegaFormPokemon(pokemon)) return true
            val name = pokemon.pokemonName.trim()
            if (name == "メガニウム" || name == "メガヤンマ") return false
            return name.startsWith("メガ")
        }

        fun resolveMegaFormEntity(
            basePokemon: PokemonEntity?,
            itemId: Int?,
            itemName: String?,
            catalog: MasterCatalog,
            pokemonMap: Map<Int, PokemonEntity> = catalog.pokemonList.associateBy { it.pokemonId },
        ): PokemonEntity? {
            if (basePokemon == null || (itemId == null && itemName.isNullOrBlank())) return null
            if (itemId != null) {
                val spec = catalog.megaForms.firstOrNull {
                    it.basePokemonId == basePokemon.pokemonId && it.megaStoneItemId == itemId
                }
                if (spec != null) {
                    return pokemonMap[spec.formPokemonId] ?: spec.applyTo(basePokemon)
                }
            }
            if (!itemName.isNullOrBlank()) {
                val cleanStone = itemName.trim().replace(" ", "").replace("\u3000", "")
                val spec = catalog.megaForms.firstOrNull {
                    it.basePokemonId == basePokemon.pokemonId &&
                            it.megaStoneName?.replace(" ", "")?.replace("\u3000", "") == cleanStone
                }
                if (spec != null) {
                    return pokemonMap[spec.formPokemonId] ?: spec.applyTo(basePokemon)
                }
            }
            return MegaStoneHelper.resolveMegaFormEntity(
                basePokemon = basePokemon,
                itemName = itemName,
                pokemonList = catalog.pokemonList,
            )
        }

        fun calculatePreviewStats(
            pokemon: PokemonEntity,
            editor: UserPokemonEditorState,
            nature: NatureEntity?,
        ): StatSet {
            val base = StatSet(
                hp = pokemon.baseHp,
                attack = pokemon.baseAtk,
                defense = pokemon.baseDef,
                spAttack = pokemon.baseSpa,
                spDefense = pokemon.baseSpd,
                speed = pokemon.baseSpe,
            )
            val modifier: NatureModifier = MasterDataMapper.toNatureModifier(nature)
            return StatCalculator.calculateActualStats(
                base = base,
                iv = StatSet.MAX_IV,
                ev = editor.toStatPointSet(),
                nature = modifier,
                level = editor.level,
            )
        }

        fun formatEvSummary(rawPoints: StatSet): String {
            val points = StatSet.normalizePoints(rawPoints)
            val parts = buildList {
                if (points.hp > 0) add("H${points.hp}")
                if (points.attack > 0) add("A${points.attack}")
                if (points.defense > 0) add("B${points.defense}")
                if (points.spAttack > 0) add("C${points.spAttack}")
                if (points.spDefense > 0) add("D${points.spDefense}")
                if (points.speed > 0) add("S${points.speed}")
            }
            return if (parts.isEmpty()) "無振り" else parts.joinToString(" ")
        }
    }
}