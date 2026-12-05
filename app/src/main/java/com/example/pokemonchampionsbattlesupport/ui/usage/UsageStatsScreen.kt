package com.example.pokemonchampionsbattlesupport.ui.usage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.estimator.UsageSpreadHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class UsageRankFilter(val label: String, val maxRank: Int?) {
    ALL("すべて", null),
    TOP30("TOP 30", 30),
    TOP100("TOP 100", 100),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageStatsScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val registry = remember(context) { MetaPriorRegistry(context) }

    var isLoading by remember { mutableStateOf(true) }
    var rankedList by remember { mutableStateOf<List<PokemonMetaPrior>>(emptyList()) }
    var allByName by remember { mutableStateOf(emptyMap<String, PokemonMetaPrior>()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(UsageRankFilter.ALL) }
    var selectedPokemonName by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(registry) {
        val (ranked, map) = withContext(Dispatchers.IO) {
            registry.ensureLoaded()
            registry.allRanked() to registry.allEntries().associateBy { it.pokemonName }
        }
        rankedList = ranked
        allByName = map
        isLoading = false
    }

    val selectedEntry = selectedPokemonName?.let { allByName[it] }

    BackHandler(enabled = selectedEntry != null) {
        selectedPokemonName = null
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedEntry != null) {
                            val r = selectedEntry.rank?.let { "${it}位 " }.orEmpty()
                            "$r${selectedEntry.pokemonName}"
                        } else {
                            "使用率ランキング (${rankedList.size})"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (selectedEntry != null) {
                        TextButton(onClick = { selectedPokemonName = null }) {
                            Text("← 戻る")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            rankedList.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "使用率データ（assets/meta_priors.json）がまだ読み込まれていません。\nPCで generate_meta_priors.py を実行してビルドしてください。",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            selectedEntry != null -> {
                UsageDetailContent(
                    entry = selectedEntry,
                    allByName = allByName,
                    onSelectTeammate = { mateName ->
                        if (mateName in allByName) {
                            selectedPokemonName = mateName
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }

            else -> {
                val filtered = remember(rankedList, searchQuery, selectedFilter) {
                    val q = searchQuery.trim()
                    val maxRank = selectedFilter.maxRank
                    rankedList.filter { item ->
                        val rankOk = maxRank == null ||
                                (item.rank != null && item.rank <= maxRank)
                        val queryOk = q.isEmpty() ||
                                item.pokemonName.contains(q, ignoreCase = true) ||
                                item.topMoves.any { it.contains(q, ignoreCase = true) } ||
                                item.topItems.any { it.contains(q, ignoreCase = true) }
                        rankOk && queryOk
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("ポケモン名・技・持ち物で検索...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        UsageRankFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = { Text(filter.label) },
                            )
                        }
                    }
                    HorizontalDivider()

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filtered, key = { "${it.rank}_${it.pokemonName}" }) { item ->
                            UsageRankRowCard(
                                entry = item,
                                onClick = { selectedPokemonName = item.pokemonName },
                            )
                        }
                        item { Spacer(modifier = Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageRankRowCard(
    entry: PokemonMetaPrior,
    onClick: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = entry.rank?.let { "#$it" } ?: "-",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = if ((entry.rank ?: 999) <= 30) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.width(42.dp),
            )
            PokemonInitialBadge(
                pokemonName = entry.pokemonName,
                size = 38.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = entry.pokemonName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val itemSummary = entry.topItems.take(2).joinToString(" / ")
                if (itemSummary.isNotBlank()) {
                    Text(
                        text = "持ち物: $itemSummary",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val moveSummary = entry.topMoves.take(3).joinToString("・")
                if (moveSummary.isNotBlank()) {
                    Text(
                        text = "技: $moveSummary",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageDetailContent(
    entry: PokemonMetaPrior,
    allByName: Map<String, PokemonMetaPrior>,
    onSelectTeammate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PokemonInitialBadge(
                    pokemonName = entry.pokemonName,
                    size = 52.dp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = entry.pokemonName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = buildString {
                            append(entry.rank?.let { "シングル使用率 ${it}位" } ?: "ランキング外")
                            if ((entry.rank ?: 999) <= 30) append("（全項目収録）")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (entry.topMoves.isNotEmpty()) {
            item { UsageSectionHeader("採用技 (${entry.topMoves.size})") }
            itemsIndexed(entry.topMoves) { idx, moveName ->
                UsageRateRow(
                    rank = idx + 1,
                    label = moveName,
                    rate = entry.moveRates[moveName],
                )
            }
        }

        if (entry.topItems.isNotEmpty()) {
            item { UsageSectionHeader("持ち物 (${entry.topItems.size})") }
            itemsIndexed(entry.topItems) { idx, itemName ->
                UsageRateRow(
                    rank = idx + 1,
                    label = itemName,
                    rate = entry.itemRates[itemName],
                )
            }
        }

        if (entry.topAbilities.isNotEmpty()) {
            item { UsageSectionHeader("特性 (${entry.topAbilities.size})") }
            itemsIndexed(entry.topAbilities) { idx, abName ->
                UsageRateRow(
                    rank = idx + 1,
                    label = abName,
                    rate = entry.abilityRates[abName],
                )
            }
        }

        if (entry.spreads.isNotEmpty()) {
            item { UsageSectionHeader("努力値・性格配分 (${entry.spreads.size})") }
            itemsIndexed(entry.spreads) { idx, spread ->
                UsageSpreadRow(rank = idx + 1, spread = spread)
            }
        }

        if (entry.topTeammates.isNotEmpty()) {
            item { UsageSectionHeader("一緒に採用されているポケモン (${entry.topTeammates.size})") }
            itemsIndexed(entry.topTeammates) { idx, mateName ->
                val mateEntry = allByName[mateName]
                val mateRate = entry.teammateRates[mateName]
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = mateEntry != null) { onSelectTeammate(mateName) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "${idx + 1}.",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(28.dp),
                        )
                        PokemonInitialBadge(
                            pokemonName = mateName,
                            size = 34.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mateName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val sub = buildList {
                                mateEntry?.rank?.let { add("全体${it}位") }
                                mateEntry?.topItems?.firstOrNull()?.let { add("@$it") }
                            }.joinToString(" / ")
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (mateRate != null) {
                            Text(
                                text = String.format("%.1f%%", mateRate),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun PokemonInitialBadge(
    pokemonName: String,
    size: Dp,
) {
    val initial = pokemonName.trim().firstOrNull()?.toString() ?: "?"
    Surface(
        modifier = Modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun UsageSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun UsageRateRow(
    rank: Int,
    label: String,
    rate: Double?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$rank. $label",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (rate != null) {
                Text(
                    text = String.format("%.1f%%", rate),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (rate != null) {
            val fraction = (rate / 100.0).toFloat().coerceIn(0.02f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun UsageSpreadRow(
    rank: Int,
    spread: UsageSpreadHint,
) {
    val evText = listOf(
        "H" to spread.ev.hp,
        "A" to spread.ev.attack,
        "B" to spread.ev.defense,
        "C" to spread.ev.spAttack,
        "D" to spread.ev.spDefense,
        "S" to spread.ev.speed,
    ).filter { it.second > 0 }.joinToString(" ") { "${it.first}${it.second}" }

    UsageRateRow(
        rank = rank,
        label = "${spread.label} [$evText]",
        rate = spread.usageRate.takeIf { it > 0.0 },
    )
}