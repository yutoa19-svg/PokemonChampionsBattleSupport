package com.example.pokemonchampionsbattlesupport.data.preferences

import android.content.Context
import com.example.pokemonchampionsbattlesupport.capture.RoiCalibrationConfig
import com.example.pokemonchampionsbattlesupport.capture.RoiRegionGroup
import com.example.pokemonchampionsbattlesupport.capture.RoiRegionOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

enum class OverlayTarget(
    val key: String,
    val label: String,
    val defaultPosX: Float,
    val defaultPosY: Float,
    val defaultWidthRatio: Float,
) {
    ACTION_EVAL(
        key = "action",
        label = "行動評価",
        defaultPosX = 0.02f,
        defaultPosY = 0.37f,
        defaultWidthRatio = 0.34f,
    ),
    OPPONENT_INTEL(
        key = "opponent",
        label = "型予測",
        defaultPosX = 0.28f,
        defaultPosY = 0.00f,
        defaultWidthRatio = 0.37f,
    ),
    SELECTION(
        key = "selection",
        label = "選出",
        defaultPosX = 0.34f,
        defaultPosY = 0.16f,
        defaultWidthRatio = 0.32f,
    ),
}

enum class MetaBlendPreset(
    val key: String,
    val label: String,
    val baseWeight: Double,
    val historyWeight: Double,
    val trendBonusWeight: Double,
) {
    STATS_HEAVY(
        key = "stats_heavy",
        label = "統計重視",
        baseWeight = 0.85,
        historyWeight = 0.10,
        trendBonusWeight = 0.05,
    ),
    BALANCED(
        key = "balanced",
        label = "バランス",
        baseWeight = 0.65,
        historyWeight = 0.25,
        trendBonusWeight = 0.10,
    ),
    HISTORY_TREND(
        key = "history_trend",
        label = "履歴・流行重視",
        baseWeight = 0.40,
        historyWeight = 0.45,
        trendBonusWeight = 0.15,
    );

    companion object {
        fun fromKey(key: String?): MetaBlendPreset =
            entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

data class OverlaySlotConfig(
    val enabled: Boolean = true,
    val posX: Float,
    val posY: Float,
    val scale: Float = 1.0f,
) {
    companion object {
        const val MIN_SCALE = 0.75f
        const val MAX_SCALE = 1.30f

        fun defaultFor(target: OverlayTarget): OverlaySlotConfig = OverlaySlotConfig(
            enabled = true,
            posX = target.defaultPosX,
            posY = target.defaultPosY,
            scale = 1.0f,
        )
    }
}

data class AppModeSettings(
    val analysisModeEnabled: Boolean = true,
    val autoSelectPartyOnSelection: Boolean = true,
    val historyModeEnabled: Boolean = true,
    val analyticsModeEnabled: Boolean = true,
    val captureIntervalMs: Long = 850L,
    val skipStaticFrames: Boolean = true,
    val lowPowerResolution: Boolean = false,
    val defaultTranslucentOverlay: Boolean = false,
    val roiOffsetX: Float = 0f,
    val roiOffsetY: Float = 0f,
    val roiRegionOffsets: Map<RoiRegionGroup, RoiRegionOffset> = emptyMap(),
    val showRoiGuideOverlay: Boolean = false,
    val actionOverlay: OverlaySlotConfig = OverlaySlotConfig.defaultFor(OverlayTarget.ACTION_EVAL),
    val opponentOverlay: OverlaySlotConfig = OverlaySlotConfig.defaultFor(OverlayTarget.OPPONENT_INTEL),
    val selectionOverlay: OverlaySlotConfig = OverlaySlotConfig.defaultFor(OverlayTarget.SELECTION),
    val showFieldBadges: Boolean = true,
    val showPredictedBackline: Boolean = true,
    val showActualStatsInCard: Boolean = true,
    // 使用率データの自動更新（毎日 6:00 固定）
    val metaPriorsUpdateUrl: String = DEFAULT_META_PRIORS_UPDATE_URL,
    val lastMetaPriorsUpdatedMs: Long = 0L,
    // 統計・対戦履歴・トレンドの合成設定
    val usePersonalHistoryInMeta: Boolean = true,
    val metaBlendPreset: MetaBlendPreset = MetaBlendPreset.BALANCED,
) {
    fun configFor(target: OverlayTarget): OverlaySlotConfig = when (target) {
        OverlayTarget.ACTION_EVAL -> actionOverlay
        OverlayTarget.OPPONENT_INTEL -> opponentOverlay
        OverlayTarget.SELECTION -> selectionOverlay
    }

    fun roiOffsetFor(group: RoiRegionGroup): RoiRegionOffset =
        roiRegionOffsets[group] ?: RoiRegionOffset()

    fun toRoiCalibrationConfig(): RoiCalibrationConfig = RoiCalibrationConfig(
        offsetX = roiOffsetX,
        offsetY = roiOffsetY,
        regionOffsets = roiRegionOffsets,
    )

    /**
     * アーカイブ取得時間帯機能は廃止済みのため常に false を返す（互換用）。
     */
    fun isInDataCollectionWindow(
        @Suppress("UNUSED_PARAMETER") hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): Boolean = false

    /**
     * 固定の更新時刻（毎日 6:00）を過ぎており、まだ今日の分を更新していないか判定する。
     */
    fun isDueForScheduledUpdate(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (metaPriorsUpdateUrl.isBlank()) return false
        val targetCal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, FIXED_USAGE_UPDATE_HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val latestScheduledMs = if (nowMs >= targetCal.timeInMillis) {
            targetCal.timeInMillis
        } else {
            targetCal.apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        }
        return lastMetaPriorsUpdatedMs < latestScheduledMs
    }

    companion object {
        const val FIXED_USAGE_UPDATE_HOUR = 6
        const val DEFAULT_META_PRIORS_UPDATE_URL =
            "https://raw.githubusercontent.com/yutoa19-svg/PokemonChampionsBattleSupport/main/app/src/main/assets/meta_priors.json"
    }
}

class AppSettingsRepository private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppModeSettings> = _settings.asStateFlow()

    fun setAnalysisModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANALYSIS_MODE, enabled).apply()
        _settings.value = readSettings()
    }

    fun setAutoSelectPartyOnSelection(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SELECT_PARTY_ON_SELECTION, enabled).apply()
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

    fun setCaptureIntervalMs(intervalMs: Long) {
        val clamped = intervalMs.coerceIn(400L, 2500L)
        prefs.edit().putLong(KEY_CAPTURE_INTERVAL_MS, clamped).apply()
        _settings.value = readSettings()
    }

    fun setSkipStaticFrames(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SKIP_STATIC_FRAMES, enabled).apply()
        _settings.value = readSettings()
    }

    fun setLowPowerResolution(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOW_POWER_RESOLUTION, enabled).apply()
        _settings.value = readSettings()
    }

    fun setDefaultTranslucentOverlay(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEFAULT_TRANSLUCENT, enabled).apply()
        _settings.value = readSettings()
    }

    fun setRoiOffsets(offsetX: Float, offsetY: Float) {
        prefs.edit()
            .putFloat(KEY_ROI_OFFSET_X, offsetX.coerceIn(-0.05f, 0.05f))
            .putFloat(KEY_ROI_OFFSET_Y, offsetY.coerceIn(-0.05f, 0.05f))
            .apply()
        _settings.value = readSettings()
    }

    fun setRoiRegionOffset(group: RoiRegionGroup, offsetX: Float, offsetY: Float) {
        prefs.edit()
            .putFloat(keyRoiRegionOffsetX(group), offsetX.coerceIn(-0.08f, 0.08f))
            .putFloat(keyRoiRegionOffsetY(group), offsetY.coerceIn(-0.08f, 0.08f))
            .apply()
        _settings.value = readSettings()
    }

    fun resetRoiRegionOffset(group: RoiRegionGroup) {
        prefs.edit()
            .putFloat(keyRoiRegionOffsetX(group), 0f)
            .putFloat(keyRoiRegionOffsetY(group), 0f)
            .apply()
        _settings.value = readSettings()
    }

    fun resetAllRoiOffsets() {
        val editor = prefs.edit()
            .putFloat(KEY_ROI_OFFSET_X, 0f)
            .putFloat(KEY_ROI_OFFSET_Y, 0f)
        RoiRegionGroup.entries.forEach { group ->
            editor.putFloat(keyRoiRegionOffsetX(group), 0f)
            editor.putFloat(keyRoiRegionOffsetY(group), 0f)
        }
        editor.apply()
        _settings.value = readSettings()
    }

    fun setShowRoiGuideOverlay(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_ROI_GUIDE_OVERLAY, enabled).apply()
        _settings.value = readSettings()
    }

    fun setOverlayEnabled(target: OverlayTarget, enabled: Boolean) {
        prefs.edit().putBoolean(keyOverlayEnabled(target), enabled).apply()
        _settings.value = readSettings()
    }

    fun setOverlayPosition(target: OverlayTarget, posX: Float, posY: Float) {
        prefs.edit()
            .putFloat(keyOverlayPosX(target), posX.coerceIn(0f, 0.90f))
            .putFloat(keyOverlayPosY(target), posY.coerceIn(0f, 0.90f))
            .apply()
        _settings.value = readSettings()
    }

    fun setOverlayScale(target: OverlayTarget, scale: Float) {
        val clamped = scale.coerceIn(OverlaySlotConfig.MIN_SCALE, OverlaySlotConfig.MAX_SCALE)
        prefs.edit().putFloat(keyOverlayScale(target), clamped).apply()
        _settings.value = readSettings()
    }

    fun resetOverlay(target: OverlayTarget) {
        val def = OverlaySlotConfig.defaultFor(target)
        prefs.edit()
            .putBoolean(keyOverlayEnabled(target), def.enabled)
            .putFloat(keyOverlayPosX(target), def.posX)
            .putFloat(keyOverlayPosY(target), def.posY)
            .putFloat(keyOverlayScale(target), def.scale)
            .apply()
        _settings.value = readSettings()
    }

    fun resetAllOverlays() {
        val editor = prefs.edit()
        OverlayTarget.entries.forEach { target ->
            val def = OverlaySlotConfig.defaultFor(target)
            editor.putBoolean(keyOverlayEnabled(target), def.enabled)
            editor.putFloat(keyOverlayPosX(target), def.posX)
            editor.putFloat(keyOverlayPosY(target), def.posY)
            editor.putFloat(keyOverlayScale(target), def.scale)
        }
        editor.putBoolean(KEY_SHOW_FIELD_BADGES, true)
        editor.putBoolean(KEY_SHOW_PREDICTED_BACKLINE, true)
        editor.apply()
        _settings.value = readSettings()
    }

    fun setShowFieldBadges(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_FIELD_BADGES, enabled).apply()
        _settings.value = readSettings()
    }

    fun setShowPredictedBackline(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_PREDICTED_BACKLINE, enabled).apply()
        _settings.value = readSettings()
    }

    fun setShowActualStatsInCard(showActual: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_ACTUAL_STATS_IN_CARD, showActual).apply()
        _settings.value = readSettings()
    }

    fun setMetaPriorsUpdateUrl(url: String) {
        prefs.edit().putString(KEY_META_PRIORS_UPDATE_URL, url.trim()).apply()
        _settings.value = readSettings()
    }

    fun setLastMetaPriorsUpdatedMs(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_META_PRIORS_UPDATED_MS, epochMs).apply()
        _settings.value = readSettings()
    }

    fun setUsePersonalHistoryInMeta(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_USE_PERSONAL_HISTORY_IN_META, enabled).apply()
        _settings.value = readSettings()
    }

    fun setMetaBlendPreset(preset: MetaBlendPreset) {
        prefs.edit().putString(KEY_META_BLEND_PRESET, preset.key).apply()
        _settings.value = readSettings()
    }

    private fun readOverlayConfig(target: OverlayTarget): OverlaySlotConfig {
        val def = OverlaySlotConfig.defaultFor(target)
        return OverlaySlotConfig(
            enabled = prefs.getBoolean(keyOverlayEnabled(target), def.enabled),
            posX = prefs.getFloat(keyOverlayPosX(target), def.posX).coerceIn(0f, 0.90f),
            posY = prefs.getFloat(keyOverlayPosY(target), def.posY).coerceIn(0f, 0.90f),
            scale = prefs.getFloat(keyOverlayScale(target), def.scale)
                .coerceIn(OverlaySlotConfig.MIN_SCALE, OverlaySlotConfig.MAX_SCALE),
        )
    }

    private fun readRoiRegionOffsets(): Map<RoiRegionGroup, RoiRegionOffset> {
        return RoiRegionGroup.entries.associateWith { group ->
            RoiRegionOffset(
                offsetX = prefs.getFloat(keyRoiRegionOffsetX(group), 0f).coerceIn(-0.08f, 0.08f),
                offsetY = prefs.getFloat(keyRoiRegionOffsetY(group), 0f).coerceIn(-0.08f, 0.08f),
            )
        }
    }

    private fun readSettings(): AppModeSettings {
        val savedUrl = prefs.getString(KEY_META_PRIORS_UPDATE_URL, null)?.trim().orEmpty()
        val effectiveUrl = savedUrl.ifBlank { AppModeSettings.DEFAULT_META_PRIORS_UPDATE_URL }
        return AppModeSettings(
            analysisModeEnabled = prefs.getBoolean(KEY_ANALYSIS_MODE, true),
            autoSelectPartyOnSelection = prefs.getBoolean(KEY_AUTO_SELECT_PARTY_ON_SELECTION, true),
            historyModeEnabled = prefs.getBoolean(KEY_HISTORY_MODE, true),
            analyticsModeEnabled = prefs.getBoolean(KEY_ANALYTICS_MODE, true),
            captureIntervalMs = prefs.getLong(KEY_CAPTURE_INTERVAL_MS, 850L).coerceIn(400L, 2500L),
            skipStaticFrames = prefs.getBoolean(KEY_SKIP_STATIC_FRAMES, true),
            lowPowerResolution = prefs.getBoolean(KEY_LOW_POWER_RESOLUTION, false),
            defaultTranslucentOverlay = prefs.getBoolean(KEY_DEFAULT_TRANSLUCENT, false),
            roiOffsetX = prefs.getFloat(KEY_ROI_OFFSET_X, 0f).coerceIn(-0.05f, 0.05f),
            roiOffsetY = prefs.getFloat(KEY_ROI_OFFSET_Y, 0f).coerceIn(-0.05f, 0.05f),
            roiRegionOffsets = readRoiRegionOffsets(),
            showRoiGuideOverlay = prefs.getBoolean(KEY_SHOW_ROI_GUIDE_OVERLAY, false),
            actionOverlay = readOverlayConfig(OverlayTarget.ACTION_EVAL),
            opponentOverlay = readOverlayConfig(OverlayTarget.OPPONENT_INTEL),
            selectionOverlay = readOverlayConfig(OverlayTarget.SELECTION),
            showFieldBadges = prefs.getBoolean(KEY_SHOW_FIELD_BADGES, true),
            showPredictedBackline = prefs.getBoolean(KEY_SHOW_PREDICTED_BACKLINE, true),
            showActualStatsInCard = prefs.getBoolean(KEY_SHOW_ACTUAL_STATS_IN_CARD, true),
            metaPriorsUpdateUrl = effectiveUrl,
            lastMetaPriorsUpdatedMs = prefs.getLong(KEY_LAST_META_PRIORS_UPDATED_MS, 0L),
            usePersonalHistoryInMeta = prefs.getBoolean(KEY_USE_PERSONAL_HISTORY_IN_META, true),
            metaBlendPreset = MetaBlendPreset.fromKey(prefs.getString(KEY_META_BLEND_PRESET, null)),
        )
    }

    companion object {
        private const val PREFS_NAME = "pcbs_mode_settings"
        private const val KEY_ANALYSIS_MODE = "analysis_mode_enabled"
        private const val KEY_AUTO_SELECT_PARTY_ON_SELECTION = "analysis_auto_select_party_on_selection"
        private const val KEY_HISTORY_MODE = "history_mode_enabled"
        private const val KEY_ANALYTICS_MODE = "analytics_mode_enabled"
        private const val KEY_CAPTURE_INTERVAL_MS = "capture_interval_ms"
        private const val KEY_SKIP_STATIC_FRAMES = "skip_static_frames"
        private const val KEY_LOW_POWER_RESOLUTION = "low_power_resolution"
        private const val KEY_DEFAULT_TRANSLUCENT = "default_translucent_overlay"
        private const val KEY_ROI_OFFSET_X = "roi_offset_x"
        private const val KEY_ROI_OFFSET_Y = "roi_offset_y"
        private const val KEY_SHOW_ROI_GUIDE_OVERLAY = "roi_show_guide_overlay"
        private const val KEY_SHOW_FIELD_BADGES = "overlay_show_field_badges"
        private const val KEY_SHOW_PREDICTED_BACKLINE = "overlay_show_predicted_backline"
        private const val KEY_SHOW_ACTUAL_STATS_IN_CARD = "ui_show_actual_stats_in_card"
        private const val KEY_META_PRIORS_UPDATE_URL = "schedule_meta_priors_update_url"
        private const val KEY_LAST_META_PRIORS_UPDATED_MS = "schedule_last_meta_priors_updated_ms"
        private const val KEY_USE_PERSONAL_HISTORY_IN_META = "meta_use_personal_history"
        private const val KEY_META_BLEND_PRESET = "meta_blend_preset"

        private fun keyOverlayEnabled(target: OverlayTarget) = "overlay_${target.key}_enabled"
        private fun keyOverlayPosX(target: OverlayTarget) = "overlay_${target.key}_pos_x"
        private fun keyOverlayPosY(target: OverlayTarget) = "overlay_${target.key}_pos_y"
        private fun keyOverlayScale(target: OverlayTarget) = "overlay_${target.key}_scale"

        private fun keyRoiRegionOffsetX(group: RoiRegionGroup) = "roi_region_${group.key}_offset_x"
        private fun keyRoiRegionOffsetY(group: RoiRegionGroup) = "roi_region_${group.key}_offset_y"

        @Volatile
        private var instance: AppSettingsRepository? = null

        fun getInstance(context: Context): AppSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: AppSettingsRepository(context).also { instance = it }
            }
        }
    }
}