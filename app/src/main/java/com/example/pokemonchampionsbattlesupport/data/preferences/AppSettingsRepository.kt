package com.example.pokemonchampionsbattlesupport.data.preferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppModeSettings(
    val analysisModeEnabled: Boolean = true,
    val historyModeEnabled: Boolean = true,
    val analyticsModeEnabled: Boolean = true,
)

class AppSettingsRepository private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppModeSettings> = _settings.asStateFlow()

    fun setAnalysisModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANALYSIS_MODE, enabled).apply()
        _settings.value = readSettings()
    }

    fun setHistoryModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HISTORY_MODE, enabled).apply()
        _settings.value = readSettings()
    }

    fun setAnalyticsModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANALYTICS_MODE, enabled).apply()
        _settings.value = readSettings()
    }

    private fun readSettings(): AppModeSettings {
        return AppModeSettings(
            analysisModeEnabled = prefs.getBoolean(KEY_ANALYSIS_MODE, true),
            historyModeEnabled = prefs.getBoolean(KEY_HISTORY_MODE, true),
            analyticsModeEnabled = prefs.getBoolean(KEY_ANALYTICS_MODE, true),
        )
    }

    companion object {
        private const val PREFS_NAME = "pcbs_mode_settings"
        private const val KEY_ANALYSIS_MODE = "analysis_mode_enabled"
        private const val KEY_HISTORY_MODE = "history_mode_enabled"
        private const val KEY_ANALYTICS_MODE = "analytics_mode_enabled"

        @Volatile
        private var instance: AppSettingsRepository? = null

        fun getInstance(context: Context): AppSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: AppSettingsRepository(context).also { instance = it }
            }
        }
    }
}