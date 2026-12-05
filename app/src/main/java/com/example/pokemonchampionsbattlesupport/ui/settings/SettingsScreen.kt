package com.example.pokemonchampionsbattlesupport.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.BattleHistoryRepository
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonSlotSnapshot
import com.example.pokemonchampionsbattlesupport.data.repository.TimelinePhaseType
import com.example.pokemonchampionsbattlesupport.data.repository.TimelineSnapshotPayload
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepo = AppSettingsRepository.getInstance(application)
    private val masterDb = AppDatabase.getInstance(application)
    private val userDb = UserDatabase.getInstance(application)
    private val historyRepo = BattleHistoryRepository(userDb.battleHistoryDao())

    val modeSettings: StateFlow<AppModeSettings> = settingsRepo.settings

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun setAnalysisMode(enabled: Boolean) = settingsRepo.setAnalysisModeEnabled(enabled)
    fun setHistoryMode(enabled: Boolean) = settingsRepo.setHistoryModeEnabled(enabled)
    fun setAnalyticsMode(enabled: Boolean) = settingsRepo.setAnalyticsModeEnabled(enabled)

    /**
     * 履歴・分析モードの横画面UIをすぐ検証できるよう、サンプル対戦データを1件登録する。
     */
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
            // 3体目は未公開のまま試合終了したケース（？表示の確認用）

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
                            estimatedSpread = "CS252ベース（C努力値≧180）",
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
                    matchId = 0L,
                    sequenceIndex = 0,
                    phaseType = TimelinePhaseType.TEAM_PREVIEW.name,
                    turnNumber = 0,
                    winRate = 0.50,
                    playerActivePokemonId = null,
                    opponentActivePokemonId = null,
                    playerActionText = "見せ合い6vs6",
                    opponentActionText = "見せ合い6vs6",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "なし",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("お互いの手持ち6体が公開された"),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 1,
                    phaseType = TimelinePhaseType.SELECTION_DECIDED.name,
                    turnNumber = 0,
                    winRate = 0.54,
                    playerActivePokemonId = pSel[0].pokemonId,
                    opponentActivePokemonId = null,
                    playerActionText = "選出確定（1:${pSel[0].pokemonName}）",
                    opponentActionText = "選出中",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "なし",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf("自分の選出3体を確定した"),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 2,
                    phaseType = TimelinePhaseType.TURN_ZERO.name,
                    turnNumber = 0,
                    winRate = 0.58,
                    playerActivePokemonId = pSel[0].pokemonId,
                    opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "初手対面",
                    opponentActionText = "初手対面",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "砂あらし (残り5T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf(
                            "自分: ${pSel[0].pokemonName}を繰り出した",
                            "相手: ${oSel1.pokemonName}を繰り出した",
                        ),
                        playerTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(100, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 3,
                    phaseType = TimelinePhaseType.TURN_ACTION.name,
                    turnNumber = 1,
                    winRate = 0.63,
                    playerActivePokemonId = pSel[0].pokemonId,
                    opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "オーバーヒート",
                    opponentActionText = "シャドーボール",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "砂あらし (残り4T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf(
                            "1. 相手: ${oSel1.pokemonName}のシャドーボール",
                            "2. 自分: ${pSel[0].pokemonName}のオーバーヒート",
                            "3. 自分: 特攻ががくっと下がった",
                        ),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 4,
                    phaseType = TimelinePhaseType.TURN_END.name,
                    turnNumber = 1,
                    winRate = 0.72,
                    playerActivePokemonId = pSel[0].pokemonId,
                    opponentActivePokemonId = oSel1.pokemonId,
                    playerActionText = "オーバーヒート",
                    opponentActionText = "シャドーボール",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "砂あらし (残り4T)",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf(
                            "1. メガシンカなし",
                            "2. 相手特性: おうごんのからだ",
                            "3. 砂あらしのダメージが入った",
                            "4. ターン1終了",
                        ),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 100, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 5,
                    phaseType = TimelinePhaseType.TURN_ACTION.name,
                    turnNumber = 2,
                    winRate = 0.85,
                    playerActivePokemonId = pSel[1].pokemonId,
                    opponentActivePokemonId = oSel2.pokemonId,
                    playerActionText = "交代",
                    opponentActionText = "交代",
                    playerSwitchFromId = pSel[0].pokemonId,
                    opponentSwitchFromId = oSel1.pokemonId,
                    fieldSummary = "砂あらし (残り3T) / ステルスロック",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf(
                            "1. 自分: ${pSel[0].pokemonName} → ${pSel[1].pokemonName}に交代",
                            "2. 相手: ${oSel1.pokemonName} → ${oSel2.pokemonName}に交代",
                            "3. 相手持ち物: たべのこし発動",
                        ),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 94, 100), isPlayer = false),
                    ).toJsonString(),
                ),
                BattleTimelinePointEntity(
                    matchId = 0L,
                    sequenceIndex = 6,
                    phaseType = TimelinePhaseType.TURN_END.name,
                    turnNumber = 2,
                    winRate = 1.0,
                    playerActivePokemonId = pSel[1].pokemonId,
                    opponentActivePokemonId = oSel2.pokemonId,
                    playerActionText = "勝利",
                    opponentActionText = "降参",
                    playerSwitchFromId = null,
                    opponentSwitchFromId = null,
                    fieldSummary = "試合終了（WIN）",
                    snapshotJson = TimelineSnapshotPayload(
                        logs = listOf(
                            "1. 相手が降参を選んだ",
                            "2. WIN（レート 1629.1）",
                        ),
                        playerTeam = buildTeamSnapshot(listOf(64, 100, 100), isPlayer = true),
                        opponentTeam = buildTeamSnapshot(listOf(22, 94, 100), isPlayer = false),
                    ).toJsonString(),
                ),
            )

            historyRepo.saveCompletedMatch(match, points)
            _statusMessage.value = "サンプル対戦履歴を1件追加しました（履歴モードで確認できます）"
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            userDb.battleHistoryDao().deleteAllMatches()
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

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text("設定・モード管理") })
        },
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
                        Text(
                            text = "各モードの ON / OFF",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        ModeToggleRow(
                            title = "解析モード（対戦オーバーレイ）",
                            description = "通知からの表示・終了や選出/行動評価を有効化します",
                            checked = settings.analysisModeEnabled,
                            onCheckedChange = viewModel::setAnalysisMode,
                        )
                        HorizontalDivider()
                        ModeToggleRow(
                            title = "履歴モード（横画面リプレイ）",
                            description = "対戦一覧・サムネイル・ターン別ログの閲覧を有効化します",
                            checked = settings.historyModeEnabled,
                            onCheckedChange = viewModel::setHistoryMode,
                        )
                        HorizontalDivider()
                        ModeToggleRow(
                            title = "分析モード（勝率グラフ・推定詳細）",
                            description = "シークバー連動の勝率推移グラフと相手調整推定を有効化します",
                            checked = settings.analyticsModeEnabled,
                            onCheckedChange = viewModel::setAnalyticsMode,
                        )
                    }
                }
            }

            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "履歴UIテスト用データ",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "オーバーレイ未接続の状態でも横画面の履歴・分析UIを確認できるよう、サンプル試合を登録できます。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = viewModel::insertSampleMatch,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("サンプル試合を追加")
                            }
                            OutlinedButton(
                                onClick = viewModel::clearAllHistory,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("履歴を全削除")
                            }
                        }
                        if (!statusMessage.isNullOrBlank()) {
                            Text(
                                text = statusMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}