package com.example.pokemonchampionsbattlesupport.ui.userpokemon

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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.ui.common.ItemIcon
import com.example.pokemonchampionsbattlesupport.ui.common.MegaStoneHelper
import com.example.pokemonchampionsbattlesupport.ui.common.MoveCornerTagCard
import com.example.pokemonchampionsbattlesupport.ui.common.MoveSlotCard
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeBadgeImage
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeFilterBar
import com.example.pokemonchampionsbattlesupport.ui.common.containsNormalizedJapanese
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import com.example.pokemonchampionsbattlesupport.ui.common.matchesTypeFilter
import com.example.pokemonchampionsbattlesupport.ui.common.pokemonTypeColorById
import com.example.pokemonchampionsbattlesupport.ui.common.pokemonTypeColorByName
import com.example.pokemonchampionsbattlesupport.ui.common.toggleTypeFilterSelection
import kotlin.math.roundToInt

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
            pokemonMap = remember(uiState.catalog.pokemonList) {
                uiState.catalog.pokemonList.associateBy { it.pokemonId }
            },
            showActualStats = uiState.showActualStatsInCard,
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
            selectedMetaPrior = uiState.selectedMetaPrior,
            onBackClick = viewModel::closeEditor,
            onSaveClick = viewModel::saveCurrent,
            onSelectPokemon = viewModel::selectPokemon,
            onNicknameChange = viewModel::updateNickname,
            onSelectNature = viewModel::selectNature,
            onSelectAbility = viewModel::selectAbility,
            onSelectItem = viewModel::selectItem,
            onSelectMove = viewModel::selectMove,
            onUpdateStatPoint = viewModel::updateStatPoint,
            onAdjustStatPoint = viewModel::adjustStatPoint,
            onResetAllStatPoints = viewModel::resetAllStatPoints,
            onMemoChange = viewModel::updateMemo,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserPokemonListContent(
    items: List<UserPokemonListItem>,
    pokemonMap: Map<Int, PokemonEntity>,
    showActualStats: Boolean,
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
                        masterPokemon = pokemonMap[item.displayPokemonId] ?: pokemonMap[item.entity.pokemonId],
                        showActualStats = showActualStats,
                        onEdit = { onEditClick(item) },
                        onDelete = { pendingDelete = item },
                    )
                }
                item { Spacer(modifier = Modifier.height(72.dp)) }
            }
        }
    }

    pendingDelete?.let { target ->
        val formattedName = formatPokemonDisplayName(target.pokemonName)
        val label = target.entity.nickname.ifBlank { formattedName }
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
    masterPokemon: PokemonEntity?,
    showActualStats: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val formattedName = formatPokemonDisplayName(item.pokemonName)
    val displayTitle = item.entity.nickname.ifBlank { formattedName }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(54.dp)) {
                    PokemonIcon(
                        pokemonId = item.displayPokemonId,
                        pokemonName = formattedName,
                        type1Id = masterPokemon?.type1Id,
                        size = 50.dp,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                    if (item.entity.itemId != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            ItemIcon(
                                itemId = item.entity.itemId,
                                size = 18.dp,
                                contentDescription = item.itemName,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = listOfNotNull(item.natureName, item.abilityName).joinToString(" / "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val statsLine = if (showActualStats) {
                        item.actualStats?.let { s ->
                            "実数値: H${s.hp}-A${s.attack}-B${s.defense}-C${s.spAttack}-D${s.spDefense}-S${s.speed}"
                        } ?: "実数値: —"
                    } else {
                        val p = item.statPoints
                        "能力Pt: H${p.hp}-A${p.attack}-B${p.defense}-C${p.spAttack}-D${p.spDefense}-S${p.speed}"
                    }
                    Text(
                        text = statsLine,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val m1 = item.moveNames.getOrNull(0) ?: "—"
            val m2 = item.moveNames.getOrNull(1) ?: "—"
            val m3 = item.moveNames.getOrNull(2) ?: "—"
            val m4 = item.moveNames.getOrNull(3) ?: "—"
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
                horizontalArrangement = Arrangement.End,
            ) {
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

private data class ResolvedMegaStoneOption(
    val item: ItemEntity,
    val megaPokemon: PokemonEntity,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserPokemonEditorContent(
    editor: UserPokemonEditorState,
    catalog: MasterCatalog,
    learnableMoves: List<MoveSummary>,
    selectedMetaPrior: PokemonMetaPrior?,
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onSelectPokemon: (PokemonEntity) -> Unit,
    onNicknameChange: (String) -> Unit,
    onSelectNature: (Int) -> Unit,
    onSelectAbility: (Int?) -> Unit,
    onSelectItem: (Int?) -> Unit,
    onSelectMove: (Int, Int?) -> Unit,
    onUpdateStatPoint: (StatType, Int) -> Unit,
    onAdjustStatPoint: (StatType, Int) -> Unit,
    onResetAllStatPoints: () -> Unit,
    onMemoChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activePicker by remember { mutableStateOf<PickerType?>(null) }

    val pokemonMap = remember(catalog.pokemonList) {
        catalog.pokemonList.associateBy { it.pokemonId }
    }
    val selectedPokemon = remember(editor.pokemonId, pokemonMap) {
        editor.pokemonId?.let { pokemonMap[it] }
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
    val resolvedMegaForm = remember(selectedPokemon, selectedItem, catalog, pokemonMap) {
        UserPokemonViewModel.resolveMegaFormEntity(
            basePokemon = selectedPokemon,
            itemId = selectedItem?.itemId,
            itemName = selectedItem?.itemName,
            catalog = catalog,
            pokemonMap = pokemonMap,
        )
    }
    val displayPokemonId = resolvedMegaForm?.pokemonId ?: selectedPokemon?.pokemonId
    val displayType1Id = resolvedMegaForm?.type1Id ?: selectedPokemon?.type1Id
    val displayType2Id = resolvedMegaForm?.type2Id ?: selectedPokemon?.type2Id
    val megaAbilityName = remember(resolvedMegaForm, catalog.abilityList) {
        resolvedMegaForm?.ability1Id?.let { id ->
            catalog.abilityList.find { it.abilityId == id }?.abilityName
        }
    }

    val moveMap = remember(catalog.moveList) {
        catalog.moveList.associateBy { it.moveId }
    }
    val natureModifier = remember(selectedNature) {
        MasterDataMapper.toNatureModifier(selectedNature)
    }
    val previewStats = remember(selectedPokemon, resolvedMegaForm, editor, selectedNature) {
        (resolvedMegaForm ?: selectedPokemon)?.let {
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
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activePicker = PickerType.POKEMON },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectedPokemon != null && displayPokemonId != null) {
                            PokemonIcon(
                                pokemonId = displayPokemonId,
                                pokemonName = formatPokemonDisplayName(selectedPokemon.pokemonName),
                                type1Id = displayType1Id,
                                size = 44.dp,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "ポケモン *",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = selectedPokemon?.pokemonName?.let(::formatPokemonDisplayName)
                                    ?: "タップして選択",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (resolvedMegaForm != null) {
                                val megaLabel = buildString {
                                    append("メガシンカ後: ")
                                    append(formatPokemonDisplayName(resolvedMegaForm.pokemonName))
                                    if (!megaAbilityName.isNullOrBlank()) {
                                        append("（特性: $megaAbilityName）")
                                    }
                                }
                                Text(
                                    text = megaLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        if (displayType1Id != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PokemonTypeBadgeImage(typeId = displayType1Id, height = 18.dp)
                                if (displayType2Id != null) {
                                    PokemonTypeBadgeImage(typeId = displayType2Id, height = 18.dp)
                                }
                            }
                        }
                    }
                }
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
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activePicker = PickerType.ITEM },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectedItem != null) {
                            ItemIcon(
                                itemId = selectedItem.itemId,
                                size = 28.dp,
                                contentDescription = selectedItem.itemName,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "持ち物",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = selectedItem?.itemName ?: "なし",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = if (resolvedMegaForm != null) {
                                "能力ポイント（メガ後実数値・Lv.${editor.level}）"
                            } else {
                                "能力ポイント（Lv.${editor.level}・個体値31固定）"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${editor.pointTotal} / ${StatSet.MAX_TOTAL_STAT_POINTS}（残り ${editor.pointRemaining}）",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (editor.pointTotal > StatSet.MAX_TOTAL_STAT_POINTS) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                    OutlinedButton(
                        onClick = onResetAllStatPoints,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text("リセット")
                    }
                }
            }

            val statRows = listOf(
                StatPointRowMeta(StatType.HP, "H", previewStats?.hp),
                StatPointRowMeta(StatType.ATTACK, "A", previewStats?.attack),
                StatPointRowMeta(StatType.DEFENSE, "B", previewStats?.defense),
                StatPointRowMeta(StatType.SP_ATTACK, "C", previewStats?.spAttack),
                StatPointRowMeta(StatType.SP_DEFENSE, "D", previewStats?.spDefense),
                StatPointRowMeta(StatType.SPEED, "S", previewStats?.speed),
            )

            items(statRows, key = { it.type.name }) { meta ->
                val currentPoint = editor.getStatPoint(meta.type)
                val maxForThisStat = (currentPoint + editor.pointRemaining)
                    .coerceAtMost(StatSet.MAX_STAT_POINTS)
                StatPointSliderRow(
                    meta = meta,
                    point = currentPoint,
                    maxAllowed = maxForThisStat,
                    natureModifier = natureModifier,
                    onPointChange = { onUpdateStatPoint(meta.type, it) },
                    onStep = { delta -> onAdjustStatPoint(meta.type, delta) },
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
                val move = moveId?.let { moveMap[it] }
                val pickerType = when (slotIndex) {
                    0 -> PickerType.MOVE_1
                    1 -> PickerType.MOVE_2
                    2 -> PickerType.MOVE_3
                    else -> PickerType.MOVE_4
                }
                MoveSlotCard(
                    slotLabel = "技 ${slotIndex + 1}",
                    moveName = move?.moveName ?: "未選択",
                    typeColor = move?.let { pokemonTypeColorById(it.typeId) },
                    category = move?.category,
                    detailText = move?.let {
                        val power = it.power?.toString() ?: "—"
                        val acc = it.accuracy?.toString() ?: "—"
                        "$power / $acc / ${it.pp}"
                    },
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
        PickerType.POKEMON -> PokemonMasterPickerDialog(
            catalog = catalog,
            onSelect = {
                onSelectPokemon(it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.NATURE -> NatureUsagePickerDialog(
            natures = catalog.natureList,
            metaPrior = selectedMetaPrior,
            onSelect = {
                onSelectNature(it.natureId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.ABILITY -> AbilityPickerDialog(
            selectedPokemon = selectedPokemon,
            allAbilities = catalog.abilityList,
            metaPrior = selectedMetaPrior,
            onSelect = {
                onSelectAbility(it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        PickerType.ITEM -> ItemUsagePickerDialog(
            selectedPokemon = selectedPokemon,
            catalog = catalog,
            metaPrior = selectedMetaPrior,
            onSelect = {
                onSelectItem(it)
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
            val otherSelectedMoveIds = (0..3)
                .filter { it != slotIndex }
                .mapNotNull { editor.getMoveId(it) }
                .toSet()
            MovePickerDialog(
                slotNumber = slotIndex + 1,
                learnableMoves = learnableMoves,
                allMoves = catalog.moveList,
                excludedMoveIds = otherSelectedMoveIds,
                metaPrior = selectedMetaPrior,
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

private data class StatPointRowMeta(
    val type: StatType,
    val shortLabel: String,
    val actualValue: Int?,
)

@Composable
private fun StatPointSliderRow(
    meta: StatPointRowMeta,
    point: Int,
    maxAllowed: Int,
    natureModifier: NatureModifier,
    onPointChange: (Int) -> Unit,
    onStep: (Int) -> Unit,
) {
    val natureSuffix = when {
        natureModifier.up == natureModifier.down -> ""
        natureModifier.up == meta.type -> "↑"
        natureModifier.down == meta.type -> "↓"
        else -> ""
    }
    val labelColor = when {
        natureModifier.up == natureModifier.down -> MaterialTheme.colorScheme.onSurface
        natureModifier.up == meta.type -> MaterialTheme.colorScheme.error
        natureModifier.down == meta.type -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${meta.shortLabel}$natureSuffix",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = labelColor,
                modifier = Modifier.width(26.dp),
            )
            Column(
                modifier = Modifier.width(42.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = meta.actualValue?.toString() ?: "-",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                )
                Text(
                    text = "+$point",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
            FilledTonalButton(
                onClick = { onStep(-1) },
                enabled = point > 0,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(32.dp),
            ) {
                Text("◁", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = point.toFloat(),
                onValueChange = { raw ->
                    val target = raw.roundToInt().coerceIn(0, maxAllowed)
                    if (target != point) onPointChange(target)
                },
                valueRange = 0f..StatSet.MAX_STAT_POINTS.toFloat(),
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = { onStep(1) },
                enabled = point < maxAllowed,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(32.dp),
            ) {
                Text("▷", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PokemonMasterPickerDialog(
    catalog: MasterCatalog,
    onSelect: (PokemonEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedTypeIds by remember { mutableStateOf(emptyList<Int>()) }

    // 育成画面ではDBの mega_evolutions 登録個体を含む全メガシンカ姿を直接選択不可にする
    val selectableList = remember(catalog) {
        catalog.pokemonList.filterNot { UserPokemonViewModel.isMegaFormPokemon(it, catalog) }
    }

    val filtered = remember(query, selectedTypeIds, selectableList) {
        val q = query.trim()
        selectableList.filter { p ->
            val typeOk = matchesTypeFilter(p.type1Id, p.type2Id, selectedTypeIds)
            val queryOk = q.isEmpty() ||
                    containsNormalizedJapanese(p.pokemonName, q) ||
                    containsNormalizedJapanese(formatPokemonDisplayName(p.pokemonName), q)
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
                    text = "ポケモンを選択 (${filtered.size})",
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
                    if (filtered.isEmpty()) {
                        item(key = "__empty__") {
                            Text(
                                text = "条件に一致するポケモンがいません",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(filtered, key = { it.pokemonId }) { pokemon ->
                            val formatted = formatPokemonDisplayName(pokemon.pokemonName)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(pokemon) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PokemonIcon(
                                    pokemonId = pokemon.pokemonId,
                                    pokemonName = formatted,
                                    type1Id = pokemon.type1Id,
                                    size = 38.dp,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = formatted,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            PokemonTypeBadgeImage(typeId = pokemon.type1Id, height = 15.dp)
                                            if (pokemon.type2Id != null) {
                                                PokemonTypeBadgeImage(typeId = pokemon.type2Id, height = 15.dp)
                                            }
                                        }
                                    }
                                    Text(
                                        text = "H${pokemon.baseHp} A${pokemon.baseAtk} B${pokemon.baseDef} C${pokemon.baseSpa} D${pokemon.baseSpd} S${pokemon.baseSpe}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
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
private fun NatureUsagePickerDialog(
    natures: List<NatureEntity>,
    metaPrior: PokemonMetaPrior?,
    onSelect: (NatureEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }

    val natureRateMap = remember(metaPrior, natures) {
        when {
            metaPrior == null -> emptyMap()
            metaPrior.natureRates.isNotEmpty() -> metaPrior.natureRates
            metaPrior.topNatures.isNotEmpty() ->
                metaPrior.topNatures.withIndex().associate { (idx, name) ->
                    name to (100.0 - idx).coerceAtLeast(1.0)
                }
            metaPrior.spreads.isEmpty() -> emptyMap()
            else -> {
                val acc = mutableMapOf<String, Double>()
                metaPrior.spreads.forEach { spread ->
                    val matched = natures.firstOrNull { spread.label.contains(it.natureName) }
                    if (matched != null) {
                        acc[matched.natureName] = (acc[matched.natureName] ?: 0.0) + spread.usageRate
                    }
                }
                acc
            }
        }
    }

    val sorted = remember(natures, natureRateMap) {
        if (natureRateMap.isEmpty()) {
            natures
        } else {
            val ranked = natures
                .filter { (natureRateMap[it.natureName] ?: 0.0) > 0.0 }
                .sortedByDescending { natureRateMap[it.natureName] ?: 0.0 }
            val others = natures.filter { (natureRateMap[it.natureName] ?: 0.0) <= 0.0 }
            ranked + others
        }
    }

    val filtered = remember(query, sorted) {
        if (query.isBlank()) {
            sorted
        } else {
            val q = query.trim()
            sorted.filter {
                val mod = formatNatureModifier(MasterDataMapper.toNatureModifier(it))
                containsNormalizedJapanese(it.natureName, q) || containsNormalizedJapanese(mod, q)
            }
        }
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
                Text(text = "性格を選択", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("性格名で検索（ひらがな可）...") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            TextButton(onClick = { query = "" }) { Text("×") }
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
                    items(filtered, key = { it.natureId }) { nature ->
                        val mod = formatNatureModifier(MasterDataMapper.toNatureModifier(nature))
                        val rate = natureRateMap[nature.natureName]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(nature) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${nature.natureName}（$mod）",
                                modifier = Modifier.weight(1f),
                            )
                            if (rate != null && rate > 0.0) {
                                Text(
                                    text = String.format("%.1f%%", rate),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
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

private sealed interface UnifiedItemEntry {
    val key: String
    val displayName: String
    val iconItemId: Int?
    val usageRate: Double?

    data class MegaStoneUnified(
        override val displayName: String,
        override val iconItemId: Int?,
        override val usageRate: Double?,
        val subLabel: String,
    ) : UnifiedItemEntry {
        override val key: String = "__mega_stone_unified__"
    }

    data class RegularItem(
        val item: ItemEntity,
        override val usageRate: Double?,
    ) : UnifiedItemEntry {
        override val key: String = "item_${item.itemId}"
        override val displayName: String = item.itemName
        override val iconItemId: Int = item.itemId
    }
}

@Composable
private fun ItemUsagePickerDialog(
    selectedPokemon: PokemonEntity?,
    catalog: MasterCatalog,
    metaPrior: PokemonMetaPrior?,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var showMultiMegaChooser by remember { mutableStateOf(false) }

    val megaOptions = remember(selectedPokemon, catalog) {
        if (selectedPokemon == null) {
            emptyList()
        } else {
            val itemMap = catalog.itemList.associateBy { it.itemId }
            val pokemonMap = catalog.pokemonList.associateBy { it.pokemonId }
            val dbOptions = catalog.megaForms
                .filter { it.basePokemonId == selectedPokemon.pokemonId }
                .mapNotNull { spec ->
                    val item = spec.megaStoneItemId?.let { itemMap[it] } ?: return@mapNotNull null
                    val megaPk = pokemonMap[spec.formPokemonId] ?: spec.applyTo(selectedPokemon)
                    ResolvedMegaStoneOption(item = item, megaPokemon = megaPk)
                }
                .distinctBy { it.item.itemId }
            if (dbOptions.isNotEmpty()) {
                dbOptions
            } else {
                MegaStoneHelper.findMegaStoneOptionsForPokemon(
                    basePokemon = selectedPokemon,
                    items = catalog.itemList,
                    pokemonList = catalog.pokemonList,
                ).map { ResolvedMegaStoneOption(item = it.item, megaPokemon = it.megaPokemon) }
            }
        }
    }
    val fallbackMegaStone = remember(catalog.itemList) {
        MegaStoneHelper.findFallbackMegaStone(catalog.itemList)
    }

    // すべてのメガストーンを「メガストーン」1枠に統合し、使用率順に並べる
    val entries = remember(catalog, metaPrior, megaOptions, fallbackMegaStone) {
        val regularItems = catalog.itemList.filterNot {
            it.itemId in catalog.megaStoneItemIds || MegaStoneHelper.isMegaStoneItem(it)
        }
        val megaIconId = megaOptions.firstOrNull()?.item?.itemId ?: fallbackMegaStone?.itemId
        val megaSubLabel = when {
            megaOptions.size >= 2 -> megaOptions.joinToString(" / ") { it.item.itemName }
            megaOptions.size == 1 -> "自動変換: ${megaOptions.first().item.itemName}"
            else -> "非対応のため ${MegaStoneHelper.FALLBACK_MEGA_STONE_NAME} を付与"
        }

        val megaStoneNames = megaOptions.map { it.item.itemName }.toSet()
        val megaBestRank = metaPrior?.topItems
            ?.withIndex()
            ?.firstOrNull { it.value in megaStoneNames || MegaStoneHelper.isMegaStoneName(it.value) }
            ?.index
        val megaTotalRate = metaPrior?.itemRates
            ?.filterKeys { it in megaStoneNames || MegaStoneHelper.isMegaStoneName(it) }
            ?.values
            ?.sum()
            ?.takeIf { it > 0.0 }

        val unifiedMegaEntry = if (fallbackMegaStone != null || megaOptions.isNotEmpty()) {
            UnifiedItemEntry.MegaStoneUnified(
                displayName = MegaStoneHelper.UNIFIED_MEGA_STONE_LABEL,
                iconItemId = megaIconId,
                usageRate = megaTotalRate,
                subLabel = megaSubLabel,
            )
        } else {
            null
        }

        val rankMap = metaPrior?.topItems?.withIndex()?.associate { it.value to it.index }.orEmpty()
        val regularEntries = regularItems.map { item ->
            UnifiedItemEntry.RegularItem(
                item = item,
                usageRate = metaPrior?.itemRates?.get(item.itemName),
            )
        }

        if (rankMap.isEmpty()) {
            listOfNotNull(unifiedMegaEntry) + regularEntries
        } else {
            val rankedPairs = mutableListOf<Pair<Int, UnifiedItemEntry>>()
            val unranked = mutableListOf<UnifiedItemEntry>()

            if (unifiedMegaEntry != null) {
                if (megaBestRank != null) {
                    rankedPairs.add(megaBestRank to unifiedMegaEntry)
                } else {
                    unranked.add(unifiedMegaEntry)
                }
            }
            regularEntries.forEach { entry ->
                val rank = rankMap[entry.item.itemName]
                if (rank != null) {
                    rankedPairs.add(rank to entry)
                } else {
                    unranked.add(entry)
                }
            }
            rankedPairs.sortedBy { it.first }.map { it.second } + unranked
        }
    }

    val filtered = remember(query, entries) {
        if (query.isBlank()) {
            entries
        } else {
            val q = query.trim()
            entries.filter { entry ->
                when (entry) {
                    is UnifiedItemEntry.MegaStoneUnified ->
                        containsNormalizedJapanese(entry.displayName, q) ||
                                containsNormalizedJapanese(entry.subLabel, q) ||
                                containsNormalizedJapanese("ナイト", q)
                    is UnifiedItemEntry.RegularItem ->
                        containsNormalizedJapanese(entry.displayName, q)
                }
            }
        }
    }

    if (showMultiMegaChooser && megaOptions.size >= 2) {
        MultiMegaStoneChooserDialog(
            options = megaOptions,
            onSelectOption = { option ->
                showMultiMegaChooser = false
                onSelect(option.item.itemId)
            },
            onDismiss = { showMultiMegaChooser = false },
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(text = "持ち物を選択", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("道具名で検索（ひらがな可）...") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            TextButton(onClick = { query = "" }) { Text("×") }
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
                            text = "持ち物なし",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(null) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                    items(filtered, key = { it.key }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when (entry) {
                                        is UnifiedItemEntry.MegaStoneUnified -> {
                                            when {
                                                megaOptions.size >= 2 -> showMultiMegaChooser = true
                                                megaOptions.size == 1 -> onSelect(megaOptions.first().item.itemId)
                                                else -> onSelect(fallbackMegaStone?.itemId)
                                            }
                                        }
                                        is UnifiedItemEntry.RegularItem -> onSelect(entry.item.itemId)
                                    }
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ItemIcon(
                                itemId = entry.iconItemId,
                                size = 26.dp,
                                contentDescription = entry.displayName,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (entry is UnifiedItemEntry.MegaStoneUnified) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry is UnifiedItemEntry.MegaStoneUnified) {
                                    Text(
                                        text = entry.subLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            val rate = entry.usageRate
                            if (rate != null) {
                                Text(
                                    text = String.format("%.1f%%", rate),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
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
private fun MultiMegaStoneChooserDialog(
    options: List<ResolvedMegaStoneOption>,
    onSelectOption: (ResolvedMegaStoneOption) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("メガシンカ先を選択") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { option ->
                    val megaDisplayName = formatPokemonDisplayName(option.megaPokemon.pokemonName)
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectOption(option) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PokemonIcon(
                                pokemonId = option.megaPokemon.pokemonId,
                                pokemonName = megaDisplayName,
                                type1Id = option.megaPokemon.type1Id,
                                size = 44.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = megaDisplayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    ItemIcon(itemId = option.item.itemId, size = 16.dp)
                                    Text(
                                        text = option.item.itemName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        },
    )
}

@Composable
private fun AbilityPickerDialog(
    selectedPokemon: PokemonEntity?,
    allAbilities: List<AbilityEntity>,
    metaPrior: PokemonMetaPrior?,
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

    val baseList = remember(showAll, pokemonAbilityIds, allAbilities, metaPrior) {
        val rawList = if (showAll) {
            allAbilities
        } else {
            val map = allAbilities.associateBy { it.abilityId }
            pokemonAbilityIds.mapNotNull { map[it] }
        }
        if (metaPrior == null || metaPrior.topAbilities.isEmpty()) {
            rawList
        } else {
            val rankIndex = metaPrior.topAbilities.withIndex().associate { it.value to it.index }
            val ranked = rawList
                .filter { it.abilityName in rankIndex }
                .sortedBy { rankIndex[it.abilityName] ?: Int.MAX_VALUE }
            val others = rawList.filter { it.abilityName !in rankIndex }
            ranked + others
        }
    }
    val filtered = remember(query, baseList) {
        if (query.isBlank()) baseList else baseList.filter { containsNormalizedJapanese(it.abilityName, query.trim()) }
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
                        val rate = metaPrior?.abilityRates?.get(ability.abilityName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(ability.abilityId) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = ability.abilityName,
                                modifier = Modifier.weight(1f),
                            )
                            if (rate != null) {
                                Text(
                                    text = String.format("%.1f%%", rate),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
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
    excludedMoveIds: Set<Int> = emptySet(),
    metaPrior: PokemonMetaPrior?,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var showAll by remember(learnableMoves) { mutableStateOf(learnableMoves.isEmpty()) }
    var query by remember { mutableStateOf("") }

    val moveRankIndex = remember(metaPrior) {
        metaPrior?.topMoves?.withIndex()?.associate { it.value to it.index }.orEmpty()
    }

    val sortedLearnable = remember(learnableMoves, excludedMoveIds, moveRankIndex) {
        val available = learnableMoves.filter { it.moveId !in excludedMoveIds }
        if (moveRankIndex.isEmpty()) {
            available
        } else {
            val ranked = available
                .filter { it.moveName in moveRankIndex }
                .sortedBy { moveRankIndex[it.moveName] ?: Int.MAX_VALUE }
            val others = available.filter { it.moveName !in moveRankIndex }
            ranked + others
        }
    }

    val sortedAll = remember(allMoves, excludedMoveIds, moveRankIndex) {
        val available = allMoves.filter { it.moveId !in excludedMoveIds }
        if (moveRankIndex.isEmpty()) {
            available
        } else {
            val ranked = available
                .filter { it.moveName in moveRankIndex }
                .sortedBy { moveRankIndex[it.moveName] ?: Int.MAX_VALUE }
            val others = available.filter { it.moveName !in moveRankIndex }
            ranked + others
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp),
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
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "__clear__") {
                        Text(
                            text = "技を外す",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(null) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                    if (!showAll) {
                        val filtered = if (query.isBlank()) {
                            sortedLearnable
                        } else {
                            sortedLearnable.filter { containsNormalizedJapanese(it.moveName, query.trim()) }
                        }
                        items(filtered, key = { it.moveId }) { move ->
                            val rateText = metaPrior?.moveRates?.get(move.moveName)
                                ?.let { "採用率 ${String.format("%.1f%%", it)}" }
                                .orEmpty()
                            MoveCornerTagCard(
                                moveName = move.moveName,
                                typeColor = pokemonTypeColorByName(move.typeName),
                                category = move.category,
                                power = move.power,
                                accuracy = move.accuracy,
                                pp = move.pp,
                                supportingText = rateText,
                                onClick = { onSelect(move.moveId) },
                            )
                        }
                    } else {
                        val filtered = if (query.isBlank()) {
                            sortedAll
                        } else {
                            sortedAll.filter { containsNormalizedJapanese(it.moveName, query.trim()) }
                        }
                        items(filtered, key = { it.moveId }) { move ->
                            val rateText = metaPrior?.moveRates?.get(move.moveName)
                                ?.let { "採用率 ${String.format("%.1f%%", it)}" }
                                .orEmpty()
                            MoveCornerTagCard(
                                moveName = move.moveName,
                                typeColor = pokemonTypeColorById(move.typeId),
                                category = move.category,
                                power = move.power,
                                accuracy = move.accuracy,
                                pp = move.pp,
                                supportingText = rateText,
                                onClick = { onSelect(move.moveId) },
                            )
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