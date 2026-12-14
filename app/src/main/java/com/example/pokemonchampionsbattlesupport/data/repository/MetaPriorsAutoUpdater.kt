package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import android.util.Log
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class MetaPriorsUpdateResult {
    data class Updated(val entryCount: Int, val updatedAtMs: Long) : MetaPriorsUpdateResult()
    data class Skipped(val reason: String) : MetaPriorsUpdateResult()
    data class Failed(val message: String) : MetaPriorsUpdateResult()
}

class MetaPriorsAutoUpdater(context: Context) {
    private val appContext = context.applicationContext
    private val settingsRepo = AppSettingsRepository.getInstance(appContext)
    private val registry = MetaPriorRegistry(appContext)
    private val selfPlayRepo = SelfPlayPriorsRepository(appContext)

    /**
     * アプリ起動時にローカルキャッシュ済みの自己対戦データを即時ロードする。
     */
    suspend fun loadCachedSelfPlayPriors() {
        selfPlayRepo.loadCached()?.let { cached ->
            MetaPriorRegistry.updateSelfPlayPriors(cached)
        }
    }

    /**
     * 自己対戦データ（self_play_priors.json）のみを単独で手動更新する。
     */
    suspend fun updateSelfPlayPriors(
        url: String = SelfPlayPriorsRepository.RAW_JSON_URL,
    ): Result<SelfPlayPriorsData> = updateMutex.withLock {
        selfPlayRepo.downloadAndSave(url).onSuccess { data ->
            MetaPriorRegistry.updateSelfPlayPriors(data)
            Log.d("MetaPriorsAutoUpdater", "SelfPlay手動更新完了: ${data.totalGames}試合")
        }.onFailure { e ->
            Log.w("MetaPriorsAutoUpdater", "SelfPlay手動更新失敗: ${e.message}")
        }
    }

    /**
     * 毎日6:00以降で本日の更新がまだ済んでいない場合に自動更新する。
     */
    suspend fun syncIfDue(): MetaPriorsUpdateResult {
        loadCachedSelfPlayPriors()
        val settings = settingsRepo.settings.value
        if (settings.metaPriorsUpdateUrl.isBlank()) {
            return MetaPriorsUpdateResult.Skipped("更新元URLが未設定です")
        }
        if (!settings.isDueForScheduledUpdate()) {
            return MetaPriorsUpdateResult.Skipped("本日の更新は完了済みです")
        }
        return executeUpdate(settings.metaPriorsUpdateUrl)
    }

    /**
     * 設定画面の「今すぐ更新」から手動実行する（使用率＋自己対戦の両方を更新）。
     */
    suspend fun forceUpdate(): MetaPriorsUpdateResult {
        val url = settingsRepo.settings.value.metaPriorsUpdateUrl.trim()
        if (url.isBlank()) {
            // 使用率URLが空でも自己対戦データだけは更新を試みる
            val selfPlayResult = updateSelfPlayPriors()
            return selfPlayResult.fold(
                onSuccess = { data ->
                    MetaPriorsUpdateResult.Updated(
                        entryCount = data.statsByPokemonId.size,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                },
                onFailure = { e ->
                    MetaPriorsUpdateResult.Failed("自己対戦更新失敗: ${e.message}")
                },
            )
        }
        return executeUpdate(url)
    }

    /**
     * ダウンロード済みキャッシュを削除し、アプリ同梱データへ戻す。
     */
    fun clearRemoteCache(): Boolean {
        settingsRepo.setLastMetaPriorsUpdatedMs(0L)
        return registry.clearCache()
    }

    private suspend fun executeUpdate(rawUrl: String): MetaPriorsUpdateResult = updateMutex.withLock {
        val result = registry.refreshFromRemote(rawUrl)

        // 使用率の成否にかかわらず自己対戦データも更新する
        val selfPlayResult = selfPlayRepo.downloadAndSave(SelfPlayPriorsRepository.RAW_JSON_URL)
            .onSuccess { data ->
                MetaPriorRegistry.updateSelfPlayPriors(data)
                Log.d("MetaPriorsAutoUpdater", "SelfPlay更新完了: ${data.totalGames}試合")
            }
            .onFailure { e ->
                Log.w("MetaPriorsAutoUpdater", "SelfPlay更新失敗: ${e.message}")
            }

        if (result.success) {
            val nowMs = System.currentTimeMillis()
            settingsRepo.setLastMetaPriorsUpdatedMs(nowMs)
            registry.syncWithPersonalHistory()
            MetaPriorsUpdateResult.Updated(
                entryCount = result.count,
                updatedAtMs = nowMs,
            )
        } else if (selfPlayResult.isSuccess) {
            val data = selfPlayResult.getOrThrow()
            MetaPriorsUpdateResult.Updated(
                entryCount = data.statsByPokemonId.size,
                updatedAtMs = System.currentTimeMillis(),
            )
        } else {
            MetaPriorsUpdateResult.Failed(result.message)
        }
    }

    companion object {
        private val updateMutex = Mutex()
    }
}