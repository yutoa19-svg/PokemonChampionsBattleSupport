package com.example.pokemonchampionsbattlesupport.ui.party

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.ui.userpokemon.UserPokemonViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PartyPokemonBrief(
    val userPokemonId: Long,
    val displayName: String,
    val pokemonName: String,
    val natureName: String,
    val abilityName: String?,
    val itemName: String?,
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
) {
    val canSave: Boolean
        get() = partyName.isNotBlank()
}

data class PartyUiState(
    val parties: List<PartyListItem> = emptyList(),
    val availablePokemon: List<PartyPokemonBrief> = emptyList(),
    val editor: PartyEditorState? = null,
)

private data class PartyMasterLookup(
    val pokemonMap: Map<Int, PokemonEntity>,
    val natureMap: Map<Int, NatureEntity>,
    val abilityMap: Map<Int, AbilityEntity>,
    val itemMap: Map<Int, ItemEntity>,
)

class PartyViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val userRepository = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    private val _editorState = MutableStateFlow<PartyEditorState?>(null)

    private val masterLookupFlow: Flow<PartyMasterLookup> = combine(
        masterDb.pokemonDao().observeAll(),
        masterDb.natureDao().observeAll(),
        masterDb.abilityDao().observeAll(),
        masterDb.itemDao().observeAll(),
    ) { pokemon, natures, abilities, items ->
        PartyMasterLookup(
            pokemonMap = pokemon.associateBy { it.pokemonId },
            natureMap = natures.associateBy { it.natureId },
            abilityMap = abilities.associateBy { it.abilityId },
            itemMap = items.associateBy { it.itemId },
        )
    }

    val uiState: StateFlow<PartyUiState> = combine(
        userRepository.observeParties(),
        userRepository.observeUserPokemon(),
        masterLookupFlow,
        _editorState,
    ) { partyEntities, userPokemonEntities, lookup, editor ->
        val briefs = userPokemonEntities.map { entity ->
            val pokemonName = lookup.pokemonMap[entity.pokemonId]?.pokemonName ?: "ID:${entity.pokemonId}"
            val displayName = if (entity.nickname.isNotBlank()) {
                "${entity.nickname}（$pokemonName）"
            } else {
                pokemonName
            }
            PartyPokemonBrief(
                userPokemonId = entity.userPokemonId,
                displayName = displayName,
                pokemonName = pokemonName,
                natureName = lookup.natureMap[entity.natureId]?.natureName ?: "不明",
                abilityName = entity.abilityId?.let { lookup.abilityMap[it]?.abilityName },
                itemName = entity.itemId?.let { lookup.itemMap[it]?.itemName },
                evSummary = UserPokemonViewModel.formatEvSummary(entity.toEvStatSet()),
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
            editor = editor,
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
        )
    }

    fun closeEditor() {
        _editorState.value = null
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
            )
            userRepository.saveParty(entity)
            _editorState.value = null
        }
    }

    fun deleteParty(partyId: Long) {
        viewModelScope.launch {
            userRepository.deleteParty(partyId)
        }
    }
}