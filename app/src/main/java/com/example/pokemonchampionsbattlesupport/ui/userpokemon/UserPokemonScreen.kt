package com.example.pokemonchampionsbattlesupport.ui.userpokemon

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatType

@Composable
fun UserPokemonScreen(
    modifier: Modifier = Modifier,
    viewModel: UserPokemonViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val editor = uiState.editor

    if (editor == null) {
        UserPokemonListContent(
            items = uiState.savedList,
            onCreateClick = viewModel::startCreate,
            onEditClick = { viewModel.startEdit(it.entity) },
            onDeleteClick = { viewModel.deleteUserPokemon(it.entity.userPokemonId) },
            modifier = modifier,
        )
    } else {
        UserPokemonEditorContent(
            editor = editor,
            catalog = uiState.catalog,
            learnableMoves = uiState.learnableMoves,
            onBackClick = viewModel::closeEditor,
            onSaveClick = viewModel::saveCurrent,
            onSelectPokemon = viewModel::selectPokemon,
            onNicknameChange = viewModel::updateNickname,
            onSelectNature = viewModel::selectNature,
            onSelectAbility = viewModel::selectAbility,
            onSelectItem = viewModel::selectItem,
            onSelectMove = viewModel::selectMove,
            onUpdateIv = viewModel::updateIv,
            onUpdateEv = viewModel::updateEv,
            onResetAllEv = viewModel::resetAllEv,
            onResetAllIv = viewModel::resetAllIvToMax,
            onMemoChange = viewModel::updateMemo,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserPokemonListContent(
    items: List<UserPokemonListItem>,
    onCreateClick: () -> Unit,
    onEditClick: (UserPokemonListItem) -> Unit,
    onDeleteClick: (UserPokemonListItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDelete by remember { mutableStateOf<UserPokemonListItem?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("育成ボックス (${items.size})") },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreateClick) {
                Text(
                    text = "＋ 登録",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    ) { innerPadding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "登録された育成個体がまだありません。\n右下の「＋ 登録」から追加してください。",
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
                items(items, key = { it.entity.userPokemonId }) { item ->
                    UserPokemonCard(
                        item = item,
                        onEdit = { onEditClick(item) },
                        onDelete = { pendingDelete = item },
                    )
                }
                item { Spacer(modifier = Modifier.height(72.dp)) }
            }
        }
    }

    pendingDelete?.let { target ->
        val label = target.entity.nickname.ifBlank { target.pokemonName }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("育成個体の削除") },
            text = { Text("「$label」を削除しますか？パーティに編成されている場合は該当枠も空になります。") },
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
private fun UserPokemonCard(
    item: UserPokemonListItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val displayName = if (item.entity.nickname.isNotBlank()) {
        "${item.entity.nickname}（${item.pokemonName}）"
    } else {
        item.pokemonName
    }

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
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Lv.${item.entity.level}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Text(
                text = listOfNotNull(
                    item.natureName,
                    item.abilityName?.let { "特性: $it" },
                    item.itemName?.let { "持ち物: $it" },
                ).joinToString(" / "),
                style = MaterialTheme.typography.bodyMedium,
            )

            item.actualStats?.let { s ->
                Text(
                    text = "実数値: ${s.hp}-${s.attack}-${s.defense}-${s.spAttack}-${s.spDefense}-${s.speed}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
            }

            Text(
                text = "努力値: ${item.evSummary}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (item.moveNames.isNotEmpty()) {
                Text(
                    text = "技: ${item.moveNames.joinToString(" / ")}",
                    style = MaterialTheme.typography.bodySmall,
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

private enum class PickerType {
    POKEMON,
    NATURE,
    ABILITY,
    ITEM,
    MOVE_1,
    MOVE_2,
    MOVE_3,
    MOVE_4,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserPokemonEditorContent(
    editor: UserPokemonEditorState,
    catalog: MasterCatalog,
    learnableMoves: List<MoveSummary>,
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onSelectPokemon: (PokemonEntity) -> Unit,
    onNicknameChange: (String) -> Unit,
    onSelectNature: (Int) -> Unit,
    onSelectAbility: (Int?) -> Unit,
    onSelectItem: (Int?) -> Unit,
    onSelectMove: (Int, Int?) -> Unit,
    onUpdateIv: (StatType, Int) -> Unit,
    onUpdateEv: (StatType, Int) -> Unit,
    onResetAllEv: () -> Unit,
    onResetAllIv: () -> Unit,
    onMemoChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activePicker by remember { mutableStateOf<PickerType?>(null) }

    val selectedPokemon = remember(editor.pokemonId, catalog.pokemonList) {
        catalog.pokemonList.find { it.pokemonId == editor.pokemonId }
    }
    val selectedNature = remember(editor.natureId, catalog.natureList) {
        catalog.natureList.find { it.natureId == editor.natureId }
    }
    val selectedAbility = remember(editor.abilityId, catalog.abilityList) {
        catalog.abilityList.find { it.abilityId == editor.abilityId }
    }
    val selectedItem = remember(editor.itemId, catalog.itemList) {
        catalog.itemList.find { it.itemId == editor.itemId }
    }
    val moveMap = remember(catalog.moveList) {
        catalog.moveList.associateBy { it.moveId }
    }
    val natureModifier = remember(selectedNature) {
        MasterDataMapper.toNatureModifier(selectedNature)
    }
    val previewStats = remember(selectedPokemon, editor, selectedNature) {
        selectedPokemon?.let {
            UserPokemonViewModel.calculatePreviewStats(it, editor, selectedNature)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(if (editor.editingId == 0L) "育成個体を登録" else "育成個体を編集")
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
                Text(
                    text = "基本情報",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            item {
                SelectorFieldRow(
                    label = "ポケモン *",
                    value = selectedPokemon?.pokemonName ?: "タップして選択",
                    onClick = { activePicker = PickerType.POKEMON },
                )
            }

            item {
                OutlinedTextField(
                    value = editor.nickname,
                    onValueChange = onNicknameChange,
                    label = { Text("ニックネーム / 型名（任意）") },
                    placeholder = { Text("例: 意地ASガブ、HBカバルドン") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item {
                SelectorFieldRow(
                    label = "性格 *",
                    value = selectedNature?.let {
                        "${it.natureName}（${formatNatureModifier(MasterDataMapper.toNatureModifier(it))}）"
                    } ?: "タップして選択",
                    onClick = { activePicker = PickerType.NATURE },
                )
            }

            item {
                SelectorFieldRow(
                    label = "特性",
                    value = selectedAbility?.abilityName ?: "未選択",
                    onClick = { activePicker = PickerType.ABILITY },
                )
            }

            item {
                SelectorFieldRow(
                    label = "持ち物",
                    value = selectedItem?.itemName ?: "なし",
                    onClick = { activePicker = PickerType.ITEM },
                )
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ステータス・努力値（Lv.${editor.level}）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${editor.evTotal}/510（残${editor.evRemaining}）",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (editor.evTotal > 510) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onResetAllEv) {
                        Text("努力値リセット")
                    }
                    OutlinedButton(onClick = onResetAllIv) {
                        Text("個体値すべて31")
                    }
                }
            }

            val statRows = listOf(
                StatRowMeta(StatType.HP, "HP", selectedPokemon?.baseHp, previewStats?.hp),
                StatRowMeta(StatType.ATTACK, "攻撃", selectedPokemon?.baseAtk, previewStats?.attack),
                StatRowMeta(StatType.DEFENSE, "防御", selectedPokemon?.baseDef, previewStats?.defense),
                StatRowMeta(StatType.SP_ATTACK, "特攻", selectedPokemon?.baseSpa, previewStats?.spAttack),
                StatRowMeta(StatType.SP_DEFENSE, "特防", selectedPokemon?.baseSpd, previewStats?.spDefense),
                StatRowMeta(StatType.SPEED, "素早", selectedPokemon?.baseSpe, previewStats?.speed),
            )

            items(statRows, key = { it.type.name }) { meta ->
                StatEditorCard(
                    meta = meta,
                    iv = editor.getIv(meta.type),
                    ev = editor.getEv(meta.type),
                    natureModifier = natureModifier,
                    onUpdateIv = { onUpdateIv(meta.type, it) },
                    onUpdateEv = { onUpdateEv(meta.type, it) },
                )
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "技構成",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            items(4) { slotIndex ->
                val moveId = editor.getMoveId(slotIndex)
                val moveName = moveId?.let { moveMap[it]?.moveName } ?: "未選択"
                val pickerType = when (slotIndex) {
                    0 -> PickerType.MOVE_1
                    1 -> PickerType.MOVE_2
                    2 -> PickerType.MOVE_3
                    else -> PickerType.MOVE_4
                }
                SelectorFieldRow(
                    label = "技 ${slotIndex + 1}",
                    value = moveName,
                    onClick = { activePicker = pickerType },
                )
            }

            item {
                OutlinedTextField(
                    value = editor.memo,
                    onValueChange = onMemoChange,
                    label = { Text("調整メモ（任意）") },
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
                    Text("この内容で保存")
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    when (val picker = activePicker) {
        PickerType.POKEMON -> SearchablePickerDialog(
            title = "ポケモンを選択",
            items = catalog.pokemonList,
            itemKey = { it.pokemonId },
            itemTitle = { "${it.pokemonName}（H${it.baseHp} A${it.baseAtk} B${it.baseDef} C${it.baseSpa} D${it.baseSpd} S${it.baseSpe}）" },
            matchesQuery = { it, q -> containsNormalized(it.pokemonName, q) },
            onSelect = {
                onSelectPokemon(it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.NATURE -> SearchablePickerDialog(
            title = "性格を選択",
            items = catalog.natureList,
            itemKey = { it.natureId },
            itemTitle = {
                val mod = formatNatureModifier(MasterDataMapper.toNatureModifier(it))
                "${it.natureName}（$mod）"
            },
            matchesQuery = { it, q ->
                val mod = formatNatureModifier(MasterDataMapper.toNatureModifier(it))
                containsNormalized(it.natureName, q) || containsNormalized(mod, q)
            },
            onSelect = {
                onSelectNature(it.natureId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.ABILITY -> AbilityPickerDialog(
            selectedPokemon = selectedPokemon,
            allAbilities = catalog.abilityList,
            onSelect = {
                onSelectAbility(it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.ITEM -> SearchablePickerDialog(
            title = "持ち物を選択",
            items = catalog.itemList,
            itemKey = { it.itemId },
            itemTitle = { it.itemName },
            matchesQuery = { it, q -> containsNormalized(it.itemName, q) },
            allowClear = true,
            clearLabel = "持ち物なし",
            onClear = {
                onSelectItem(null)
                activePicker = null
            },
            onSelect = {
                onSelectItem(it.itemId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.MOVE_1, PickerType.MOVE_2, PickerType.MOVE_3, PickerType.MOVE_4 -> {
            val slotIndex = when (picker) {
                PickerType.MOVE_1 -> 0
                PickerType.MOVE_2 -> 1
                PickerType.MOVE_3 -> 2
                else -> 3
            }
            MovePickerDialog(
                slotNumber = slotIndex + 1,
                learnableMoves = learnableMoves,
                allMoves = catalog.moveList,
                onSelect = { moveId ->
                    onSelectMove(slotIndex, moveId)
                    activePicker = null
                },
                onDismiss = { activePicker = null },
            )
        }

        null -> Unit
    }
}

private data class StatRowMeta(
    val type: StatType,
    val label: String,
    val baseValue: Int?,
    val actualValue: Int?,
)

@Composable
private fun StatEditorCard(
    meta: StatRowMeta,
    iv: Int,
    ev: Int,
    natureModifier: NatureModifier,
    onUpdateIv: (Int) -> Unit,
    onUpdateEv: (Int) -> Unit,
) {
    val natureTag = when {
        natureModifier.up == natureModifier.down -> ""
        natureModifier.up == meta.type -> " ↑"
        natureModifier.down == meta.type -> " ↓"
        else -> ""
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${meta.label}$natureTag（種族値: ${meta.baseValue ?: "-"}）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "実数値: ${meta.actualValue ?: "-"}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "努力値: $ev",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                SmallStepButton("0") { onUpdateEv(0) }
                SmallStepButton("-4") { onUpdateEv(ev - 4) }
                SmallStepButton("+4") { onUpdateEv(ev + 4) }
                SmallStepButton("252") { onUpdateEv(252) }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "個体値: $iv",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                SmallStepButton("0") { onUpdateIv(0) }
                SmallStepButton("-1") { onUpdateIv(iv - 1) }
                SmallStepButton("+1") { onUpdateIv(iv + 1) }
                SmallStepButton("31") { onUpdateIv(31) }
            }
        }
    }
}

@Composable
private fun SmallStepButton(
    text: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.height(34.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SelectorFieldRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun <T> SearchablePickerDialog(
    title: String,
    items: List<T>,
    itemKey: (T) -> Any,
    itemTitle: (T) -> String,
    matchesQuery: (T, String) -> Boolean,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    allowClear: Boolean = false,
    clearLabel: String = "選択解除",
    onClear: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, items) {
        if (query.isBlank()) items else items.filter { matchesQuery(it, query.trim()) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("検索（ひらがな可）...") },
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp),
                ) {
                    if (allowClear && onClear != null) {
                        item(key = "__clear__") {
                            Text(
                                text = clearLabel,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onClear)
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "__empty__") {
                            Text(
                                text = "該当する項目がありません",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(filtered, key = itemKey) { item ->
                            Text(
                                text = itemTitle(item),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(item) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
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

@Composable
private fun AbilityPickerDialog(
    selectedPokemon: PokemonEntity?,
    allAbilities: List<AbilityEntity>,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val pokemonAbilityIds = remember(selectedPokemon) {
        listOfNotNull(
            selectedPokemon?.ability1Id,
            selectedPokemon?.ability2Id,
            selectedPokemon?.ability3Id,
        ).distinct()
    }
    var showAll by remember(pokemonAbilityIds) { mutableStateOf(pokemonAbilityIds.isEmpty()) }
    var query by remember { mutableStateOf("") }

    val baseList = remember(showAll, pokemonAbilityIds, allAbilities) {
        if (showAll) {
            allAbilities
        } else {
            val map = allAbilities.associateBy { it.abilityId }
            pokemonAbilityIds.mapNotNull { map[it] }
        }
    }
    val filtered = remember(query, baseList) {
        if (query.isBlank()) baseList else baseList.filter { containsNormalized(it.abilityName, query.trim()) }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "特性を選択",
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (pokemonAbilityIds.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("全特性から選ぶ", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = showAll, onCheckedChange = { showAll = it })
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("特性名で検索（ひらがな可）...") },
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp),
                ) {
                    item(key = "__clear__") {
                        Text(
                            text = "未選択にする",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(null) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                    items(filtered, key = { it.abilityId }) { ability ->
                        Text(
                            text = ability.abilityName,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(ability.abilityId) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("閉じる") }
                }
            }
        }
    }
}

@Composable
private fun MovePickerDialog(
    slotNumber: Int,
    learnableMoves: List<MoveSummary>,
    allMoves: List<MoveEntity>,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var showAll by remember(learnableMoves) { mutableStateOf(learnableMoves.isEmpty()) }
    var query by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "技 $slotNumber を選択",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (learnableMoves.isEmpty()) "全技表示（習得技未登録）" else "全技から選ぶ",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = showAll,
                        onCheckedChange = { showAll = it },
                        enabled = learnableMoves.isNotEmpty(),
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("技名で検索（ひらがな可）...") },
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp),
                ) {
                    item(key = "__clear__") {
                        Text(
                            text = "技を外す",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(null) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                    if (!showAll) {
                        val filtered = if (query.isBlank()) {
                            learnableMoves
                        } else {
                            learnableMoves.filter { containsNormalized(it.moveName, query.trim()) }
                        }
                        items(filtered, key = { it.moveId }) { move ->
                            val powerText = move.power?.toString() ?: "-"
                            Text(
                                text = "${move.moveName}（${move.typeName} / ${move.category} / 威力$powerText）",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(move.moveId) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                    } else {
                        val filtered = if (query.isBlank()) {
                            allMoves
                        } else {
                            allMoves.filter { containsNormalized(it.moveName, query.trim()) }
                        }
                        items(filtered, key = { it.moveId }) { move ->
                            val powerText = move.power?.toString() ?: "-"
                            Text(
                                text = "${move.moveName}（${move.category} / 威力$powerText）",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(move.moveId) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("閉じる") }
                }
            }
        }
    }
}

private fun containsNormalized(target: String, query: String): Boolean {
    if (query.isBlank()) return true
    return toKatakanaLower(target).contains(toKatakanaLower(query))
}

private fun toKatakanaLower(text: String): String {
    val sb = StringBuilder(text.length)
    for (ch in text) {
        val converted = if (ch in 'ぁ'..'ゖ') (ch.code + 0x60).toChar() else ch.lowercaseChar()
        sb.append(converted)
    }
    return sb.toString()
}

private fun formatNatureModifier(modifier: NatureModifier): String {
    if (modifier.up == null || modifier.down == null || modifier.up == modifier.down) {
        return "無補正"
    }
    return "${statShortLabel(modifier.up)}↑ ${statShortLabel(modifier.down)}↓"
}

private fun statShortLabel(stat: StatType): String = when (stat) {
    StatType.HP -> "H"
    StatType.ATTACK -> "A"
    StatType.DEFENSE -> "B"
    StatType.SP_ATTACK -> "C"
    StatType.SP_DEFENSE -> "D"
    StatType.SPEED -> "S"
}