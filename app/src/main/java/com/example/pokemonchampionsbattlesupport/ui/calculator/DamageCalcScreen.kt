package com.example.pokemonchampionsbattlesupport.ui.calculator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeBadgeImage
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeFilterBar
import com.example.pokemonchampionsbattlesupport.ui.common.containsNormalizedJapanese
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import com.example.pokemonchampionsbattlesupport.ui.common.matchesTypeFilter
import com.example.pokemonchampionsbattlesupport.ui.common.toggleTypeFilterSelection

private enum class CalcPicker {
    ATTACKER_POKEMON,
    DEFENDER_POKEMON,
    ATTACKER_NATURE,
    DEFENDER_NATURE,
    MOVE,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DamageCalcScreen(
    modifier: Modifier = Modifier,
    viewModel: DamageCalcViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var activePicker by remember { mutableStateOf<CalcPicker?>(null) }

    val pokemonMap = remember(uiState.pokemonList) {
        uiState.pokemonList.associateBy { it.pokemonId }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("ダメージ計算") },
                actions = {
                    TextButton(onClick = viewModel::swapCombatants) {
                        Text("⇅ 攻守入替", fontWeight = FontWeight.Bold)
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
                DamageResultBanner(uiState = uiState)
            }

            item {
                CombatantCard(
                    title = "攻撃側",
                    isAttacker = true,
                    config = uiState.input.attacker,
                    resolved = uiState.resolvedAttacker,
                    onPickPokemon = { activePicker = CalcPicker.ATTACKER_POKEMON },
                    onPickNature = { activePicker = CalcPicker.ATTACKER_NATURE },
                    onSelectPreset = { viewModel.selectEvPreset(true, it) },
                    onRankDelta = { delta -> viewModel.updateRank(true, true, delta) },
                    onSpeedDelta = { delta -> viewModel.updateSpeedRank(true, delta) },
                    onToggleBurn = { viewModel.toggleBurned(true) },
                )
            }

            item {
                MoveAndModifierCard(
                    uiState = uiState,
                    onPickMove = { activePicker = CalcPicker.MOVE },
                    onQuickSelectMove = viewModel::selectMove,
                    onToggleCritical = viewModel::toggleCritical,
                    onToggleWall = viewModel::toggleWall,
                    onSelectMultiplier = viewModel::setExtraMultiplier,
                )
            }

            item {
                CombatantCard(
                    title = "防御側",
                    isAttacker = false,
                    config = uiState.input.defender,
                    resolved = uiState.resolvedDefender,
                    onPickPokemon = { activePicker = CalcPicker.DEFENDER_POKEMON },
                    onPickNature = { activePicker = CalcPicker.DEFENDER_NATURE },
                    onSelectPreset = { viewModel.selectEvPreset(false, it) },
                    onRankDelta = { delta -> viewModel.updateRank(false, false, delta) },
                    onSpeedDelta = { delta -> viewModel.updateSpeedRank(false, delta) },
                    onToggleBurn = null,
                )
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    when (activePicker) {
        CalcPicker.ATTACKER_POKEMON -> CombatantPickerDialog(
            title = "攻撃側のポケモンを選択",
            userPokemonList = uiState.userPokemonList,
            pokemonList = uiState.pokemonList,
            pokemonMap = pokemonMap,
            onSelectUserPokemon = {
                viewModel.selectUserPokemon(true, it)
                activePicker = null
            },
            onSelectMasterPokemon = {
                viewModel.selectMasterPokemon(true, it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        CalcPicker.DEFENDER_POKEMON -> CombatantPickerDialog(
            title = "防御側のポケモンを選択",
            userPokemonList = uiState.userPokemonList,
            pokemonList = uiState.pokemonList,
            pokemonMap = pokemonMap,
            onSelectUserPokemon = {
                viewModel.selectUserPokemon(false, it)
                activePicker = null
            },
            onSelectMasterPokemon = {
                viewModel.selectMasterPokemon(false, it)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        CalcPicker.ATTACKER_NATURE -> NaturePickerDialog(
            natures = uiState.natureList,
            onSelect = {
                viewModel.selectNature(true, it.natureId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        CalcPicker.DEFENDER_NATURE -> NaturePickerDialog(
            natures = uiState.natureList,
            onSelect = {
                viewModel.selectNature(false, it.natureId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        CalcPicker.MOVE -> MoveSelectDialog(
            moves = uiState.moveList,
            registeredMoveIds = uiState.resolvedAttacker?.registeredMoveIds.orEmpty(),
            onSelect = {
                viewModel.selectMove(it.moveId)
                activePicker = null
            },
            onDismiss = { activePicker = null },
        )

        null -> Unit
    }
}

@Composable
private fun DamageResultBanner(uiState: DamageCalcUiState) {
    val result = uiState.damageResult
    val eval = uiState.koEvaluation
    val defender = uiState.resolvedDefender
    val attacker = uiState.resolvedAttacker

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (result == null || eval == null || defender == null) {
                Text(
                    text = "攻撃側・技・防御側を選択するとダメージを計算します",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = eval.summaryText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "相性 ×${formatMultiplier(uiState.typeEffectiveness)}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Text(
                    text = "ダメージ: ${result.minDamage} 〜 ${result.maxDamage}（${"%.1f".format(result.minPercentage)}% 〜 ${"%.1f".format(result.maxPercentage)}%）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )

                val maxHp = defender.participant.actualStats.hp.coerceAtLeast(1)
                val remainingRatio = ((maxHp - result.maxDamage).coerceAtLeast(0).toFloat() / maxHp.toFloat())
                LinearProgressIndicator(
                    progress = { remainingRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                )

                Text(
                    text = eval.detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (attacker != null) {
                    val speedRelation = when {
                        attacker.effectiveSpeed > defender.effectiveSpeed -> "攻撃側が先制"
                        attacker.effectiveSpeed < defender.effectiveSpeed -> "防御側が先制"
                        else -> "同速"
                    }
                    Text(
                        text = "素早さ比較: 攻 ${attacker.effectiveSpeed} vs 防 ${defender.effectiveSpeed}（$speedRelation）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }

                Text(
                    text = "乱数16段階: ${result.rolls.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CombatantCard(
    title: String,
    isAttacker: Boolean,
    config: CombatantConfig,
    resolved: ResolvedCombatant?,
    onPickPokemon: () -> Unit,
    onPickNature: () -> Unit,
    onSelectPreset: (EvPreset) -> Unit,
    onRankDelta: (Int) -> Unit,
    onSpeedDelta: (Int) -> Unit,
    onToggleBurn: (() -> Unit)?,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(onClick = onPickPokemon) {
                    Text(if (resolved == null) "ポケモン選択" else "変更")
                }
            }

            if (resolved == null) {
                Text(
                    text = "未選択（右上のボタンから育成個体または図鑑を選択）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = formatPokemonDisplayName(resolved.label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )

                val s = resolved.participant.actualStats
                Text(
                    text = "実数値: H${s.hp} A${s.attack} B${s.defense} C${s.spAttack} D${s.spDefense} S${s.speed}",
                    style = MaterialTheme.typography.bodyMedium,
                )

                val extraInfo = listOfNotNull(
                    resolved.natureName,
                    resolved.abilityName?.let { "特性:$it" },
                    resolved.itemName?.let { "持ち物:$it" },
                ).joinToString(" / ")
                Text(
                    text = extraInfo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (config.userPokemonId == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("性格: ${resolved.natureName}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onPickNature) {
                            Text("性格変更")
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        EvPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = config.evPreset == preset,
                                onClick = { onSelectPreset(preset) },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                }

                HorizontalDivider()

                val mainRankLabel = if (isAttacker) {
                    "攻撃/特攻ランク: ${formatRank(config.attackRank)}"
                } else {
                    "防御/特防ランク: ${formatRank(config.defenseRank)}"
                }
                val mainRankValue = if (isAttacker) config.attackRank else config.defenseRank

                RankControlRow(
                    label = mainRankLabel,
                    onMinus = { onRankDelta(-1) },
                    onReset = { onRankDelta(-mainRankValue) },
                    onPlus = { onRankDelta(1) },
                )

                RankControlRow(
                    label = "素早さランク: ${formatRank(config.speedRank)}",
                    onMinus = { onSpeedDelta(-1) },
                    onReset = { onSpeedDelta(-config.speedRank) },
                    onPlus = { onSpeedDelta(1) },
                )

                if (onToggleBurn != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("やけど状態（物理半減）", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = config.isBurned, onCheckedChange = { onToggleBurn() })
                    }
                }
            }
        }
    }
}

@Composable
private fun RankControlRow(
    label: String,
    onMinus: () -> Unit,
    onReset: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(
            onClick = onMinus,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            modifier = Modifier.height(32.dp),
        ) { Text("-1") }
        FilledTonalButton(
            onClick = onReset,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            modifier = Modifier.height(32.dp),
        ) { Text("0") }
        FilledTonalButton(
            onClick = onPlus,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            modifier = Modifier.height(32.dp),
        ) { Text("+1") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoveAndModifierCard(
    uiState: DamageCalcUiState,
    onPickMove: () -> Unit,
    onQuickSelectMove: (Int) -> Unit,
    onToggleCritical: () -> Unit,
    onToggleWall: () -> Unit,
    onSelectMultiplier: (Double) -> Unit,
) {
    val selectedMove = uiState.selectedMove
    val registeredIds = uiState.resolvedAttacker?.registeredMoveIds.orEmpty()
    val moveMap = remember(uiState.moveList) { uiState.moveList.associateBy { it.moveId } }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "使用技・補正",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(onClick = onPickMove) {
                    Text(if (selectedMove == null) "技を選択" else "技を変更")
                }
            }

            if (selectedMove == null) {
                Text(
                    text = "使用する技を選択してください",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val powerText = selectedMove.power?.toString() ?: "-"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PokemonTypeBadgeImage(typeId = selectedMove.typeId, height = 18.dp)
                    Text(
                        text = "${selectedMove.moveName}（${selectedMove.category} / 威力 $powerText）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (registeredIds.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    registeredIds.forEach { id ->
                        val move = moveMap[id] ?: return@forEach
                        FilterChip(
                            selected = uiState.input.moveId == id,
                            onClick = { onQuickSelectMove(id) },
                            label = { Text(move.moveName) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = uiState.input.isCritical,
                    onClick = onToggleCritical,
                    label = { Text("急所 (×1.5)") },
                )
                FilterChip(
                    selected = uiState.input.hasReflectOrLightScreen,
                    onClick = onToggleWall,
                    label = { Text("壁あり (×0.5)") },
                )
            }

            Text(
                text = "特性・持ち物・フィールド等の追加倍率",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val multiplierOptions = listOf(
                0.5 to "×0.5",
                1.0 to "×1.0",
                1.1 to "×1.1",
                1.2 to "×1.2",
                1.3 to "×1.3 (珠)",
                1.5 to "×1.5 (鉢巻/眼鏡)",
                2.0 to "×2.0",
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                multiplierOptions.forEach { (value, label) ->
                    FilterChip(
                        selected = uiState.input.extraMultiplier == value,
                        onClick = { onSelectMultiplier(value) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CombatantPickerDialog(
    title: String,
    userPokemonList: List<UserPokemonEntity>,
    pokemonList: List<PokemonEntity>,
    pokemonMap: Map<Int, PokemonEntity>,
    onSelectUserPokemon: (UserPokemonEntity) -> Unit,
    onSelectMasterPokemon: (PokemonEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var fromBox by remember(userPokemonList) { mutableStateOf(userPokemonList.isNotEmpty()) }
    var query by remember { mutableStateOf("") }
    var selectedTypeIds by remember { mutableStateOf(emptyList<Int>()) }

    val filteredBox = remember(query, selectedTypeIds, userPokemonList, pokemonMap) {
        val q = query.trim()
        userPokemonList.filter { up ->
            val master = pokemonMap[up.pokemonId]
            val typeOk = matchesTypeFilter(
                type1Id = master?.type1Id,
                type2Id = master?.type2Id,
                selectedTypeIds = selectedTypeIds,
            )
            val rawName = master?.pokemonName.orEmpty()
            val formattedName = formatPokemonDisplayName(rawName)
            val queryOk = q.isEmpty() ||
                    containsNormalizedJapanese(rawName, q) ||
                    containsNormalizedJapanese(formattedName, q) ||
                    containsNormalizedJapanese(up.nickname, q)
            typeOk && queryOk
        }
    }

    val filteredMaster = remember(query, selectedTypeIds, pokemonList) {
        val q = query.trim()
        pokemonList.filter { p ->
            val typeOk = matchesTypeFilter(
                type1Id = p.type1Id,
                type2Id = p.type2Id,
                selectedTypeIds = selectedTypeIds,
            )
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
                .heightIn(max = 620.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = fromBox,
                        onClick = { fromBox = true },
                        label = { Text("育成ボックス (${filteredBox.size})") },
                    )
                    FilterChip(
                        selected = !fromBox,
                        onClick = { fromBox = false },
                        label = { Text("図鑑 (${filteredMaster.size})") },
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("ポケモン名で検索（ひらがな可）...") },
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
                    if (fromBox) {
                        if (filteredBox.isEmpty()) {
                            item(key = "__empty_box__") {
                                Text(
                                    text = "該当する育成個体がありません。「図鑑」に切り替えて選択することもできます。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                                )
                            }
                        } else {
                            items(filteredBox, key = { it.userPokemonId }) { up ->
                                val master = pokemonMap[up.pokemonId]
                                val baseName = master?.pokemonName?.let(::formatPokemonDisplayName)
                                    ?: "ID:${up.pokemonId}"
                                val label = if (up.nickname.isNotBlank()) "${up.nickname}（$baseName）" else baseName
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectUserPokemon(up) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    PokemonIcon(
                                        pokemonId = up.pokemonId,
                                        pokemonName = baseName,
                                        type1Id = master?.type1Id,
                                        size = 36.dp,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (master != null) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                PokemonTypeBadgeImage(typeId = master.type1Id, height = 14.dp)
                                                if (master.type2Id != null) {
                                                    PokemonTypeBadgeImage(typeId = master.type2Id, height = 14.dp)
                                                }
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    } else {
                        if (filteredMaster.isEmpty()) {
                            item(key = "__empty_master__") {
                                Text(
                                    text = "条件に一致するポケモンがいません",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                                )
                            }
                        } else {
                            items(filteredMaster, key = { it.pokemonId }) { p ->
                                val formatted = formatPokemonDisplayName(p.pokemonName)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectMasterPokemon(p) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    PokemonIcon(
                                        pokemonId = p.pokemonId,
                                        pokemonName = formatted,
                                        type1Id = p.type1Id,
                                        size = 36.dp,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                text = formatted,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            PokemonTypeBadgeImage(typeId = p.type1Id, height = 14.dp)
                                            if (p.type2Id != null) {
                                                PokemonTypeBadgeImage(typeId = p.type2Id, height = 14.dp)
                                            }
                                        }
                                        Text(
                                            text = "H${p.baseHp} A${p.baseAtk} B${p.baseDef} C${p.baseSpa} D${p.baseSpd} S${p.baseSpe}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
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
                    TextButton(onClick = onDismiss) { Text("閉じる") }
                }
            }
        }
    }
}

@Composable
private fun NaturePickerDialog(
    natures: List<NatureEntity>,
    onSelect: (NatureEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, natures) {
        if (query.isBlank()) {
            natures
        } else {
            val q = query.trim()
            natures.filter {
                val mod = MasterDataMapper.toNatureModifier(it)
                val suffix = if (mod.up == null || mod.down == null || mod.up == mod.down) {
                    "無補正"
                } else {
                    "${statLabel(mod.up)}↑ ${statLabel(mod.down)}↓"
                }
                containsNormalizedJapanese(it.natureName, q) ||
                        containsNormalizedJapanese(suffix, q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("性格を選択") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        .heightIn(max = 320.dp),
                ) {
                    items(filtered, key = { it.natureId }) { nature ->
                        val mod = MasterDataMapper.toNatureModifier(nature)
                        val suffix = if (mod.up == null || mod.down == null || mod.up == mod.down) {
                            "無補正"
                        } else {
                            "${statLabel(mod.up)}↑ ${statLabel(mod.down)}↓"
                        }
                        Text(
                            text = "${nature.natureName}（$suffix）",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(nature) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
    )
}

@Composable
private fun MoveSelectDialog(
    moves: List<MoveEntity>,
    registeredMoveIds: List<Int>,
    onSelect: (MoveEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val sortedMoves = remember(moves, registeredMoveIds) {
        val regSet = registeredMoveIds.toSet()
        moves.sortedByDescending { it.moveId in regSet }
    }
    val filtered = remember(query, sortedMoves) {
        if (query.isBlank()) {
            sortedMoves
        } else {
            val q = query.trim()
            sortedMoves.filter { containsNormalizedJapanese(it.moveName, q) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("技を選択") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("技名で検索（ひらがな可）...") },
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
                        .heightIn(max = 340.dp),
                ) {
                    items(filtered, key = { it.moveId }) { move ->
                        val powerText = move.power?.toString() ?: "-"
                        val tag = if (move.moveId in registeredMoveIds) "★ " else ""
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(move) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PokemonTypeBadgeImage(typeId = move.typeId, height = 16.dp)
                            Text(
                                text = "$tag${move.moveName}（${move.category} / 威力$powerText）",
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
    )
}

private fun formatRank(rank: Int): String = when {
    rank > 0 -> "+$rank"
    else -> rank.toString()
}

private fun formatMultiplier(value: Double): String = when (value) {
    0.0 -> "0"
    0.25 -> "0.25"
    0.5 -> "0.5"
    1.0 -> "1"
    2.0 -> "2"
    4.0 -> "4"
    else -> "%.2f".format(value)
}

private fun statLabel(stat: StatType): String = when (stat) {
    StatType.HP -> "H"
    StatType.ATTACK -> "A"
    StatType.DEFENSE -> "B"
    StatType.SP_ATTACK -> "C"
    StatType.SP_DEFENSE -> "D"
    StatType.SPEED -> "S"
}