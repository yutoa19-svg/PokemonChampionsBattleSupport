package com.example.pokemonchampionsbattlesupport.ui.settings

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.capture.BattleScreenRoi
import com.example.pokemonchampionsbattlesupport.capture.NormalizedRect
import com.example.pokemonchampionsbattlesupport.capture.RoiRegionGroup
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.preferences.MetaBlendPreset
import com.example.pokemonchampionsbattlesupport.data.preferences.OverlaySlotConfig
import com.example.pokemonchampionsbattlesupport.data.preferences.OverlayTarget
import com.example.pokemonchampionsbattlesupport.data.repository.BattleHistoryRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorsAutoUpdater
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorsUpdateResult
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonSlotSnapshot
import com.example.pokemonchampionsbattlesupport.data.repository.TimelinePhaseType
import com.example.pokemonchampionsbattlesupport.data.repository.TimelineSnapshotPayload
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataBackupManager
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepo = AppSettingsRepository.getInstance(application)
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val historyRepo = BattleHistoryRepository(userDb.battleHistoryDao())
    private val backupManager = UserDataBackupManager(application, userDb)
    private val metaUpdater = MetaPriorsAutoUpdater(application)
    private val metaPriorRegistry = MetaPriorRegistry(application)

    val modeSettings: StateFlow<AppModeSettings> = settingsRepo.settings

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    private val _isMetaUpdateBusy = MutableStateFlow(false)
    val isMetaUpdateBusy: StateFlow<Boolean> = _isMetaUpdateBusy.asStateFlow()

    private val _metaUpdateMessage = MutableStateFlow<String?>(null)
    val metaUpdateMessage: StateFlow<String?> = _metaUpdateMessage.asStateFlow()

    fun setAnalysisMode(enabled: Boolean) = settingsRepo.setAnalysisModeEnabled(enabled)
    fun setAutoSelectPartyOnSelection(enabled: Boolean) =
        settingsRepo.setAutoSelectPartyOnSelection(enabled)
    fun setHistoryMode(enabled: Boolean) = settingsRepo.setHistoryModeEnabled(enabled)
    fun setAnalyticsMode(enabled: Boolean) = settingsRepo.setAnalyticsModeEnabled(enabled)

    fun setShowActualStatsInCard(showActual: Boolean) =
        settingsRepo.setShowActualStatsInCard(showActual)

    fun setMetaPriorsUpdateUrl(url: String) =
        settingsRepo.setMetaPriorsUpdateUrl(url)

    fun setUsePersonalHistoryInMeta(enabled: Boolean) {
        settingsRepo.setUsePersonalHistoryInMeta(enabled)
        viewModelScope.launch(Dispatchers.IO) {
            metaPriorRegistry.syncWithPersonalHistory()
        }
    }

    fun setMetaBlendPreset(preset: MetaBlendPreset) {
        settingsRepo.setMetaBlendPreset(preset)
        viewModelScope.launch(Dispatchers.IO) {
            metaPriorRegistry.reapplyBlendSettings()
        }
    }

    fun triggerManualMetaUpdate() {
        if (_isMetaUpdateBusy.value) return
        viewModelScope.launch {
            _isMetaUpdateBusy.value = true
            _metaUpdateMessage.value = "最新の使用率・自己対戦データを取得中..."
            when (val res = metaUpdater.forceUpdate()) {
                is MetaPriorsUpdateResult.Updated -> {
                    val msg = "データを更新しました（${res.entryCount}体分）"
                    _metaUpdateMessage.value = msg
                    _statusMessage.value = msg
                }
                is MetaPriorsUpdateResult.Skipped -> {
                    _metaUpdateMessage.value = res.reason
                }
                is MetaPriorsUpdateResult.Failed -> {
                    val msg = "データ更新に失敗: ${res.message}"
                    _metaUpdateMessage.value = msg
                    _statusMessage.value = msg
                }
            }
            _isMetaUpdateBusy.value = false
        }
    }

    fun triggerManualSelfPlayUpdate() {
        if (_isMetaUpdateBusy.value) return
        viewModelScope.launch {
            _isMetaUpdateBusy.value = true
            _metaUpdateMessage.value = "自己対戦データを取得中..."
            metaUpdater.updateSelfPlayPriors().onSuccess { data ->
                val msg = "自己対戦データを更新しました（${data.totalGames}試合 / ${data.statsByPokemonId.size}体）"
                _metaUpdateMessage.value = msg
                _statusMessage.value = msg
            }.onFailure { err ->
                val msg = "自己対戦データの更新に失敗: ${err.localizedMessage ?: err.javaClass.simpleName}"
                _metaUpdateMessage.value = msg
                _statusMessage.value = msg
            }
            _isMetaUpdateBusy.value = false
        }
    }

    fun clearRemoteMetaCache() {
        metaUpdater.clearRemoteCache()
        val msg = "ダウンロード済みデータを削除し、アプリ同梱データへ戻しました"
        _metaUpdateMessage.value = msg
        _statusMessage.value = msg
    }

    fun setCaptureIntervalMs(intervalMs: Long) = settingsRepo.setCaptureIntervalMs(intervalMs)
    fun setSkipStaticFrames(enabled: Boolean) = settingsRepo.setSkipStaticFrames(enabled)
    fun setLowPowerResolution(enabled: Boolean) = settingsRepo.setLowPowerResolution(enabled)
    fun setDefaultTranslucentOverlay(enabled: Boolean) = settingsRepo.setDefaultTranslucentOverlay(enabled)

    fun setOverlayEnabled(target: OverlayTarget, enabled: Boolean) =
        settingsRepo.setOverlayEnabled(target, enabled)

    fun setOverlayPosition(target: OverlayTarget, posX: Float, posY: Float) =
        settingsRepo.setOverlayPosition(target, posX, posY)

    fun setOverlayScale(target: OverlayTarget, scale: Float) =
        settingsRepo.setOverlayScale(target, scale)

    fun resetOverlay(target: OverlayTarget) = settingsRepo.resetOverlay(target)
    fun resetAllOverlays() = settingsRepo.resetAllOverlays()
    fun setShowFieldBadges(enabled: Boolean) = settingsRepo.setShowFieldBadges(enabled)
    fun setShowPredictedBackline(enabled: Boolean) = settingsRepo.setShowPredictedBackline(enabled)

    fun setRoiOffsetX(offsetX: Float) {
        settingsRepo.setRoiOffsets(offsetX, modeSettings.value.roiOffsetY)
    }

    fun setRoiOffsetY(offsetY: Float) {
        settingsRepo.setRoiOffsets(modeSettings.value.roiOffsetX, offsetY)
    }

    fun setRoiRegionOffset(group: RoiRegionGroup, offsetX: Float, offsetY: Float) {
        settingsRepo.setRoiRegionOffset(group, offsetX, offsetY)
    }

    fun resetRoiRegionOffset(group: RoiRegionGroup) {
        settingsRepo.resetRoiRegionOffset(group)
        _statusMessage.value = "${group.label} の ROI 補正をリセットしました"
    }

    fun resetAllRoiOffsets() {
        settingsRepo.resetAllRoiOffsets()
        _statusMessage.value = "すべての ROI 位置補正をリセットしました"
    }

    fun setShowRoiGuideOverlay(enabled: Boolean) {
        settingsRepo.setShowRoiGuideOverlay(enabled)
        _statusMessage.value = if (enabled) {
            "画面上に ROI テスト枠を表示しました（タッチ操作は透過されます）"
        } else {
            "ROI テスト枠を非表示にしました"
        }
    }

    fun exportBackup(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _statusMessage.value = "バックアップを書き出し中..."
            runCatching {
                backupManager.exportToUri(uri)
            }.onSuccess { res ->
                _statusMessage.value =
                    "JSONバックアップを書き出しました（個体:${res.userPokemonCount} / パーティ:${res.partyCount} / 履歴:${res.matchCount}）"
            }.onFailure { err ->
                _statusMessage.value = "エクスポートに失敗しました: ${err.localizedMessage ?: err.javaClass.simpleName}"
            }
            _isBackupBusy.value = false
        }
    }

    fun importBackup(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _statusMessage.value = "バックアップを復元中..."
            runCatching {
                backupManager.importFromUri(uri)
            }.onSuccess { res ->
                metaPriorRegistry.syncWithPersonalHistory()
                _statusMessage.value =
                    "復元完了（追加: 個体${res.userPokemonCount} / パーティ${res.partyCount} / 履歴${res.matchCount}・重複スキップ:${res.skippedDuplicateCount}）"
            }.onFailure { err ->
                _statusMessage.value = "インポートに失敗しました: ${err.localizedMessage ?: err.javaClass.simpleName}"
            }
            _isBackupBusy.value = false
        }
    }

    fun insertSampleMatch() {
        viewModelScope.launch(Dispatchers.IO) {
            val allPokemon = masterDb.pokemonDao().observeAll().first()
            if (allPokemon.size < 6) {
                _statusMessage.value = "図鑑データが不足しているためサンプル作成をスキップしました"
                return@launch
            }
            val p6 = allPokemon.take(6)
            val o6 = if (allPokemon.size >= 12) allPokemon.drop(6).take(6) else allPokemon.reversed().take(6)

            val pSel = listOf(p6[0], p6[1], p6[2])
            val oSel1 = o6[0]
            val oSel2 = o6[1]

            val match = BattleMatchEntity(
                playedAtEpochMs = System.currentTimeMillis(),
                playerName = "サンマーメン",
                opponentName = "YUYU",
                playerRate = 1629.1,
                opponentRate = 1661.7,
                isWin = true,
                totalTurns = 2,
                playerPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(p6.map { it.pokemonId }),
                opponentPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(o6.map { it.pokemonId }),
                playerSelected1Id = pSel[0].pokemonId,
                playerSelected2Id = pSel[1].pokemonId,
                playerSelected3Id = pSel[2].pokemonId,
                opponentSelected1Id = oSel1.pokemonId,
                opponentSelected2Id = oSel2.pokemonId,
                opponentSelected3Id = null,
            )

            fun buildTeamSnapshot(
                hpList: List<Int>,
                isPlayer: Boolean,
                revealedThird: Boolean = false,
            ): List<PokemonSlotSnapshot> {
                return if (isPlayer) {
                    pSel.mapIndexed { idx, p ->
                        PokemonSlotSnapshot(
                            pokemonId = p.pokemonId,
                            displayName = p.pokemonName,
                            hpPercent = hpList[idx],
                            hpText = "${hpList[idx]}%",
                            revealedMoves = listOf("主力技1", "主力技2"),
                            revealedItem = "オボンのみ",
                            statusCondition = if (idx == 0 && hpList[idx] < 100) "なし" else null,
                            rankSummary = if (idx == 0 && hpList[idx] < 80) "C-2" else null,
                        )
                    }
                } else {
                    listOf(
                        PokemonSlotSnapshot(
                            pokemonId = oSel1.pokemonId,
                            displayName = oSel1.pokemonName,
                            hpPercent = hpList[0],
                            hpText = "${hpList[0]}%",
                            revealedMoves = listOf("シャドーボール"),
                            revealedItem = "こだわりスカーフ（推定）",
                            revealedAbility = "おうごんのからだ",
                            estimatedSpread = "CSベース（能力ポイント特化想定）",
                            speedRangeText = "S実数値: 136〜149",
                        ),
                        PokemonSlotSnapshot(
                            pokemonId = oSel2.pokemonId,
                            displayName = oSel2.pokemonName,
                            hpPercent = hpList[1],
                            hpText = "${hpList[1]}%",
                            revealedMoves = listOf("ムーンフォース"),
                            revealedItem = "たべのこし",
                            estimatedSpread = "HB/HCベース",
                            speedRangeText = "S実数値: 80〜112",
                        ),
                        PokemonSlotSnapshot(
                            pokemonId = if (revealedThird) o6[2].pokemonId else null,
                            displayName = if (revealedThird) o6[2].pokemonName else "？",
                            hpPercent = hpList[2],
                            hpText = "100%",
                        ),
                    )
                }
            }

            val points = listOf(
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 0, phaseType = TimelinePhaseType.TEAM_PREVIEW.name, turnNumber = 0,
                    winRate = 0.50, playerActivePokemonId = null, opponentActivePokemonId = null,
                    playerActionText = "見せ合い6vs6", opponentActionText = "見せ合い6vs6",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "なし",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("お互いの手持ち6体が公開された"),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 1, phaseType = TimelinePhaseType.SELECTION_DECIDED.name, turnNumber = 0,
                    winRate = 0.54, playerActivePokemonId = pSel[0].pokemonId, opponentActivePokemonId = null,
                    playerActionText = "選出確定（1:${pSel[0].pokemonName}）", opponentActionText = "選出中",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "なし",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("自分の選出3体を確定した"),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 2, phaseType = TimelinePhaseType.TURN_ZERO.name, turnNumber = 0,
                    winRate = 0.58, playerActivePokemonId = pSel[0].pokemonId, opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "初手対面", opponentActionText = "初手対面",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "砂あらし (残り5T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("自分: ${pSel[0].pokemonName}を繰り出した", "相手: ${oSel1.pokemonName}を繰り出した"),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 3, phaseType = TimelinePhaseType.TURN_ACTION.name, turnNumber = 1,
                    winRate = 0.63, playerActivePokemonId = pSel[0].pokemonId, opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "オーバーヒート", opponentActionText = "シャドーボール",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "砂あらし (残り4T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("1. 相手: ${oSel1.pokemonName}のシャドーボール", "2. 自分: ${pSel[0].pokemonName}のオーバーヒート", "3. 自分: 特攻ががくっと下がった"),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 4, phaseType = TimelinePhaseType.TURN_END.name, turnNumber = 1,
                    winRate = 0.72, playerActivePokemonId = pSel[0].pokemonId, opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "オーバーヒート", opponentActionText = "シャドーボール",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "砂あらし (残り4T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("1. メガシンカなし", "2. 相手特性: おうごんのからだ", "3. 砂あらしのダメージが入った", "4. ターン1終了"),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 5, phaseType = TimelinePhaseType.TURN_ACTION.name, turnNumber = 2,
                    winRate = 0.85, playerActivePokemonId = pSel[1].pokemonId, opponentActivePokemonId = oSel2.pokemonId,
                    playerActionText = "交代", opponentActionText = "交代",
                    playerSwitchFromId = pSel[0].pokemonId, opponentSwitchFromId = oSel1.pokemonId,
                    fieldSummary = "砂あらし (残り3T) / ステルスロック",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("1. 自分: ${pSel[0].pokemonName} → ${pSel[1].pokemonName}に交代", "2. 相手: ${oSel1.pokemonName} → ${oSel2.pokemonName}に交代", "3. 相手持ち物: たべのこし発動"),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 94, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L, sequenceIndex = 6, phaseType = TimelinePhaseType.TURN_END.name, turnNumber = 2,
                    winRate = 1.0, playerActivePokemonId = pSel[1].pokemonId, opponentActivePokemonId = oSel2.pokemonId,
                    playerActionText = "勝利", opponentActionText = "降参",
                    playerSwitchFromId = null, opponentSwitchFromId = null, fieldSummary = "試合終了（WIN）",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("1. 相手が降参を選んだ", "2. WIN（レート 1629.1）"),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 94, 100), isPlayer = false),
                    ).toJsonString(),
                ),
            )

            historyRepo.saveCompletedMatch(match, points)
            metaPriorRegistry.syncWithPersonalHistory()
            _statusMessage.value = "サンプル対戦履歴を1件追加しました（履歴モードで確認できます）"
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            userDb.battleHistoryDao().deleteAllMatches()
            metaPriorRegistry.syncWithPersonalHistory()
            _statusMessage.value = "すべての対戦履歴を削除しました"
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.modeSettings.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val isBackupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val isMetaUpdateBusy by viewModel.isMetaUpdateBusy.collectAsStateWithLifecycle()
    val metaUpdateMessage by viewModel.metaUpdateMessage.collectAsStateWithLifecycle()
    var showOverlayEditor by remember { mutableStateOf(false) }
    var showRoiRegionEditor by remember { mutableStateOf(false) }
    var urlInput by remember(settings.metaPriorsUpdateUrl) {
        mutableStateOf(settings.metaPriorsUpdateUrl)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importBackup(uri)
    }

    if (showOverlayEditor) {
        OverlayLayoutEditorScreen(
            settings = settings,
            onBack = { showOverlayEditor = false },
            onSetEnabled = viewModel::setOverlayEnabled,
            onSetPosition = viewModel::setOverlayPosition,
            onSetScale = viewModel::setOverlayScale,
            onResetTarget = viewModel::resetOverlay,
            onResetAll = viewModel::resetAllOverlays,
            onSetDefaultTranslucent = viewModel::setDefaultTranslucentOverlay,
            onSetShowFieldBadges = viewModel::setShowFieldBadges,
            onSetShowPredictedBackline = viewModel::setShowPredictedBackline,
            modifier = modifier,
        )
        return
    }

    if (showRoiRegionEditor) {
        RoiRegionEditorScreen(
            settings = settings,
            onBack = { showRoiRegionEditor = false },
            onSetRegionOffset = viewModel::setRoiRegionOffset,
            onResetRegionOffset = viewModel::resetRoiRegionOffset,
            onResetAllRoiOffsets = viewModel::resetAllRoiOffsets,
            onSetShowRoiGuideOverlay = viewModel::setShowRoiGuideOverlay,
            modifier = modifier,
        )
        return
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("設定・モード管理") }) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("表示設定（育成・パーティ）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "育成済み一覧やパーティ編成カードに表示するステータス形式を切り替えます。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.showActualStatsInCard,
                                onClick = { viewModel.setShowActualStatsInCard(true) },
                                label = { Text("実数値表示") },
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = !settings.showActualStatsInCard,
                                onClick = { viewModel.setShowActualStatsInCard(false) },
                                label = { Text("能力ポイント表示") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("使用率・自己対戦データ更新", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "毎日 06:00 以降にアプリ起動時、最新の使用率データと自己対戦データを自動取得します（時刻固定）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = {
                                urlInput = it
                                viewModel.setMetaPriorsUpdateUrl(it)
                            },
                            label = { Text("更新元URL（meta_priors.json）") },
                            placeholder = { Text(AppModeSettings.DEFAULT_META_PRIORS_UPDATE_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val lastUpdatedText = remember(settings.lastMetaPriorsUpdatedMs) {
                            if (settings.lastMetaPriorsUpdatedMs <= 0L) {
                                "未更新（アプリ同梱データを使用中）"
                            } else {
                                SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN)
                                    .format(Date(settings.lastMetaPriorsUpdatedMs))
                            }
                        }
                        Text(
                            text = "最終更新: $lastUpdatedText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = viewModel::triggerManualMetaUpdate,
                                enabled = !isMetaUpdateBusy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (isMetaUpdateBusy) "更新中..." else "今すぐ更新")
                            }
                            OutlinedButton(
                                onClick = viewModel::clearRemoteMetaCache,
                                enabled = !isMetaUpdateBusy && settings.lastMetaPriorsUpdatedMs > 0L,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("同梱データに戻す")
                            }
                        }
                        FilledTonalButton(
                            onClick = viewModel::triggerManualSelfPlayUpdate,
                            enabled = !isMetaUpdateBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (isMetaUpdateBusy) "取得中..." else "自己対戦シミュレーションデータのみ手動更新",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (!metaUpdateMessage.isNullOrBlank()) {
                            Text(
                                text = metaUpdateMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        HorizontalDivider()
                        ModeToggleRow(
                            title = "自分の対戦履歴を型予測に反映",
                            description = "過去の対戦ログ（時間減衰つき）をベース統計とブレンドして推定精度を高めます",
                            checked = settings.usePersonalHistoryInMeta,
                            onCheckedChange = viewModel::setUsePersonalHistoryInMeta,
                        )
                        val preset = settings.metaBlendPreset
                        Text(
                            text = "信用度プリセット（統計 ${(preset.baseWeight * 100).roundToInt()}% / 履歴 ${(preset.historyWeight * 100).roundToInt()}% / 7日流行 +${(preset.trendBonusWeight * 100).roundToInt()}%）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MetaBlendPreset.entries.forEach { option ->
                                FilterChip(
                                    selected = settings.metaBlendPreset == option,
                                    onClick = { viewModel.setMetaBlendPreset(option) },
                                    label = {
                                        Text(
                                            text = option.label,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("各モードの ON / OFF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        ModeToggleRow("解析モード（対戦オーバーレイ）", "通知からの表示・終了や選出/行動評価を有効化します", settings.analysisModeEnabled, viewModel::setAnalysisMode)
                        HorizontalDivider()
                        ModeToggleRow(
                            "選出画面でパーティを自動選択",
                            "選出画面で自分のポケモンを認識した際、一致する登録パーティを自動で選択します",
                            settings.autoSelectPartyOnSelection,
                            viewModel::setAutoSelectPartyOnSelection,
                        )
                        HorizontalDivider()
                        ModeToggleRow("履歴モード（横画面リプレイ）", "対戦一覧・サムネイル・ターン別ログの閲覧を有効化します", settings.historyModeEnabled, viewModel::setHistoryMode)
                        HorizontalDivider()
                        ModeToggleRow("分析モード（勝率グラフ・推定詳細）", "シークバー連動の勝率推移グラフと相手調整推定を有効化します", settings.analyticsModeEnabled, viewModel::setAnalyticsMode)
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("バッテリー・発熱対策（OCR解析）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("画面解析の間隔（現在: ${settings.captureIntervalMs}ms）", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(550L to "高速(550ms)", 850L to "標準(850ms)", 1400L to "省電力(1.4秒)").forEach { (ms, label) ->
                                FilterChip(
                                    selected = settings.captureIntervalMs == ms,
                                    onClick = { viewModel.setCaptureIntervalMs(ms) },
                                    label = { Text(label) },
                                )
                            }
                        }
                        HorizontalDivider()
                        ModeToggleRow("静止フレームの OCR スキップ", "画面に変化がない間は OCR を間引き、電池消費と発熱を大幅に抑えます", settings.skipStaticFrames, viewModel::setSkipStaticFrames)
                        HorizontalDivider()
                        ModeToggleRow("省電力キャプチャ解像度（960px）", "発熱が気になるときに解析解像度を 1280px → 960px へ下げます", settings.lowPowerResolution, viewModel::setLowPowerResolution)
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("オーバーレイ設定（位置・サイズ・表示項目）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val summaryLine = listOf(
                            "行動評価:${if (settings.actionOverlay.enabled) "ON" else "OFF"}",
                            "型予測:${if (settings.opponentOverlay.enabled) "ON" else "OFF"}",
                            "選出:${if (settings.selectionOverlay.enabled) "ON" else "OFF"}",
                        ).joinToString(" / ")
                        Text("現在: $summaryLine", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                        Text("ゲーム画面プレビューを触ってスライド移動・サイズ調整・表示ON/OFFを直感的に設定できます。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { showOverlayEditor = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("オーバーレイ位置・サイズ・表示を調整", fontWeight = FontWeight.Bold)
                        }
                        HorizontalDivider()
                        ModeToggleRow("オーバーレイを最初から半透明にする", "対戦画面の演出や盤面を見やすく保ちます", settings.defaultTranslucentOverlay, viewModel::setDefaultTranslucentOverlay)
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("キャプチャー位置（ROI）設定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "機種ごとのアスペクト比や表示位置の違いに合わせて、OCR認識枠の全体・領域別オフセットを調整します。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ModeToggleRow(
                            title = "画面上にテスト枠を表示（プレビュー）",
                            description = "解析サービス起動中に現在の認識枠を画面へ重ねて表示します（タッチ操作は透過）",
                            checked = settings.showRoiGuideOverlay,
                            onCheckedChange = viewModel::setShowRoiGuideOverlay,
                        )
                        FilledTonalButton(
                            onClick = { showRoiRegionEditor = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("領域別の位置を個別に微調整（HUD・選出・ログ）", fontWeight = FontWeight.Bold)
                        }
                        HorizontalDivider()
                        val xPct = (settings.roiOffsetX * 100f).roundToInt()
                        val yPct = (settings.roiOffsetY * 100f).roundToInt()
                        Text("全体 横ズレ補正 (X): ${if (xPct > 0) "+$xPct" else "$xPct"}%", style = MaterialTheme.typography.bodyMedium)
                        Slider(value = settings.roiOffsetX, onValueChange = viewModel::setRoiOffsetX, valueRange = -0.05f..0.05f)
                        Text("全体 縦ズレ補正 (Y): ${if (yPct > 0) "+$yPct" else "$yPct"}%", style = MaterialTheme.typography.bodyMedium)
                        Slider(value = settings.roiOffsetY, onValueChange = viewModel::setRoiOffsetY, valueRange = -0.05f..0.05f)
                        OutlinedButton(onClick = viewModel::resetAllRoiOffsets, modifier = Modifier.fillMaxWidth()) {
                            Text("全体・領域別の ROI 補正をすべてリセット")
                        }
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("データバックアップ（JSON）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("育成個体・パーティ・対戦履歴を1つのJSONファイルへ書き出し／復元します（復元時は重複データを自動でスキップします）。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                    exportLauncher.launch("pcbs_backup_$stamp.json")
                                },
                                enabled = !isBackupBusy,
                                modifier = Modifier.weight(1f),
                            ) { Text(if (isBackupBusy) "処理中..." else "JSON書き出し") }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                                enabled = !isBackupBusy,
                                modifier = Modifier.weight(1f),
                            ) { Text("JSON復元") }
                        }
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("履歴UIテスト用データ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("オーバーレイ未接続の状態でも横画面の履歴・分析UIを確認できるよう、サンプル試合を登録できます。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = viewModel::insertSampleMatch, modifier = Modifier.weight(1f)) { Text("サンプル試合を追加") }
                            OutlinedButton(onClick = viewModel::clearAllHistory, modifier = Modifier.weight(1f)) { Text("履歴を全削除") }
                        }
                        if (!statusMessage.isNullOrBlank()) {
                            Text(text = statusMessage!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoiRegionEditorScreen(
    settings: AppModeSettings,
    onBack: () -> Unit,
    onSetRegionOffset: (RoiRegionGroup, Float, Float) -> Unit,
    onResetRegionOffset: (RoiRegionGroup) -> Unit,
    onResetAllRoiOffsets: () -> Unit,
    onSetShowRoiGuideOverlay: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedGroup by remember { mutableStateOf(RoiRegionGroup.OPPONENT_HUD) }
    val currentRegionOffset = settings.roiOffsetFor(selectedGroup)
    val totalOffsetX = (settings.roiOffsetX + currentRegionOffset.offsetX).coerceIn(-0.13f, 0.13f)
    val totalOffsetY = (settings.roiOffsetY + currentRegionOffset.offsetY).coerceIn(-0.13f, 0.13f)
    val density = LocalDensity.current

    val activeRois = remember(selectedGroup, settings.roiOffsetX, settings.roiOffsetY, settings.roiRegionOffsets) {
        val cal = settings.toRoiCalibrationConfig()
        when (selectedGroup) {
            RoiRegionGroup.OPPONENT_HUD -> listOf(
                "相手名前" to BattleScreenRoi.OPPONENT_NAME_HUD.adjusted(cal),
                "相手HP" to BattleScreenRoi.OPPONENT_HP_HUD.adjusted(cal),
                "相手HUD枠" to BattleScreenRoi.OPPONENT_STATUS_HUD.adjusted(cal),
            )
            RoiRegionGroup.PLAYER_HUD -> listOf(
                "自分名前" to BattleScreenRoi.PLAYER_NAME_HUD.adjusted(cal),
                "自分HP" to BattleScreenRoi.PLAYER_HP_HUD.adjusted(cal),
                "自分HUD枠" to BattleScreenRoi.PLAYER_STATUS_HUD.adjusted(cal),
            )
            RoiRegionGroup.SELECTION -> buildList {
                add("自分6体" to BattleScreenRoi.SELECTION_PLAYER_TEAM.adjusted(cal))
                add("相手名" to BattleScreenRoi.SELECTION_OPPONENT_NAME.adjusted(cal))
                BattleScreenRoi.SELECTION_OPPONENT_ICON_SLOTS.forEachIndexed { idx, slot ->
                    add("相${idx + 1}" to slot.adjusted(cal))
                }
            }
            RoiRegionGroup.BATTLE_LOG -> listOf(
                "行動ログ" to BattleScreenRoi.BATTLE_LOG_TEXT.adjusted(cal),
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = { TextButton(onClick = onBack) { Text("← 戻る", fontWeight = FontWeight.Bold) } },
                title = { Text("領域別 ROI 微調整", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RoiRegionGroup.entries.forEach { group ->
                    val selected = group == selectedGroup
                    FilterChip(
                        selected = selected,
                        onClick = { selectedGroup = group },
                        label = {
                            Text(
                                text = group.label,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF101723))
                    .border(1.5.dp, Color(0xFF3A4B69), RoundedCornerShape(12.dp)),
            ) {
                val boxWidthPx = with(density) { maxWidth.toPx() }
                val boxHeightPx = with(density) { maxHeight.toPx() }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gridColor = Color(0x22FFFFFF)
                    for (i in 1..3) {
                        val x = size.width * (i / 4f)
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                        val y = size.height * (i / 4f)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                }

                activeRois.forEach { (label, rect) ->
                    val leftPx = (rect.left * boxWidthPx).roundToInt()
                    val topPx = (rect.top * boxHeightPx).roundToInt()
                    val wDp = with(density) { ((rect.right - rect.left) * boxWidthPx).coerceAtLeast(10f).toDp() }
                    val hDp = with(density) { ((rect.bottom - rect.top) * boxHeightPx).coerceAtLeast(10f).toDp() }
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(leftPx, topPx) }
                            .width(wDp)
                            .height(hDp)
                            .background(Color(0x33FF5252), RoundedCornerShape(3.dp))
                            .border(1.2.dp, Color(0xFFFF5252), RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }

            val regXPct = (currentRegionOffset.offsetX * 100f).roundToInt()
            val regYPct = (currentRegionOffset.offsetY * 100f).roundToInt()
            Text(
                text = "${selectedGroup.label} 個別オフセット: X ${if (regXPct > 0) "+$regXPct" else "$regXPct"}% / Y ${if (regYPct > 0) "+$regYPct" else "$regYPct"}%（合計: X ${(totalOffsetX * 100f).roundToInt()}%, Y ${(totalOffsetY * 100f).roundToInt()}%）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )

            Text("横オフセット (X)", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = currentRegionOffset.offsetX,
                onValueChange = { nx -> onSetRegionOffset(selectedGroup, nx, currentRegionOffset.offsetY) },
                valueRange = -0.08f..0.08f,
            )

            Text("縦オフセット (Y)", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = currentRegionOffset.offsetY,
                onValueChange = { ny -> onSetRegionOffset(selectedGroup, currentRegionOffset.offsetX, ny) },
                valueRange = -0.08f..0.08f,
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onResetRegionOffset(selectedGroup) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("${selectedGroup.label}を初期化")
                }
                OutlinedButton(
                    onClick = onResetAllRoiOffsets,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("全領域を初期化")
                }
            }

            HorizontalDivider()
            ModeToggleRow(
                title = "画面上にテスト枠を表示（プレビュー）",
                description = "実機画面に現在の ROI 枠線を重ねて表示します（タッチ操作は透過）",
                checked = settings.showRoiGuideOverlay,
                onCheckedChange = onSetShowRoiGuideOverlay,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverlayLayoutEditorScreen(
    settings: AppModeSettings,
    onBack: () -> Unit,
    onSetEnabled: (OverlayTarget, Boolean) -> Unit,
    onSetPosition: (OverlayTarget, Float, Float) -> Unit,
    onSetScale: (OverlayTarget, Float) -> Unit,
    onResetTarget: (OverlayTarget) -> Unit,
    onResetAll: () -> Unit,
    onSetDefaultTranslucent: (Boolean) -> Unit,
    onSetShowFieldBadges: (Boolean) -> Unit,
    onSetShowPredictedBackline: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTarget by remember { mutableStateOf(OverlayTarget.ACTION_EVAL) }
    val currentConfig = settings.configFor(selectedTarget)
    val widthRatio = previewWidthRatio(selectedTarget, currentConfig.scale)
    val heightRatio = previewHeightRatio(selectedTarget, currentConfig.scale)
    val maxPosX = (1f - widthRatio).coerceIn(0.05f, 0.90f)
    val maxPosY = (1f - heightRatio).coerceIn(0.05f, 0.90f)
    val clampedPosX = currentConfig.posX.coerceIn(0f, maxPosX)
    val clampedPosY = currentConfig.posY.coerceIn(0f, maxPosY)

    val overlapLabel = remember(selectedTarget, clampedPosX, clampedPosY, widthRatio, heightRatio) {
        detectPreviewOverlapLabel(
            target = selectedTarget,
            overlayRect = NormalizedRect(
                left = clampedPosX, top = clampedPosY,
                right = (clampedPosX + widthRatio).coerceAtMost(1f),
                bottom = (clampedPosY + heightRatio).coerceAtMost(1f),
            ),
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = { TextButton(onClick = onBack) { Text("← 戻る", fontWeight = FontWeight.Bold) } },
                title = { Text("オーバーレイ調整", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(end = 8.dp)) {
                        Text(
                            text = if (currentConfig.enabled) "表示" else "非表示",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (currentConfig.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                        )
                        Switch(checked = currentConfig.enabled, onCheckedChange = { onSetEnabled(selectedTarget, it) })
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverlayTarget.entries.forEach { target ->
                    val cfg = settings.configFor(target)
                    val selected = target == selectedTarget
                    FilterChip(
                        selected = selected,
                        onClick = { selectedTarget = target },
                        label = {
                            val badge = if (cfg.enabled) "●" else "○"
                            Text("$badge ${target.label}", fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OverlayTouchPreviewCanvas(
                        selectedTarget = selectedTarget,
                        settings = settings,
                        overlapLabel = overlapLabel,
                        onPositionChange = { nx, ny -> onSetPosition(selectedTarget, nx, ny) },
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("X:${(clampedPosX * 100).roundToInt()}%  Y:${(clampedPosY * 100).roundToInt()}%  倍率:${(currentConfig.scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (overlapLabel != null && currentConfig.enabled) {
                            Text("⚠ $overlapLabel 被り", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        } else {
                            Text("枠内を触ってスライド移動", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.width(46.dp)) {
                    Text("サイズ", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Text("${(currentConfig.scale * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold)
                    VerticalScaleSlider(
                        value = currentConfig.scale,
                        minValue = OverlaySlotConfig.MIN_SCALE,
                        maxValue = OverlaySlotConfig.MAX_SCALE,
                        enabled = currentConfig.enabled,
                        onValueChange = { nextScale ->
                            onSetScale(selectedTarget, nextScale)
                            val nextMaxX = (1f - previewWidthRatio(selectedTarget, nextScale)).coerceIn(0.05f, 0.90f)
                            val nextMaxY = (1f - previewHeightRatio(selectedTarget, nextScale)).coerceIn(0.05f, 0.90f)
                            if (currentConfig.posX > nextMaxX || currentConfig.posY > nextMaxY) {
                                onSetPosition(selectedTarget, currentConfig.posX.coerceAtMost(nextMaxX), currentConfig.posY.coerceAtMost(nextMaxY))
                            }
                        },
                        modifier = Modifier.width(40.dp).height(172.dp),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("横位置", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Slider(value = clampedPosX, onValueChange = { nx -> onSetPosition(selectedTarget, nx, clampedPosY) }, valueRange = 0f..maxPosX, enabled = currentConfig.enabled, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { onResetTarget(selectedTarget) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("初期化", fontSize = 12.sp) }
            }

            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${selectedTarget.label}の詳細オプション", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    when (selectedTarget) {
                        OverlayTarget.ACTION_EVAL -> ModeToggleRow("盤面状態バッジを表示", "天候・フィールド・壁・ステロ・挑発・こだわり拘束のチップを表示します", settings.showFieldBadges, onSetShowFieldBadges)
                        OverlayTarget.OPPONENT_INTEL -> ModeToggleRow("相手の裏ポケモン予測を表示", "まだ場に出ていない相手残り枠の予測確率（%）を上部に表示します", settings.showPredictedBackline, onSetShowPredictedBackline)
                        OverlayTarget.SELECTION -> Text("※選出3体が確定（「待機中」検知）した瞬間、VS画面のレート読取を邪魔しないよう自動で一時退避します。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                    ModeToggleRow("初期状態で半透明にする（共通）", "全オーバーレイの背景透過を最初から有効にします", settings.defaultTranslucentOverlay, onSetDefaultTranslucent)
                    HorizontalDivider()
                    OutlinedButton(onClick = onResetAll, modifier = Modifier.fillMaxWidth()) { Text("すべてのオーバーレイを初期設定に戻す") }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun OverlayTouchPreviewCanvas(
    selectedTarget: OverlayTarget,
    settings: AppModeSettings,
    overlapLabel: String?,
    onPositionChange: (Float, Float) -> Unit,
) {
    val currentConfig = settings.configFor(selectedTarget)
    val latestConfig by rememberUpdatedState(currentConfig)
    val latestTarget by rememberUpdatedState(selectedTarget)
    val latestOnPosChange by rememberUpdatedState(onPositionChange)
    val density = LocalDensity.current

    val protectedGuides = remember(selectedTarget) {
        when (selectedTarget) {
            OverlayTarget.SELECTION -> listOf(
                "自分6体" to BattleScreenRoi.SELECTION_PLAYER_TEAM,
                "相手名" to BattleScreenRoi.SELECTION_OPPONENT_NAME,
                "相手6体" to NormalizedRect(0.68f, 0.14f, 0.86f, 0.86f),
            )
            OverlayTarget.ACTION_EVAL, OverlayTarget.OPPONENT_INTEL -> listOf(
                "相手HUD" to BattleScreenRoi.OPPONENT_STATUS_HUD,
                "自分HUD" to BattleScreenRoi.PLAYER_STATUS_HUD,
                "コマンド" to BattleScreenRoi.BATTLE_COMMAND_AREA,
                "行動ログ" to BattleScreenRoi.BATTLE_LOG_TEXT,
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF101723))
            .border(1.5.dp, Color(0xFF3A4B69), RoundedCornerShape(12.dp))
            .pointerInput(selectedTarget) {
                var accumX = 0f
                var accumY = 0f
                detectDragGestures(
                    onDragStart = { accumX = latestConfig.posX; accumY = latestConfig.posY },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (!latestConfig.enabled) return@detectDragGestures
                        val boxW = size.width.toFloat().coerceAtLeast(1f)
                        val boxH = size.height.toFloat().coerceAtLeast(1f)
                        val maxX = (1f - previewWidthRatio(latestTarget, latestConfig.scale)).coerceIn(0.05f, 0.90f)
                        val maxY = (1f - previewHeightRatio(latestTarget, latestConfig.scale)).coerceIn(0.05f, 0.90f)
                        accumX = (accumX + dragAmount.x / boxW).coerceIn(0f, maxX)
                        accumY = (accumY + dragAmount.y / boxH).coerceIn(0f, maxY)
                        latestOnPosChange(accumX, accumY)
                    },
                )
            },
    ) {
        val boxWidthPx = with(density) { maxWidth.toPx() }
        val boxHeightPx = with(density) { maxHeight.toPx() }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val gridColor = Color(0x22FFFFFF)
            for (i in 1..3) {
                val x = size.width * (i / 4f)
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                val y = size.height * (i / 4f)
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
        }

        protectedGuides.forEach { (label, roi) ->
            val leftPx = (roi.left * boxWidthPx).roundToInt()
            val topPx = (roi.top * boxHeightPx).roundToInt()
            val wDp = with(density) { ((roi.right - roi.left) * boxWidthPx).coerceAtLeast(12f).toDp() }
            val hDp = with(density) { ((roi.bottom - roi.top) * boxHeightPx).coerceAtLeast(10f).toDp() }
            Box(
                modifier = Modifier
                    .offset { IntOffset(leftPx, topPx) }
                    .width(wDp).height(hDp)
                    .background(Color(0x26EF5350), RoundedCornerShape(4.dp))
                    .border(0.8.dp, Color(0x66EF5350), RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(text = label, color = Color(0xAAFFCDD2), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Clip) }
        }

        val companionTarget = when (selectedTarget) {
            OverlayTarget.ACTION_EVAL -> OverlayTarget.OPPONENT_INTEL
            OverlayTarget.OPPONENT_INTEL -> OverlayTarget.ACTION_EVAL
            OverlayTarget.SELECTION -> null
        }
        if (companionTarget != null) {
            val compCfg = settings.configFor(companionTarget)
            if (compCfg.enabled) {
                val compW = previewWidthRatio(companionTarget, compCfg.scale)
                val compH = previewHeightRatio(companionTarget, compCfg.scale)
                val cx = compCfg.posX.coerceIn(0f, (1f - compW).coerceAtLeast(0f))
                val cy = compCfg.posY.coerceIn(0f, (1f - compH).coerceAtLeast(0f))
                Box(
                    modifier = Modifier
                        .offset { IntOffset((cx * boxWidthPx).roundToInt(), (cy * boxHeightPx).roundToInt()) }
                        .width(with(density) { (compW * boxWidthPx).toDp() })
                        .height(with(density) { (compH * boxHeightPx).toDp() })
                        .alpha(0.38f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC1E2738))
                        .border(1.dp, Color(0xFF90CAF9), RoundedCornerShape(6.dp))
                        .padding(3.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(text = companionTarget.label, color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }

        val selW = previewWidthRatio(selectedTarget, currentConfig.scale)
        val selH = previewHeightRatio(selectedTarget, currentConfig.scale)
        val sx = currentConfig.posX.coerceIn(0f, (1f - selW).coerceAtLeast(0f))
        val sy = currentConfig.posY.coerceIn(0f, (1f - selH).coerceAtLeast(0f))
        val boxBg = when {
            !currentConfig.enabled -> Color(0x4437474F)
            settings.defaultTranslucentOverlay -> Color(0x88162238)
            else -> Color(0xE6162238)
        }
        val boxBorder = when {
            !currentConfig.enabled -> Color(0x8878909C)
            overlapLabel != null -> Color(0xFFEF5350)
            else -> Color(0xFF5C85FF)
        }

        Box(
            modifier = Modifier
                .offset { IntOffset((sx * boxWidthPx).roundToInt(), (sy * boxHeightPx).roundToInt()) }
                .width(with(density) { (selW * boxWidthPx).toDp() })
                .height(with(density) { (selH * boxHeightPx).toDp() })
                .clip(RoundedCornerShape(7.dp))
                .background(boxBg)
                .border(1.6.dp, boxBorder, RoundedCornerShape(7.dp))
                .padding(horizontal = 5.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(
                    text = if (currentConfig.enabled) "≡ ${selectedTarget.label}" else "${selectedTarget.label} (OFF)",
                    color = if (currentConfig.enabled) Color.White else Color(0xFFB0BEC5),
                    fontSize = (9.5f * currentConfig.scale).coerceIn(7.5f, 12f).sp,
                    fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (currentConfig.enabled) {
                    val sampleSub = when (selectedTarget) {
                        OverlayTarget.ACTION_EVAL -> if (settings.showFieldBadges) "1位: 技 / 盤面バッジ" else "1位〜3位 行動評価"
                        OverlayTarget.OPPONENT_INTEL -> if (settings.showPredictedBackline) "持/特/S範囲 + 裏予測" else "持/特/S範囲/技候補"
                        OverlayTarget.SELECTION -> "1〜3位 選出3体"
                    }
                    Text(text = sampleSub, color = Color(0xFFB8C4D8), fontSize = (7.5f * currentConfig.scale).coerceIn(6.5f, 9.5f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun VerticalScaleSlider(
    value: Float,
    minValue: Float,
    maxValue: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = if (enabled) MaterialTheme.colorScheme.primary else Color(0xFF78909C)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestEnabled by rememberUpdatedState(enabled)

    fun yToValue(y: Float, heightPx: Float): Float {
        val pad = 16f
        val usable = (heightPx - pad * 2f).coerceAtLeast(1f)
        val fractionFromBottom = 1f - ((y - pad) / usable).coerceIn(0f, 1f)
        val raw = minValue + (maxValue - minValue) * fractionFromBottom
        return (raw * 100f).roundToInt() / 100f
    }

    Box(
        modifier = modifier
            .pointerInput(minValue, maxValue) {
                detectTapGestures { offset -> if (latestEnabled) latestOnChange(yToValue(offset.y, size.height.toFloat())) }
            }
            .pointerInput(minValue, maxValue) {
                detectVerticalDragGestures { change, _ ->
                    if (!latestEnabled) return@detectVerticalDragGestures
                    change.consume()
                    latestOnChange(yToValue(change.position.y, size.height.toFloat()))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxHeight().width(32.dp)) {
            val pad = 16f
            val centerX = size.width / 2f
            val topY = pad
            val bottomY = (size.height - pad).coerceAtLeast(topY + 1f)
            val ratio = ((value - minValue) / (maxValue - minValue).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val thumbY = bottomY - (bottomY - topY) * ratio
            drawLine(trackColor, Offset(centerX, topY), Offset(centerX, bottomY), strokeWidth = 10f, cap = StrokeCap.Round)
            drawLine(activeColor, Offset(centerX, thumbY), Offset(centerX, bottomY), strokeWidth = 10f, cap = StrokeCap.Round)
            drawCircle(activeColor, radius = 18f, center = Offset(centerX, thumbY))
            drawCircle(Color.White, radius = 7f, center = Offset(centerX, thumbY))
        }
    }
}

private fun previewWidthRatio(target: OverlayTarget, scale: Float): Float {
    val maxW = when (target) {
        OverlayTarget.ACTION_EVAL -> 0.62f
        OverlayTarget.OPPONENT_INTEL -> 0.65f
        OverlayTarget.SELECTION -> 0.60f
    }
    return (target.defaultWidthRatio * scale).coerceIn(0.22f, maxW)
}

private fun previewHeightRatio(target: OverlayTarget, scale: Float): Float {
    val baseH = when (target) {
        OverlayTarget.ACTION_EVAL -> 0.34f
        OverlayTarget.OPPONENT_INTEL -> 0.19f
        OverlayTarget.SELECTION -> 0.38f
    }
    return (baseH * scale).coerceIn(0.12f, 0.62f)
}

private fun detectPreviewOverlapLabel(target: OverlayTarget, overlayRect: NormalizedRect): String? {
    val rois = when (target) {
        OverlayTarget.SELECTION -> listOf(
            "相手名" to BattleScreenRoi.SELECTION_OPPONENT_NAME,
            "相手6体枠" to NormalizedRect(0.68f, 0.12f, 0.85f, 0.85f),
            "自分6体枠" to BattleScreenRoi.SELECTION_PLAYER_TEAM,
        )
        OverlayTarget.ACTION_EVAL, OverlayTarget.OPPONENT_INTEL -> listOf(
            "相手HUD" to BattleScreenRoi.OPPONENT_STATUS_HUD,
            "自分HUD" to BattleScreenRoi.PLAYER_STATUS_HUD,
            "コマンド欄" to BattleScreenRoi.COMMAND_YOUSU_BUTTON,
        )
    }

    val hits = rois.filter { (_, roi) ->
        val interW = (minOf(overlayRect.right, roi.right) - maxOf(overlayRect.left, roi.left)).coerceAtLeast(0f)
        val interH = (minOf(overlayRect.bottom, roi.bottom) - maxOf(overlayRect.top, roi.top)).coerceAtLeast(0f)
        val interArea = interW * interH
        val roiArea = ((roi.right - roi.left) * (roi.bottom - roi.top)).coerceAtLeast(1e-5f)
        interArea / roiArea >= 0.15f
    }.map { it.first }

    return hits.take(2).joinToString("・").ifEmpty { null }
}

@Composable
private fun ModeToggleRow(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}