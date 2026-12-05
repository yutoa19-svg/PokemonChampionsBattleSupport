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

data class OverlayDisambiguationCandidate(
    val pokemonId: Int?,
    val displayName: String,
    val detail: String = "",
)

data class OverlayUiState(
    val isServiceRunning: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isMinimized: Boolean = false,
    val isCaptureRunning: Boolean = false,
    val lastOcrSummary: String = "未開始",
    val mode: OverlayDisplayMode = OverlayDisplayMode.PRE_BATTLE,
    val previousModeBeforeDialog: OverlayDisplayMode = OverlayDisplayMode.IN_BATTLE,
    val availableParties: List<OverlayPartySummary> = emptyList(),
    val selectedPartyId: Long? = null,
    val selectedPartyName: String = "未選択",
    val selectedRateLabel: String = "標準 (50/30/20)",
    val selectionPlanRankIndex: Int = 0,
    val selectionPlans: List<OverlaySelectionPlan> = emptyList(),
    val actionRankings: List<OverlayActionRank> = emptyList(),
    val disambiguationTitle: String = "",
    val disambiguationCandidates: List<OverlayDisambiguationCandidate> = emptyList(),
    val hasUnsavedBattleSession: Boolean = false,
    val statusNote: String = "通知の「表示／非表示」でいつでも切り替えできます",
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
    ) {
        _state.update {
            it.copy(
                actionRankings = rankings.take(3),
                selectedRateLabel = rateLabel,
            )
        }
    }

    fun updateRateLabel(rateLabel: String) {
        _state.update { it.copy(selectedRateLabel = rateLabel) }
    }

    /**
     * 試合終了後やセッションリセット時に、前回の選出評価・行動評価データをクリアする。
     */
    fun clearBattleEvaluationData() {
        _state.update {
            it.copy(
                selectionPlans = emptyList(),
                selectionPlanRankIndex = 0,
                actionRankings = emptyList(),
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
            )
        }
    }

    fun discardSessionWithoutSaving() {
        _state.update {
            it.copy(
                mode = OverlayDisplayMode.PRE_BATTLE,
                isMinimized = false,
                selectionPlans = emptyList(),
                selectionPlanRankIndex = 0,
                actionRankings = emptyList(),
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

    /**
     * 評価データは計算完了まで空（？表示）を維持し、パーティ未登録時のみ仮パーティを補完する。
     */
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