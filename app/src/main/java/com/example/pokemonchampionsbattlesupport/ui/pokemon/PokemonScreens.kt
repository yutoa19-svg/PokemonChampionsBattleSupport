package com.example.pokemonchampionsbattlesupport.ui.pokemon

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.ui.common.MoveCornerTagCard
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeBadgeImage
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeFilterBar
import com.example.pokemonchampionsbattlesupport.ui.common.containsNormalizedJapanese
import com.example.pokemonchampionsbattlesupport.ui.common.matchesTypeFilter
import com.example.pokemonchampionsbattlesupport.ui.common.pokemonTypeColorByName
import com.example.pokemonchampionsbattlesupport.ui.common.toggleTypeFilterSelection

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PokemonHomeScreen(
    viewModel: PokemonViewModel = viewModel(),
) {
    val listState by viewModel.listState.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedId.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()

    // 詳細画面と行き来してもスクロール位置・検索・タイプフィルターを維持するため親で保持
    val lazyListState = rememberLazyListState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTypeIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }

    BackHandler(enabled = selectedId != null) {
        viewModel.clearSelection()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        detailState?.activeForm?.displayName ?: "ポケモン",
                    )
                },
                navigationIcon = {
                    if (selectedId != null) {
                        TextButton(onClick = viewModel::clearSelection) {
                            Text("← 戻る")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (selectedId == null) {
            PokemonListContent(
                state = listState,
                lazyListState = lazyListState,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                selectedTypeIds = selectedTypeIds,
                onToggleType = { typeId ->
                    selectedTypeIds = toggleTypeFilterSelection(selectedTypeIds, typeId)
                },
                onClearTypes = { selectedTypeIds = emptyList() },
                onSelect = { primaryId, initialFormId ->
                    viewModel.select(primaryId, initialFormId)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            PokemonDetailContent(
                state = detailState,
                onSelectFormTab = viewModel::selectFormTab,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        }
    }
}

@Composable
private fun PokemonListContent(
    state: PokemonListState,
    lazyListState: LazyListState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedTypeIds: List<Int>,
    onToggleType: (Int) -> Unit,
    onClearTypes: () -> Unit,
    onSelect: (primaryPokemonId: Int, initialFormPokemonId: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.loading -> {
            CenteredProgress(modifier)
        }
        state.items.isEmpty() -> {
            BoxMessage("ポケモンが登録されていません", modifier)
        }
        else -> {
            val filtered = remember(state.items, searchQuery, selectedTypeIds) {
                val q = searchQuery.trim()
                state.items.mapNotNull { group ->
                    // いずれかの姿（メガシンカ含む）がタイプ条件＋検索キーワード条件に一致すれば表示
                    val matchedForm = group.forms.firstOrNull { form ->
                        val typeOk = matchesTypeFilter(form.type1Id, form.type2Id, selectedTypeIds)
                        val queryOk = q.isEmpty() ||
                                containsNormalizedJapanese(form.displayName, q) ||
                                containsNormalizedJapanese(form.rawName, q) ||
                                form.abilities.any { containsNormalizedJapanese(it, q) }
                        typeOk && queryOk
                    }
                    if (matchedForm != null) {
                        group to matchedForm
                    } else {
                        null
                    }
                }
            }

            Column(modifier = modifier) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text("ポケモン名・特性で検索（ひらがな可）...") },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                TextButton(onClick = { onSearchQueryChange("") }) {
                                    Text("×")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PokemonTypeFilterBar(
                        selectedTypeIds = selectedTypeIds.toSet(),
                        onToggleType = onToggleType,
                        onClear = onClearTypes,
                    )
                }
                HorizontalDivider()

                if (filtered.isEmpty()) {
                    BoxMessage("条件に一致するポケモンがいません", Modifier.fillMaxSize())
                } else {
                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(filtered, key = { it.first.primaryPokemonId }) { (group, matchedForm) ->
                            // タイプフィルターや姿名検索で別フォームがヒットした場合はその姿を一覧でもプレビュー表示
                            val previewForm = if (selectedTypeIds.isNotEmpty() || searchQuery.isNotBlank()) {
                                matchedForm
                            } else {
                                group.forms.first()
                            }
                            PokemonListRow(
                                group = group,
                                previewForm = previewForm,
                                onClick = { onSelect(group.primaryPokemonId, previewForm.pokemonId) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PokemonListRow(
    group: PokemonListItemUi,
    previewForm: PokemonFormEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PokemonIcon(
            pokemonId = previewForm.pokemonId,
            pokemonName = previewForm.displayName,
            type1Id = previewForm.type1Id,
            size = 46.dp,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = previewForm.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (group.forms.size > 1) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "全${group.forms.size}姿",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PokemonTypeBadgeImage(
                        typeId = previewForm.type1Id,
                        height = 18.dp,
                        contentDescription = previewForm.type1Name,
                    )
                    if (previewForm.type2Id != null) {
                        PokemonTypeBadgeImage(
                            typeId = previewForm.type2Id,
                            height = 18.dp,
                            contentDescription = previewForm.type2Name,
                        )
                    }
                }
            }

            val abilityText = if (previewForm.abilities.isNotEmpty()) {
                previewForm.abilities.joinToString(" / ")
            } else {
                "—"
            }
            Text(
                text = abilityText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PokemonDetailContent(
    state: PokemonDetailState?,
    onSelectFormTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == null) {
        CenteredProgress(modifier)
        return
    }

    val form = state.activeForm

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. 姿違い・メガシンカ切替タブ（複数姿があるときのみ表示）
        if (state.forms.size > 1) {
            item(key = "form_tabs") {
                FormSwitcherTabRow(
                    forms = state.forms,
                    selectedIndex = state.selectedFormIndex,
                    onSelectTab = onSelectFormTab,
                )
            }
        }

        // 2. No. ＋ 左：ポケモン画像 ／ 右：名前・タイプ画像2つ・特性（/区切り）
        item(key = "profile_header_${form.pokemonId}") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "No.${form.pokemonId}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PokemonIcon(
                        pokemonId = form.pokemonId,
                        pokemonName = form.displayName,
                        type1Id = form.type1Id,
                        size = 84.dp,
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = form.displayName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PokemonTypeBadgeImage(
                                typeId = form.type1Id,
                                height = 20.dp,
                                contentDescription = form.type1Name,
                            )
                            if (form.type2Id != null) {
                                PokemonTypeBadgeImage(
                                    typeId = form.type2Id,
                                    height = 20.dp,
                                    contentDescription = form.type2Name,
                                )
                            }
                        }

                        val abilitiesLine = if (form.abilities.isNotEmpty()) {
                            form.abilities.joinToString(" / ")
                        } else {
                            "特性データなし"
                        }
                        Text(
                            text = abilitiesLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 3. 縦並びの種族値（H〜S）
        item(key = "base_stats_${form.pokemonId}") {
            VerticalBaseStatsBlock(form = form)
        }

        // 4. 技セクション（分類アイコン ＋ 威力 / 命中 / PP）
        item(key = "moves_header_${form.pokemonId}") {
            HorizontalDivider()
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "技（${state.moves.size}）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (state.moves.isEmpty()) {
            item(key = "moves_empty") {
                Text(
                    text = "習得技がありません",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(state.moves, key = MoveSummary::moveId) { move ->
                MoveCornerTagCard(
                    moveName = move.moveName,
                    typeColor = pokemonTypeColorByName(move.typeName),
                    category = move.category,
                    power = move.power,
                    accuracy = move.accuracy,
                    pp = move.pp,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun FormSwitcherTabRow(
    forms: List<PokemonFormEntry>,
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .horizontalScroll(scrollState)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        forms.forEachIndexed { index, form ->
            val selected = index == selectedIndex
            val pillShape = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .clip(pillShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.0f),
                    )
                    .clickable { onSelectTab(index) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = form.formTabLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun VerticalBaseStatsBlock(form: PokemonFormEntry) {
    val rows = listOf(
        "H" to form.baseHp,
        "A" to form.baseAtk,
        "B" to form.baseDef,
        "C" to form.baseSpa,
        "D" to form.baseSpd,
        "S" to form.baseSpe,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { (label, value) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(24.dp),
                )
                Text(
                    text = value.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun CenteredProgress(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun BoxMessage(message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message)
    }
}