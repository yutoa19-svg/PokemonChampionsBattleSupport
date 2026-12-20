package com.example.pokemonchampionsbattlesupport.overlay

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class OverlayDisplayMode(val label: String) {
    PRE_BATTLE("対戦前"),
    SELECTION("選出評価"),
    IN_BATTLE("行動評価"),
    DISAMBIGUATION("個体補正"),
    DISCONNECT_CONFIRM("通信エラー確認"),
}

data class OverlayPartySummary(
    val partyId: Long,
    val partyName: String,
    val memberSummary: String = "",
)

data class OverlaySelectionPlan(
    val rank: Int,
    val pokemonNames: List<String>,
    val pokemonIds: List<Int?>,
    val scoreText: String,
    val reason: String,
)

data class OverlayActionRank(
    val rank: Int,
    val actionLabel: String,
    val scoreText: String,
    val subNote: String,
)

data class OverlayOpponentIntel(
    val pokemonName: String,
    val usageRank: Int? = null,
    val speedRangeText: String = "",
    val itemText: String = "不明",
    val abilityText: String = "不明",
    val revealedMoves: List<String> = emptyList(),
    val likelyMoves: List<String> = emptyList(),
    val rankSummary: String? = null,
    val statusCondition: String? = null,
    val predictedBackline: List<String> = emptyList(),
)

data class OverlayManualFieldState(
    val weatherLabel: String = "なし",
    val terrainLabel: String = "なし",
    val trickRoomActive: Boolean = false,
    val playerStealthRock: Boolean = false,
    val opponentStealthRock: Boolean = false,
    val playerReflect: Boolean = false,
    val playerLightScreen: Boolean = false,
    val opponentReflect: Boolean = false,
    val opponentLightScreen: Boolean = false,
    val playerTailwind: Boolean = false,
    val opponentTailwind: Boolean = false,
    val playerStatusLabel: String = "なし",
    val opponentStatusLabel: String = "なし",
    val playerMegaActive: Boolean = false,
    val opponentMegaActive: Boolean = false,
    val opponentHpPercent: Int = 100,
    val playerFaintedCount: Int = 0,
    val opponentFaintedCount: Int = 0,
    val playerRankSummary: String = "なし",
    val opponentRankSummary: String = "なし",
    val playerPartyCandidates: List<Pair<Int, String>> = emptyList(),
    val confirmedSelectionIds: List<Int> = emptyList(),
)

sealed interface ManualRecoveryAction {
    data object CycleWeather : ManualRecoveryAction
    data object CycleTerrain : ManualRecoveryAction
    data object ToggleTrickRoom : ManualRecoveryAction
    data object TogglePlayerStealthRock : ManualRecoveryAction
    data object ToggleOpponentStealthRock : ManualRecoveryAction
    data object TogglePlayerReflect : ManualRecoveryAction
    data object TogglePlayerLightScreen : ManualRecoveryAction
    data object ToggleOpponentReflect : ManualRecoveryAction
    data object ToggleOpponentLightScreen : ManualRecoveryAction
    data object TogglePlayerTailwind : ManualRecoveryAction
    data object ToggleOpponentTailwind : ManualRecoveryAction
    data object CyclePlayerStatus : ManualRecoveryAction
    data object CycleOpponentStatus : ManualRecoveryAction
    data object TogglePlayerMega : ManualRecoveryAction
    data object ToggleOpponentMega : ManualRecoveryAction
    data class AdjustOpponentHpPercent(val delta: Int) : ManualRecoveryAction
    data class SetOpponentHpPercent(val percent: Int) : ManualRecoveryAction
    data class AdjustStatRank(val isPlayer: Boolean, val statKey: String, val delta: Int) : ManualRecoveryAction
    data class MarkActiveFainted(val isPlayer: Boolean) : ManualRecoveryAction
    data class SetOpponentItem(val itemName: String?) : ManualRecoveryAction
    data object MarkOpponentItemConsumed : ManualRecoveryAction
    data object ResetPlayerRanks : ManualRecoveryAction
    data object ResetOpponentRanks : ManualRecoveryAction
    data class TogglePlayerSelectionMember(val pokemonId: Int) : ManualRecoveryAction
    data object ClearPlayerSelection : ManualRecoveryAction
    data object ForceRecompute : ManualRecoveryAction
}

data class OverlayDisambiguationCandidate(
    val pokemonId: Int?,
    val displayName: String,
    val detail: String = "",
)

data class OverlayUiState(
    val isServiceRunning: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isMinimized: Boolean = false,
    val isTranslucent: Boolean = true,
    val isOpponentPanelCollapsed: Boolean = false,
    val isVsScreenActive: Boolean = false,
    val isBattleLogHidden: Boolean = false,
    val ocrOverlapLabel: String? = null,
    val isCaptureRunning: Boolean = false,
    val lastOcrSummary: String = "未開始",
    val mode: OverlayDisplayMode = OverlayDisplayMode.PRE_BATTLE,
    val previousModeBeforeDialog: OverlayDisplayMode = OverlayDisplayMode.IN_BATTLE,
    val availableParties: List<OverlayPartySummary> = emptyList(),
    val selectedPartyId: Long? = null,
    val selectedPartyName: String = "未選択",
    val selectedRateLabel: String = "ミッド (55/28/17)",
    val opponentRatingTier: String = "beginner",
    val confirmedMySelection: List<String> = emptyList(),
    val selectionPlanRankIndex: Int = 0,
    val selectionPlans: List<OverlaySelectionPlan> = emptyList(),
    val actionRankings: List<OverlayActionRank> = emptyList(),
    val searchDepth: Int = 0,
    val isDeepSearching: Boolean = false,
    val opponentIntel: OverlayOpponentIntel? = null,
    val fieldBadges: List<String> = emptyList(),
    val manualFieldState: OverlayManualFieldState = OverlayManualFieldState(),
    val disambiguationTitle: String = "",
    val disambiguationCandidates: List<OverlayDisambiguationCandidate> = emptyList(),
    val hasUnsavedBattleSession: Boolean = false,
    val statusNote: String = "通知の「表示／非表示」でいつでも切り替えできます",
    // 設定画面からリアルタイム反映されるオーバーレイ個別設定
    val actionOverlayEnabled: Boolean = true,
    val opponentOverlayEnabled: Boolean = true,
    val selectionOverlayEnabled: Boolean = true,
    val actionOverlayScale: Float = 1.0f,
    val opponentOverlayScale: Float = 1.0f,
    val selectionOverlayScale: Float = 1.0f,
    val showFieldBadges: Boolean = true,
    val showPredictedBackline: Boolean = true,
)

object OverlayStateHolder {
    private val _state = MutableStateFlow(OverlayUiState())
    val state: StateFlow<OverlayUiState> = _state.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _state.update { current ->
            if (running) {
                current.copy(isServiceRunning = true)
            } else {
                current.copy(
                    isServiceRunning = false,
                    isOverlayVisible = false,
                    isMinimized = false,
                    isOpponentPanelCollapsed = false,
                    isVsScreenActive = false,
                    isBattleLogHidden = false,
                    ocrOverlapLabel = null,
                    isCaptureRunning = false,
                )
            }
        }
    }

    fun setCaptureRunning(running: Boolean) {
        _state.update { current ->
            current.copy(
                isCaptureRunning = running,
                lastOcrSummary = if (running) "画面解析を起動しました（横画面待機中）" else "停止中",
            )
        }
    }

    fun updateOcrSummary(summary: String) {
        _state.update { it.copy(lastOcrSummary = summary) }
    }

    fun setOverlayVisible(visible: Boolean) {
        _state.update { it.copy(isOverlayVisible = visible) }
    }

    fun toggleVisibility() {
        _state.update { it.copy(isOverlayVisible = !it.isOverlayVisible) }
    }

    fun setTranslucent(translucent: Boolean) {
        _state.update { it.copy(isTranslucent = translucent) }
    }

    fun toggleTranslucent() {
        _state.update { it.copy(isTranslucent = !it.isTranslucent) }
    }

    fun applyOverlayDisplaySettings(
        actionEnabled: Boolean,
        opponentEnabled: Boolean,
        selectionEnabled: Boolean,
        actionScale: Float,
        opponentScale: Float,
        selectionScale: Float,
        showFieldBadges: Boolean,
        showPredictedBackline: Boolean,
    ) {
        _state.update { current ->
            current.copy(
                actionOverlayEnabled = actionEnabled,
                opponentOverlayEnabled = opponentEnabled,
                selectionOverlayEnabled = selectionEnabled,
                actionOverlayScale = actionScale,
                opponentOverlayScale = opponentScale,
                selectionOverlayScale = selectionScale,
                showFieldBadges = showFieldBadges,
                showPredictedBackline = showPredictedBackline,
            )
        }
    }

    fun toggleOpponentPanelCollapsed() {
        _state.update { it.copy(isOpponentPanelCollapsed = !it.isOpponentPanelCollapsed) }
    }

    fun setOpponentPanelCollapsed(collapsed: Boolean) {
        _state.update { it.copy(isOpponentPanelCollapsed = collapsed) }
    }

    fun setVsScreenActive(active: Boolean) {
        _state.update { current ->
            if (current.isVsScreenActive == active) current else current.copy(isVsScreenActive = active)
        }
    }

    fun setBattleLogHidden(hidden: Boolean) {
        _state.update { current ->
            if (current.isBattleLogHidden == hidden) current else current.copy(isBattleLogHidden = hidden)
        }
    }

    fun updateConfirmedMySelection(selection: List<String>) {
        val confirmed = selection.take(3)
        _state.update { current ->
            current.copy(
                confirmedMySelection = confirmed,
                // 選出3体が確定（「待機中」検知）した瞬間にVSキャプチャ用の一時非表示へ移行
                isVsScreenActive = confirmed.size == 3 || current.isVsScreenActive,
            )
        }
    }

    fun updateOpponentRatingTier(tierLabel: String) {
        _state.update { it.copy(opponentRatingTier = tierLabel) }
    }

    fun updateOcrOverlap(label: String?) {
        _state.update { current ->
            if (current.ocrOverlapLabel == label) current else current.copy(ocrOverlapLabel = label)
        }
    }

    fun setMinimized(minimized: Boolean) {
        _state.update { current ->
            val canMinimize = current.mode != OverlayDisplayMode.DISAMBIGUATION &&
                    current.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
            current.copy(isMinimized = minimized && canMinimize)
        }
    }

    fun toggleMinimized() {
        _state.update { current ->
            val canMinimize = current.mode != OverlayDisplayMode.DISAMBIGUATION &&
                    current.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
            current.copy(isMinimized = if (canMinimize) !current.isMinimized else false)
        }
    }

    fun setMode(mode: OverlayDisplayMode) {
        _state.update { current ->
            val prev = if (
                current.mode != OverlayDisplayMode.DISAMBIGUATION &&
                current.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
            ) {
                current.mode
            } else {
                current.previousModeBeforeDialog
            }
            val forceExpand = mode == OverlayDisplayMode.DISAMBIGUATION ||
                    mode == OverlayDisplayMode.DISCONNECT_CONFIRM
            current.copy(
                mode = mode,
                previousModeBeforeDialog = prev,
                isMinimized = if (forceExpand) false else current.isMinimized,
                isVsScreenActive = if (mode == OverlayDisplayMode.IN_BATTLE) false else current.isVsScreenActive,
                isBattleLogHidden = if (mode == OverlayDisplayMode.IN_BATTLE) current.isBattleLogHidden else false,
                hasUnsavedBattleSession = current.hasUnsavedBattleSession || mode == OverlayDisplayMode.IN_BATTLE,
            )
        }
    }

    fun updateAvailableParties(parties: List<OverlayPartySummary>) {
        _state.update { current ->
            val selectedStillExists = parties.any { it.partyId == current.selectedPartyId }
            val fallback = parties.firstOrNull()
            current.copy(
                availableParties = parties,
                selectedPartyId = if (selectedStillExists) current.selectedPartyId else fallback?.partyId,
                selectedPartyName = if (selectedStillExists) current.selectedPartyName else (fallback?.partyName ?: "未選択"),
            )
        }
    }

    fun selectParty(partyId: Long?, partyName: String) {
        _state.update {
            it.copy(
                selectedPartyId = partyId,
                selectedPartyName = partyName,
                statusNote = "使用パーティ: $partyName",
            )
        }
    }

    fun setSelectionPlanIndex(index: Int) {
        _state.update { current ->
            val maxIdx = current.selectionPlans.lastIndex.coerceAtLeast(0)
            current.copy(selectionPlanRankIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun updateSelectionPlans(plans: List<OverlaySelectionPlan>) {
        _state.update {
            it.copy(
                selectionPlans = plans,
                selectionPlanRankIndex = 0,
            )
        }
    }

    fun updateActionRankings(
        rankings: List<OverlayActionRank>,
        rateLabel: String = _state.value.selectedRateLabel,
        searchDepth: Int = _state.value.searchDepth,
        isDeepSearching: Boolean = _state.value.isDeepSearching,
    ) {
        _state.update {
            it.copy(
                actionRankings = rankings.take(3),
                selectedRateLabel = rateLabel,
                searchDepth = searchDepth,
                isDeepSearching = isDeepSearching,
            )
        }
    }

    fun setDeepSearching(isSearching: Boolean) {
        _state.update { current ->
            if (current.isDeepSearching == isSearching) {
                current
            } else {
                current.copy(isDeepSearching = isSearching)
            }
        }
    }

    fun updateBattleIntel(
        opponentIntel: OverlayOpponentIntel?,
        fieldBadges: List<String>,
        manualFieldState: OverlayManualFieldState = _state.value.manualFieldState,
    ) {
        _state.update {
            it.copy(
                opponentIntel = opponentIntel,
                fieldBadges = fieldBadges,
                manualFieldState = manualFieldState,
            )
        }
    }

    fun updateRateLabel(rateLabel: String) {
        _state.update { it.copy(selectedRateLabel = rateLabel) }
    }

    fun clearBattleEvaluationData() {
        _state.update {
            it.copy(
                selectionPlans = emptyList(),
                selectionPlanRankIndex = 0,
                actionRankings = emptyList(),
                searchDepth = 0,
                isDeepSearching = false,
                opponentIntel = null,
                fieldBadges = emptyList(),
                manualFieldState = OverlayManualFieldState(),
                confirmedMySelection = emptyList(),
                opponentRatingTier = "beginner",
                isOpponentPanelCollapsed = false,
                isVsScreenActive = false,
                isBattleLogHidden = false,
                selectedRateLabel = "未判定",
                hasUnsavedBattleSession = false,
                disambiguationTitle = "",
                disambiguationCandidates = emptyList(),
            )
        }
    }

    fun openDisambiguation(
        title: String,
        candidates: List<OverlayDisambiguationCandidate>,
    ) {
        _state.update { current ->
            val prev = if (
                current.mode != OverlayDisplayMode.DISAMBIGUATION &&
                current.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
            ) {
                current.mode
            } else {
                current.previousModeBeforeDialog
            }
            current.copy(
                mode = OverlayDisplayMode.DISAMBIGUATION,
                previousModeBeforeDialog = prev,
                isMinimized = false,
                disambiguationTitle = title,
                disambiguationCandidates = candidates,
                isOverlayVisible = true,
                isBattleLogHidden = false,
            )
        }
    }

    fun resolveDisambiguation(candidate: OverlayDisambiguationCandidate) {
        _state.update { current ->
            current.copy(
                mode = current.previousModeBeforeDialog,
                disambiguationTitle = "",
                disambiguationCandidates = emptyList(),
                statusNote = "個体を「${candidate.displayName}」に確定しました",
            )
        }
    }

    fun dismissDialogMode() {
        _state.update { current ->
            current.copy(mode = current.previousModeBeforeDialog)
        }
    }

    fun openDisconnectConfirm() {
        _state.update { current ->
            val prev = if (
                current.mode != OverlayDisplayMode.DISAMBIGUATION &&
                current.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
            ) {
                current.mode
            } else {
                current.previousModeBeforeDialog
            }
            current.copy(
                mode = OverlayDisplayMode.DISCONNECT_CONFIRM,
                previousModeBeforeDialog = prev,
                isMinimized = false,
                isOverlayVisible = true,
                isBattleLogHidden = false,
            )
        }
    }

    fun discardSessionWithoutSaving() {
        _state.update {
            it.copy(
                mode = OverlayDisplayMode.PRE_BATTLE,
                isMinimized = false,
                isOpponentPanelCollapsed = false,
                isVsScreenActive = false,
                isBattleLogHidden = false,
                ocrOverlapLabel = null,
                selectionPlans = emptyList(),
                selectionPlanRankIndex = 0,
                actionRankings = emptyList(),
                searchDepth = 0,
                isDeepSearching = false,
                opponentIntel = null,
                fieldBadges = emptyList(),
                manualFieldState = OverlayManualFieldState(),
                confirmedMySelection = emptyList(),
                opponentRatingTier = "beginner",
                selectedRateLabel = "未判定",
                hasUnsavedBattleSession = false,
                disambiguationTitle = "",
                disambiguationCandidates = emptyList(),
                statusNote = "中断された対戦を破棄しました（履歴には未保存）",
            )
        }
    }

    fun setStatusNote(note: String) {
        _state.update { it.copy(statusNote = note) }
    }

    fun loadPreviewSamplesIfEmpty() {
        _state.update { current ->
            val sampleParties = current.availableParties.ifEmpty {
                listOf(
                    OverlayPartySummary(1L, "標準サイクル構築", "グソクムシャ / カバルドン / アシレーヌ 他"),
                    OverlayPartySummary(2L, "対面メガ軸", "セグレイブ / ロトム / マスカーニャ 他"),
                )
            }
            current.copy(
                availableParties = sampleParties,
                selectedPartyId = current.selectedPartyId ?: sampleParties.firstOrNull()?.partyId,
                selectedPartyName = if (current.selectedPartyName == "未選択") {
                    sampleParties.firstOrNull()?.partyName ?: "未選択"
                } else {
                    current.selectedPartyName
                },
            )
        }
    }
}