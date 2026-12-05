package com.example.pokemonchampionsbattlesupport.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.BattleHistoryRepository
import com.example.pokemonchampionsbattlesupport.data.repository.BattleTimelinePoint
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BattleHistoryUiState(
    val matches: List<BattleMatchEntity> = emptyList(),
    val pokemonMap: Map<Int, PokemonEntity> = emptyMap(),
    val selectedMatchId: Long? = null,
    val activeReplayMatchId: Long? = null,
    val timeline: List<BattleTimelinePoint> = emptyList(),
    val currentPointIndex: Int = 0,
    val modeSettings: AppModeSettings = AppModeSettings(),
) {
    val selectedMatch: BattleMatchEntity?
        get() = matches.firstOrNull { it.matchId == selectedMatchId } ?: matches.firstOrNull()

    val replayMatch: BattleMatchEntity?
        get() = matches.firstOrNull { it.matchId == activeReplayMatchId }

    val currentPoint: BattleTimelinePoint?
        get() = timeline.getOrNull(currentPointIndex)
}

@OptIn(ExperimentalCoroutinesApi::class)
class BattleHistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val historyRepository = BattleHistoryRepository(userDb.battleHistoryDao())
    private val settingsRepository = AppSettingsRepository.getInstance(application)

    private val replayMatchIdFlow = MutableStateFlow<Long?>(null)

    private val _uiState = MutableStateFlow(BattleHistoryUiState())
    val uiState: StateFlow<BattleHistoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                historyRepository.observeAllMatches(),
                masterDb.pokemonDao().observeAll(),
                settingsRepository.settings,
            ) { matches, pokemonList, settings ->
                Triple(matches, pokemonList.associateBy { it.pokemonId }, settings)
            }.collect { (matches, pokemonMap, settings) ->
                _uiState.update { current ->
                    val validSelectedId = current.selectedMatchId?.takeIf { id ->
                        matches.any { it.matchId == id }
                    } ?: matches.firstOrNull()?.matchId
                    current.copy(
                        matches = matches,
                        pokemonMap = pokemonMap,
                        selectedMatchId = validSelectedId,
                        modeSettings = settings,
                    )
                }
            }
        }

        viewModelScope.launch {
            replayMatchIdFlow
                .flatMapLatest { matchId ->
                    if (matchId == null) flowOf(emptyList()) else historyRepository.observeTimeline(matchId)
                }
                .collect { points ->
                    _uiState.update { current ->
                        val clampedIdx = if (points.isEmpty()) {
                            0
                        } else {
                            current.currentPointIndex.coerceIn(0, points.lastIndex)
                        }
                        current.copy(
                            timeline = points,
                            currentPointIndex = clampedIdx,
                        )
                    }
                }
        }
    }

    fun selectMatch(matchId: Long) {
        _uiState.update { it.copy(selectedMatchId = matchId) }
    }

    fun openReplay(matchId: Long) {
        _uiState.update {
            it.copy(
                selectedMatchId = matchId,
                activeReplayMatchId = matchId,
                currentPointIndex = 0,
            )
        }
        replayMatchIdFlow.value = matchId
    }

    fun closeReplay() {
        _uiState.update {
            it.copy(
                activeReplayMatchId = null,
                currentPointIndex = 0,
            )
        }
        replayMatchIdFlow.value = null
    }

    fun seekToPoint(index: Int) {
        _uiState.update { current ->
            if (current.timeline.isEmpty()) return@update current
            current.copy(currentPointIndex = index.coerceIn(0, current.timeline.lastIndex))
        }
    }

    fun stepPoint(delta: Int) {
        val current = _uiState.value
        seekToPoint(current.currentPointIndex + delta)
    }

    fun deleteMatch(matchId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_uiState.value.activeReplayMatchId == matchId) {
                closeReplay()
            }
            historyRepository.deleteMatch(matchId)
        }
    }
}