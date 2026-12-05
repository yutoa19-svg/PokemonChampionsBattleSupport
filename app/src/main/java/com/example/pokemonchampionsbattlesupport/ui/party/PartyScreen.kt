package com.example.pokemonchampionsbattlesupport.ui.party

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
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
            onDeleteClick = { viewModel.deleteParty(it.entity.partyId) },
            modifier = modifier,
        )
    } else {
        PartyEditorContent(
            editor = editor,
            availablePokemon = uiState.availablePokemon,
            onBackClick = viewModel::closeEditor,
            onSaveClick = viewModel::saveCurrent,
            onPartyNameChange = viewModel::updatePartyName,
            onMemoChange = viewModel::updateMemo,
            onAssignSlot = viewModel::assignSlot,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartyListContent(
    parties: List<PartyListItem>,
    onCreateClick: () -> Unit,
    onEditClick: (PartyListItem) -> Unit,
    onDeleteClick: (PartyListItem) -> Unit,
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
                        onDelete = { pendingDelete = party },
                    )
                }
                item { Spacer(modifier = Modifier.height(72.dp)) }
            }
        }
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

@Composable
private fun PartyCard(
    party: PartyListItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = party.entity.partyName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${party.memberCount}/6体",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            party.slots.forEachIndexed { index, member ->
                val text = if (member == null) {
                    "${index + 1}. （空き）"
                } else {
                    val itemSuffix = member.itemName?.let { " @$it" }.orEmpty()
                    "${index + 1}. ${member.displayName}$itemSuffix"
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (member == null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }

            if (party.entity.memo.isNotBlank()) {
                Text(
                    text = "メモ: ${party.entity.memo}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onEdit) {
                    Text("編集")
                }
                TextButton(onClick = onDelete) {
                    Text("削除", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartyEditorContent(
    editor: PartyEditorState,
    availablePokemon: List<PartyPokemonBrief>,
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onPartyNameChange: (String) -> Unit,
    onMemoChange: (String) -> Unit,
    onAssignSlot: (Int, Long?) -> Unit,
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

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(if (editor.editingId == 0L) "パーティを作成" else "パーティを編集")
                },
                navigationIcon = {
                    TextButton(onClick = onBackClick) {
                        Text("← 戻る")
                    }
                },
                actions = {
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
                    text = "メンバー編成（最大6体・🔍で相方ランキングを表示）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            itemsIndexed(editor.slots) { index, assignedId ->
                val member = assignedId?.let { pokemonMap[it] }
                PartySlotCard(
                    slotNumber = index + 1,
                    member = member,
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
                Button(
                    onClick = onSaveClick,
                    enabled = editor.canSave,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("このパーティを保存")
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
            memberDisplayName = target.displayName,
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
}

@Composable
private fun PartySlotCard(
    slotNumber: Int,
    member: PartyPokemonBrief?,
    onClick: () -> Unit,
    onInspectTeammates: () -> Unit,
    onClear: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "枠 $slotNumber",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (member == null) {
                    Text(
                        text = "タップして育成個体を選択",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = member.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = listOfNotNull(
                            member.natureName,
                            member.abilityName,
                            member.itemName?.let { "@$it" },
                            member.evSummary,
                        ).joinToString(" / "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (member != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onInspectTeammates,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("🔍", style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("外す", color = MaterialTheme.colorScheme.error)
                    }
                }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "🔍 ${prior?.pokemonName ?: memberDisplayName} の相方ランキング",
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
                        val mateMeta = metaByName[mateName]
                        val rate = prior.teammateRates[mateName]
                        val ownedCandidates = availablePokemon.filter { brief ->
                            brief.displayName.contains(mateName)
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
                                Surface(
                                    modifier = Modifier.size(30.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = mateName.firstOrNull()?.toString() ?: "?",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mateName,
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
    entries.firstOrNull { it.pokemonName == trimmed }?.let { return it }
    return entries
        .filter { it.pokemonName.length >= 2 && trimmed.contains(it.pokemonName) }
        .maxByOrNull { it.pokemonName.length }
}

@Composable
private fun PartyMemberPickerDialog(
    slotNumber: Int,
    availablePokemon: List<PartyPokemonBrief>,
    currentSlots: List<Long?>,
    onSelect: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, availablePokemon) {
        if (query.isBlank()) {
            availablePokemon
        } else {
            val q = query.trim()
            availablePokemon.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                        (it.itemName?.contains(q, ignoreCase = true) == true)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("枠 $slotNumber のポケモンを選択") },
        text = {
            if (availablePokemon.isEmpty()) {
                Text("登録済みの育成個体がありません。先に「育成」タブから個体を登録してください。")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("名前・持ち物で検索...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                    ) {
                        item {
                            Text(
                                text = "枠を空にする",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(null) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                        items(filtered, key = { it.userPokemonId }) { brief ->
                            val existingSlot = currentSlots.indexOf(brief.userPokemonId)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(brief.userPokemonId) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = brief.displayName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (existingSlot >= 0) {
                                        Text(
                                            text = "枠${existingSlot + 1}に編成中",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    text = listOfNotNull(
                                        brief.natureName,
                                        brief.itemName?.let { "@$it" },
                                        brief.evSummary,
                                    ).joinToString(" / "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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