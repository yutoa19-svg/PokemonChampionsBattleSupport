package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import com.example.pokemonchampionsbattlesupport.domain.estimator.UsageSpreadHint
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class PokemonMetaPrior(
    val rank: Int? = null,
    val pokemonId: Int?,
    val pokemonName: String,
    val topMoves: List<String>,
    val moveRates: Map<String, Double> = emptyMap(),
    val topItems: List<String>,
    val itemRates: Map<String, Double> = emptyMap(),
    val topAbilities: List<String>,
    val abilityRates: Map<String, Double> = emptyMap(),
    val topTeammates: List<String> = emptyList(),
    val teammateRates: Map<String, Double> = emptyMap(),
    val spreads: List<UsageSpreadHint>,
)

data class MetaUpdateResult(
    val success: Boolean,
    val count: Int = 0,
    val message: String,
)

/**
 * 使用率順位・採用技・持ち物・特性・相方・配分を読み込むレジストリ。
 * - 方式Bで取得したローカルキャッシュ（filesDir）があれば優先読み込み
 * - キャッシュ未作成時は assets/meta_priors.json（方式A）へ自動フォールバック
 */
class MetaPriorRegistry(context: Context) {
    private val appContext = context.applicationContext

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(lock) {
            if (isLoaded) return
            loadIntoMemoryLocked()
            isLoaded = true
        }
    }

    fun reload() {
        synchronized(lock) {
            loadIntoMemoryLocked()
            isLoaded = true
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
        val found = (if (pokemonId != null) byId[pokemonId] else null)
            ?: byName[pokemonName.trim()]
            ?: return null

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

    /**
     * GitHub Raw URL 等から最新の meta_priors.json を取得し、検証成功時のみローカルキャッシュへ保存する。
     */
    suspend fun refreshFromRemote(rawUrl: String): MetaUpdateResult = withContext(Dispatchers.IO) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            return@withContext MetaUpdateResult(
                success = false,
                message = "取得URLが設定されていません",
            )
        }

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(trimmedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/json")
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

            synchronized(lock) {
                applyLoadedListLocked(parsed)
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

    private fun cacheFile(): File = File(appContext.filesDir, CACHE_FILE_NAME)

    private fun loadIntoMemoryLocked() {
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

        val list = if (fromCache.isNotEmpty()) {
            fromCache
        } else {
            loadFromAssets()
        }
        applyLoadedListLocked(list)
    }

    private fun applyLoadedListLocked(list: List<PokemonMetaPrior>) {
        allItems = list
        byId = list.mapNotNull { p -> p.pokemonId?.let { it to p } }.toMap()
        byName = list.associateBy { it.pokemonName.trim() }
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
                result.add(
                    PokemonMetaPrior(
                        rank = rank,
                        pokemonId = pid,
                        pokemonName = name,
                        topMoves = parseStringList(obj.optJSONArray("topMoves")),
                        moveRates = parseRateMap(obj.optJSONObject("moveRates")),
                        topItems = parseStringList(obj.optJSONArray("topItems")),
                        itemRates = parseRateMap(obj.optJSONObject("itemRates")),
                        topAbilities = parseStringList(obj.optJSONArray("topAbilities")),
                        abilityRates = parseRateMap(obj.optJSONObject("abilityRates")),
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

        private val lock = Any()

        @Volatile
        private var isLoaded = false
        private var allItems: List<PokemonMetaPrior> = emptyList()
        private var byId: Map<Int, PokemonMetaPrior> = emptyMap()
        private var byName: Map<String, PokemonMetaPrior> = emptyMap()
    }
}