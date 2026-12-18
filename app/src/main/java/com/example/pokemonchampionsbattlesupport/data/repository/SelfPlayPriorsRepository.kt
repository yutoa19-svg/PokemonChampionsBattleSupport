package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class SelfPlaySetStat(
    val role: String,
    val item: String?,
    val moves: List<String>,
    val games: Int,
    val winRate: Double,
    val leadRate: Double,
)

data class PokemonPriorStat(
    val pokemonId: Int,
    val name: String,
    val games: Int,
    val wins: Int,
    val winRate: Double,
    val pickRate: Double = 0.0,
    val leadRate: Double = 0.33,
    val topSets: List<SelfPlaySetStat> = emptyList(),
)

data class SelfPlayPriorsData(
    val updatedAt: String,
    val totalGames: Int,
    val searchDepth: Int,
    val avgTurns: Double,
    val statsByPokemonId: Map<Int, PokemonPriorStat>,
)

class SelfPlayPriorsRepository(private val context: Context) {

    companion object {
        const val RAW_JSON_URL =
            "https://raw.githubusercontent.com/yutoa19-svg/PokemonChampionsBattleSupport/main/self_play_priors.json"
        private const val LOCAL_FILE_NAME = "self_play_priors.json"
    }

    private val localFile: File
        get() = File(context.filesDir, LOCAL_FILE_NAME)

    /**
     * GitHubから最新のJSONをダウンロードしてアプリ内に保存し、パース結果を返す
     */
    suspend fun downloadAndSave(urlString: String = RAW_JSON_URL): Result<SelfPlayPriorsData> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sep = if (urlString.contains("?")) "&" else "?"
                val nocacheUrl = "$urlString${sep}t=${System.currentTimeMillis()}"
                val conn = (URL(nocacheUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Pragma", "no-cache")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        error("HTTPエラー: $code")
                    }
                    val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val parsed = parseJson(jsonText)
                    localFile.writeText(jsonText, Charsets.UTF_8)
                    parsed
                } finally {
                    conn.disconnect()
                }
            }
        }

    /**
     * 保存済みJSONまたは内蔵assets/self_play_priors.jsonを読み込む（更新日時が新しい方を優先）
     */
    suspend fun loadCached(): SelfPlayPriorsData? = withContext(Dispatchers.IO) {
        val localData = if (localFile.exists()) {
            runCatching { parseJson(localFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else null

        val assetData = runCatching {
            context.assets.open(LOCAL_FILE_NAME).bufferedReader(Charsets.UTF_8).use {
                parseJson(it.readText())
            }
        }.getOrNull()

        when {
            localData != null && assetData != null -> {
                val localKey = normalizeUpdatedAtKey(localData.updatedAt)
                val assetKey = normalizeUpdatedAtKey(assetData.updatedAt)
                when {
                    localKey.isNotEmpty() && assetKey.isNotEmpty() && localKey != assetKey ->
                        if (localKey > assetKey) localData else assetData
                    localKey.isNotEmpty() && assetKey.isEmpty() -> localData
                    localKey.isEmpty() && assetKey.isNotEmpty() -> assetData
                    else -> if (localData.totalGames >= assetData.totalGames) localData else assetData
                }
            }
            localData != null -> localData
            else -> assetData
        }
    }

    private fun normalizeUpdatedAtKey(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.substringBefore("+").substringBefore("Z").substringBefore(".")
    }

    private fun parseJson(jsonText: String): SelfPlayPriorsData {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("pokemon_stats")
        val map = HashMap<Int, PokemonPriorStat>()

        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val setsJson = obj.optJSONArray("top_sets")
                val topSets = mutableListOf<SelfPlaySetStat>()
                if (setsJson != null) {
                    for (j in 0 until setsJson.length()) {
                        val sObj = setsJson.optJSONObject(j) ?: continue
                        val rawItem = sObj.optString("item", "").trim()
                        val item = rawItem.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                        val movesArr = sObj.optJSONArray("moves")
                        val moves = mutableListOf<String>()
                        if (movesArr != null) {
                            for (k in 0 until movesArr.length()) {
                                val mv = movesArr.optString(k, "").trim()
                                if (mv.isNotEmpty()) moves.add(mv)
                            }
                        }
                        topSets.add(
                            SelfPlaySetStat(
                                role = sObj.optString("role", "attacker"),
                                item = item,
                                moves = moves,
                                games = sObj.optInt("games", 0),
                                winRate = sObj.optDouble("win_rate", 0.5),
                                leadRate = sObj.optDouble("lead_rate", 0.33),
                            ),
                        )
                    }
                }
                val stat = PokemonPriorStat(
                    pokemonId = obj.getInt("pokemon_id"),
                    name = obj.optString("name", ""),
                    games = obj.optInt("games", 0),
                    wins = obj.optInt("wins", 0),
                    winRate = obj.optDouble("win_rate", 0.5),
                    pickRate = obj.optDouble("pick_rate", 0.0),
                    leadRate = obj.optDouble("lead_rate", 0.33),
                    topSets = topSets,
                )
                map[stat.pokemonId] = stat
            }
        }

        return SelfPlayPriorsData(
            updatedAt = root.optString("updated_at", ""),
            totalGames = root.optInt("total_games", 0),
            searchDepth = root.optInt("search_depth", 0),
            avgTurns = root.optDouble("avg_turns", 0.0),
            statsByPokemonId = map,
        )
    }
}
