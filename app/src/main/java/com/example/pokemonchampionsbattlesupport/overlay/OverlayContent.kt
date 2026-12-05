package com.example.pokemonchampionsbattlesupport.overlay

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import kotlin.math.roundToInt

private val OverlayBg = Color(0xE0121824)
private val OverlayCardBg = Color(0xCC1E2738)
private val OverlayAccent = Color(0xFF5C85FF)
private val OverlayGold = Color(0xFFFFCA28)
private val OverlaySilver = Color(0xFFB0BEC5)
private val OverlayBronze = Color(0xFFFF8A65)
private val OverlayDanger = Color(0xFFEF5350)
private val OverlaySubText = Color(0xFFB8C4D8)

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
    onDragDelta: (Int, Int) -> Unit = { _, _ -> },
) {
    val isDialogMode = uiState.mode == OverlayDisplayMode.DISAMBIGUATION ||
            uiState.mode == OverlayDisplayMode.DISCONNECT_CONFIRM

    if (uiState.isMinimized && !isDialogMode) {
        MinimizedOverlayBar(
            uiState = uiState,
            onExpand = onToggleMinimize,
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

    val borderColor = when (uiState.mode) {
        OverlayDisplayMode.DISCONNECT_CONFIRM -> OverlayDanger
        OverlayDisplayMode.DISAMBIGUATION -> OverlayGold
        else -> OverlayAccent
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(OverlayBg)
            .border(1.2.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (uiState.mode) {
            OverlayDisplayMode.PRE_BATTLE -> PreBattleOverlayPanel(
                uiState = uiState,
                onSelectParty = onSelectParty,
                onSelectMode = onSelectMode,
                onOpenSampleDisambiguation = onOpenSampleDisambiguation,
                onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                onToggleMinimize = onToggleMinimize,
                onHideOverlay = onHideOverlay,
                onStopService = onStopService,
                onDragDelta = onDragDelta,
            )

            OverlayDisplayMode.SELECTION -> SelectionOverlayPanel(
                uiState = uiState,
                onSelectPlanIndex = onSelectPlanIndex,
                onSelectMode = onSelectMode,
                onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                onToggleMinimize = onToggleMinimize,
                onHideOverlay = onHideOverlay,
                onDragDelta = onDragDelta,
            )

            OverlayDisplayMode.IN_BATTLE -> InBattleActionOverlayPanel(
                uiState = uiState,
                onSelectMode = onSelectMode,
                onOpenSampleDisambiguation = onOpenSampleDisambiguation,
                onOpenDisconnectConfirm = onOpenDisconnectConfirm,
                onToggleMinimize = onToggleMinimize,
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

/**
 * 折りたたみ時のコンパクトなミニバー（1位評価の1行要約 ＋ ドラッグ移動 ＋ ワンタップ展開）。
 */
@Composable
private fun MinimizedOverlayBar(
    uiState: OverlayUiState,
    onExpand: () -> Unit,
    onStopOrDisconnect: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    val summaryText = when (uiState.mode) {
        OverlayDisplayMode.PRE_BATTLE -> "準備: ${uiState.selectedPartyName}"
        OverlayDisplayMode.SELECTION -> {
            val top = uiState.selectionPlans.firstOrNull()
            if (top != null) {
                "選出1位: ${top.pokemonNames.joinToString("/") { it.take(4) }}"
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(OverlayBg)
            .border(1.2.dp, OverlayAccent, RoundedCornerShape(20.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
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

/**
 * 対戦開始前：使用パーティ選択と解析モード（選出評価／行動評価）切替。
 */
@Composable
private fun PreBattleOverlayPanel(
    uiState: OverlayUiState,
    onSelectParty: (Long, String) -> Unit,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenSampleDisambiguation: () -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onHideOverlay: () -> Unit,
    onStopService: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ PCBS 対戦準備",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "縮小", color = Color(0xFF455A64), onClick = onToggleMinimize)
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
                    .background(if (selected) Color(0xFF28417A) else OverlayCardBg)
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
 * 選出画面：推奨選出3体と選出順を表示し、1〜3位を切り替え。
 * 評価確定前は「？」を表示する。
 */
@Composable
private fun SelectionOverlayPanel(
    uiState: OverlayUiState,
    onSelectPlanIndex: (Int) -> Unit,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onHideOverlay: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ 選出おすすめ",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "対戦前", color = Color(0xFF394867), onClick = { onSelectMode(OverlayDisplayMode.PRE_BATTLE) })
            MiniChipButton(label = "行動へ", color = Color(0xFF2E7D32), onClick = { onSelectMode(OverlayDisplayMode.IN_BATTLE) })
            MiniChipButton(label = "縮小", color = Color(0xFF455A64), onClick = onToggleMinimize)
            MiniChipButton(label = "隠す", color = Color(0xFF394867), onClick = onHideOverlay)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onOpenDisconnectConfirm)
        },
    )

    if (uiState.selectionPlans.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(OverlayCardBg)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF2D384D)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "?",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        Text(
                            text = "?",
                            color = OverlaySubText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Text(
                text = "選出評価を計算中（選出画面を待機中）...",
                color = OverlaySubText,
                fontSize = 10.sp,
            )
        }
        return
    }

    // 1位 / 2位 / 3位 切替タブ
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        uiState.selectionPlans.take(3).forEachIndexed { idx, plan ->
            val selected = idx == uiState.selectionPlanRankIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) OverlayAccent else OverlayCardBg)
                    .clickable { onSelectPlanIndex(idx) }
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${plan.rank}位",
                    color = Color.White,
                    fontSize = 12.sp,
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
                .background(OverlayCardBg)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                                size = 40.dp,
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(rankColor(orderIdx + 1)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${orderIdx + 1}",
                                    color = Color.Black,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                        Text(
                            text = name.take(6),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = plan.scoreText,
                    color = OverlayGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = plan.reason,
                    color = OverlaySubText,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 通常の対戦画面：行動選択の評価 1〜3位を表示。
 */
@Composable
private fun InBattleActionOverlayPanel(
    uiState: OverlayUiState,
    onSelectMode: (OverlayDisplayMode) -> Unit,
    onOpenSampleDisambiguation: () -> Unit,
    onOpenDisconnectConfirm: () -> Unit,
    onToggleMinimize: () -> Unit,
    onHideOverlay: () -> Unit,
    onDragDelta: (Int, Int) -> Unit,
) {
    OverlayHeaderRow(
        title = "≡ 行動評価 1〜3位",
        onDragDelta = onDragDelta,
        trailingContent = {
            MiniChipButton(label = "選出", color = Color(0xFF394867), onClick = { onSelectMode(OverlayDisplayMode.SELECTION) })
            MiniChipButton(label = "補正", color = Color(0xFF5D4037), onClick = onOpenSampleDisambiguation)
            MiniChipButton(label = "縮小", color = Color(0xFF455A64), onClick = onToggleMinimize)
            MiniChipButton(label = "隠す", color = Color(0xFF394867), onClick = onHideOverlay)
            MiniChipButton(label = "終了", color = Color(0xFF7F2A2A), onClick = onOpenDisconnectConfirm)
        },
    )

    Text(
        text = "解析レベル: ${uiState.selectedRateLabel}",
        color = OverlaySubText,
        fontSize = 10.sp,
    )

    if (uiState.actionRankings.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(OverlayCardBg)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF2D384D)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "?",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "評価待機中（？）",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "コマンド画面を認識すると自動で計算します",
                    color = OverlaySubText,
                    fontSize = 10.sp,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        uiState.actionRankings.take(3).forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OverlayCardBg)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(rankColor(item.rank)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${item.rank}",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.actionLabel,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subNote.isNotBlank()) {
                        Text(
                            text = item.subNote,
                            color = OverlaySubText,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = item.scoreText,
                    color = Color(0xFF81C784),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

/**
 * 同名フォルム違い／ニックネーム個体：候補一覧から正しい1体を選択させる。
 */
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
                        text = candidate.displayName,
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

/**
 * 通信エラー等による強制終了の確認：終了時は履歴へ保存せず破棄。
 */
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
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .windowDragHandle(onDragDelta)
                .padding(vertical = 2.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            trailingContent()
        }
    }
}

/**
 * 画面絶対座標（rawX / rawY）で差分を取るため、WindowManager を動かしながらでもガタつかずに移動できる。
 */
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
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

private fun rankColor(rank: Int): Color = when (rank) {
    1 -> OverlayGold
    2 -> OverlaySilver
    else -> OverlayBronze
}