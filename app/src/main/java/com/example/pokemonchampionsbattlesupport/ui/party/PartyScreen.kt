package com.example.pokemonchampionsbattlesupport.ui.party

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.ai.HeavyThreatInfo
import com.example.pokemonchampionsbattlesupport.domain.ai.PartyScoreCategory
import com.example.pokemonchampionsbattlesupport.domain.ai.PartyScoreReport
import com.example.pokemonchampionsbattlesupport.ui.common.ItemIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeBadgeImage
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeFilterBar
import com.example.pokemonchampionsbattlesupport.ui.common.containsNormalizedJapanese
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import com.example.pokemonchampionsbattlesupport.ui.common.matchesTypeFilter
import com.example.pokemonchampionsbattlesupport.ui.common.toggleTypeFilterSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PartyScreen(
    modifier: Modifier = Modifier,
    viewModel: PartyViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val editor = uiState.editor

    if (editor == null) {
        PartyListContent(
            parties = uiState.parties,
            onCreateClick = viewModel::startCreate,
            onEditClick = { viewModel.startEdit(it.entity) },
            onScoreClick = viewModel::scoreParty,
            onDeleteClick = { viewModel.deleteParty(it.entity.partyId) },
            onToggleFavorite = viewModel::toggleFavorite,
            favoriteNotice = uiState.favoriteNotice,
            onDismissFavoriteNotice = viewModel::clearFavoriteNotice,
            modifier = modifier,
        )
    } else {
        PartyEditorContent(
            editor = editor,
            partyCount = uiState.parties.size,
            availablePokemon = uiState.availablePokemon,
            showActualStats = uiState.showActualStatsInCard,
            onBackClick = viewModel::closeEditor,
            onSwitchParty = viewModel::switchEditorParty,
            onSaveClick = viewModel::saveCurrent,
            onScoreClick = viewModel::scoreEditor,
            onPartyNameChange = viewModel::updatePartyName,
            onMemoChange = viewModel::updateMemo,
            onAssignSlot = viewModel::assignSlot,
            onDismissSaveError = viewModel::clearSaveError,
            modifier = modifier,
        )
    }

    if (uiState.isScoring) {
        AlertDialog(
            onDismissRequest = viewModel::dismissScoreReport,
            title = { Text("構築を採点中...") },
            text = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                    Text(
                        text = "環境上位ポケモンとの対面・タイプ補完・Sラインを試算しています。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissScoreReport) {
                    Text("キャンセル")
                }
            },
        )
    }

    uiState.scoreReport?.let { report ->
        PartyScoreReportDialog(
            report = report,
            onDismiss = viewModel::dismissScoreReport,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartyListContent(
    parties: List<PartyListItem>,
    onCreateClick: () -> Unit,
    onEditClick: (PartyListItem) -> Unit,
    onScoreClick: (PartyListItem) -> Unit,
    onDeleteClick: (PartyListItem) -> Unit,
    onToggleFavorite: (PartyListItem) -> Unit,
    favoriteNotice: String?,
    onDismissFavoriteNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDelete by remember { mutableStateOf<PartyListItem?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("パーティ管理 (${parties.size})") },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreateClick) {
                Text(
                    text = "＋ 作成",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    ) { innerPadding ->
        if (parties.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "作成されたパーティがまだありません。\n右下の「＋ 作成」から6体まで編成できます。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(parties, key = { it.entity.partyId }) { party ->
                    PartyCard(
                        party = party,
                        onEdit = { onEditClick(party) },
                        onScore = { onScoreClick(party) },
                        onDelete = { pendingDelete = party },
                        onToggleFavorite = { onToggleFavorite(party) },
                    )
                }
                item { Spacer(modifier = Modifier.height(72.dp)) }
            }
        }
    }

    favoriteNotice?.let { msg ->
        AlertDialog(
            onDismissRequest = onDismissFavoriteNotice,
            title = { Text("お気に入りパーティ") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = onDismissFavoriteNotice) {
                    Text("OK")
                }
            },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("パーティの削除") },
            text = { Text("「${target.entity.partyName}」を削除しますか？（育成個体自体は削除されません）") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteClick(target)
                        pendingDelete = null
                    },
                ) {
                    Text("削除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("キャンセル")
                }
            },
        )
    }
}

/**
 * 編成済みパーティカード（ラフ画準拠：チーム名 ＋ ポケモンアイコン6体（3×2）＆右下持ち物小アイコン）
 */
@Composable
private fun PartyCard(
    party: PartyListItem,
    onEdit: () -> Unit,
    onScore: () -> Unit,
    onDelete: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val firstRow = remember(party.slots) { (0..2).map { party.slots.getOrNull(it) } }
    val secondRow = remember(party.slots) { (3..5).map { party.slots.getOrNull(it) } }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (party.entity.isFavorite) "★" else "☆",
                        fontSize = 22.sp,
                        color = if (party.entity.isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onToggleFavorite)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    Text(
                        text = party.entity.partyName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "${party.memberCount}/6",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }

            // 6体アイコン（3体×2段・各右下に持ち物小アイコン）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf(firstRow, secondRow).forEach { rowSlots ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowSlots.forEach { member ->
                            PokemonWithItemBadge(
                                member = member,
                                iconSize = 54.dp,
                                itemBadgeSize = 22.dp,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onScore,
                    enabled = party.memberCount > 0,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("採点", fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("編集")
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("削除", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun PokemonWithItemBadge(
    member: PartyPokemonBrief?,
    iconSize: androidx.compose.ui.unit.Dp,
    itemBadgeSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val containerSize = iconSize + 4.dp
    if (member == null) {
        Box(
            modifier = modifier
                .size(containerSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "—",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        val formattedName = formatPokemonDisplayName(member.pokemonName)
        Box(modifier = modifier.size(containerSize)) {
            PokemonIcon(
                pokemonId = member.pokemonId,
                pokemonName = formattedName,
                type1Id = member.type1Id,
                size = iconSize,
                modifier = Modifier.align(Alignment.TopStart),
            )
            if (member.itemId != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(itemBadgeSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ItemIcon(
                        itemId = member.itemId,
                        size = itemBadgeSize - 4.dp,
                        contentDescription = member.itemName,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartyEditorContent(
    editor: PartyEditorState,
    partyCount: Int,
    availablePokemon: List<PartyPokemonBrief>,
    showActualStats: Boolean,
    onBackClick: () -> Unit,
    onSwitchParty: (Int) -> Unit,
    onSaveClick: () -> Unit,
    onScoreClick: () -> Unit,
    onPartyNameChange: (String) -> Unit,
    onMemoChange: (String) -> Unit,
    onAssignSlot: (Int, Long?) -> Unit,
    onDismissSaveError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val metaRegistry = remember(context) { MetaPriorRegistry(context) }
    var metaEntries by remember { mutableStateOf<List<PokemonMetaPrior>>(emptyList()) }
    var metaByName by remember { mutableStateOf(emptyMap<String, PokemonMetaPrior>()) }

    LaunchedEffect(metaRegistry) {
        val loaded = withContext(Dispatchers.IO) {
            metaRegistry.ensureLoaded()
            metaRegistry.allEntries()
        }
        metaEntries = loaded
        metaByName = loaded.associateBy { it.pokemonName }
    }

    var pickingSlotIndex by remember { mutableStateOf<Int?>(null) }
    var inspectingMember by remember { mutableStateOf<PartyPokemonBrief?>(null) }

    val pokemonMap = remember(availablePokemon) {
        availablePokemon.associateBy { it.userPokemonId }
    }
    val hasAnyMember = editor.slots.any { it != null }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (editor.editingId == 0L) "パーティを作成" else "パーティを編集",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (partyCount >= 2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                FilledTonalButton(
                                    onClick = { onSwitchParty(-1) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Text("△", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                FilledTonalButton(
                                    onClick = { onSwitchParty(1) },
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Text("▽", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                },
                navigationIcon = {
                    TextButton(onClick = onBackClick) {
                        Text("← 戻る")
                    }
                },
                actions = {
                    TextButton(
                        onClick = onScoreClick,
                        enabled = hasAnyMember,
                    ) {
                        Text("採点", fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = onSaveClick,
                        enabled = editor.canSave,
                    ) {
                        Text("保存", fontWeight = FontWeight.Bold)
                    }
                },
            )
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
                OutlinedTextField(
                    value = editor.partyName,
                    onValueChange = onPartyNameChange,
                    label = { Text("パーティ名 *") },
                    placeholder = { Text("例: 対面スタン、メガガル軸") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                Text(
                    text = "メンバー編成（最大6体・🔍で相方ランキング）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            itemsIndexed(editor.slots) { index, assignedId ->
                val member = assignedId?.let { pokemonMap[it] }
                PartySlotCard(
                    slotNumber = index + 1,
                    member = member,
                    showActualStats = showActualStats,
                    onClick = { pickingSlotIndex = index },
                    onInspectTeammates = { if (member != null) inspectingMember = member },
                    onClear = { onAssignSlot(index, null) },
                )
            }

            item {
                OutlinedTextField(
                    value = editor.memo,
                    onValueChange = onMemoChange,
                    label = { Text("構築メモ（任意）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onScoreClick,
                        enabled = hasAnyMember,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("この編成を採点する（100点診断）", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onSaveClick,
                        enabled = editor.canSave,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("このパーティを保存")
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    pickingSlotIndex?.let { slotIndex ->
        PartyMemberPickerDialog(
            slotNumber = slotIndex + 1,
            availablePokemon = availablePokemon,
            currentSlots = editor.slots,
            showActualStats = showActualStats,
            onSelect = { selectedId ->
                onAssignSlot(slotIndex, selectedId)
                pickingSlotIndex = null
            },
            onDismiss = { pickingSlotIndex = null },
        )
    }

    inspectingMember?.let { target ->
        val matchedPrior = remember(target, metaEntries) {
            resolveMetaPriorByDisplayName(target.displayName, metaEntries)
        }
        val firstEmptySlot = editor.slots.indexOfFirst { it == null }
        TeammateRankingDialog(
            memberDisplayName = formatPokemonDisplayName(target.displayName),
            prior = matchedPrior,
            metaByName = metaByName,
            availablePokemon = availablePokemon,
            currentSlots = editor.slots,
            canAddToEmptySlot = firstEmptySlot >= 0,
            onAddToEmptySlot = { userPokemonId ->
                if (firstEmptySlot >= 0) {
                    onAssignSlot(firstEmptySlot, userPokemonId)
                    inspectingMember = null
                }
            },
            onDismiss = { inspectingMember = null },
        )
    }

    editor.saveError?.let { errorMsg ->
        AlertDialog(
            onDismissRequest = onDismissSaveError,
            title = { Text("パーティを保存できません") },
            text = { Text(errorMsg) },
            confirmButton = {
                TextButton(onClick = onDismissSaveError) {
                    Text("OK", fontWeight = FontWeight.Bold)
                }
            },
        )
    }
}

/**
 * パーティスロットカード（ラフ画5枚目準拠）：
 * - 左：ポケモンアイコン＋右下に持ち物小アイコン
 * - 右上：名前（またはニックネーム）と性格・特性
 * - 中段：H - A - B - C - D - S（実数値 or 能力ポイント）
 * - 下段：技4つ（2×2の2行表示）
 */
@Composable
private fun PartySlotCard(
    slotNumber: Int,
    member: PartyPokemonBrief?,
    showActualStats: Boolean,
    onClick: () -> Unit,
    onInspectTeammates: () -> Unit,
    onClear: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        if (member == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PokemonWithItemBadge(
                    member = null,
                    iconSize = 44.dp,
                    itemBadgeSize = 18.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "枠 $slotNumber",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "タップして育成個体を選択",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val formattedSpecies = formatPokemonDisplayName(member.pokemonName)
            val cardTitle = member.nickname.ifBlank { formattedSpecies }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PokemonWithItemBadge(
                        member = member,
                        iconSize = 52.dp,
                        itemBadgeSize = 21.dp,
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = cardTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = listOfNotNull(member.natureName, member.abilityName).joinToString(" / "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val statsText = if (showActualStats) {
                            member.actualStats?.let { s ->
                                "H${s.hp}-A${s.attack}-B${s.defense}-C${s.spAttack}-D${s.spDefense}-S${s.speed}"
                            } ?: "—"
                        } else {
                            val p = member.statPoints
                            "Pt: H${p.hp}-A${p.attack}-B${p.defense}-C${p.spAttack}-D${p.spDefense}-S${p.speed}"
                        }
                        Text(
                            text = statsText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 下段：技4つ（2行表示）
                val m1 = member.moveNames.getOrNull(0) ?: "—"
                val m2 = member.moveNames.getOrNull(1) ?: "—"
                val m3 = member.moveNames.getOrNull(2) ?: "—"
                val m4 = member.moveNames.getOrNull(3) ?: "—"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = m1,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = m2,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = m3,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = m4,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "枠 $slotNumber",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = onInspectTeammates,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("🔍 相方", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = onClear,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("外す", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartyScoreReportDialog(
    report: PartyScoreReport,
    onDismiss: () -> Unit,
) {
    val rankColor = when (report.rank) {
        "S" -> Color(0xFFD4A017)
        "A" -> Color(0xFF1976D2)
        "B" -> Color(0xFF2E7D32)
        "C" -> Color(0xFFEF6C00)
        else -> Color(0xFFC62828)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "構築採点レポート",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${report.partyName}（${report.memberCount}/6体）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(rankColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = report.rank,
                                    color = Color.White,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "${report.totalScore}",
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = rankColor,
                                    )
                                    Text(
                                        text = "/ 100点",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 3.dp),
                                    )
                                }
                                if (report.evaluatedMetaCount > 0) {
                                    Text(
                                        text = "使用率上位 ${report.evaluatedMetaCount}体との対面試算を反映",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                if (report.categories.isNotEmpty()) {
                    item {
                        Text(
                            text = "項目別スコア",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    items(report.categories) { cat ->
                        ScoreCategoryRow(category = cat)
                    }
                }

                if (report.evaluatedMetaCount > 0) {
                    item {
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "重いポケモン診断（要注意相手）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (report.heavyThreats.isEmpty()) {
                        item {
                            Text(
                                text = "環境上位の中で突出して重い相手は見つかりませんでした。",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF2E7D32),
                            )
                        }
                    } else {
                        items(report.heavyThreats) { threat ->
                            HeavyThreatRow(threat = threat)
                        }
                    }
                }

                if (report.strengths.isNotEmpty()) {
                    item {
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "構築の強み",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2E7D32),
                        )
                    }
                    items(report.strengths) { line ->
                        Text(
                            text = "・$line",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                if (report.improvements.isNotEmpty()) {
                    item {
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "改善ポイント",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    items(report.improvements) { line ->
                        Text(
                            text = "・$line",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる", fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun ScoreCategoryRow(category: PartyScoreCategory) {
    val progress = if (category.maxScore > 0) {
        (category.score.toFloat() / category.maxScore.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = category.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${category.score} / ${category.maxScore}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
        )
        Text(
            text = category.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HeavyThreatRow(threat: HeavyThreatInfo) {
    val formattedName = formatPokemonDisplayName(threat.pokemonName)
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PokemonIcon(
                pokemonId = threat.pokemonId,
                pokemonName = formattedName,
                size = 36.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = formattedName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    threat.metaRank?.let { r ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = "使用率${r}位",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Text(
                    text = threat.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun TeammateRankingDialog(
    memberDisplayName: String,
    prior: PokemonMetaPrior?,
    metaByName: Map<String, PokemonMetaPrior>,
    availablePokemon: List<PartyPokemonBrief>,
    currentSlots: List<Long?>,
    canAddToEmptySlot: Boolean,
    onAddToEmptySlot: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentSlotSet = remember(currentSlots) { currentSlots.filterNotNull().toSet() }
    val titleName = formatPokemonDisplayName(prior?.pokemonName ?: memberDisplayName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "🔍 $titleName の相方ランキング",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            if (prior == null || prior.topTeammates.isEmpty()) {
                Text(
                    text = "このポケモンの同時採用データが見つかりませんでした。\n（meta_priors.json が未生成、またはデータ対象外の可能性があります）",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(prior.topTeammates) { idx, mateName ->
                        val formattedMateName = formatPokemonDisplayName(mateName)
                        val mateMeta = metaByName[mateName]
                        val rate = prior.teammateRates[mateName]
                        val ownedCandidates = availablePokemon.filter { brief ->
                            brief.displayName.contains(mateName) ||
                                    formatPokemonDisplayName(brief.displayName).contains(formattedMateName)
                        }
                        val addableCandidate = ownedCandidates.firstOrNull {
                            it.userPokemonId !in currentSlotSet
                        }
                        val alreadyInParty = ownedCandidates.any { it.userPokemonId in currentSlotSet }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "${idx + 1}.",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(24.dp),
                                )
                                val matePokemonId = mateMeta?.pokemonId
                                    ?: ownedCandidates.firstOrNull()?.pokemonId
                                if (matePokemonId != null) {
                                    PokemonIcon(
                                        pokemonId = matePokemonId,
                                        pokemonName = formattedMateName,
                                        type1Id = ownedCandidates.firstOrNull()?.type1Id,
                                        size = 34.dp,
                                    )
                                } else {
                                    Surface(
                                        modifier = Modifier.size(34.dp),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = formattedMateName.firstOrNull()?.toString() ?: "?",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = formattedMateName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val sub = buildList {
                                        mateMeta?.rank?.let { add("使用率${it}位") }
                                        rate?.let { add("同PT ${String.format("%.1f%%", it)}") }
                                        mateMeta?.topItems?.firstOrNull()?.let { add("@$it") }
                                    }.joinToString(" / ")
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                when {
                                    alreadyInParty -> {
                                        Text(
                                            text = "編成済",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    addableCandidate != null && canAddToEmptySlot -> {
                                        TextButton(
                                            onClick = { onAddToEmptySlot(addableCandidate.userPokemonId) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text("＋追加", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        },
    )
}

private fun resolveMetaPriorByDisplayName(
    displayName: String,
    entries: List<PokemonMetaPrior>,
): PokemonMetaPrior? {
    if (entries.isEmpty() || displayName.isBlank()) return null
    val trimmed = displayName.trim()
    val formatted = formatPokemonDisplayName(trimmed)
    entries.firstOrNull {
        it.pokemonName == trimmed || formatPokemonDisplayName(it.pokemonName) == formatted
    }?.let { return it }
    return entries
        .filter {
            (it.pokemonName.length >= 2 && trimmed.contains(it.pokemonName)) ||
                    (formatPokemonDisplayName(it.pokemonName).length >= 2 &&
                            formatted.contains(formatPokemonDisplayName(it.pokemonName)))
        }
        .maxByOrNull { it.pokemonName.length }
}

@Composable
private fun PartyMemberPickerDialog(
    slotNumber: Int,
    availablePokemon: List<PartyPokemonBrief>,
    currentSlots: List<Long?>,
    showActualStats: Boolean,
    onSelect: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedTypeIds by remember { mutableStateOf(emptyList<Int>()) }

    val filtered = remember(query, selectedTypeIds, availablePokemon) {
        val q = query.trim()
        availablePokemon.filter { brief ->
            val typeOk = matchesTypeFilter(
                type1Id = brief.type1Id,
                type2Id = brief.type2Id,
                selectedTypeIds = selectedTypeIds,
            )
            val queryOk = q.isEmpty() ||
                    containsNormalizedJapanese(brief.displayName, q) ||
                    containsNormalizedJapanese(formatPokemonDisplayName(brief.displayName), q) ||
                    containsNormalizedJapanese(brief.pokemonName, q) ||
                    containsNormalizedJapanese(formatPokemonDisplayName(brief.pokemonName), q) ||
                    (brief.itemName != null && containsNormalizedJapanese(brief.itemName, q))
            typeOk && queryOk
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "枠 $slotNumber のポケモンを選択",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )

                if (availablePokemon.isEmpty()) {
                    Text(
                        text = "登録済みの育成個体がありません。先に「育成」タブから個体を登録してください。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("名前・持ち物で検索（ひらがな可）...") },
                        singleLine = true,
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                TextButton(onClick = { query = "" }) {
                                    Text("×")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PokemonTypeFilterBar(
                        selectedTypeIds = selectedTypeIds.toSet(),
                        onToggleType = { typeId ->
                            selectedTypeIds = toggleTypeFilterSelection(selectedTypeIds, typeId)
                        },
                        onClear = { selectedTypeIds = emptyList() },
                        badgeHeight = 20.dp,
                    )
                    HorizontalDivider()
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp),
                    ) {
                        item(key = "__clear__") {
                            Text(
                                text = "枠を空にする",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(null) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                        if (filtered.isEmpty()) {
                            item(key = "__empty__") {
                                Text(
                                    text = "条件に一致する育成個体がいません",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp),
                                )
                            }
                        } else {
                            items(filtered, key = { it.userPokemonId }) { brief ->
                                val existingSlot = currentSlots.indexOf(brief.userPokemonId)
                                val titleLabel = brief.nickname.ifBlank {
                                    formatPokemonDisplayName(brief.pokemonName)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelect(brief.userPokemonId) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PokemonWithItemBadge(
                                        member = brief,
                                        iconSize = 42.dp,
                                        itemBadgeSize = 18.dp,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = titleLabel,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (existingSlot >= 0) {
                                                Text(
                                                    text = "枠${existingSlot + 1}編成中",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            PokemonTypeBadgeImage(typeId = brief.type1Id, height = 14.dp)
                                            if (brief.type2Id != null) {
                                                PokemonTypeBadgeImage(typeId = brief.type2Id, height = 14.dp)
                                            }
                                            Text(
                                                text = listOfNotNull(brief.natureName, brief.abilityName).joinToString("/"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val statsText = if (showActualStats) {
                                            brief.actualStats?.let { s ->
                                                "H${s.hp}-A${s.attack}-B${s.defense}-C${s.spAttack}-D${s.spDefense}-S${s.speed}"
                                            } ?: "—"
                                        } else {
                                            val p = brief.statPoints
                                            "Pt: H${p.hp}-A${p.attack}-B${p.defense}-C${p.spAttack}-D${p.spDefense}-S${p.speed}"
                                        }
                                        Text(
                                            text = statsText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (brief.moveNames.isNotEmpty()) {
                                            Text(
                                                text = brief.moveNames.joinToString(" / "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("閉じる")
                    }
                }
            }
        }
    }
}