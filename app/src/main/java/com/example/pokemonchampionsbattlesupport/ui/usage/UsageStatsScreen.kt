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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.estimator.UsageSpreadHint
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonIcon
import com.example.pokemonchampionsbattlesupport.ui.common.PokemonTypeBadgeImage
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.Normalizer
import kotlin.math.abs

private enum class UsageRankFilter(val label: String, val maxRank: Int?) {
    ALL("すべて", null),
    TRENDING("急上昇", null),
    TOP30("TOP 30", 30),
    TOP100("TOP 100", 100),
}

private val TrendUpColor = Color(0xFFD84315)
private val TrendUpBg = Color(0x22FF5722)
private val TrendDownColor = Color(0xFF1565C0)
private val TrendDownBg = Color(0x222196F3)
private val TrendNewColor = Color(0xFF6A1B9A)
private val TrendNewBg = Color(0x229C27B0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageStatsScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val registry = remember(context) { MetaPriorRegistry(context) }
    val settingsRepo = remember(context) { AppSettingsRepository.getInstance(context) }
    val appSettings by settingsRepo.settings.collectAsStateWithLifecycle()

    var isLoading by remember { mutableStateOf(true) }
    var rankedList by remember { mutableStateOf<List<PokemonMetaPrior>>(emptyList()) }
    var allByName by remember { mutableStateOf(emptyMap<String, PokemonMetaPrior>()) }
    var masterByName by remember { mutableStateOf(emptyMap<String, PokemonEntity>()) }
    var masterById by remember { mutableStateOf(emptyMap<Int, PokemonEntity>()) }
    var snapshotDays by remember { mutableStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(UsageRankFilter.ALL) }
    var selectedPokemonName by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(
        registry,
        appSettings.metaBlendPreset,
        appSettings.usePersonalHistoryInMeta,
        appSettings.lastMetaPriorsUpdatedMs,
    ) {
        val loaded = withContext(Dispatchers.IO) {
            registry.ensureLoaded()
            registry.syncWithPersonalHistory()
            val allMaster = AppDatabase.getInstance(context).pokemonDao().observeAll().first()
            val lookupByName = buildMap {
                allMaster.forEach { entity ->
                    put(entity.pokemonName, entity)
                    put(formatPokemonDisplayName(entity.pokemonName), entity)
                }
            }
            val lookupById = allMaster.associateBy { it.pokemonId }
            LoadedUsageData(
                ranked = registry.allRanked(),
                allByName = registry.allEntries().associateBy { it.pokemonName },
                masterByName = lookupByName,
                masterById = lookupById,
                snapshotDays = registry.getSnapshotDaysCount(),
            )
        }
        rankedList = loaded.ranked
        allByName = loaded.allByName
        masterByName = loaded.masterByName
        masterById = loaded.masterById
        snapshotDays = loaded.snapshotDays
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
                            "$r${formatPokemonDisplayName(selectedEntry.pokemonName)}"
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
                    masterByName = masterByName,
                    masterById = masterById,
                    snapshotDays = snapshotDays,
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
                    val base = rankedList.filter { item ->
                        val formattedName = formatPokemonDisplayName(item.pokemonName)
                        val rankOk = maxRank == null ||
                                (item.rank != null && item.rank <= maxRank)
                        val queryOk = q.isEmpty() ||
                                item.pokemonName.contains(q, ignoreCase = true) ||
                                formattedName.contains(q, ignoreCase = true) ||
                                item.topMoves.any { it.contains(q, ignoreCase = true) } ||
                                item.topItems.any { it.contains(q, ignoreCase = true) } ||
                                item.topTeammates.any { it.contains(q, ignoreCase = true) }
                        rankOk && queryOk
                    }
                    if (selectedFilter == UsageRankFilter.TRENDING) {
                        base.sortedWith(
                            compareByDescending<PokemonMetaPrior> { it.trendScore }
                                .thenByDescending { it.rankDelta ?: Int.MIN_VALUE }
                                .thenBy { it.rank ?: Int.MAX_VALUE },
                        )
                    } else {
                        base
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    val historyStateText = if (appSettings.usePersonalHistoryInMeta) "履歴反映ON" else "履歴反映OFF"
                    val trendStateText = if (snapshotDays >= 2) "トレンド比較: ${snapshotDays}日分" else "トレンド比較: 蓄積中(${snapshotDays}/2日)"
                    Text(
                        text = "適用中: ${appSettings.metaBlendPreset.label}（$historyStateText） / $trendStateText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("ポケモン名・技・持ち物・相方で検索...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        UsageRankFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = { Text(filter.label, fontSize = 12.sp) },
                            )
                        }
                    }
                    HorizontalDivider()

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filtered, key = { "${it.rank}_${it.pokemonName}" }) { item ->
                            val master = resolveMasterPokemon(
                                rawName = item.pokemonName,
                                pokemonId = item.pokemonId,
                                masterByName = masterByName,
                                masterById = masterById,
                            )
                            UsageRankRowCard(
                                entry = item,
                                masterPokemon = master,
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

private data class LoadedUsageData(
    val ranked: List<PokemonMetaPrior>,
    val allByName: Map<String, PokemonMetaPrior>,
    val masterByName: Map<String, PokemonEntity>,
    val masterById: Map<Int, PokemonEntity>,
    val snapshotDays: Int,
)

@Composable
private fun UsageRankRowCard(
    entry: PokemonMetaPrior,
    masterPokemon: PokemonEntity?,
    onClick: () -> Unit,
) {
    val displayName = formatPokemonDisplayName(entry.pokemonName)
    val trendHighlight = remember(entry) { buildRowTrendHighlight(entry) }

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
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(44.dp),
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
                )
                RankDeltaBadge(
                    rankDelta = entry.rankDelta,
                    isNewEntry = entry.isNewEntry,
                )
            }
            PokemonIcon(
                pokemonId = masterPokemon?.pokemonId ?: entry.pokemonId,
                pokemonName = displayName,
                type1Id = masterPokemon?.type1Id,
                size = 40.dp,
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
                        text = displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (entry.trendScore >= 0.35) {
                        TrendBadgeChip(
                            text = "急上昇",
                            textColor = TrendUpColor,
                            bgColor = TrendUpBg,
                        )
                    }
                    if (masterPokemon != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PokemonTypeBadgeImage(typeId = masterPokemon.type1Id, height = 15.dp)
                            if (masterPokemon.type2Id != null) {
                                PokemonTypeBadgeImage(typeId = masterPokemon.type2Id, height = 15.dp)
                            }
                        }
                    }
                }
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
                if (trendHighlight != null) {
                    Text(
                        text = trendHighlight,
                        style = MaterialTheme.typography.labelSmall,
                        color = TrendUpColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun buildRowTrendHighlight(entry: PokemonMetaPrior): String? {
    val parts = buildList {
        entry.moveRateDeltas.entries
            .filter { it.value >= 5.0 }
            .maxByOrNull { it.value }
            ?.let { add("技:${it.key}(+${String.format("%.1f", it.value)}%)") }

        entry.itemRateDeltas.entries
            .filter { it.value >= 5.0 }
            .maxByOrNull { it.value }
            ?.let { add("持:${it.key}(+${String.format("%.1f", it.value)}%)") }

        entry.teammateRateDeltas.entries
            .filter { it.value >= 5.0 }
            .maxByOrNull { it.value }
            ?.let { add("相方:${formatPokemonDisplayName(it.key)}(+${String.format("%.1f", it.value)}%)") }
    }
    return parts.take(2).joinToString(" / ").takeIf { it.isNotBlank() }?.let { "急増: $it" }
}

@Composable
private fun UsageDetailContent(
    entry: PokemonMetaPrior,
    allByName: Map<String, PokemonMetaPrior>,
    masterByName: Map<String, PokemonEntity>,
    masterById: Map<Int, PokemonEntity>,
    snapshotDays: Int,
    onSelectTeammate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = formatPokemonDisplayName(entry.pokemonName)
    val masterPokemon = resolveMasterPokemon(
        rawName = entry.pokemonName,
        pokemonId = entry.pokemonId,
        masterByName = masterByName,
        masterById = masterById,
    )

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
                PokemonIcon(
                    pokemonId = masterPokemon?.pokemonId ?: entry.pokemonId,
                    pokemonName = displayName,
                    type1Id = masterPokemon?.type1Id,
                    size = 54.dp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        RankDeltaBadge(
                            rankDelta = entry.rankDelta,
                            isNewEntry = entry.isNewEntry,
                        )
                    }
                    if (masterPokemon != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PokemonTypeBadgeImage(typeId = masterPokemon.type1Id, height = 18.dp)
                            if (masterPokemon.type2Id != null) {
                                PokemonTypeBadgeImage(typeId = masterPokemon.type2Id, height = 18.dp)
                            }
                        }
                    }
                    Text(
                        text = buildString {
                            append(entry.rank?.let { "シングル使用率 ${it}位" } ?: "ランキング外")
                            entry.usageRate?.let { raw ->
                                val pct = if (raw <= 1.0) raw * 100.0 else raw
                                append("（${String.format("%.1f", pct)}%）")
                            }
                            if ((entry.rank ?: 999) <= 30) append("・全項目収録")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        item {
            TrendDetailSummaryCard(
                entry = entry,
                snapshotDays = snapshotDays,
            )
        }

        if (entry.topMoves.isNotEmpty()) {
            item { UsageSectionHeader("採用技 (${entry.topMoves.size})") }
            itemsIndexed(entry.topMoves) { idx, moveName ->
                UsageRateRow(
                    rank = idx + 1,
                    label = moveName,
                    rate = entry.moveRates[moveName],
                    delta = entry.moveRateDeltas[moveName],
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
                    delta = entry.itemRateDeltas[itemName],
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
                    delta = entry.abilityRateDeltas[abName],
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
                val formattedMateName = formatPokemonDisplayName(mateName)
                val mateEntry = allByName[mateName]
                val mateMaster = resolveMasterPokemon(
                    rawName = mateName,
                    pokemonId = mateEntry?.pokemonId,
                    masterByName = masterByName,
                    masterById = masterById,
                )
                val mateRate = entry.teammateRates[mateName]
                val mateDelta = entry.teammateRateDeltas[mateName]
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
                        PokemonIcon(
                            pokemonId = mateMaster?.pokemonId ?: mateEntry?.pokemonId,
                            pokemonName = formattedMateName,
                            type1Id = mateMaster?.type1Id,
                            size = 34.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formattedMateName,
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
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (mateRate != null) {
                                Text(
                                    text = String.format("%.1f%%", mateRate),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            RateDeltaBadge(delta = mateDelta)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun TrendDetailSummaryCard(
    entry: PokemonMetaPrior,
    snapshotDays: Int,
) {
    val risingMoves = remember(entry) {
        entry.moveRateDeltas.entries.filter { it.value >= 5.0 }.sortedByDescending { it.value }.take(3)
    }
    val risingItems = remember(entry) {
        entry.itemRateDeltas.entries.filter { it.value >= 5.0 }.sortedByDescending { it.value }.take(2)
    }
    val risingMates = remember(entry) {
        entry.teammateRateDeltas.entries.filter { it.value >= 5.0 }.sortedByDescending { it.value }.take(3)
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "直近トレンド（最大7日比）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                if (entry.trendScore >= 0.35) {
                    TrendBadgeChip(
                        text = "急上昇注目",
                        textColor = TrendUpColor,
                        bgColor = TrendUpBg,
                    )
                }
            }

            if (snapshotDays < 2) {
                Text(
                    text = "※使用率データが2日分以上更新されると、順位・技・持ち物・相方の増減トレンドが自動で表示されます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val overviewParts = buildList {
                    if (entry.isNewEntry) {
                        add("新規ランクイン")
                    } else {
                        entry.rankDelta?.let { d ->
                            when {
                                d > 0 -> add("順位 ↑${d}")
                                d < 0 -> add("順位 ↓${abs(d)}")
                                else -> add("順位 変動なし")
                            }
                        }
                    }
                    entry.usageRateDelta?.let { u ->
                        val sign = if (u > 0) "+" else ""
                        add("使用率 $sign${String.format("%.1f", u)}%")
                    }
                }
                if (overviewParts.isNotEmpty()) {
                    Text(
                        text = overviewParts.joinToString(" / "),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (risingMoves.isNotEmpty()) {
                    Text(
                        text = "急増中の技: " + risingMoves.joinToString("・") { "${it.key}(+${String.format("%.1f", it.value)}%)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TrendUpColor,
                    )
                }
                if (risingItems.isNotEmpty()) {
                    Text(
                        text = "急増中の持ち物: " + risingItems.joinToString("・") { "${it.key}(+${String.format("%.1f", it.value)}%)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TrendUpColor,
                    )
                }
                if (risingMates.isNotEmpty()) {
                    Text(
                        text = "急増中の相方: " + risingMates.joinToString("・") { "${formatPokemonDisplayName(it.key)}(+${String.format("%.1f", it.value)}%)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TrendUpColor,
                    )
                }
                if (risingMoves.isEmpty() && risingItems.isEmpty() && risingMates.isEmpty() && !entry.isNewEntry) {
                    Text(
                        text = "技・持ち物・相方に大きな急増変動はありません。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RankDeltaBadge(
    rankDelta: Int?,
    isNewEntry: Boolean,
) {
    when {
        isNewEntry -> TrendBadgeChip(
            text = "NEW",
            textColor = TrendNewColor,
            bgColor = TrendNewBg,
        )
        rankDelta != null && rankDelta > 0 -> TrendBadgeChip(
            text = "↑$rankDelta",
            textColor = TrendUpColor,
            bgColor = TrendUpBg,
        )
        rankDelta != null && rankDelta < 0 -> TrendBadgeChip(
            text = "↓${abs(rankDelta)}",
            textColor = TrendDownColor,
            bgColor = TrendDownBg,
        )
    }
}

@Composable
private fun RateDeltaBadge(delta: Double?) {
    if (delta == null || abs(delta) < 0.5) return
    val isUp = delta > 0.0
    val sign = if (isUp) "+" else ""
    TrendBadgeChip(
        text = "$sign${String.format("%.1f", delta)}%",
        textColor = if (isUp) TrendUpColor else TrendDownColor,
        bgColor = if (isUp) TrendUpBg else TrendDownBg,
    )
}

@Composable
private fun TrendBadgeChip(
    text: String,
    textColor: Color,
    bgColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

private fun resolveMasterPokemon(
    rawName: String,
    pokemonId: Int?,
    masterByName: Map<String, PokemonEntity>,
    masterById: Map<Int, PokemonEntity>,
): PokemonEntity? {
    if (pokemonId != null) {
        masterById[pokemonId]?.let { return it }
    }

    val formatted = formatPokemonDisplayName(rawName)
    masterByName[rawName]?.let { return it }
    masterByName[formatted]?.let { return it }

    val targetNorm = normalizePokemonLookupKey(rawName)
    val formattedNorm = normalizePokemonLookupKey(formatted)
    masterByName.entries.firstOrNull { (key, _) ->
        val keyNorm = normalizePokemonLookupKey(key)
        keyNorm == targetNorm || keyNorm == formattedNorm
    }?.value?.let { return it }

    val (targetBase, targetForm) = splitBaseAndFormTokens(formatted)
    if (targetBase.isNotEmpty() && targetForm.isNotEmpty()) {
        val candidates = masterByName.entries.filter { (key, _) ->
            val (keyBase, keyForm) = splitBaseAndFormTokens(key)
            keyBase == targetBase && keyForm.isNotEmpty() &&
                    (keyForm.contains(targetForm) || targetForm.contains(keyForm))
        }
        candidates.minByOrNull { it.value.pokemonId }?.value?.let { return it }
    }

    // 括弧なし表記（例: ギルガルド、シャリタツ、カエンジシ、イッカネズミ、モルペコ）に対し、
    // DB側の代表フォルム（非リージョン・非メガで「通常」または pokemonId 最小）を解決する
    if (targetBase.isNotEmpty()) {
        masterByName[targetBase]?.let { return it }

        val formCandidates = masterByName.values
            .distinctBy { it.pokemonId }
            .filter { entity ->
                val (keyBase, keyForm) = splitBaseAndFormTokens(entity.pokemonName)
                keyBase == targetBase &&
                        !entity.pokemonName.startsWith("メガ") &&
                        keyForm !in setOf("アローラ", "ガラル", "ヒスイ", "パルデア")
            }

        formCandidates.firstOrNull { it.pokemonName.contains("通常") }?.let { return it }
        formCandidates.minByOrNull { it.pokemonId }?.let { return it }
    }

    return null
}

private fun normalizePokemonLookupKey(raw: String): String {
    return Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
        .replace(" ", "")
        .replace("のすがた", "")
        .replace("フォルム", "")
        .replace("のかた", "")
        .replace("もよう", "")
        .replace("モード", "")
        .lowercase()
}

private fun splitBaseAndFormTokens(raw: String): Pair<String, String> {
    val cleaned = normalizePokemonLookupKey(raw)

    val parenIdx = cleaned.indexOf('(')
    if (parenIdx > 0) {
        val base = cleaned.substring(0, parenIdx)
        val form = cleaned.substring(parenIdx + 1).removeSuffix(")")
        return base to form
    }

    val prefixes = listOf(
        "アローラ", "ガラル", "ヒスイ", "パルデア",
        "ヒート", "ウォッシュ", "フロスト", "スピン", "カット",
        "れんげき", "いちげき", "れいじゅう", "けしん",
        "オリジン", "アカツキ",
    )
    for (prefix in prefixes) {
        if (cleaned.startsWith(prefix) && cleaned.length > prefix.length) {
            return cleaned.removePrefix(prefix) to prefix
        }
    }

    return cleaned to ""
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
    delta: Double? = null,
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
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RateDeltaBadge(delta = delta)
                if (rate != null) {
                    Text(
                        text = String.format("%.1f%%", rate),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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