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
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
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
)

data class UserPokemonListItem(
    val entity: UserPokemonEntity,
    val pokemonName: String,
    val natureName: String,
    val abilityName: String?,
    val itemName: String?,
    val moveNames: List<String>,
    val actualStats: StatSet?,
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
    val ivHp: Int = 31,
    val ivAtk: Int = 31,
    val ivDef: Int = 31,
    val ivSpa: Int = 31,
    val ivSpd: Int = 31,
    val ivSpe: Int = 31,
    val evHp: Int = 0,
    val evAtk: Int = 0,
    val evDef: Int = 0,
    val evSpa: Int = 0,
    val evSpd: Int = 0,
    val evSpe: Int = 0,
    val move1Id: Int? = null,
    val move2Id: Int? = null,
    val move3Id: Int? = null,
    val move4Id: Int? = null,
    val memo: String = "",
) {
    val evTotal: Int
        get() = evHp + evAtk + evDef + evSpa + evSpd + evSpe

    val evRemaining: Int
        get() = (510 - evTotal).coerceAtLeast(0)

    val canSave: Boolean
        get() = pokemonId != null && natureId != null && evTotal <= 510

    fun toIvStatSet(): StatSet = StatSet(ivHp, ivAtk, ivDef, ivSpa, ivSpd, ivSpe)

    fun toEvStatSet(): StatSet = StatSet(evHp, evAtk, evDef, evSpa, evSpd, evSpe)

    fun getIv(stat: StatType): Int = when (stat) {
        StatType.HP -> ivHp
        StatType.ATTACK -> ivAtk
        StatType.DEFENSE -> ivDef
        StatType.SP_ATTACK -> ivSpa
        StatType.SP_DEFENSE -> ivSpd
        StatType.SPEED -> ivSpe
    }

    fun getEv(stat: StatType): Int = when (stat) {
        StatType.HP -> evHp
        StatType.ATTACK -> evAtk
        StatType.DEFENSE -> evDef
        StatType.SP_ATTACK -> evSpa
        StatType.SP_DEFENSE -> evSpd
        StatType.SPEED -> evSpe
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
)

class UserPokemonViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    private val _editorState = MutableStateFlow<UserPokemonEditorState?>(null)

    private val masterCatalogFlow: Flow<MasterCatalog> = combine(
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

    val uiState: StateFlow<UserPokemonUiState> = combine(
        userRepository.observeUserPokemon(),
        masterCatalogFlow,
        _editorState,
        learnableMovesFlow,
    ) { savedEntities, catalog, editor, learnableMoves ->
        val pokemonMap = catalog.pokemonList.associateBy { it.pokemonId }
        val natureMap = catalog.natureList.associateBy { it.natureId }
        val abilityMap = catalog.abilityList.associateBy { it.abilityId }
        val itemMap = catalog.itemList.associateBy { it.itemId }
        val moveMap = catalog.moveList.associateBy { it.moveId }

        val items = savedEntities.map { entity ->
            val pokemon = pokemonMap[entity.pokemonId]
            val nature = natureMap[entity.natureId]
            val actualStats = pokemon?.let { p ->
                userRepository.toBattleParticipant(entity, p, nature).actualStats
            }
            val moves = entity.moveIds().mapNotNull { id -> id?.let { moveMap[it]?.moveName } }

            UserPokemonListItem(
                entity = entity,
                pokemonName = pokemon?.pokemonName ?: "ID:${entity.pokemonId}",
                natureName = nature?.natureName ?: "不明",
                abilityName = entity.abilityId?.let { abilityMap[it]?.abilityName },
                itemName = entity.itemId?.let { itemMap[it]?.itemName },
                moveNames = moves,
                actualStats = actualStats,
                evSummary = formatEvSummary(entity.toEvStatSet()),
            )
        }

        UserPokemonUiState(
            savedList = items,
            catalog = catalog,
            editor = editor,
            learnableMoves = learnableMoves,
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
        _editorState.value = UserPokemonEditorState(
            editingId = entity.userPokemonId,
            pokemonId = entity.pokemonId,
            nickname = entity.nickname,
            level = entity.level,
            natureId = entity.natureId,
            abilityId = entity.abilityId,
            itemId = entity.itemId,
            ivHp = entity.ivHp,
            ivAtk = entity.ivAtk,
            ivDef = entity.ivDef,
            ivSpa = entity.ivSpa,
            ivSpd = entity.ivSpd,
            ivSpe = entity.ivSpe,
            evHp = entity.evHp,
            evAtk = entity.evAtk,
            evDef = entity.evDef,
            evSpa = entity.evSpa,
            evSpd = entity.evSpd,
            evSpe = entity.evSpe,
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
        _editorState.update { current ->
            if (current == null) return@update null
            val changed = current.pokemonId != pokemon.pokemonId
            current.copy(
                pokemonId = pokemon.pokemonId,
                abilityId = if (changed) pokemon.ability1Id else current.abilityId,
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
        _editorState.update { it?.copy(itemId = itemId) }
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

    fun updateIv(stat: StatType, rawValue: Int) {
        val clamped = rawValue.coerceIn(0, 31)
        _editorState.update { current ->
            if (current == null) return@update null
            when (stat) {
                StatType.HP -> current.copy(ivHp = clamped)
                StatType.ATTACK -> current.copy(ivAtk = clamped)
                StatType.DEFENSE -> current.copy(ivDef = clamped)
                StatType.SP_ATTACK -> current.copy(ivSpa = clamped)
                StatType.SP_DEFENSE -> current.copy(ivSpd = clamped)
                StatType.SPEED -> current.copy(ivSpe = clamped)
            }
        }
    }

    fun updateEv(stat: StatType, rawValue: Int) {
        _editorState.update { current ->
            if (current == null) return@update null
            val otherTotal = current.evTotal - current.getEv(stat)
            val maxAllowed = (510 - otherTotal).coerceIn(0, 252)
            val clamped = rawValue.coerceIn(0, maxAllowed)
            when (stat) {
                StatType.HP -> current.copy(evHp = clamped)
                StatType.ATTACK -> current.copy(evAtk = clamped)
                StatType.DEFENSE -> current.copy(evDef = clamped)
                StatType.SP_ATTACK -> current.copy(evSpa = clamped)
                StatType.SP_DEFENSE -> current.copy(evSpd = clamped)
                StatType.SPEED -> current.copy(evSpe = clamped)
            }
        }
    }

    fun resetAllEv() {
        _editorState.update {
            it?.copy(evHp = 0, evAtk = 0, evDef = 0, evSpa = 0, evSpd = 0, evSpe = 0)
        }
    }

    fun resetAllIvToMax() {
        _editorState.update {
            it?.copy(ivHp = 31, ivAtk = 31, ivDef = 31, ivSpa = 31, ivSpd = 31, ivSpe = 31)
        }
    }

    fun updateMemo(value: String) {
        _editorState.update { it?.copy(memo = value) }
    }

    fun saveCurrent() {
        val editor = _editorState.value ?: return
        val pokemonId = editor.pokemonId ?: return
        val natureId = editor.natureId ?: return
        if (editor.evTotal > 510) return

        viewModelScope.launch {
            val entity = UserPokemonEntity(
                userPokemonId = editor.editingId,
                pokemonId = pokemonId,
                nickname = editor.nickname.trim(),
                level = editor.level,
                natureId = natureId,
                abilityId = editor.abilityId,
                itemId = editor.itemId,
                ivHp = editor.ivHp,
                ivAtk = editor.ivAtk,
                ivDef = editor.ivDef,
                ivSpa = editor.ivSpa,
                ivSpd = editor.ivSpd,
                ivSpe = editor.ivSpe,
                evHp = editor.evHp,
                evAtk = editor.evAtk,
                evDef = editor.evDef,
                evSpa = editor.evSpa,
                evSpd = editor.evSpd,
                evSpe = editor.evSpe,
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

    companion object {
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
                iv = editor.toIvStatSet(),
                ev = editor.toEvStatSet(),
                nature = modifier,
                level = editor.level,
            )
        }

        fun formatEvSummary(ev: StatSet): String {
            val parts = buildList {
                if (ev.hp > 0) add("H${ev.hp}")
                if (ev.attack > 0) add("A${ev.attack}")
                if (ev.defense > 0) add("B${ev.defense}")
                if (ev.spAttack > 0) add("C${ev.spAttack}")
                if (ev.spDefense > 0) add("D${ev.spDefense}")
                if (ev.speed > 0) add("S${ev.speed}")
            }
            return if (parts.isEmpty()) "無振り" else parts.joinToString(" ")
        }
    }
}