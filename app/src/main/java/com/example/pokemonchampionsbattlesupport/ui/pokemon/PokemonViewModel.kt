package com.example.pokemonchampionsbattlesupport.ui.pokemon

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.PokemonHeader
import com.example.pokemonchampionsbattlesupport.data.db.PokemonSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class PokemonDetailState(
    val header: PokemonHeader,
    val abilities: List<String>,
    val moves: List<MoveSummary>,
)

data class PokemonListState(
    val loading: Boolean = true,
    val items: List<PokemonSummary> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class PokemonViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getInstance(application)

    val listState: StateFlow<PokemonListState> = database.pokemonDao()
        .observeSummaries()
        .map { PokemonListState(loading = false, items = it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = PokemonListState(),
        )

    private val selectedPokemonId = MutableStateFlow<Int?>(null)
    val selectedId: StateFlow<Int?> = selectedPokemonId.asStateFlow()

    val detailState: StateFlow<PokemonDetailState?> = selectedPokemonId
        .flatMapLatest { pokemonId ->
            if (pokemonId == null) {
                flowOf(null)
            } else {
                detailFlow(pokemonId)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun select(pokemonId: Int) {
        selectedPokemonId.value = pokemonId
    }

    fun clearSelection() {
        selectedPokemonId.value = null
    }

    private fun detailFlow(pokemonId: Int): Flow<PokemonDetailState?> {
        return combine(
            database.pokemonDao().observeHeader(pokemonId),
            database.abilityDao().observeNamesForPokemon(pokemonId),
            database.moveDao().observeForPokemon(pokemonId),
        ) { header, abilities, moves ->
            header?.let { PokemonDetailState(it, abilities, moves) }
        }
    }
}
