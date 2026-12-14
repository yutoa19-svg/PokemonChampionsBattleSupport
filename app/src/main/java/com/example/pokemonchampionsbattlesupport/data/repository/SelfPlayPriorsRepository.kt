package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class PokemonPriorStat(
    val pokemonId: Int,
    val name: String,
    val games: Int,
    val wins: Int,
    val winRate: Double,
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
     * アプリ内に保存済みのJSONを読み込む（未取得の場合はnull）
     */
    suspend fun loadCached(): SelfPlayPriorsData? = withContext(Dispatchers.IO) {
        if (!localFile.exists()) return@withContext null
        runCatching {
            parseJson(localFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun parseJson(jsonText: String): SelfPlayPriorsData {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("pokemon_stats")
        val map = HashMap<Int, PokemonPriorStat>()

        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val stat = PokemonPriorStat(
                    pokemonId = obj.getInt("pokemon_id"),
                    name = obj.optString("name", ""),
                    games = obj.optInt("games", 0),
                    wins = obj.optInt("wins", 0),
                    winRate = obj.optDouble("win_rate", 0.5),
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