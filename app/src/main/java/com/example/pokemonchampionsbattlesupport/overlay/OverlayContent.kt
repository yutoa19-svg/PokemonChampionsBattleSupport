package com.example.pokemonchampionsbattlesupport.overlay

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import kotlin.math.roundToInt

private val OverlayBg = Color(0xE0121824)
private val OverlayBgTranslucent = Color(0x88121824)
private val OverlayCardBg = Color(0xCC1E2738)
private val OverlayCardBgTranslucent = Color(0x781E2738)
private val OverlayAccent = Color(0xFF5C85FF)
private val OverlayGold = Color(0xFFFFCA28)
private val OverlaySilver = Color(0xFFB0BEC5)
private val OverlayBronze = Color(0xFFFF8A65)
private val OverlayDanger = Color(0xFFEF5350)
private val OverlaySubText = Color(0xFFB8C4D8)
private val OverlayIntelBg = Color(0xCC172233)
private val OverlayIntelBgTranslucent = Color(0x78172233)

@Composable
private fun ScaledOverlayContainer(
    scale: Float,
    content: @Composable () -> Unit,
) {
    val safeScale = scale.coerceIn(0.75f, 1.30f)
    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, safeScale) {
        Density(
            density = baseDensity.density * safeScale,
            fontScale = baseDensity.fontScale,
        )
    }
    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        content()
    }
}

/**
 * 画面上部中央に独立配置する「相手ポケモン型予測」ウィンドウ。
 * 「▲」で上端に格納し、格納時は「↓」のみ表示。ヘッダ部のドラッグ移動と倍率スケールに対応。
 */
@Composable
fun TopOpponentIntelOverlay(
    uiState: OverlayUiState,
    onToggleCollapse: () -> Unit,
    onDragDelta: (Int, Int) -> Unit = { _, _ -> },
) {
    val panelBg = OverlayBgTranslucent

    if (uiState.isOpponentPanelCollapsed) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
                .background(panelBg)
                .border(
                    width = 1.2.dp,
                    color = OverlayAccent,
                    shape = RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp),
                )
                .clickable(onClick = onToggleCollapse)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "↓",
                color = OverlayGold,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        return
    }

    ScaledOverlayContainer(scale = uiState.opponentOverlayScale) {
        val intel = uiState.opponentIntel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
                .background(panelBg)
                .border(
                    width = 1.2.dp,
                    color = OverlayAccent,
                    shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .weight(1f)
                        .windowDragHandle(onDragDelta),
                ) {
                    Text(
                        text = if (intel != null) "≡ 相手: ${shortenPokemonName(intel.pokemonName)}" else "≡ 相手型予測: 認識待機中",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    intel?.usageRank?.let { r ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF2D436E))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "#$r",
                                color = OverlayGold,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF263859))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = uiState.opponentRatingTier,
                            color = Color(0xFF90CAF9),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    intel?.statusCondition?.let { st ->
                        Text(
                            text = "[$st]",
                            color = Color(0xFFFFAB91),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    intel?.rankSummary?.let { rk ->
                        Text(
                            text = rk,
                            color = Color(0xFF80CBC4),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }

                MiniChipButton(
                    label = "▲",
                    color = Color(0xFF394867),
                    onClick = onToggleCollapse,
                )
            }

            if (intel != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "持: ${intel.itemText} / 特: ${intel.abilityText}",
                        color = OverlaySubText,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (intel.speedRangeText.isNotBlank()) {
                        Text(
                            text = intel.speedRangeText,
                            color = Color(0xFF90CAF9),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }

                val moveParts = buildList {
                    if (intel.revealedMoves.isNotEmpty()) {
                        add("判明: ${intel.revealedMoves.joinToString("・")}")
                    }
                    if (intel.likelyMoves.isNotEmpty()) {
                        add("警戒: ${intel.likelyMoves.joinToString("・")}")
                    }
                }
                if (moveParts.isNotEmpty()) {
                    Text(
                        text = moveParts.joinToString(" / "),
                        color = Color(0xFFD7E2F5),
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (uiState.showPredictedBackline && intel.predictedBackline.isNotEmpty()) {
                    Text(
                        text = "裏予測: ${intel.predictedBackline.joinToString("・")}",
                        color = Color(0xFFFFE082),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = "相手ポケモンが登場すると持ち物・特性・S実数値・技候補を表示します",
                    color = OverlaySubText,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun OverlayRootContent(
    uiState: OverlayUiState,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onSelectParty: (Long, String) -> Unit,
    onSelectPlanIndex: (Int) -> Unit,
    onOpenSampleDisambiguation: () -> Unit,
    onResolveCandidate: (OverlayDisambiguationCandidate) -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onConfirmDisconnectDiscard: () -> Unit,
    onDismissDialogMode: () -> Unit,
    onHideOverlay: () -> Unit,
    onStopService: () -> Unit,
    onToggleMinimize: () -> Unit = {},
    onToggleTranslucent: () -> Unit = {},
    onSnapToSafePosition: () -> Unit = {},
    onManualRecovery: (ManualRecoveryAction) -> Unit = {},
    onDragDelta: (Int, Int) -> Unit = { _, _ -> },
) {
    val isDialogMode = uiState.mode == OverlayDisplayMode.DISAMBIGUATION ||
            uiState.mode == OverlayDisplayMode.DISCONNECT_CONFIRM

    if (uiState.isMinimized && !isDialogMode) {
        MinimizedOverlayBar(
            uiState = uiState,
            onExpand = onToggleMinimize,
            onSnapToSafePosition = onSnapToSafePosition,
            onStopOrDisconnect = {
                if (uiState.mode == OverlayDisplayMode.PRE_BATTLE) {
                    onStopService()
                } else {
                    onOpenDisconnectConfirm()
                }
            },
            onDragDelta = onDragDelta,
        )
        return
    }

    val activeScale = when (uiState.mode) {
        OverlayDisplayMode.IN_BATTLE -> uiState.actionOverlayScale
        OverlayDisplayMode.SELECTION -> uiState.selectionOverlayScale
        else -> 1.0f
    }

    val panelBg = OverlayBgTranslucent
    val cardBg = OverlayCardBgTranslucent
    val intelBg = OverlayIntelBgTranslucent

    val borderColor = when {
        uiState.mode == OverlayDisplayMode.DISCONNECT_CONFIRM -> OverlayDanger
        uiState.mode == OverlayDisplayMode.DISAMBIGUATION -> OverlayGold
        uiState.ocrOverlapLabel != null -> OverlayDanger
        else -> OverlayAccent
    }

    ScaledOverlayContainer(scale = activeScale) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(panelBg)
                .border(1.2.dp, borderColor, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!isDialogMode && uiState.ocrOverlapLabel != null) {
                OcrOverlapWarningBanner(
                    overlapLabel = uiState.ocrOverlapLabel,
                    onSnapToSafePosition = onSnapToSafePosition,
                )
            }

            when (uiState.mode) {
                OverlayDisplayMode.PRE_BATTLE -> PreBattleOverlayPanel(
                    uiState = uiState,
                    cardBg = cardBg,
                    onSelectParty = onSelectParty,
                    onSelectMode = onSelectMode,
                    onOpenSampleDisambiguation = onOpenSampleDisambiguation,
                    onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                    onToggleMinimize = onToggleMinimize,
                    onToggleTranslucent = onToggleTranslucent,
                    onHideOverlay = onHideOverlay,
                    onStopService = onStopService,
                    onDragDelta = onDragDelta,
                )

                OverlayDisplayMode.SELECTION -> SelectionOverlayPanel(
                    uiState = uiState,
                    cardBg = cardBg,
                    onSelectPlanIndex = onSelectPlanIndex,
                    onSelectMode = onSelectMode,
                    onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                    onToggleMinimize = onToggleMinimize,
                    onToggleTranslucent = onToggleTranslucent,
                    onSnapToSafePosition = onSnapToSafePosition,
                    onHideOverlay = onHideOverlay,
                    onDragDelta = onDragDelta,
                )

                OverlayDisplayMode.IN_BATTLE -> InBattleActionOverlayPanel(
                    uiState = uiState,
                    cardBg = cardBg,
                    intelBg = intelBg,
                    onSelectMode = onSelectMode,
                    onOpenSampleDisambiguation = onOpenSampleDisambiguation,
                    onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                    onToggleMinimize = onToggleMinimize,
                    onToggleTranslucent = onToggleTranslucent,
                    onSnapToSafePosition = onSnapToSafePosition,
                    onManualRecovery = onManualRecovery,
                    onHideOverlay = onHideOverlay,
                    onDragDelta = onDragDelta,
                )

                OverlayDisplayMode.DISAMBIGUATION -> DisambiguationOverlayPanel(
                    uiState = uiState,
                    onResolveCandidate = onResolveCandidate,
                    onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                    onCancel = onDismissDialogMode,
                    onDragDelta = onDragDelta,
                )

                OverlayDisplayMode.DISCONNECT_CONFIRM -> DisconnectConfirmOverlayPanel(
                    onConfirmDiscardAndStop = onConfirmDisconnectDiscard,
                    onContinueBattle = onDismissDialogMode,
                    onDragDelta = onDragDelta,
                )
            }
        }
    }
}

@Composable
private fun OcrOverlapWarningBanner(
    overlapLabel: String,
    onSnapToSafePosition: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xD98E2424))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "⚠ OCR被り: $overlapLabel",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        MiniChipButton(
            label = "安全位置へ",
            color = Color(0xFF1976D2),
            onClick = onSnapToSafePosition,
        )
    }
}

@Composable
private fun MinimizedOverlayBar(
    uiState: OverlayUiState,
    onExpand: () -> Unit,
    onSnapToSafePosition: () -> Unit,
    onStopOrDisconnect: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    val summaryText = when (uiState.mode) {
        OverlayDisplayMode.PRE_BATTLE -> "準備: ${uiState.selectedPartyName}"
        OverlayDisplayMode.SELECTION -> {
            val top = uiState.selectionPlans.firstOrNull()
            if (top != null) {
                "選出1位: ${top.pokemonNames.joinToString("/") { shortenPokemonName(it) }}"
            } else {
                "選出: 待機中 (?)"
            }
        }
        OverlayDisplayMode.IN_BATTLE -> {
            val top = uiState.actionRankings.firstOrNull()
            if (top != null) {
                "1位: ${top.actionLabel} (${top.scoreText})"
            } else {
                "行動: 待機中 (?)"
            }
        }
        else -> uiState.mode.label
    }

    val barBg = OverlayBgTranslucent
    val borderColor = if (uiState.ocrOverlapLabel != null) OverlayDanger else OverlayAccent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(barBg)
            .border(1.2.dp, borderColor, RoundedCornerShape(20.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .windowDragHandle(onDragDelta),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "≡",
                color = OverlayGold,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                text = summaryText,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MiniChipButton(label = "展開", color = OverlayAccent, onClick = onExpand)
        MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onStopOrDisconnect)
    }
}

@Composable
private fun PreBattleOverlayPanel(
    uiState: OverlayUiState,
    cardBg: Color,
    onSelectParty: (Long, String) -> Unit,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenSampleDisambiguation: () -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onToggleTranslucent: () -> Unit,
    onHideOverlay: () -> Unit,
    onStopService: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ PCBS 対戦準備",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "隠す", color = Color(0xFF394867), onClick = onHideOverlay)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onStopService)
        },
    )

    Text(
        text = "使用パーティを選択（現在: ${uiState.selectedPartyName}）",
        color = OverlaySubText,
        fontSize = 11.sp,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 110.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        uiState.availableParties.forEach { party ->
            val selected = party.partyId == uiState.selectedPartyId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) Color(0xFF28417A) else cardBg)
                    .border(
                        width = if (selected) 1.dp else 0.5.dp,
                        color = if (selected) OverlayAccent else Color(0xFF34415A),
                        shape = RoundedCornerShape(8.dp),
                    )
                    .clickable { onSelectParty(party.partyId, party.partyName) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = party.partyName,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (party.memberSummary.isNotBlank()) {
                        Text(
                            text = party.memberSummary,
                            color = OverlaySubText,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (selected) {
                    Text(
                        text = "選択中",
                        color = Color(0xFF90CAF9),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    HorizontalDivider(color = Color(0xFF2E3A52))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Button(
            onClick = { onSelectMode(OverlayDisplayMode.SELECTION) },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(1f)
                .height(34.dp),
        ) {
            Text("選出評価へ", fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Button(
            onClick = { onSelectMode(OverlayDisplayMode.IN_BATTLE) },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(1f)
                .height(34.dp),
        ) {
            Text("行動評価へ", fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MiniChipButton(
            label = "フォルム/NN補正",
            color = Color(0xFF455A64),
            onClick = onOpenSampleDisambiguation,
            modifier = Modifier.weight(1f),
        )
        MiniChipButton(
            label = "通信エラー終了",
            color = Color(0xFF6D2B2B),
            onClick = onOpenDisconnectConfirm,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 選出画面（中央空白帯専用）：左右の手持ち枠に被らないスリム構成。
 */
@Composable
private fun SelectionOverlayPanel(
    uiState: OverlayUiState,
    cardBg: Color,
    onSelectPlanIndex: (Int) -> Unit,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onToggleTranslucent: () -> Unit,
    onSnapToSafePosition: () -> Unit,
    onHideOverlay: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ 選出おすすめ",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "行動", color = Color(0xFF2E7D32), onClick = { onSelectMode(OverlayDisplayMode.IN_BATTLE) })
            MiniChipButton(label = "隠す", color = Color(0xFF394867), onClick = onHideOverlay)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onOpenDisconnectConfirm)
        },
    )

    if (uiState.selectionPlans.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cardBg)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (1..3).forEach { _ ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF2D384D)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "?",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        Text(
                            text = "?",
                            color = OverlaySubText,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Text(
                text = "選出評価を計算中（選出画面を待機中）...",
                color = OverlaySubText,
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        uiState.selectionPlans.take(3).forEachIndexed { idx, plan ->
            val selected = idx == uiState.selectionPlanRankIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) OverlayAccent else cardBg)
                    .clickable { onSelectPlanIndex(idx) }
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${plan.rank}位",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    val plan = uiState.selectionPlans.getOrNull(uiState.selectionPlanRankIndex)
    if (plan != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cardBg)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                plan.pokemonNames.take(3).forEachIndexed { orderIdx, name ->
                    val id = plan.pokemonIds.getOrNull(orderIdx)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box {
                            PokemonIcon(
                                pokemonId = id,
                                pokemonName = name,
                                size = 34.dp,
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(rankColor(orderIdx + 1)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${orderIdx + 1}",
                                    color = Color.Black,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                        Text(
                            text = shortenPokemonName(name),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            Text(
                text = "${plan.scoreText}  ${plan.reason}",
                color = OverlayGold,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 12.sp,
            )
        }
    }
}

/**
 * 対戦画面（左下）：行動評価 1〜3位 ＋ ワンタップ手動リカバリパネル。
 */
@Composable
private fun InBattleActionOverlayPanel(
    uiState: OverlayUiState,
    cardBg: Color,
    intelBg: Color,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenSampleDisambiguation: () -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onToggleTranslucent: () -> Unit,
    onSnapToSafePosition: () -> Unit,
    onManualRecovery: (ManualRecoveryAction) -> Unit,
    onHideOverlay: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    var recoveryExpanded by remember { mutableStateOf(false) }

    val depthLabel = when {
        uiState.isDeepSearching && uiState.searchDepth > 0 -> " 深度${uiState.searchDepth}→${uiState.searchDepth + 1}..."
        uiState.isDeepSearching -> " 計算中..."
        uiState.searchDepth > 0 -> " 深度${uiState.searchDepth}完了"
        else -> ""
    }

    OverlayHeaderRow(
        title = "≡ 行動評価$depthLabel",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "補正", color = Color(0xFF5D4037), onClick = onOpenSampleDisambiguation)
            MiniChipButton(label = "隠す", color = Color(0xFF394867), onClick = onHideOverlay)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onOpenDisconnectConfirm)
        },
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val selectionSummary = if (uiState.confirmedMySelection.isNotEmpty()) {
            "選出: ${uiState.confirmedMySelection.joinToString("/") { shortenPokemonName(it) }}"
        } else {
            "解析: ${uiState.selectedRateLabel}"
        }
        Text(
            text = selectionSummary,
            color = OverlaySubText,
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "選出へ",
                color = OverlaySubText,
                fontSize = 9.5.sp,
                modifier = Modifier.clickable { onSelectMode(OverlayDisplayMode.SELECTION) },
            )
            Text(
                text = if (recoveryExpanded) "手動 ▲" else "手動 ▼",
                color = if (recoveryExpanded) OverlayGold else Color(0xFFFFCC80),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { recoveryExpanded = !recoveryExpanded },
            )
        }
    }

    if (recoveryExpanded) {
        ManualRecoveryCompactPanel(
            fieldState = uiState.manualFieldState,
            cardBg = intelBg,
            onManualRecovery = onManualRecovery,
        )
    }

    if (uiState.showFieldBadges && uiState.fieldBadges.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            uiState.fieldBadges.forEach { badge ->
                val bg = when {
                    badge.startsWith("自") -> Color(0xFF1F4E78)
                    badge.startsWith("相") -> Color(0xFF6B2D3C)
                    else -> Color(0xFF3A4B63)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(bg)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    if (uiState.actionRankings.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cardBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF2D384D)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "?",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "評価待機中（？）",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "コマンド画面を認識すると自動で計算します",
                    color = OverlaySubText,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(0.92f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        uiState.actionRankings.take(3).forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(7.dp))
                    .background(cardBg)
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(rankColor(item.rank)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${item.rank}",
                        color = Color.Black,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.actionLabel,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subNote.isNotBlank()) {
                        Text(
                            text = item.subNote,
                            color = OverlaySubText,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = item.scoreText,
                    color = Color(0xFF81C784),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

/**
 * 実機リカバリ拡張パネル（相手 / 自分 / 盤面 の3タブ切替）。
 * 状態異常・メガシンカ・相手HP%・能力ランク増減・ひんしマーク・持ち物・壁/天候をワンタップ補正。
 */
@Composable
private fun ManualRecoveryCompactPanel(
    fieldState: OverlayManualFieldState,
    cardBg: Color,
    onManualRecovery: (ManualRecoveryAction) -> Unit,
) {
    // 0: 相手 / 1: 自分 / 2: 盤面
    var activeTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 165.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(cardBg)
            .border(0.8.dp, OverlayGold.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // タブ切替 + 強制再計算
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("相手", "自分", "盤面").forEachIndexed { idx, label ->
                val selected = activeTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (selected) OverlayAccent else Color(0xFF283449))
                        .clickable { activeTab = idx }
                        .padding(vertical = 3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            MiniChipButton(
                label = "再計算",
                color = Color(0xFF2E7D32),
                onClick = { onManualRecovery(ManualRecoveryAction.ForceRecompute) },
            )
        }

        when (activeTab) {
            // ---- タブ0: 相手ポケモンの補正 ----
            0 -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecoveryToggleChip(
                        label = "状態:${fieldState.opponentStatusLabel}",
                        active = fieldState.opponentStatusLabel != "なし",
                        activeColor = Color(0xFF8C2D42),
                        onClick = { onManualRecovery(ManualRecoveryAction.CycleOpponentStatus) },
                    )
                    RecoveryToggleChip(
                        label = if (fieldState.opponentMegaActive) "メガ:ON" else "メガ:OFF",
                        active = fieldState.opponentMegaActive,
                        activeColor = Color(0xFF8E24AA),
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleOpponentMega) },
                    )
                    MiniChipButton(
                        label = "ひんし(${fieldState.opponentFaintedCount})",
                        color = Color(0xFF7F2A2A),
                        onClick = { onManualRecovery(ManualRecoveryAction.MarkActiveFainted(isPlayer = false)) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "HP:${fieldState.opponentHpPercent}%",
                        color = OverlayGold,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    MiniChipButton(
                        label = "-10",
                        color = Color(0xFF5D4037),
                        onClick = { onManualRecovery(ManualRecoveryAction.AdjustOpponentHpPercent(-10)) },
                    )
                    MiniChipButton(
                        label = "-5",
                        color = Color(0xFF5D4037),
                        onClick = { onManualRecovery(ManualRecoveryAction.AdjustOpponentHpPercent(-5)) },
                    )
                    MiniChipButton(
                        label = "+5",
                        color = Color(0xFF2E5C4E),
                        onClick = { onManualRecovery(ManualRecoveryAction.AdjustOpponentHpPercent(5)) },
                    )
                    MiniChipButton(
                        label = "+10",
                        color = Color(0xFF2E5C4E),
                        onClick = { onManualRecovery(ManualRecoveryAction.AdjustOpponentHpPercent(10)) },
                    )
                    MiniChipButton(
                        label = "50%",
                        color = Color(0xFF394B68),
                        onClick = { onManualRecovery(ManualRecoveryAction.SetOpponentHpPercent(50)) },
                    )
                    MiniChipButton(
                        label = "100%",
                        color = Color(0xFF394B68),
                        onClick = { onManualRecovery(ManualRecoveryAction.SetOpponentHpPercent(100)) },
                    )
                }

                StatRankRecoveryRow(
                    isPlayer = false,
                    currentRankSummary = fieldState.opponentRankSummary,
                    onManualRecovery = onManualRecovery,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "持:",
                        color = OverlaySubText,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val quickItems = listOf(
                        "タスキ" to "きあいのタスキ",
                        "スカーフ" to "こだわりスカーフ",
                        "ハチマキ" to "こだわりハチマキ",
                        "メガネ" to "こだわりメガネ",
                        "チョッキ" to "とつげきチョッキ",
                        "珠" to "いのちのたま",
                        "残飯" to "たべのこし",
                        "ゴツメ" to "ゴツゴツメット",
                        "オボン" to "オボンのみ",
                    )
                    quickItems.forEach { (shortLabel, fullName) ->
                        MiniChipButton(
                            label = shortLabel,
                            color = Color(0xFF394B68),
                            onClick = { onManualRecovery(ManualRecoveryAction.SetOpponentItem(fullName)) },
                        )
                    }
                    MiniChipButton(
                        label = "消費済",
                        color = Color(0xFF6D4C41),
                        onClick = { onManualRecovery(ManualRecoveryAction.MarkOpponentItemConsumed) },
                    )
                    MiniChipButton(
                        label = "不明",
                        color = Color(0xFF455A64),
                        onClick = { onManualRecovery(ManualRecoveryAction.SetOpponentItem(null)) },
                    )
                }
            }

            // ---- タブ1: 自分ポケモンの補正 ----
            1 -> {
                if (fieldState.playerPartyCandidates.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "選出(${fieldState.confirmedSelectionIds.size}/3):",
                            color = OverlaySubText,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        fieldState.playerPartyCandidates.forEach { (pid, pname) ->
                            val selected = pid in fieldState.confirmedSelectionIds
                            RecoveryToggleChip(
                                label = shortenPokemonName(pname),
                                active = selected,
                                activeColor = Color(0xFF2E7D32),
                                onClick = {
                                    onManualRecovery(ManualRecoveryAction.TogglePlayerSelectionMember(pid))
                                },
                            )
                        }
                        if (fieldState.confirmedSelectionIds.isNotEmpty()) {
                            MiniChipButton(
                                label = "解除",
                                color = Color(0xFF455A64),
                                onClick = { onManualRecovery(ManualRecoveryAction.ClearPlayerSelection) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecoveryToggleChip(
                        label = "自状態:${fieldState.playerStatusLabel}",
                        active = fieldState.playerStatusLabel != "なし",
                        activeColor = Color(0xFF1F5D8C),
                        onClick = { onManualRecovery(ManualRecoveryAction.CyclePlayerStatus) },
                    )
                    RecoveryToggleChip(
                        label = if (fieldState.playerMegaActive) "自メガ:ON" else "自メガ:OFF",
                        active = fieldState.playerMegaActive,
                        activeColor = Color(0xFF8E24AA),
                        onClick = { onManualRecovery(ManualRecoveryAction.TogglePlayerMega) },
                    )
                    MiniChipButton(
                        label = "自ひんし(${fieldState.playerFaintedCount})",
                        color = Color(0xFF7F2A2A),
                        onClick = { onManualRecovery(ManualRecoveryAction.MarkActiveFainted(isPlayer = true)) },
                    )
                }

                StatRankRecoveryRow(
                    isPlayer = true,
                    currentRankSummary = fieldState.playerRankSummary,
                    onManualRecovery = onManualRecovery,
                )
            }

            // ---- タブ2: 盤面・天候・壁・ステロの補正 ----
            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecoveryToggleChip(
                        label = "天候:${fieldState.weatherLabel}",
                        active = fieldState.weatherLabel != "なし",
                        onClick = { onManualRecovery(ManualRecoveryAction.CycleWeather) },
                    )
                    RecoveryToggleChip(
                        label = "場:${fieldState.terrainLabel}",
                        active = fieldState.terrainLabel != "なし",
                        onClick = { onManualRecovery(ManualRecoveryAction.CycleTerrain) },
                    )
                    RecoveryToggleChip(
                        label = "トリル",
                        active = fieldState.trickRoomActive,
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleTrickRoom) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecoveryToggleChip(
                        label = "自ステロ",
                        active = fieldState.playerStealthRock,
                        activeColor = Color(0xFF1F5D8C),
                        onClick = { onManualRecovery(ManualRecoveryAction.TogglePlayerStealthRock) },
                    )
                    RecoveryToggleChip(
                        label = "自物理壁",
                        active = fieldState.playerReflect,
                        activeColor = Color(0xFF1F5D8C),
                        onClick = { onManualRecovery(ManualRecoveryAction.TogglePlayerReflect) },
                    )
                    RecoveryToggleChip(
                        label = "自特殊壁",
                        active = fieldState.playerLightScreen,
                        activeColor = Color(0xFF1F5D8C),
                        onClick = { onManualRecovery(ManualRecoveryAction.TogglePlayerLightScreen) },
                    )
                    RecoveryToggleChip(
                        label = "自おいかぜ",
                        active = fieldState.playerTailwind,
                        activeColor = Color(0xFF1F5D8C),
                        onClick = { onManualRecovery(ManualRecoveryAction.TogglePlayerTailwind) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RecoveryToggleChip(
                        label = "相ステロ",
                        active = fieldState.opponentStealthRock,
                        activeColor = Color(0xFF8C2D42),
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleOpponentStealthRock) },
                    )
                    RecoveryToggleChip(
                        label = "相物理壁",
                        active = fieldState.opponentReflect,
                        activeColor = Color(0xFF8C2D42),
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleOpponentReflect) },
                    )
                    RecoveryToggleChip(
                        label = "相特殊壁",
                        active = fieldState.opponentLightScreen,
                        activeColor = Color(0xFF8C2D42),
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleOpponentLightScreen) },
                    )
                    RecoveryToggleChip(
                        label = "相おいかぜ",
                        active = fieldState.opponentTailwind,
                        activeColor = Color(0xFF8C2D42),
                        onClick = { onManualRecovery(ManualRecoveryAction.ToggleOpponentTailwind) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatRankRecoveryRow(
    isPlayer: Boolean,
    currentRankSummary: String,
    onManualRecovery: (ManualRecoveryAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "ランク: $currentRankSummary",
                color = Color(0xFF80CBC4),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MiniChipButton(
                label = "ランク初期化",
                color = Color(0xFF546E7A),
                onClick = {
                    onManualRecovery(
                        if (isPlayer) ManualRecoveryAction.ResetPlayerRanks
                        else ManualRecoveryAction.ResetOpponentRanks,
                    )
                },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            listOf("A", "B", "C", "D", "S").forEach { key ->
                MiniChipButton(
                    label = "$key+",
                    color = Color(0xFF28527A),
                    onClick = { onManualRecovery(ManualRecoveryAction.AdjustStatRank(isPlayer, key, +1)) },
                )
                MiniChipButton(
                    label = "$key-",
                    color = Color(0xFF5C3A47),
                    onClick = { onManualRecovery(ManualRecoveryAction.AdjustStatRank(isPlayer, key, -1)) },
                )
            }
        }
    }
}

@Composable
private fun RecoveryToggleChip(
    label: String,
    active: Boolean,
    activeColor: Color = OverlayAccent,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) activeColor else Color(0xFF2B364A))
            .border(
                width = 0.6.dp,
                color = if (active) Color.White.copy(alpha = 0.65f) else Color(0xFF44536E),
                shape = RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun DisambiguationOverlayPanel(
    uiState: OverlayUiState,
    onResolveCandidate: (OverlayDisambiguationCandidate) -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ ${uiState.disambiguationTitle.ifBlank { "正しいポケモンを選択" }}",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "戻る", color = Color(0xFF394867), onClick = onCancel)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onOpenDisconnectConfirm)
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 170.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        uiState.disambiguationCandidates.forEach { candidate ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OverlayCardBg)
                    .border(0.8.dp, OverlayGold.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .clickable { onResolveCandidate(candidate) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PokemonIcon(
                    pokemonId = candidate.pokemonId,
                    pokemonName = candidate.displayName,
                    size = 32.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = shortenPokemonName(candidate.displayName),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (candidate.detail.isNotBlank()) {
                        Text(
                            text = candidate.detail,
                            color = OverlaySubText,
                            fontSize = 10.sp,
                        )
                    }
                }
                Text(
                    text = "選択",
                    color = OverlayGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun DisconnectConfirmOverlayPanel(
    onConfirmDiscardAndStop: () -> Unit,
    onContinueBattle: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    Text(
        text = "≡ 通信エラー・強制終了の確認",
        color = OverlayDanger,
        fontSize = 13.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .fillMaxWidth()
            .windowDragHandle(onDragDelta),
    )
    Text(
        text = "解析モードを終了しますか？\n※終了を選択した場合、この対戦は履歴モードへカウント・保存されません。",
        color = Color.White,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    )
    Spacer(modifier = Modifier.height(2.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = onContinueBattle,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(1f)
                .height(34.dp),
        ) {
            Text("対戦を続ける", color = Color.White, fontSize = 11.sp)
        }
        Button(
            onClick = onConfirmDiscardAndStop,
            colors = ButtonDefaults.buttonColors(containerColor = OverlayDanger),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier
                .weight(1f)
                .height(34.dp),
        ) {
            Text("終了（履歴なし）", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OverlayHeaderRow(
    title: String,
    onDragDelta: (Int, Int) -> Unit,
    trailingContent: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .windowDragHandle(onDragDelta)
                .padding(vertical = 2.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            trailingContent()
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.windowDragHandle(
    onDragDelta: (dx: Int, dy: Int) -> Unit,
): Modifier {
    var lastRawX by remember { mutableStateOf(0f) }
    var lastRawY by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    return this.pointerInteropFilter { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastRawX = event.rawX
                lastRawY = event.rawY
                dragging = true
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    val dx = (event.rawX - lastRawX).roundToInt()
                    val dy = (event.rawY - lastRawY).roundToInt()
                    if (dx != 0 || dy != 0) {
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        onDragDelta(dx, dy)
                    }
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                true
            }
            else -> false
        }
    }
}

@Composable
private fun MiniChipButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

private fun shortenPokemonName(rawName: String): String {
    return rawName
        .replace("(通常)", "")
        .replace("ロトム(ヒート)", "Hロトム")
        .replace("ロトム(ウォッシュ)", "Wロトム")
        .replace("ロトム(フロスト)", "Fロトム")
        .replace("ロトム(スピン)", "Sロトム")
        .replace("ロトム(カット)", "Cロトム")
        .take(5)
}

private fun rankColor(rank: Int): Color = when (rank) {
    1 -> OverlayGold
    2 -> OverlaySilver
    else -> OverlayBronze
}