package com.example.pokemonchampionsbattlesupport.ui.history

import android.content.pm.ActivityInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.repository.BattleTimelinePoint
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonSlotSnapshot
import com.example.pokemonchampionsbattlesupport.ui.common.LockScreenOrientation
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import kotlin.math.roundToInt

/**
 * 横画面の履歴メニュー画面とリプレイ詳細画面を切り替える統括コンポーネント。
 */
@Composable
fun BattleHistoryHostScreen(
    onCloseHistoryMode: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BattleHistoryViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    if (uiState.activeReplayMatchId == null) {
        BattleHistoryMenuScreen(
            uiState = uiState,
            onSelectMatch = viewModel::selectMatch,
            onToggleAnalytics = viewModel::toggleAnalytics,
            onStartReplay = viewModel::openReplay,
            onDeleteMatch = viewModel::deleteMatch,
            onCloseHistoryMode = onCloseHistoryMode,
            modifier = modifier,
        )
    } else {
        BattleReplayScreen(
            uiState = uiState,
            onBackToMenu = viewModel::closeReplay,
            onSeekPoint = viewModel::seekToPoint,
            onStepPoint = viewModel::stepPoint,
            modifier = modifier,
        )
    }
}

@Composable
fun BattleReplayScreen(
    uiState: BattleHistoryUiState,
    onBackToMenu: () -> Unit,
    onSeekPoint: (Int) -> Unit,
    onStepPoint: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LockScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)

    var inspectedOpponentSlot by remember { mutableStateOf<PokemonSlotSnapshot?>(null) }
    var showActiveDetailDialog by remember { mutableStateOf(false) }

    val point = uiState.currentPoint
    val pokemonMap = uiState.pokemonMap

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 上段：双方選出3体 ＋ 中央対面・ログ・フィールド
            Row(
                modifier = Modifier
                    .weight(0.66f)
                    .fillMaxWidth(),
            ) {
                // 左ペイン：戻るボタン ＋ 自分の選出3体とHP残量
                Column(
                    modifier = Modifier
                        .weight(0.22f)
                        .fillMaxHeight()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = onBackToMenu,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("← 一覧", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = "自分",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    val playerSlots = padSlots(point?.payload?.playerTeam.orEmpty())
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        playerSlots.forEach { slot ->
                            PlayerSideSlotRow(
                                slot = slot,
                                pokemon = slot.pokemonId?.let(pokemonMap::get),
                                isActive = slot.pokemonId != null && slot.pokemonId == point?.playerActivePokemonId,
                            )
                        }
                    }
                }

                VerticalDivider()

                // 中央ペイン：場に出ているポケモン・選択技・交代・3行ログ・フィールド
                CenterBattlePane(
                    point = point,
                    pokemonMap = pokemonMap,
                    canStepBack = uiState.currentPointIndex > 0,
                    canStepForward = uiState.currentPointIndex < uiState.timeline.lastIndex,
                    onStepPoint = onStepPoint,
                    onInspectActiveField = { showActiveDetailDialog = true },
                    modifier = Modifier
                        .weight(0.56f)
                        .fillMaxHeight(),
                )

                VerticalDivider()

                // 右ペイン：相手の選出3体とHP残量 ＋ 虫眼鏡詳細ボタン
                Column(
                    modifier = Modifier
                        .weight(0.22f)
                        .fillMaxHeight()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "相手（🔍詳細）",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    val opponentSlots = padSlots(point?.payload?.opponentTeam.orEmpty())
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        opponentSlots.forEach { slot ->
                            OpponentSideSlotRow(
                                slot = slot,
                                pokemon = slot.pokemonId?.let(pokemonMap::get),
                                isActive = slot.pokemonId != null && slot.pokemonId == point?.opponentActivePokemonId,
                                onInspect = { inspectedOpponentSlot = slot },
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            // 下段：シークバー ＋ 左右矢印 ＋ 勝率推移折れ線グラフ
            BottomTimelineAndWinRatePane(
                timeline = uiState.timeline,
                currentIndex = uiState.currentPointIndex,
                analyticsEnabled = uiState.modeSettings.analyticsModeEnabled,
                onSeekPoint = onSeekPoint,
                onStepPoint = onStepPoint,
                modifier = Modifier
                    .weight(0.34f)
                    .fillMaxWidth(),
            )
        }
    }

    // 相手ポケモンの判明情報・推定調整モーダル
    val inspected = inspectedOpponentSlot
    if (inspected != null) {
        OpponentInspectDialog(
            slot = inspected,
            turnLabel = point?.axisLabel.orEmpty(),
            onDismiss = { inspectedOpponentSlot = null },
        )
    }

    // 場のポケモン（ターン終了時）の能力ランク・状態異常・挑発等モーダル
    if (showActiveDetailDialog && point != null) {
        ActiveTurnEndDetailDialog(
            point = point,
            onDismiss = { showActiveDetailDialog = false },
        )
    }
}

@Composable
private fun PlayerSideSlotRow(
    slot: PokemonSlotSnapshot,
    pokemon: PokemonEntity?,
    isActive: Boolean,
) {
    val highlightBg = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(highlightBg)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = slot.displayName,
                fontSize = 11.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { (slot.hpPercent.coerceIn(0, 100)) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = hpBarColor(slot.hpPercent),
            )
            Text(
                text = slot.hpText,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PokemonIcon(
            pokemonId = slot.pokemonId,
            pokemonName = pokemon?.pokemonName ?: slot.displayName,
            type1Id = pokemon?.type1Id,
            size = 36.dp,
            isFainted = slot.hpPercent <= 0,
        )
    }
}

@Composable
private fun OpponentSideSlotRow(
    slot: PokemonSlotSnapshot,
    pokemon: PokemonEntity?,
    isActive: Boolean,
    onInspect: () -> Unit,
) {
    val highlightBg = if (isActive) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.40f)
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(highlightBg)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PokemonIcon(
            pokemonId = slot.pokemonId,
            pokemonName = pokemon?.pokemonName ?: slot.displayName,
            type1Id = pokemon?.type1Id,
            size = 36.dp,
            isFainted = slot.hpPercent <= 0,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = slot.displayName,
                fontSize = 11.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { (slot.hpPercent.coerceIn(0, 100)) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = hpBarColor(slot.hpPercent),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = slot.hpText,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable(onClick = onInspect)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "🔍", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun CenterBattlePane(
    point: BattleTimelinePoint?,
    pokemonMap: Map<Int, PokemonEntity>,
    canStepBack: Boolean,
    canStepForward: Boolean,
    onStepPoint: (Int) -> Unit,
    onInspectActiveField: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 上部：自分の場・中央ログボックス・相手の場
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 自分の場に出ているポケモン（選択技を上部に表示、交代時は ○⤵ / ○ 表現）
            ActiveSlotDisplay(
                actionText = point?.playerActionText.orEmpty(),
                activePokemonId = point?.playerActivePokemonId,
                switchFromId = point?.playerSwitchFromId,
                pokemonMap = pokemonMap,
                modifier = Modifier.weight(0.24f),
            )

            // 中央：このターンに起きたログ（3行表示・それ以上スクロール）
            Column(
                modifier = Modifier
                    .weight(0.52f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "◀",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (canStepBack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier
                            .clickable(enabled = canStepBack) { onStepPoint(-1) }
                            .padding(horizontal = 4.dp),
                    )
                    Text(
                        text = point?.let { "${it.axisLabel} (${it.phaseType.label})" } ?: "ログ",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "▶",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (canStepForward) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        modifier = Modifier
                            .clickable(enabled = canStepForward) { onStepPoint(1) }
                            .padding(horizontal = 4.dp),
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                val logs = point?.payload?.logs.orEmpty()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (logs.isEmpty()) {
                        Text(
                            text = "この時点のログはありません",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        logs.forEach { line ->
                            Text(
                                text = line,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
            }

            // 相手の場に出ているポケモン
            ActiveSlotDisplay(
                actionText = point?.opponentActionText.orEmpty(),
                activePokemonId = point?.opponentActivePokemonId,
                switchFromId = point?.opponentSwitchFromId,
                pokemonMap = pokemonMap,
                modifier = Modifier.weight(0.24f),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 下部：フィールド情報（ステロ・壁・天候等）＋虫眼鏡詳細ボタン
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "場: ${point?.fieldSummary?.ifBlank { "なし" } ?: "なし"}",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(onClick = onInspectActiveField)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(text = "🔍", fontSize = 11.sp)
                Text(
                    text = "ランク・状態異常",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ActiveSlotDisplay(
    actionText: String,
    activePokemonId: Int?,
    switchFromId: Int?,
    pokemonMap: Map<Int, PokemonEntity>,
    modifier: Modifier = Modifier,
) {
    val activePokemon = activePokemonId?.let(pokemonMap::get)
    val fromPokemon = switchFromId?.let(pokemonMap::get)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (actionText.isNotBlank()) {
            Text(
                text = actionText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                textAlign = TextAlign.Center,
                lineHeight = 13.sp,
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        if (switchFromId != null) {
            // 交代表現: ○⤵ の下に ○
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                PokemonIcon(
                    pokemonId = switchFromId,
                    pokemonName = fromPokemon?.pokemonName,
                    type1Id = fromPokemon?.type1Id,
                    size = 32.dp,
                )
                Text(
                    text = "⤵",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            PokemonIcon(
                pokemonId = activePokemonId,
                pokemonName = activePokemon?.pokemonName,
                type1Id = activePokemon?.type1Id,
                size = 44.dp,
            )
        } else {
            PokemonIcon(
                pokemonId = activePokemonId,
                pokemonName = activePokemon?.pokemonName,
                type1Id = activePokemon?.type1Id,
                size = 54.dp,
            )
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = activePokemon?.pokemonName?.take(6) ?: "—",
            fontSize = 10.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BottomTimelineAndWinRatePane(
    timeline: List<BattleTimelinePoint>,
    currentIndex: Int,
    analyticsEnabled: Boolean,
    onSeekPoint: (Int) -> Unit,
    onStepPoint: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = timeline.getOrNull(currentIndex)
    val winPct = ((current?.winRate ?: 0.5) * 100.0).roundToInt()

    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // シークバー行（左右矢印 ＋ Slider ＋ 勝率表示）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TextButton(
                onClick = { onStepPoint(-1) },
                enabled = currentIndex > 0,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp),
            ) {
                Text("◀ 前", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            if (timeline.size > 1) {
                Slider(
                    value = currentIndex.toFloat(),
                    onValueChange = { onSeekPoint(it.roundToInt()) },
                    valueRange = 0f..timeline.lastIndex.toFloat(),
                    steps = (timeline.size - 2).coerceAtLeast(0),
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            TextButton(
                onClick = { onStepPoint(1) },
                enabled = currentIndex < timeline.lastIndex,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp),
            ) {
                Text("次 ▶", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            if (analyticsEnabled) {
                Text(
                    text = "勝率 ${winPct}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (winPct >= 50) Color(0xFF2E7D32) else Color(0xFFC62828),
                    modifier = Modifier.width(68.dp),
                    textAlign = TextAlign.End,
                )
            }
        }

        // 勝率推移折れ線グラフ（分析モードON時）
        if (analyticsEnabled && timeline.isNotEmpty()) {
            WinRateChart(
                timeline = timeline,
                currentIndex = currentIndex,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 44.dp, vertical = 2.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (!analyticsEnabled) "分析モード（勝率グラフ）は設定でOFFになっています" else "タイムラインデータなし",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WinRateChart(
    timeline: List<BattleTimelinePoint>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
) {
    val lineColor = Color(0xFFD32F2F)
    val guideColor = MaterialTheme.colorScheme.outlineVariant
    val activePointColor = MaterialTheme.colorScheme.primary

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // 50% 基準線と上下枠線
        drawLine(guideColor, Offset(0f, 0f), Offset(w, 0f), strokeWidth = 1f)
        drawLine(guideColor, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1.5f)
        drawLine(guideColor, Offset(0f, h), Offset(w, h), strokeWidth = 1f)

        val count = timeline.size
        val stepX = if (count > 1) w / (count - 1).toFloat() else 0f

        val path = Path()
        timeline.forEachIndexed { idx, pt ->
            val x = if (count > 1) idx * stepX else w / 2f
            val y = (1.0 - pt.winRate.coerceIn(0.0, 1.0)).toFloat() * h
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(
                width = 4f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )

        // 各タイムライン点と現在位置マーカー
        timeline.forEachIndexed { idx, pt ->
            val x = if (count > 1) idx * stepX else w / 2f
            val y = (1.0 - pt.winRate.coerceIn(0.0, 1.0)).toFloat() * h
            if (idx == currentIndex) {
                drawLine(activePointColor.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, h), strokeWidth = 3f)
                drawCircle(color = activePointColor, radius = 8f, center = Offset(x, y))
                drawCircle(color = Color.White, radius = 3.5f, center = Offset(x, y))
            } else {
                drawCircle(color = lineColor, radius = 4f, center = Offset(x, y))
            }
        }
    }
}

@Composable
private fun OpponentInspectDialog(
    slot: PokemonSlotSnapshot,
    turnLabel: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${slot.displayName}（$turnLabel 時点の判明情報）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("HP残量: ${slot.hpText}", fontWeight = FontWeight.Bold)
                Text("判明した技: ${slot.revealedMoves.ifEmpty { listOf("未判明") }.joinToString(" / ")}")
                Text("持ち物: ${slot.revealedItem ?: "未判明"}")
                Text("特性: ${slot.revealedAbility ?: "未判明"}")
                Text("推定調整・性格: ${slot.estimatedSpread ?: "データ不足（推測中）"}")
                Text("素早さ推定: ${slot.speedRangeText ?: "未観測"}")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
    )
}

@Composable
private fun ActiveTurnEndDetailDialog(
    point: BattleTimelinePoint,
    onDismiss: () -> Unit,
) {
    val playerActive = point.payload.playerTeam.firstOrNull { it.pokemonId == point.playerActivePokemonId }
    val opponentActive = point.payload.opponentTeam.firstOrNull { it.pokemonId == point.opponentActivePokemonId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("場の詳細状態（${point.axisLabel} 終了時点）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("フィールド: ${point.fieldSummary.ifBlank { "なし" }}", fontWeight = FontWeight.Bold)
                HorizontalDivider()
                Text(
                    text = "自分: ${playerActive?.displayName ?: "—"} (HP ${playerActive?.hpText ?: "—"})",
                    fontWeight = FontWeight.Bold,
                )
                Text("・能力ランク: ${playerActive?.rankSummary ?: "変化なし"}")
                Text("・状態異常: ${playerActive?.statusCondition ?: "なし"}")
                Text("・状態変化: ${playerActive?.volatileEffects.orEmpty().ifEmpty { listOf("なし") }.joinToString(" / ")}")

                HorizontalDivider()
                Text(
                    text = "相手: ${opponentActive?.displayName ?: "—"} (HP ${opponentActive?.hpText ?: "—"})",
                    fontWeight = FontWeight.Bold,
                )
                Text("・能力ランク: ${opponentActive?.rankSummary ?: "変化なし"}")
                Text("・状態異常: ${opponentActive?.statusCondition ?: "なし"}")
                Text("・状態変化: ${opponentActive?.volatileEffects.orEmpty().ifEmpty { listOf("なし") }.joinToString(" / ")}")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
    )
}

private fun padSlots(slots: List<PokemonSlotSnapshot>): List<PokemonSlotSnapshot> {
    if (slots.size >= 3) return slots.take(3)
    return slots + List(3 - slots.size) {
        PokemonSlotSnapshot(
            pokemonId = null,
            displayName = "？",
            hpPercent = 100,
            hpText = "—",
        )
    }
}

private fun hpBarColor(hpPercent: Int): Color = when {
    hpPercent > 50 -> Color(0xFF43A047)
    hpPercent > 20 -> Color(0xFFFB8C00)
    else -> Color(0xFFE53935)
}