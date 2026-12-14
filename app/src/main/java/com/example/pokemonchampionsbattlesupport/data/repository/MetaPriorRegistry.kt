package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.preferences.MetaBlendPreset
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.domain.estimator.UsageSpreadHint
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

data class PokemonMetaPrior(
    val rank: Int? = null,
    val pokemonId: Int?,
    val pokemonName: String,
    val usageRate: Double? = null,
    val trendScore: Double = 0.0,
    val rankDelta: Int? = null,
    val usageRateDelta: Double? = null,
    val isNewEntry: Boolean = false,
    val topMoves: List<String>,
    val moveRates: Map<String, Double> = emptyMap(),
    val moveRateDeltas: Map<String, Double> = emptyMap(),
    val topItems: List<String>,
    val itemRates: Map<String, Double> = emptyMap(),
    val itemRateDeltas: Map<String, Double> = emptyMap(),
    val topAbilities: List<String>,
    val abilityRates: Map<String, Double> = emptyMap(),
    val abilityRateDeltas: Map<String, Double> = emptyMap(),
    val topNatures: List<String> = emptyList(),
    val natureRates: Map<String, Double> = emptyMap(),
    val topTeammates: List<String> = emptyList(),
    val teammateRates: Map<String, Double> = emptyMap(),
    val teammateRateDeltas: Map<String, Double> = emptyMap(),
    val spreads: List<UsageSpreadHint>,
)

data class MetaUpdateResult(
    val success: Boolean,
    val count: Int = 0,
    val message: String,
)

/**
 * 使用率順位・採用技・持ち物・特性・相方・配分を読み込み、
 * 1) 外部ベース統計（meta_priors.json）
 * 2) 直近7日分のスナップショットから算出したトレンド（本体・技・持ち物・特性・相方の増減）
 * 3) 自分の対戦履歴（指数時間減衰つき）
 * を設定された信用度プリセット比率で合成するレジストリ。
 */
class MetaPriorRegistry(context: Context) {
    private val appContext = context.applicationContext

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(lock) {
            if (isLoaded) return
            loadBaseIntoMemoryLocked()
            rebuildBlendedLocked(personalObsByName = emptyMap(), personalObsById = emptyMap())
            isLoaded = true
        }
    }

    fun reload() {
        synchronized(lock) {
            loadBaseIntoMemoryLocked()
            rebuildBlendedLocked(lastPersonalObsByName, lastPersonalObsById)
            isLoaded = true
        }
    }

    /**
     * 自分の対戦履歴（UserDatabase）を読み出し、現在の設定プリセット比率で事前分布を再合成する。
     */
    suspend fun syncWithPersonalHistory() = withContext(Dispatchers.IO) {
        ensureLoaded()
        val settings = AppSettingsRepository.getInstance(appContext).settings.value
        if (!settings.usePersonalHistoryInMeta) {
            synchronized(lock) {
                lastPersonalObsByName = emptyMap()
                lastPersonalObsById = emptyMap()
                rebuildBlendedLocked(emptyMap(), emptyMap())
            }
            return@withContext
        }

        val obs = aggregatePersonalHistoryObservations()
        synchronized(lock) {
            lastPersonalObsByName = obs.byName
            lastPersonalObsById = obs.byId
            rebuildBlendedLocked(obs.byName, obs.byId)
        }
    }

    /**
     * 設定変更（プリセット変更・履歴反映ON/OFF）時に、キャッシュ済みの集計結果を使って即座に再合成する。
     */
    fun reapplyBlendSettings() {
        ensureLoaded()
        synchronized(lock) {
            rebuildBlendedLocked(lastPersonalObsByName, lastPersonalObsById)
        }
    }

    fun allRanked(maxRank: Int? = null): List<PokemonMetaPrior> {
        ensureLoaded()
        val ranked = allItems
            .filter { it.rank != null }
            .sortedBy { it.rank }
        return if (maxRank == null || maxRank <= 0) {
            ranked
        } else {
            ranked.filter { (it.rank ?: Int.MAX_VALUE) <= maxRank }
        }
    }

    fun allEntries(): List<PokemonMetaPrior> {
        ensureLoaded()
        return allItems
    }

    fun find(
        pokemonId: Int?,
        pokemonName: String,
        maxRank: Int? = null,
    ): PokemonMetaPrior? {
        ensureLoaded()
        val trimmed = pokemonName.trim()
        val normalized = normalizeLookupName(trimmed)

        var found = (if (pokemonId != null) byId[pokemonId] else null)
            ?: byName[trimmed]
            ?: byNormalizedName[normalized]

        // リージョンフォームやメガシンカ以外の「～(～)」姿違い（例: ギルガルド(シールド)、シャリタツ(そった)）は
        // meta_priors.json 側の括弧なし基本名へフォールバック照合する
        if (found == null && !isDistinctFormForUsage(normalized)) {
            val baseName = stripFormSuffix(trimmed)
            if (baseName.isNotEmpty() && baseName != trimmed) {
                found = byName[baseName] ?: byNormalizedName[normalizeLookupName(baseName)]
            }
        }

        if (found == null) return null

        if (maxRank != null && maxRank > 0) {
            val rank = found.rank ?: return null
            if (rank > maxRank) return null
        }
        return found
    }

    fun hasCachedUpdate(): Boolean = cacheFile().exists()

    fun getLastUpdatedEpochMs(): Long? {
        val file = cacheFile()
        return if (file.exists()) file.lastModified() else null
    }

    fun getSnapshotDaysCount(): Int {
        val dir = historySnapshotDir()
        if (!dir.exists()) return 0
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0
    }

    /**
     * ダウンロード済みキャッシュと7日分スナップショットを削除し、メモリ上も同梱データへ戻す。
     */
    fun clearCache(): Boolean {
        val file = cacheFile()
        val deleted = if (file.exists()) file.delete() else true
        val dir = historySnapshotDir()
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.delete() }
        }
        reload()
        return deleted
    }

    /**
     * GitHub Raw URL 等から最新の meta_priors.json を取得し、検証成功時のみローカルキャッシュと7日履歴へ保存する。
     */
    suspend fun refreshFromRemote(rawUrl: String): MetaUpdateResult = withContext(Dispatchers.IO) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            return@withContext MetaUpdateResult(
                success = false,
                message = "取得URLが設定されていません",
            )
        }
        if (!trimmedUrl.startsWith("https://") && !trimmedUrl.startsWith("http://")) {
            return@withContext MetaUpdateResult(
                success = false,
                message = "URLは http:// または https:// で始めてください",
            )
        }

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(trimmedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "PokemonChampionsBattleSupport-Android/1.0")
            }

            val status = connection.responseCode
            if (status !in 200..299) {
                return@withContext MetaUpdateResult(
                    success = false,
                    message = "取得失敗 (HTTP $status)",
                )
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsed = parseJson(body)
            if (parsed.isEmpty()) {
                return@withContext MetaUpdateResult(
                    success = false,
                    message = "データが空、またはJSON形式が不正です",
                )
            }

            val target = cacheFile()
            val temp = File(appContext.filesDir, "$CACHE_FILE_NAME.tmp")
            temp.writeText(body, Charsets.UTF_8)
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                target.writeText(body, Charsets.UTF_8)
                temp.delete()
            }

            saveDailyHistorySnapshot(body)

            synchronized(lock) {
                baseItems = parsed
                rebuildBlendedLocked(lastPersonalObsByName, lastPersonalObsById)
                isLoaded = true
            }

            MetaUpdateResult(
                success = true,
                count = parsed.size,
                message = "${parsed.size}件の使用率データを更新しました",
            )
        } catch (e: Exception) {
            MetaUpdateResult(
                success = false,
                message = "更新エラー: ${e.message ?: e.javaClass.simpleName}",
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun saveDailyHistorySnapshot(rawJson: String) {
        runCatching {
            val dir = historySnapshotDir()
            if (!dir.exists()) dir.mkdirs()
            val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            File(dir, "$dayKey.json").writeText(rawJson, Charsets.UTF_8)

            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedByDescending { it.name }
                .orEmpty()
            files.drop(MAX_HISTORY_SNAPSHOT_DAYS).forEach { it.delete() }
        }
    }

    private data class TrendDetail(
        val trendScore: Double = 0.0,
        val rankDelta: Int? = null,
        val usageRateDelta: Double? = null,
        val isNewEntry: Boolean = false,
        val moveRateDeltas: Map<String, Double> = emptyMap(),
        val itemRateDeltas: Map<String, Double> = emptyMap(),
        val abilityRateDeltas: Map<String, Double> = emptyMap(),
        val teammateRateDeltas: Map<String, Double> = emptyMap(),
    )

    private fun computeSevenDayTrendDetails(latestList: List<PokemonMetaPrior>): Map<String, TrendDetail> {
        val dir = historySnapshotDir()
        if (!dir.exists()) return emptyMap()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (files.size < 2) return emptyMap()

        val oldestList = runCatching {
            parseJson(files.first().readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        if (oldestList.isEmpty()) return emptyMap()

        val oldByName = oldestList.associateBy { it.pokemonName.trim() }
        val detailMap = HashMap<String, TrendDetail>(latestList.size)

        // リスト全体が 0〜1 比率形式か % 形式かを最大値で一度だけ判定
        val latestUsageScale = detectPercentScale(latestList.mapNotNull { it.usageRate })
        val oldestUsageScale = detectPercentScale(oldestList.mapNotNull { it.usageRate })

        for (curr in latestList) {
            val name = curr.pokemonName.trim()
            val old = oldByName[name]
            if (old == null) {
                val score = when (curr.rank) {
                    in 1..20 -> 0.90
                    in 21..50 -> 0.65
                    in 51..100 -> 0.40
                    else -> 0.25
                }
                detailMap[name] = TrendDetail(
                    trendScore = score,
                    isNewEntry = true,
                )
            } else {
                val rankDelta = if (curr.rank != null && old.rank != null) old.rank - curr.rank else null
                val usageRateDelta = if (curr.usageRate != null && old.usageRate != null) {
                    (curr.usageRate * latestUsageScale) - (old.usageRate * oldestUsageScale)
                } else {
                    null
                }

                var score = 0.0
                if (rankDelta != null && rankDelta > 0) {
                    score += (rankDelta / 25.0).coerceIn(0.0, 0.75)
                }
                if (usageRateDelta != null && usageRateDelta >= SURGE_THRESHOLD_PERCENT) {
                    score += (usageRateDelta / 10.0).coerceIn(0.35, 0.75)
                }

                val moveDeltas = computeRateDeltas(curr.moveRates, old.moveRates)
                val itemDeltas = computeRateDeltas(curr.itemRates, old.itemRates)
                val abilityDeltas = computeRateDeltas(curr.abilityRates, old.abilityRates)
                val teammateDeltas = computeRateDeltas(curr.teammateRates, old.teammateRates)

                val maxInnerGain = listOfNotNull(
                    moveDeltas.values.maxOrNull(),
                    itemDeltas.values.maxOrNull(),
                    teammateDeltas.values.maxOrNull(),
                ).maxOrNull() ?: 0.0
                if (maxInnerGain >= SURGE_THRESHOLD_PERCENT) {
                    score += ((maxInnerGain - 3.0) / 20.0).coerceIn(0.10, 0.35)
                }

                detailMap[name] = TrendDetail(
                    trendScore = score.coerceIn(0.0, 1.0),
                    rankDelta = rankDelta,
                    usageRateDelta = usageRateDelta,
                    isNewEntry = false,
                    moveRateDeltas = moveDeltas,
                    itemRateDeltas = itemDeltas,
                    abilityRateDeltas = abilityDeltas,
                    teammateRateDeltas = teammateDeltas,
                )
            }
        }
        return detailMap
    }

    private fun computeRateDeltas(
        currRates: Map<String, Double>,
        oldRates: Map<String, Double>,
    ): Map<String, Double> {
        if (currRates.isEmpty()) return emptyMap()
        val currScale = detectPercentScale(currRates.values)
        val oldScale = detectPercentScale(oldRates.values)
        val result = LinkedHashMap<String, Double>(currRates.size)
        for ((k, currRaw) in currRates) {
            val currPct = currRaw * currScale
            val oldPct = (oldRates[k] ?: 0.0) * oldScale
            val diff = currPct - oldPct
            if (abs(diff) >= 0.5) {
                result[k] = diff
            }
        }
        return result
    }

    private fun detectPercentScale(values: Collection<Double>): Double {
        val maxVal = values.maxOrNull() ?: return 1.0
        return if (maxVal in 0.0001..1.05) 100.0 else 1.0
    }

    private data class PersonalObservationBucket(
        var totalWeight: Double = 0.0,
        val moveWeights: MutableMap<String, Double> = mutableMapOf(),
        val itemWeights: MutableMap<String, Double> = mutableMapOf(),
        val abilityWeights: MutableMap<String, Double> = mutableMapOf(),
        val teammateWeights: MutableMap<String, Double> = mutableMapOf(),
    )

    private data class PersonalObservations(
        val byName: Map<String, PersonalObservationBucket> = emptyMap(),
        val byId: Map<Int, PersonalObservationBucket> = emptyMap(),
    )

    private suspend fun aggregatePersonalHistoryObservations(): PersonalObservations {
        return runCatching {
            val dao = UserDatabase.getInstance(appContext).battleHistoryDao()
            val matches = dao.observeAllMatches().first().take(MAX_HISTORY_MATCHES_TO_SCAN)
            if (matches.isEmpty()) {
                return@runCatching PersonalObservations()
            }

            val nowMs = System.currentTimeMillis()
            val byNameAcc = mutableMapOf<String, PersonalObservationBucket>()
            val byIdAcc = mutableMapOf<Int, PersonalObservationBucket>()

            for (match in matches) {
                val ageDays = ((nowMs - match.playedAtEpochMs).coerceAtLeast(0L)) / MILLIS_PER_DAY
                val decayWeight = 0.5.pow(ageDays / HISTORY_HALF_LIFE_DAYS)
                if (decayWeight < 0.03) continue

                val points = dao.observeTimelineForMatch(match.matchId).first()
                if (points.isEmpty()) continue

                val seenNamesInMatch = mutableSetOf<String>()
                val movesBySpecies = mutableMapOf<String, MutableSet<String>>()
                val itemBySpecies = mutableMapOf<String, String>()
                val abilityBySpecies = mutableMapOf<String, String>()
                val idBySpecies = mutableMapOf<String, Int>()

                for (pt in points) {
                    val payload = TimelineSnapshotPayload.fromJsonString(pt.snapshotJson)
                    for (slot in payload.opponentTeam) {
                        val cleanName = stripFormSuffix(slot.displayName)
                        if (cleanName.isBlank() || cleanName == "？") continue
                        seenNamesInMatch.add(cleanName)
                        slot.pokemonId?.let { idBySpecies[cleanName] = it }

                        val moveSet = movesBySpecies.getOrPut(cleanName) { mutableSetOf() }
                        moveSet.addAll(slot.revealedMoves.filter { it.isNotBlank() })

                        slot.revealedItem?.let { rawItem ->
                            val cleanItem = rawItem
                                .removeSuffix("(確定)")
                                .removeSuffix("(推定)")
                                .removeSuffix("(消費済)")
                                .trim()
                            if (cleanItem.isNotBlank() && cleanItem != "不明" && cleanItem != "消費/喪失済") {
                                itemBySpecies[cleanName] = cleanItem
                            }
                        }
                        slot.revealedAbility?.let { rawAb ->
                            val cleanAb = rawAb.removeSuffix("(確定)").trim()
                            if (cleanAb.isNotBlank() && cleanAb != "不明") {
                                abilityBySpecies[cleanName] = cleanAb
                            }
                        }
                    }
                }

                for (speciesName in seenNamesInMatch) {
                    val pid = idBySpecies[speciesName]
                    val buckets = buildList {
                        add(byNameAcc.getOrPut(speciesName) { PersonalObservationBucket() })
                        if (pid != null) {
                            add(byIdAcc.getOrPut(pid) { PersonalObservationBucket() })
                        }
                    }
                    for (b in buckets) {
                        b.totalWeight += decayWeight
                        movesBySpecies[speciesName]?.forEach { mv ->
                            b.moveWeights[mv] = (b.moveWeights[mv] ?: 0.0) + decayWeight
                        }
                        itemBySpecies[speciesName]?.let { itm ->
                            b.itemWeights[itm] = (b.itemWeights[itm] ?: 0.0) + decayWeight
                        }
                        abilityBySpecies[speciesName]?.let { ab ->
                            b.abilityWeights[ab] = (b.abilityWeights[ab] ?: 0.0) + decayWeight
                        }
                        for (mate in seenNamesInMatch) {
                            if (mate != speciesName) {
                                b.teammateWeights[mate] = (b.teammateWeights[mate] ?: 0.0) + decayWeight
                            }
                        }
                    }
                }
            }

            PersonalObservations(byName = byNameAcc, byId = byIdAcc)
        }.getOrDefault(PersonalObservations())
    }

    private fun stripFormSuffix(name: String): String {
        val trimmed = name.trim()
        val fullParen = trimmed.indexOf('（')
        val halfParen = trimmed.indexOf('(')
        val idx = listOf(fullParen, halfParen).filter { it > 0 }.minOrNull() ?: -1
        return if (idx > 0) trimmed.substring(0, idx).trim() else trimmed
    }

    private fun normalizeLookupName(raw: String): String {
        return Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .replace(" ", "")
            .replace("のすがた", "")
            .replace("フォルム", "")
            .lowercase()
    }

    private fun isDistinctFormForUsage(normalizedName: String): Boolean {
        return normalizedName.startsWith("メガ") ||
                normalizedName.contains("アローラ") ||
                normalizedName.contains("ガラル") ||
                normalizedName.contains("ヒスイ") ||
                normalizedName.contains("パルデア")
    }

    private fun rebuildBlendedLocked(
        personalObsByName: Map<String, PersonalObservationBucket>,
        personalObsById: Map<Int, PersonalObservationBucket>,
    ) {
        val settings = AppSettingsRepository.getInstance(appContext).settings.value
        val preset = settings.metaBlendPreset
        val trendDetails = computeSevenDayTrendDetails(baseItems)

        val blended = baseItems.map { base ->
            val trend = trendDetails[base.pokemonName.trim()] ?: TrendDetail()
            val withTrend = base.copy(
                trendScore = trend.trendScore,
                rankDelta = trend.rankDelta,
                usageRateDelta = trend.usageRateDelta,
                isNewEntry = trend.isNewEntry,
                moveRateDeltas = trend.moveRateDeltas,
                itemRateDeltas = trend.itemRateDeltas,
                abilityRateDeltas = trend.abilityRateDeltas,
                teammateRateDeltas = trend.teammateRateDeltas,
            )

            val obs = if (settings.usePersonalHistoryInMeta) {
                (base.pokemonId?.let { personalObsById[it] })
                    ?: personalObsByName[base.pokemonName.trim()]
            } else {
                null
            }

            if (obs == null || obs.totalWeight <= 0.0) {
                withTrend
            } else {
                blendSinglePrior(
                    base = withTrend,
                    obs = obs,
                    preset = preset,
                    trendScore = trend.trendScore,
                )
            }
        }

        allItems = blended
        byId = blended.mapNotNull { p -> p.pokemonId?.let { it to p } }.toMap()
        byName = blended.associateBy { it.pokemonName.trim() }
        byNormalizedName = blended.associateBy { normalizeLookupName(it.pokemonName) }
    }

    private fun blendSinglePrior(
        base: PokemonMetaPrior,
        obs: PersonalObservationBucket,
        preset: MetaBlendPreset,
        trendScore: Double,
    ): PokemonMetaPrior {
        val sampleConfidence = (obs.totalWeight / 3.0).coerceIn(0.15, 1.0)
        val effHistoryWeight = (preset.historyWeight + preset.trendBonusWeight * trendScore) * sampleConfidence
        val effBaseWeight = (1.0 - effHistoryWeight).coerceIn(0.20, 0.95)

        val mergedMoveRates = blendRateMaps(
            baseRates = base.moveRates,
            baseFallbackKeys = base.topMoves,
            obsWeights = obs.moveWeights,
            obsTotalWeight = obs.totalWeight,
            baseWeight = effBaseWeight,
            historyWeight = effHistoryWeight,
        )
        val mergedItemRates = blendRateMaps(
            baseRates = base.itemRates,
            baseFallbackKeys = base.topItems,
            obsWeights = obs.itemWeights,
            obsTotalWeight = obs.totalWeight,
            baseWeight = effBaseWeight,
            historyWeight = effHistoryWeight,
        )
        val mergedAbilityRates = blendRateMaps(
            baseRates = base.abilityRates,
            baseFallbackKeys = base.topAbilities,
            obsWeights = obs.abilityWeights,
            obsTotalWeight = obs.totalWeight,
            baseWeight = effBaseWeight,
            historyWeight = effHistoryWeight,
        )
        val mergedTeammateRates = blendRateMaps(
            baseRates = base.teammateRates,
            baseFallbackKeys = base.topTeammates,
            obsWeights = obs.teammateWeights,
            obsTotalWeight = obs.totalWeight,
            baseWeight = effBaseWeight,
            historyWeight = effHistoryWeight,
        )

        return base.copy(
            trendScore = trendScore,
            topMoves = mergedMoveRates.entries.sortedByDescending { it.value }.map { it.key }.take(10),
            moveRates = mergedMoveRates,
            topItems = mergedItemRates.entries.sortedByDescending { it.value }.map { it.key }.take(10),
            itemRates = mergedItemRates,
            topAbilities = mergedAbilityRates.entries.sortedByDescending { it.value }.map { it.key }.take(10),
            abilityRates = mergedAbilityRates,
            topTeammates = mergedTeammateRates.entries.sortedByDescending { it.value }.map { it.key }.take(10),
            teammateRates = mergedTeammateRates,
        )
    }

    private fun blendRateMaps(
        baseRates: Map<String, Double>,
        baseFallbackKeys: List<String>,
        obsWeights: Map<String, Double>,
        obsTotalWeight: Double,
        baseWeight: Double,
        historyWeight: Double,
    ): Map<String, Double> {
        val normalizedBase = LinkedHashMap<String, Double>()
        if (baseRates.isNotEmpty()) {
            val baseScale = detectPercentScale(baseRates.values)
            for ((k, v) in baseRates) {
                normalizedBase[k] = v * baseScale
            }
        } else {
            baseFallbackKeys.forEachIndexed { idx, k ->
                normalizedBase[k] = (60.0 - idx * 10.0).coerceAtLeast(10.0)
            }
        }

        val allKeys = (normalizedBase.keys + obsWeights.keys).distinct()
        val result = LinkedHashMap<String, Double>(allKeys.size)
        for (k in allKeys) {
            val bVal = normalizedBase[k] ?: 0.0
            val hVal = if (obsTotalWeight > 0.0) {
                ((obsWeights[k] ?: 0.0) / obsTotalWeight) * 100.0
            } else {
                0.0
            }
            val blended = if (obsWeights.containsKey(k)) {
                bVal * baseWeight + hVal * historyWeight
            } else {
                bVal * baseWeight
            }
            if (blended > 0.5) {
                result[k] = blended
            }
        }
        return result
    }

    private fun cacheFile(): File = File(appContext.filesDir, CACHE_FILE_NAME)
    private fun historySnapshotDir(): File = File(appContext.filesDir, HISTORY_SNAPSHOT_DIR)

    private fun loadBaseIntoMemoryLocked() {
        val cached = cacheFile()
        val fromCache = if (cached.exists()) {
            try {
                parseJson(cached.readText(Charsets.UTF_8))
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        baseItems = if (fromCache.isNotEmpty()) {
            fromCache
        } else {
            loadFromAssets()
        }
    }

    private fun loadFromAssets(): List<PokemonMetaPrior> {
        val raw = try {
            appContext.assets.open(ASSET_FILE_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            return emptyList()
        }
        return parseJson(raw)
    }

    private fun parseJson(raw: String): List<PokemonMetaPrior> {
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<PokemonMetaPrior>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("pokemonName", "").trim()
                if (name.isEmpty()) continue
                val rank = if (obj.has("rank") && !obj.isNull("rank")) obj.optInt("rank") else null
                val pid = if (obj.has("pokemonId") && !obj.isNull("pokemonId")) obj.optInt("pokemonId") else null
                val usageRate = if (obj.has("usageRate") && !obj.isNull("usageRate")) {
                    obj.optDouble("usageRate", Double.NaN).takeIf { !it.isNaN() }
                } else {
                    null
                }
                result.add(
                    PokemonMetaPrior(
                        rank = rank,
                        pokemonId = pid,
                        pokemonName = name,
                        usageRate = usageRate,
                        topMoves = parseStringList(obj.optJSONArray("topMoves")),
                        moveRates = parseRateMap(obj.optJSONObject("moveRates")),
                        topItems = parseStringList(obj.optJSONArray("topItems")),
                        itemRates = parseRateMap(obj.optJSONObject("itemRates")),
                        topAbilities = parseStringList(obj.optJSONArray("topAbilities")),
                        abilityRates = parseRateMap(obj.optJSONObject("abilityRates")),
                        topNatures = parseStringList(obj.optJSONArray("topNatures")),
                        natureRates = parseRateMap(obj.optJSONObject("natureRates")),
                        topTeammates = parseStringList(obj.optJSONArray("topTeammates")),
                        teammateRates = parseRateMap(obj.optJSONObject("teammateRates")),
                        spreads = parseSpreads(obj.optJSONArray("spreads")),
                    ),
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list
    }

    private fun parseRateMap(obj: JSONObject?): Map<String, Double> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, Double>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optDouble(k, Double.NaN)
            if (!v.isNaN()) {
                map[k] = v
            }
        }
        return map
    }

    private fun parseSpreads(arr: JSONArray?): List<UsageSpreadHint> {
        if (arr == null) return emptyList()
        val list = ArrayList<UsageSpreadHint>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val evObj = obj.optJSONObject("ev") ?: continue
            val ev = StatSet(
                hp = evObj.optInt("hp", 0),
                attack = evObj.optInt("atk", 0),
                defense = evObj.optInt("def", 0),
                spAttack = evObj.optInt("spa", 0),
                spDefense = evObj.optInt("spd", 0),
                speed = evObj.optInt("spe", 0),
            )
            val nature = NatureModifier(
                up = parseStatType(obj.optString("natureUp", "")),
                down = parseStatType(obj.optString("natureDown", "")),
            )
            list.add(
                UsageSpreadHint(
                    label = obj.optString("label", "標準"),
                    usageRate = obj.optDouble("usageRate", 0.0),
                    ev = ev,
                    nature = nature,
                ),
            )
        }
        return list
    }

    private fun parseStatType(code: String): StatType? = when (code.trim().uppercase()) {
        "ATTACK", "ATK", "A" -> StatType.ATTACK
        "DEFENSE", "DEF", "B" -> StatType.DEFENSE
        "SP_ATTACK", "SPA", "C" -> StatType.SP_ATTACK
        "SP_DEFENSE", "SPD", "D" -> StatType.SP_DEFENSE
        "SPEED", "SPE", "S" -> StatType.SPEED
        else -> null
    }

    companion object {
        private const val ASSET_FILE_NAME = "meta_priors.json"
        private const val CACHE_FILE_NAME = "meta_priors_cached.json"
        private const val HISTORY_SNAPSHOT_DIR = "meta_history"
        private const val MAX_HISTORY_SNAPSHOT_DAYS = 7
        private const val MAX_HISTORY_MATCHES_TO_SCAN = 120
        private const val HISTORY_HALF_LIFE_DAYS = 14.0
        private const val MILLIS_PER_DAY = 86_400_000.0
        private const val SURGE_THRESHOLD_PERCENT = 5.0

        private val lock = Any()

        @Volatile
        private var isLoaded = false
        private var baseItems: List<PokemonMetaPrior> = emptyList()
        private var allItems: List<PokemonMetaPrior> = emptyList()
        private var byId: Map<Int, PokemonMetaPrior> = emptyMap()
        private var byName: Map<String, PokemonMetaPrior> = emptyMap()
        private var byNormalizedName: Map<String, PokemonMetaPrior> = emptyMap()
        private var lastPersonalObsByName: Map<String, PersonalObservationBucket> = emptyMap()
        private var lastPersonalObsById: Map<Int, PersonalObservationBucket> = emptyMap()

        @Volatile
        private var selfPlayPriors: SelfPlayPriorsData? = null

        fun updateSelfPlayPriors(data: SelfPlayPriorsData) {
            selfPlayPriors = data
        }

        fun getSelfPlayPriors(): SelfPlayPriorsData? = selfPlayPriors

        fun getSelfPlayWinRate(pokemonId: Int, minGames: Int = 20): Double? {
            val stat = selfPlayPriors?.statsByPokemonId?.get(pokemonId) ?: return null
            return if (stat.games >= minGames) stat.winRate else null
        }
    }
}