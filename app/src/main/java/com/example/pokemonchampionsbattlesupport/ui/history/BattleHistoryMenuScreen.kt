package com.example.pokemonchampionsbattlesupport.ui.history

import android.content.pm.ActivityInfo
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.ui.common.LockScreenOrientation
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon

private val WinColor = Color(0xFF2E7D32)
private val LoseColor = Color(0xFFC62828)

@Composable
fun BattleHistoryMenuScreen(
    uiState: BattleHistoryUiState,
    onSelectMatch: (Long) -> Unit,
    onToggleAnalytics: () -> Unit,
    onStartReplay: (Long) -> Unit,
    onDeleteMatch: (Long) -> Unit,
    onCloseHistoryMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LockScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // 左ペイン：対戦メニュー一覧
            Column(
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onCloseHistoryMode,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("← 戻る", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Text(
                        text = "履歴 (${uiState.matches.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (uiState.isAnalyticsVisible) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                            )
                            .clickable(onClick = onToggleAnalytics)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (uiState.isAnalyticsVisible) "📊 分析中" else "📊 分析",
                            color = if (uiState.isAnalyticsVisible) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                HorizontalDivider()

                if (uiState.matches.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "対戦履歴がまだありません。\n設定タブの「サンプル試合を追加」からUIを確認できます。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(uiState.matches, key = { it.matchId }) { match ->
                            val isSelected = !uiState.isAnalyticsVisible && uiState.selectedMatch?.matchId == match.matchId
                            MatchMenuRow(
                                match = match,
                                pokemonMap = uiState.pokemonMap,
                                isSelected = isSelected,
                                onClick = { onSelectMatch(match.matchId) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }

            VerticalDivider()

            // 右ペイン：分析ダッシュボード または 選択した対戦のサムネイル
            Box(
                modifier = Modifier
                    .weight(0.64f)
                    .fillMaxHeight(),
            ) {
                if (uiState.isAnalyticsVisible) {
                    HistoryAnalyticsDashboardPane(
                        analytics = uiState.analytics,
                        pokemonMap = uiState.pokemonMap,
                    )
                } else {
                    val selected = uiState.selectedMatch
                    if (selected == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "左側のリストから対戦を選択してください",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        MatchThumbnailPane(
                            match = selected,
                            pokemonMap = uiState.pokemonMap,
                            onStartReplay = { onStartReplay(selected.matchId) },
                            onDeleteMatch = { onDeleteMatch(selected.matchId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryAnalyticsDashboardPane(
    analytics: BattleHistoryAnalyticsSummary,
    pokemonMap: Map<Int, PokemonEntity>,
) {
    if (analytics.totalMatches == 0) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "分析対象の対戦履歴がありません。\n対戦を保存すると、パーティ別勝率・選出率・苦手相手が自動集計されます。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. 全体サマリーカード
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SummaryMetricCell("総試合数", "${analytics.totalMatches}戦")
            SummaryMetricCell(
                "勝敗",
                "${analytics.wins}勝 ${analytics.losses}敗",
                valueColor = if (analytics.wins >= analytics.losses) WinColor else LoseColor,
            )
            SummaryMetricCell(
                "勝率",
                "${analytics.winRatePercent}%",
                valueColor = if (analytics.winRatePercent >= 50) WinColor else LoseColor,
            )
            SummaryMetricCell("平均ターン", "${"%.1f".format(analytics.averageTurns)}T")
        }

        // 2. パーティ別勝率
        AnalyticsSectionCard(title = "パーティ別勝率") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                analytics.partyStats.forEach { stat ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stat.partyName,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${stat.wins}勝${stat.losses}敗 (${stat.winRatePercent}%)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (stat.winRatePercent >= 50) WinColor else LoseColor,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { stat.winRatePercent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (stat.winRatePercent >= 50) WinColor else LoseColor,
                        )
                    }
                }
            }
        }

        // 3. 自分の選出率・先発数・選出時勝率
        AnalyticsSectionCard(title = "自分の選出率（上位）") {
            if (analytics.selectionStats.isEmpty()) {
                Text(
                    text = "選出データがありません",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    analytics.selectionStats.take(8).forEach { stat ->
                        val pokemon = pokemonMap[stat.pokemonId]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PokemonIcon(
                                pokemonId = stat.pokemonId,
                                pokemonName = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
                                type1Id = pokemon?.type1Id,
                                size = 30.dp,
                            )
                            Text(
                                text = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", "") ?: "#${stat.pokemonId}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "選出 ${stat.selectionRatePercent}% (${stat.selectedCount}回 / 先発${stat.leadCount})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "勝率${stat.winRatePercent}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (stat.winRatePercent >= 50) WinColor else LoseColor,
                                modifier = Modifier.width(56.dp),
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
        }

        // 4. 苦手相手 / 得意相手（横並び2カラム）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnalyticsSectionCard(
                title = "苦手相手（勝率低い順）",
                modifier = Modifier.weight(1f),
            ) {
                OpponentMatchupList(
                    stats = analytics.toughOpponents,
                    pokemonMap = pokemonMap,
                    emptyText = "敗戦データなし",
                )
            }

            AnalyticsSectionCard(
                title = "得意相手（勝率高い順）",
                modifier = Modifier.weight(1f),
            ) {
                OpponentMatchupList(
                    stats = analytics.favorableOpponents,
                    pokemonMap = pokemonMap,
                    emptyText = "勝利データなし",
                )
            }
        }
    }
}

@Composable
private fun SummaryMetricCell(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color = valueColor,
        )
    }
}

@Composable
private fun AnalyticsSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun OpponentMatchupList(
    stats: List<OpponentMatchupStat>,
    pokemonMap: Map<Int, PokemonEntity>,
    emptyText: String,
) {
    if (stats.isEmpty()) {
        Text(
            text = emptyText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        stats.take(6).forEach { stat ->
            val pokemon = pokemonMap[stat.pokemonId]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PokemonIcon(
                    pokemonId = stat.pokemonId,
                    pokemonName = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
                    type1Id = pokemon?.type1Id,
                    size = 26.dp,
                )
                Text(
                    text = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", "") ?: "#${stat.pokemonId}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${stat.wins}勝${stat.losses}敗 (${stat.winRatePercent}%)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (stat.winRatePercent >= 50) WinColor else LoseColor,
                )
            }
        }
    }
}

@Composable
private fun MatchMenuRow(
    match: BattleMatchEntity,
    pokemonMap: Map<Int, PokemonEntity>,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        Color.Transparent
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (match.isWin) "WIN" else "LOSE",
                    color = if (match.isWin) WinColor else LoseColor,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = "R${"%.1f".format(match.playerRate)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = "${match.totalTurns}ターン",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 自分選出3体 vs 相手選出3体
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                match.playerSelectedIds().forEach { id ->
                    val p = id?.let(pokemonMap::get)
                    PokemonIcon(
                        pokemonId = id,
                        pokemonName = p?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
                        type1Id = p?.type1Id,
                        size = 28.dp,
                    )
                }
            }
            Text(
                text = "vs",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                match.opponentSelectedIds().forEach { id ->
                    val p = id?.let(pokemonMap::get)
                    PokemonIcon(
                        pokemonId = id,
                        pokemonName = p?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
                        type1Id = p?.type1Id,
                        size = 28.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchThumbnailPane(
    match: BattleMatchEntity,
    pokemonMap: Map<Int, PokemonEntity>,
    onStartReplay: () -> Unit,
    onDeleteMatch: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 上半分：Win/Lose・双方レート・中央の▶スタートボタン＆ターン数・開示順の選出3vs3
        Column(
            modifier = Modifier
                .weight(0.55f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左側：自分
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (match.isWin) "WIN" else "LOSE",
                        color = if (match.isWin) WinColor else LoseColor,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "${match.playerName}  レート ${"%.1f".format(match.playerRate)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // 中央：履歴スタートボタン＋ターン数
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable(onClick = onStartReplay),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "▶",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "${match.totalTurns} ターン",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // 右側：相手
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (match.isWin) "LOSE" else "WIN",
                        color = if (match.isWin) LoseColor else WinColor,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "${match.opponentName}  レート ${"%.1f".format(match.opponentRate)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // 選出3vs3（左から開示順に 1, 2, 3。未公開は ？）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    match.playerSelectedIds().forEachIndexed { idx, id ->
                        SelectedPokemonBadge(
                            orderNumber = idx + 1,
                            pokemonId = id,
                            pokemon = id?.let(pokemonMap::get),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(18.dp))
                Text(
                    text = "VS",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    match.opponentSelectedIds().forEachIndexed { idx, id ->
                        SelectedPokemonBadge(
                            orderNumber = idx + 1,
                            pokemonId = id,
                            pokemon = id?.let(pokemonMap::get),
                        )
                    }
                }
            }
        }

        HorizontalDivider()

        // 下半分：自分6体 vs 相手6体の見せ合い手持ち
        Row(
            modifier = Modifier
                .weight(0.45f)
                .fillMaxWidth(),
        ) {
            PreviewPartyGrid(
                title = "自分の手持ち (6体)",
                pokemonIds = match.playerPreviewIds(),
                pokemonMap = pokemonMap,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            VerticalDivider()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                PreviewPartyGrid(
                    title = "相手の手持ち (6体)",
                    pokemonIds = match.opponentPreviewIds(),
                    pokemonMap = pokemonMap,
                    modifier = Modifier.fillMaxSize(),
                )
                FilledTonalButton(
                    onClick = onDeleteMatch,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .height(28.dp),
                ) {
                    Text("削除", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun SelectedPokemonBadge(
    orderNumber: Int,
    pokemonId: Int?,
    pokemon: PokemonEntity?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box {
            PokemonIcon(
                pokemonId = pokemonId,
                pokemonName = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
                type1Id = pokemon?.type1Id,
                size = 48.dp,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = orderNumber.toString(),
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", "")?.take(5) ?: "？",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun PreviewPartyGrid(
    title: String,
    pokemonIds: List<Int>,
    pokemonMap: Map<Int, PokemonEntity>,
    modifier: Modifier = Modifier,
) {
    val padded = List(6) { idx -> pokemonIds.getOrNull(idx) }
    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            padded.take(3).forEach { id ->
                PreviewMiniSlot(pokemonId = id, pokemon = id?.let(pokemonMap::get))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            padded.drop(3).forEach { id ->
                PreviewMiniSlot(pokemonId = id, pokemon = id?.let(pokemonMap::get))
            }
        }
    }
}

@Composable
private fun PreviewMiniSlot(
    pokemonId: Int?,
    pokemon: PokemonEntity?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        PokemonIcon(
            pokemonId = pokemonId,
            pokemonName = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", ""),
            type1Id = pokemon?.type1Id,
            size = 34.dp,
        )
        Text(
            text = pokemon?.pokemonName?.replace("(通常)", "")?.replace("（通常）", "")?.take(4) ?: "未登録",
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}