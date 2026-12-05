package com.example.pokemonchampionsbattlesupport.ui.pokemon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.data.db.PokemonHeader
import com.example.pokemonchampionsbattlesupport.data.db.PokemonSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PokemonHomeScreen(
    viewModel: PokemonViewModel = viewModel(),
) {
    val listState by viewModel.listState.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedId.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()

    BackHandler(enabled = selectedId != null) {
        viewModel.clearSelection()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(detailState?.header?.pokemonName ?: "ポケモン")
                },
                navigationIcon = {
                    if (selectedId != null) {
                        TextButton(onClick = viewModel::clearSelection) {
                            Text("戻る")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (selectedId == null) {
            PokemonListContent(
                state = listState,
                onSelect = viewModel::select,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            PokemonDetailContent(
                state = detailState,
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
    onSelect: (Int) -> Unit,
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
            LazyColumn(modifier = modifier) {
                items(state.items, key = PokemonSummary::pokemonId) { pokemon ->
                    ListItem(
                        modifier = Modifier.clickable { onSelect(pokemon.pokemonId) },
                        headlineContent = { Text(pokemon.pokemonName) },
                        supportingContent = { Text(typeLabel(pokemon.type1Name, pokemon.type2Name)) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun PokemonDetailContent(
    state: PokemonDetailState?,
    modifier: Modifier = Modifier,
) {
    if (state == null) {
        CenteredProgress(modifier)
        return
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            SectionTitle("タイプ")
            Text(
                text = typeLabel(state.header.type1Name, state.header.type2Name),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
            SectionTitle("種族値")
            BaseStatTable(state.header)
            SectionTitle("特性")
        }
        if (state.abilities.isEmpty()) {
            item {
                Text(
                    text = "特性データがありません",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        } else {
            items(state.abilities) { ability ->
                ListItem(headlineContent = { Text(ability) })
            }
        }
        item {
            SectionTitle("習得技（${state.moves.size}）")
        }
        if (state.moves.isEmpty()) {
            item {
                Text(
                    text = "習得技がありません",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        } else {
            items(state.moves, key = MoveSummary::moveId) { move ->
                ListItem(
                    headlineContent = { Text(move.moveName) },
                    supportingContent = { Text(moveDetail(move)) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun BaseStatTable(header: PokemonHeader) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatRow("HP", header.baseHp, "攻撃", header.baseAtk)
        StatRow("防御", header.baseDef, "特攻", header.baseSpa)
        StatRow("特防", header.baseSpd, "素早さ", header.baseSpe)
    }
}

@Composable
private fun StatRow(
    leftLabel: String,
    leftValue: Int,
    rightLabel: String,
    rightValue: Int,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        StatCell(leftLabel, leftValue, Modifier.weight(1f))
        StatCell(rightLabel, rightValue, Modifier.weight(1f))
    }
}

@Composable
private fun StatCell(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
    )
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

private fun typeLabel(type1: String, type2: String?): String {
    return if (type2.isNullOrBlank()) type1 else "$type1 / $type2"
}

private fun moveDetail(move: MoveSummary): String {
    val power = move.power?.toString() ?: "—"
    val accuracy = move.accuracy?.toString() ?: "—"
    return "${move.typeName} / ${move.category} · 威力 $power · 命中 $accuracy · PP ${move.pp}"
}