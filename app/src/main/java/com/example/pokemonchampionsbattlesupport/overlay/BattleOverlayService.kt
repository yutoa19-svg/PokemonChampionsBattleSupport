package com.example.pokemonchampionsbattlesupport.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.pokemonchampionsbattlesupport.MainActivity
import com.example.pokemonchampionsbattlesupport.capture.BattleFrameAnalyzer
import com.example.pokemonchampionsbattlesupport.capture.BattleScreenRoi
import com.example.pokemonchampionsbattlesupport.capture.JapaneseOcrEngine
import com.example.pokemonchampionsbattlesupport.capture.LiveBattleSessionManager
import com.example.pokemonchampionsbattlesupport.capture.NormalizedRect
import com.example.pokemonchampionsbattlesupport.capture.PokemonIconMatcher
import com.example.pokemonchampionsbattlesupport.capture.RoiRegionGroup
import com.example.pokemonchampionsbattlesupport.capture.ScreenCaptureManager
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.preferences.OverlaySlotConfig
import com.example.pokemonchampionsbattlesupport.data.preferences.OverlayTarget
import com.example.pokemonchampionsbattlesupport.ui.theme.PokemonChampionsBattleSupportTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt

class BattleOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var overlayLifecycleOwner: OverlayLifecycleOwner
    private lateinit var ocrEngine: JapaneseOcrEngine
    private lateinit var iconMatcher: PokemonIconMatcher
    private lateinit var frameAnalyzer: BattleFrameAnalyzer
    private lateinit var sessionManager: LiveBattleSessionManager
    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var settingsRepo: AppSettingsRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // メインオーバーレイ（対戦前 / 選出おすすめ / 対戦中：行動評価）
    private var composeView: ComposeView? = null
    private var isViewAttached = false
    private var currentParams: WindowManager.LayoutParams? = null
    private var lastAppliedMode: OverlayDisplayMode? = null
    private var lastAppliedMinimized: Boolean? = null
    private var lastAppliedScreenSize: Pair<Int, Int>? = null
    private var lastAppliedMainConfig: OverlaySlotConfig? = null
    private var lastAppliedDefaultTranslucent: Boolean? = null

    // 対戦中専用：「相手型予測」独立オーバーレイ
    private var opponentComposeView: ComposeView? = null
    private var isOpponentViewAttached = false
    private var currentOpponentParams: WindowManager.LayoutParams? = null
    private var lastOpponentCollapsed: Boolean? = null
    private var lastOpponentScreenSize: Pair<Int, Int>? = null
    private var lastAppliedOpponentConfig: OverlaySlotConfig? = null

    // キャプチャー位置（ROI）テスト枠プレビュー（タッチ透過）
    private var roiGuideComposeView: ComposeView? = null
    private var isRoiGuideAttached = false

    // PRE_BATTLE / MINIMIZED 等の一時ドラッグ位置キャッシュ
    private val savedPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val safePresetIndexByKey = mutableMapOf<String, Int>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayLifecycleOwner = OverlayLifecycleOwner().apply { onCreate() }
        settingsRepo = AppSettingsRepository.getInstance(this)
        ocrEngine = JapaneseOcrEngine()
        iconMatcher = PokemonIconMatcher(this)
        frameAnalyzer = BattleFrameAnalyzer(ocrEngine, iconMatcher)
        sessionManager = LiveBattleSessionManager(this)
        captureManager = ScreenCaptureManager(
            context = this,
            captureIntervalMs = settingsRepo.settings.value.captureIntervalMs,
            onFrameCaptured = { bitmap ->
                runBlocking(Dispatchers.Default) {
                    val result = frameAnalyzer.analyzeFrame(
                        frame = bitmap,
                        knownOpponentName = sessionManager.knownOpponentName,
                        cutoutInsets = captureManager.getCurrentCutoutInsets(),
                        shouldReadPlayerSelectionTeam = sessionManager.shouldReadPlayerSelectionTeam,
                    )
                    captureManager.updateDetectedScene(result.scene)
                    sessionManager.onFrameAnalyzed(result)
                }
            },
            onProjectionStopped = {
                OverlayStateHolder.setCaptureRunning(false)
            },
        )

        applyRuntimeSettings(settingsRepo.settings.value)

        serviceScope.launch(Dispatchers.IO) {
            iconMatcher.ensureLoaded()
            sessionManager.ensureCatalogLoaded()
        }

        createNotificationChannel()
        startForegroundInternal(
            isVisible = OverlayStateHolder.state.value.isOverlayVisible,
            withMediaProjection = false,
        )
        OverlayStateHolder.setServiceRunning(true)
        OverlayStateHolder.loadPreviewSamplesIfEmpty()

        serviceScope.launch {
            settingsRepo.settings.collect { appSettings ->
                applyRuntimeSettings(appSettings)
            }
        }

        serviceScope.launch {
            OverlayStateHolder.state.collect { uiState ->
                if (!uiState.isServiceRunning) return@collect
                syncOverlayWindow(uiState)
                syncOpponentOverlayWindow(uiState)
                updateNotification(uiState.isOverlayVisible, uiState.isCaptureRunning)
            }
        }
    }

    private fun applyRuntimeSettings(appSettings: AppModeSettings) {
        if (!appSettings.analysisModeEnabled) {
            stopOverlayService()
            return
        }

        captureManager.updatePerformanceConfig(
            captureIntervalMs = appSettings.captureIntervalMs,
            skipStaticFrames = appSettings.skipStaticFrames,
            lowPowerResolution = appSettings.lowPowerResolution,
        )

        BattleScreenRoi.calibration = appSettings.toRoiCalibrationConfig()

        if (lastAppliedDefaultTranslucent != appSettings.defaultTranslucentOverlay) {
            lastAppliedDefaultTranslucent = appSettings.defaultTranslucentOverlay
            OverlayStateHolder.setTranslucent(appSettings.defaultTranslucentOverlay)
        }

        OverlayStateHolder.applyOverlayDisplaySettings(
            actionEnabled = appSettings.actionOverlay.enabled,
            opponentEnabled = appSettings.opponentOverlay.enabled,
            selectionEnabled = appSettings.selectionOverlay.enabled,
            actionScale = appSettings.actionOverlay.scale,
            opponentScale = appSettings.opponentOverlay.scale,
            selectionScale = appSettings.selectionOverlay.scale,
            showFieldBadges = appSettings.showFieldBadges,
            showPredictedBackline = appSettings.showPredictedBackline,
        )

        syncRoiGuideOverlayWindow(appSettings.showRoiGuideOverlay)

        val uiState = OverlayStateHolder.state.value
        if (uiState.isServiceRunning) {
            syncOverlayWindow(uiState)
            syncOpponentOverlayWindow(uiState)
        }
        if (isViewAttached) {
            checkOcrOverlap()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_AND_SHOW -> {
                OverlayStateHolder.setServiceRunning(true)
                OverlayStateHolder.setOverlayVisible(true)
            }
            ACTION_START_STANDBY -> {
                OverlayStateHolder.setServiceRunning(true)
                OverlayStateHolder.setOverlayVisible(false)
            }
            ACTION_START_CAPTURE -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData = extractProjectionData(intent)
                if (resultCode == Activity.RESULT_OK && projectionData != null) {
                    startForegroundInternal(
                        isVisible = OverlayStateHolder.state.value.isOverlayVisible,
                        withMediaProjection = true,
                    )
                    sessionManager.resetSession()
                    val started = captureManager.start(resultCode, projectionData)
                    OverlayStateHolder.setCaptureRunning(started)
                    if (!started) {
                        OverlayStateHolder.setStatusNote("画面解析の開始に失敗しました。もう一度許可してください")
                    }
                }
            }
            ACTION_STOP_CAPTURE -> {
                captureManager.stop()
                OverlayStateHolder.setCaptureRunning(false)
            }
            ACTION_TOGGLE_VISIBILITY -> {
                OverlayStateHolder.toggleVisibility()
            }
            ACTION_HIDE -> {
                OverlayStateHolder.setOverlayVisible(false)
            }
            ACTION_STOP -> {
                stopOverlayService()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        captureManager.updateDisplaySizeIfNeeded()
        val uiState = OverlayStateHolder.state.value
        if (uiState.isOverlayVisible && isViewAttached) {
            applyWindowParams(uiState, forceUpdate = true)
        }
        if (isOpponentViewAttached) {
            applyOpponentWindowParams(uiState, forceUpdate = true)
        }
        if (isRoiGuideAttached) {
            detachRoiGuideOverlayView()
            syncRoiGuideOverlayWindow(settingsRepo.settings.value.showRoiGuideOverlay)
        }
    }

    override fun onDestroy() {
        captureManager.stop()
        ocrEngine.close()
        serviceScope.cancel()
        detachRoiGuideOverlayView()
        detachOpponentOverlayView()
        detachOverlayView()
        overlayLifecycleOwner.onDestroy()
        OverlayStateHolder.setServiceRunning(false)
        super.onDestroy()
    }

    private fun stopOverlayService() {
        captureManager.stop()
        detachRoiGuideOverlayView()
        detachOpponentOverlayView()
        detachOverlayView()
        OverlayStateHolder.setServiceRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun syncRoiGuideOverlayWindow(enabled: Boolean) {
        if (enabled) {
            if (!Settings.canDrawOverlays(this)) {
                settingsRepo.setShowRoiGuideOverlay(false)
                return
            }
            if (!isRoiGuideAttached) {
                attachRoiGuideOverlayView()
            }
        } else {
            detachRoiGuideOverlayView()
        }
    }

    private fun attachRoiGuideOverlayView() {
        if (isRoiGuideAttached) return
        val (screenW, screenH) = getCurrentScreenSize()
        if (screenW <= 0 || screenH <= 0) return

        val view = roiGuideComposeView ?: createRoiGuideComposeView().also { roiGuideComposeView = it }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        val params = WindowManager.LayoutParams(
            screenW,
            screenH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        try {
            windowManager.addView(view, params)
            isRoiGuideAttached = true
            overlayLifecycleOwner.onShow()
        } catch (_: Exception) {
            isRoiGuideAttached = false
        }
    }

    private fun detachRoiGuideOverlayView() {
        val view = roiGuideComposeView
        if (isRoiGuideAttached && view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        isRoiGuideAttached = false
        if (!isViewAttached && !isOpponentViewAttached) {
            overlayLifecycleOwner.onHide()
        }
    }

    private fun createRoiGuideComposeView(): ComposeView {
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(overlayLifecycleOwner)
            setViewTreeViewModelStoreOwner(overlayLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(overlayLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val appSettings by settingsRepo.settings.collectAsStateWithLifecycle()
                PokemonChampionsBattleSupportTheme {
                    RoiGuideOverlayCanvas(appSettings = appSettings)
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun RoiGuideOverlayCanvas(appSettings: AppModeSettings) {
        val cal = appSettings.toRoiCalibrationConfig()
        val regions = androidx.compose.runtime.remember(cal) {
            val entries = listOf(
                RoiRegionGroup.OPPONENT_HUD to BattleScreenRoi.OPPONENT_STATUS_HUD.adjusted(cal),
                RoiRegionGroup.PLAYER_HUD to BattleScreenRoi.PLAYER_STATUS_HUD.adjusted(cal),
                RoiRegionGroup.SELECTION to BattleScreenRoi.SELECTION_PLAYER_TEAM.adjusted(cal),
                RoiRegionGroup.BATTLE_LOG to BattleScreenRoi.BATTLE_LOG_TEXT.adjusted(cal),
            )
            val oppIcons = BattleScreenRoi.SELECTION_OPPONENT_ICON_SLOTS.map { it.adjusted(cal) }
            entries to oppIcons
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 3f)
                regions.first.forEach { (group, rect) ->
                    val color = when (group) {
                        RoiRegionGroup.OPPONENT_HUD -> Color(0xFFFF5252)
                        RoiRegionGroup.PLAYER_HUD -> Color(0xFF40C4FF)
                        RoiRegionGroup.SELECTION -> Color(0xFFFFAB40)
                        RoiRegionGroup.BATTLE_LOG -> Color(0xFF69F0AE)
                    }
                    val left = rect.left * size.width
                    val top = rect.top * size.height
                    val w = ((rect.right - rect.left) * size.width).coerceAtLeast(4f)
                    val h = ((rect.bottom - rect.top) * size.height).coerceAtLeast(4f)
                    drawRect(color = color.copy(alpha = 0.14f), topLeft = Offset(left, top), size = Size(w, h))
                    drawRect(color = color, topLeft = Offset(left, top), size = Size(w, h), style = stroke)
                }
                val oppColor = Color(0xFFFFAB40)
                regions.second.forEach { rect ->
                    val left = rect.left * size.width
                    val top = rect.top * size.height
                    val w = ((rect.right - rect.left) * size.width).coerceAtLeast(4f)
                    val h = ((rect.bottom - rect.top) * size.height).coerceAtLeast(4f)
                    drawRect(color = oppColor.copy(alpha = 0.10f), topLeft = Offset(left, top), size = Size(w, h))
                    drawRect(color = oppColor, topLeft = Offset(left, top), size = Size(w, h), style = Stroke(width = 2f))
                }
            }
        }
    }

    private fun syncOverlayWindow(uiState: OverlayUiState) {
        val isDialogMode = uiState.mode == OverlayDisplayMode.DISAMBIGUATION ||
                uiState.mode == OverlayDisplayMode.DISCONNECT_CONFIRM

        val modeEnabledBySettings = when (uiState.mode) {
            OverlayDisplayMode.IN_BATTLE -> uiState.actionOverlayEnabled
            OverlayDisplayMode.SELECTION -> uiState.selectionOverlayEnabled
            OverlayDisplayMode.PRE_BATTLE,
            OverlayDisplayMode.DISAMBIGUATION,
            OverlayDisplayMode.DISCONNECT_CONFIRM,
                -> true
        }

        // 選出確定（「待機中」検知）〜VS画面表示中、および対戦ログ再生中（BATTLE_ANIMATION）はオーバーレイを一時退避
        val shouldShowMain = uiState.isOverlayVisible &&
                (isDialogMode || modeEnabledBySettings) &&
                !(uiState.mode == OverlayDisplayMode.SELECTION && uiState.isVsScreenActive) &&
                !(uiState.mode == OverlayDisplayMode.IN_BATTLE && uiState.isBattleLogHidden)

        if (shouldShowMain) {
            if (!Settings.canDrawOverlays(this)) {
                OverlayStateHolder.setStatusNote("「他のアプリの上に重ねて表示」権限を許可してください")
                OverlayStateHolder.setOverlayVisible(false)
                return
            }
            if (!isViewAttached) {
                attachOverlayView(uiState)
            } else {
                applyWindowParams(uiState, forceUpdate = false)
            }
        } else {
            detachOverlayView()
        }
    }

    private fun syncOpponentOverlayWindow(uiState: OverlayUiState) {
        val shouldShowOpponent = uiState.isOverlayVisible &&
                uiState.mode == OverlayDisplayMode.IN_BATTLE &&
                uiState.opponentOverlayEnabled &&
                !uiState.isVsScreenActive &&
                !uiState.isBattleLogHidden &&
                Settings.canDrawOverlays(this)

        if (shouldShowOpponent) {
            if (!isOpponentViewAttached) {
                attachOpponentOverlayView(uiState)
            } else {
                applyOpponentWindowParams(uiState, forceUpdate = false)
            }
        } else {
            detachOpponentOverlayView()
        }
    }

    private fun attachOverlayView(uiState: OverlayUiState) {
        if (isViewAttached) return
        val view = composeView ?: createComposeView().also { composeView = it }
        val params = buildLayoutParams(uiState.mode, uiState.isMinimized)
        currentParams = params
        lastAppliedMode = uiState.mode
        lastAppliedMinimized = uiState.isMinimized
        lastAppliedScreenSize = getCurrentScreenSize()
        lastAppliedMainConfig = activeConfigForMode(uiState.mode)
        try {
            windowManager.addView(view, params)
            isViewAttached = true
            overlayLifecycleOwner.onShow()
            view.post {
                clampAttachedWindowInsideScreen(view, currentParams)
                checkOcrOverlap()
            }
        } catch (_: Exception) {
            isViewAttached = false
        }
    }

    private fun detachOverlayView() {
        val view = composeView
        if (isViewAttached && view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        isViewAttached = false
        lastAppliedMode = null
        lastAppliedMinimized = null
        lastAppliedMainConfig = null
        OverlayStateHolder.updateOcrOverlap(null)
        if (!isOpponentViewAttached && !isRoiGuideAttached) {
            overlayLifecycleOwner.onHide()
        }
    }

    private fun attachOpponentOverlayView(uiState: OverlayUiState) {
        if (isOpponentViewAttached) return
        val view = opponentComposeView ?: createOpponentComposeView().also { opponentComposeView = it }
        val oppConfig = settingsRepo.settings.value.opponentOverlay
        val params = buildOpponentLayoutParams(uiState.isOpponentPanelCollapsed, oppConfig)
        currentOpponentParams = params
        lastOpponentCollapsed = uiState.isOpponentPanelCollapsed
        lastOpponentScreenSize = getCurrentScreenSize()
        lastAppliedOpponentConfig = oppConfig
        try {
            windowManager.addView(view, params)
            isOpponentViewAttached = true
            overlayLifecycleOwner.onShow()
            view.post {
                clampAttachedWindowInsideScreen(view, currentOpponentParams)
            }
        } catch (_: Exception) {
            isOpponentViewAttached = false
        }
    }

    private fun detachOpponentOverlayView() {
        val view = opponentComposeView
        if (isOpponentViewAttached && view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        isOpponentViewAttached = false
        lastOpponentCollapsed = null
        lastAppliedOpponentConfig = null
        if (!isViewAttached && !isRoiGuideAttached) {
            overlayLifecycleOwner.onHide()
        }
    }

    private fun activeConfigForMode(mode: OverlayDisplayMode): OverlaySlotConfig? {
        val settings = settingsRepo.settings.value
        return when (mode) {
            OverlayDisplayMode.IN_BATTLE -> settings.actionOverlay
            OverlayDisplayMode.SELECTION -> settings.selectionOverlay
            else -> null
        }
    }

    private fun applyWindowParams(uiState: OverlayUiState, forceUpdate: Boolean) {
        val view = composeView ?: return
        if (!isViewAttached) return

        val screenSize = getCurrentScreenSize()
        val effectiveMinimized = uiState.isMinimized &&
                uiState.mode != OverlayDisplayMode.DISAMBIGUATION &&
                uiState.mode != OverlayDisplayMode.DISCONNECT_CONFIRM
        val activeConfig = activeConfigForMode(uiState.mode)

        if (!forceUpdate &&
            lastAppliedMode == uiState.mode &&
            lastAppliedMinimized == effectiveMinimized &&
            lastAppliedScreenSize == screenSize &&
            lastAppliedMainConfig == activeConfig
        ) {
            return
        }

        val params = buildLayoutParams(uiState.mode, effectiveMinimized)
        currentParams = params
        lastAppliedMode = uiState.mode
        lastAppliedMinimized = effectiveMinimized
        lastAppliedScreenSize = screenSize
        lastAppliedMainConfig = activeConfig
        try {
            windowManager.updateViewLayout(view, params)
            view.post {
                clampAttachedWindowInsideScreen(view, currentParams)
                checkOcrOverlap()
            }
        } catch (_: Exception) {
        }
    }

    private fun applyOpponentWindowParams(uiState: OverlayUiState, forceUpdate: Boolean) {
        val view = opponentComposeView ?: return
        if (!isOpponentViewAttached) return

        val screenSize = getCurrentScreenSize()
        val oppConfig = settingsRepo.settings.value.opponentOverlay
        if (!forceUpdate &&
            lastOpponentCollapsed == uiState.isOpponentPanelCollapsed &&
            lastOpponentScreenSize == screenSize &&
            lastAppliedOpponentConfig == oppConfig
        ) {
            return
        }

        val params = buildOpponentLayoutParams(uiState.isOpponentPanelCollapsed, oppConfig)
        currentOpponentParams = params
        lastOpponentCollapsed = uiState.isOpponentPanelCollapsed
        lastOpponentScreenSize = screenSize
        lastAppliedOpponentConfig = oppConfig
        try {
            windowManager.updateViewLayout(view, params)
            view.post {
                clampAttachedWindowInsideScreen(view, currentOpponentParams)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * 画面外へのはみ出し防止のみを行う（機種別の自動オフセットは一切加えない）。
     */
    private fun clampAttachedWindowInsideScreen(
        view: ComposeView,
        params: WindowManager.LayoutParams?,
    ) {
        if (params == null) return
        val (screenW, screenH) = getCurrentScreenSize()
        if (screenW <= 0 || screenH <= 0) return
        val viewW = if (view.width > 0) view.width else params.width.coerceAtLeast(0)
        val viewH = if (view.height > 0) view.height else 0
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH).coerceAtLeast(0)
        val clampedX = params.x.coerceIn(0, maxX)
        val clampedY = params.y.coerceIn(0, maxY)
        if (clampedX != params.x || clampedY != params.y) {
            params.x = clampedX
            params.y = clampedY
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun moveOverlayBy(dx: Int, dy: Int) {
        val view = composeView ?: return
        val params = currentParams ?: return
        if (!isViewAttached) return

        val (screenW, screenH) = getCurrentScreenSize()
        val viewW = if (view.width > 0) view.width else params.width.coerceAtLeast(100)
        val viewH = if (view.height > 0) view.height else (64 * resources.displayMetrics.density).toInt()
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH).coerceAtLeast(0)

        params.x = (params.x + dx).coerceIn(0, maxX)
        params.y = (params.y + dy).coerceIn(0, maxY)

        val uiState = OverlayStateHolder.state.value
        val key = positionKey(uiState.mode, uiState.isMinimized)
        savedPositions[key] = params.x to params.y

        try {
            windowManager.updateViewLayout(view, params)
            checkOcrOverlap()
        } catch (_: Exception) {
        }

        // 展開中の行動評価／選出ウィンドウは設定リポジトリの割合座標（posX, posY）へ同期保存
        if (!uiState.isMinimized && screenW > 0 && screenH > 0) {
            val target = when (uiState.mode) {
                OverlayDisplayMode.IN_BATTLE -> OverlayTarget.ACTION_EVAL
                OverlayDisplayMode.SELECTION -> OverlayTarget.SELECTION
                else -> null
            }
            if (target != null) {
                val normX = (params.x.toFloat() / screenW.toFloat()).coerceIn(0f, 0.90f)
                val normY = (params.y.toFloat() / screenH.toFloat()).coerceIn(0f, 0.90f)
                lastAppliedMainConfig = settingsRepo.settings.value.configFor(target)
                    .copy(posX = normX, posY = normY)
                settingsRepo.setOverlayPosition(target, normX, normY)
            }
        }
    }

    private fun moveOpponentOverlayBy(dx: Int, dy: Int) {
        val view = opponentComposeView ?: return
        val params = currentOpponentParams ?: return
        if (!isOpponentViewAttached) return

        val (screenW, screenH) = getCurrentScreenSize()
        val viewW = if (view.width > 0) view.width else params.width.coerceAtLeast(100)
        val viewH = if (view.height > 0) view.height else (56 * resources.displayMetrics.density).toInt()
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH).coerceAtLeast(0)

        params.x = (params.x + dx).coerceIn(0, maxX)
        params.y = (params.y + dy).coerceIn(0, maxY)

        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }

        if (screenW > 0 && screenH > 0) {
            val normX = (params.x.toFloat() / screenW.toFloat()).coerceIn(0f, 0.90f)
            val normY = (params.y.toFloat() / screenH.toFloat()).coerceIn(0f, 0.90f)
            lastAppliedOpponentConfig = settingsRepo.settings.value.opponentOverlay
                .copy(posX = normX, posY = normY)
            settingsRepo.setOverlayPosition(OverlayTarget.OPPONENT_INTEL, normX, normY)
        }
    }

    private fun snapToSafePosition() {
        val view = composeView ?: return
        val params = currentParams ?: return
        if (!isViewAttached) return

        val uiState = OverlayStateHolder.state.value
        val (screenW, screenH) = getCurrentScreenSize()
        val viewW = if (view.width > 0) view.width else params.width.coerceAtLeast(100)
        val viewH = if (view.height > 0) view.height else (120 * resources.displayMetrics.density).toInt()
        val maxX = (screenW - viewW).coerceAtLeast(0)
        val maxY = (screenH - viewH).coerceAtLeast(0)

        val effectiveMin = uiState.isMinimized &&
                uiState.mode != OverlayDisplayMode.DISAMBIGUATION &&
                uiState.mode != OverlayDisplayMode.DISCONNECT_CONFIRM

        val presets: List<Pair<Int, Int>> = if (effectiveMin) {
            listOf(
                (screenW * 0.02f).roundToInt() to (screenH * 0.37f).roundToInt(),
                (screenW * 0.02f).roundToInt() to (screenH * 0.04f).roundToInt(),
            )
        } else {
            when (uiState.mode) {
                OverlayDisplayMode.IN_BATTLE -> listOf(
                    (screenW * 0.02f).roundToInt() to (screenH * 0.37f).roundToInt(),
                    (screenW * 0.02f).roundToInt() to (screenH * 0.04f).roundToInt(),
                )
                OverlayDisplayMode.SELECTION -> listOf(
                    ((screenW - viewW) / 2) to (screenH * 0.16f).roundToInt(),
                    ((screenW - viewW) / 2) to (screenH * 0.42f).roundToInt(),
                )
                else -> listOf((screenW * 0.02f).roundToInt() to (screenH * 0.06f).roundToInt())
            }
        }

        val key = positionKey(uiState.mode, effectiveMin)
        val nextIdx = ((safePresetIndexByKey[key] ?: -1) + 1) % presets.size
        safePresetIndexByKey[key] = nextIdx
        val (targetX, targetY) = presets[nextIdx]

        params.x = targetX.coerceIn(0, maxX)
        params.y = targetY.coerceIn(0, maxY)
        savedPositions[key] = params.x to params.y

        try {
            windowManager.updateViewLayout(view, params)
            view.post { checkOcrOverlap() }
        } catch (_: Exception) {
        }

        if (!effectiveMin && screenW > 0 && screenH > 0) {
            val target = when (uiState.mode) {
                OverlayDisplayMode.IN_BATTLE -> OverlayTarget.ACTION_EVAL
                OverlayDisplayMode.SELECTION -> OverlayTarget.SELECTION
                else -> null
            }
            if (target != null) {
                val normX = (params.x.toFloat() / screenW.toFloat()).coerceIn(0f, 0.90f)
                val normY = (params.y.toFloat() / screenH.toFloat()).coerceIn(0f, 0.90f)
                lastAppliedMainConfig = settingsRepo.settings.value.configFor(target)
                    .copy(posX = normX, posY = normY)
                settingsRepo.setOverlayPosition(target, normX, normY)
            }
        }
    }

    private fun checkOcrOverlap() {
        val view = composeView ?: return
        val params = currentParams ?: return
        if (!isViewAttached) {
            OverlayStateHolder.updateOcrOverlap(null)
            return
        }

        val uiState = OverlayStateHolder.state.value
        if (uiState.mode == OverlayDisplayMode.DISAMBIGUATION ||
            uiState.mode == OverlayDisplayMode.DISCONNECT_CONFIRM ||
            uiState.mode == OverlayDisplayMode.PRE_BATTLE ||
            uiState.isVsScreenActive
        ) {
            OverlayStateHolder.updateOcrOverlap(null)
            return
        }

        val (screenW, screenH) = getCurrentScreenSize()
        if (screenW < screenH || screenW <= 0 || screenH <= 0) {
            OverlayStateHolder.updateOcrOverlap(null)
            return
        }

        val viewW = if (view.width > 0) view.width else params.width.coerceAtLeast(1)
        val viewH = if (view.height > 0) view.height else (120 * resources.displayMetrics.density).toInt()
        val overlayRect = NormalizedRect(
            left = params.x.toFloat() / screenW,
            top = params.y.toFloat() / screenH,
            right = (params.x + viewW).toFloat() / screenW,
            bottom = (params.y + viewH).toFloat() / screenH,
        )

        val protectedRois: List<Pair<String, NormalizedRect>> = when (uiState.mode) {
            OverlayDisplayMode.IN_BATTLE -> listOf(
                "相手HUD" to BattleScreenRoi.OPPONENT_STATUS_HUD,
                "自分HUD" to BattleScreenRoi.PLAYER_STATUS_HUD,
                "コマンド欄" to BattleScreenRoi.COMMAND_YOUSU_BUTTON,
            )
            OverlayDisplayMode.SELECTION -> listOf(
                "相手名" to BattleScreenRoi.SELECTION_OPPONENT_NAME,
                "相手6体枠" to NormalizedRect(left = 0.68f, top = 0.12f, right = 0.85f, bottom = 0.85f),
                "自分6体枠" to BattleScreenRoi.SELECTION_PLAYER_TEAM,
            )
            else -> emptyList()
        }

        val viewport = BattleScreenRoi.lastDetectedViewport
        val overlapped = protectedRois
            .filter { (_, roi) ->
                val screenRoi = viewport?.toScreenNormalized(roi) ?: roi.adjusted()
                overlapRatioOnRoi(overlayRect, screenRoi) >= 0.15f
            }
            .map { it.first }

        val label = overlapped.take(2).joinToString("・").ifEmpty { null }
        OverlayStateHolder.updateOcrOverlap(label)
    }

    private fun overlapRatioOnRoi(overlay: NormalizedRect, roi: NormalizedRect): Float {
        val interW = (minOf(overlay.right, roi.right) - maxOf(overlay.left, roi.left)).coerceAtLeast(0f)
        val interH = (minOf(overlay.bottom, roi.bottom) - maxOf(overlay.top, roi.top)).coerceAtLeast(0f)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val roiArea = ((roi.right - roi.left) * (roi.bottom - roi.top)).coerceAtLeast(1e-5f)
        return interArea / roiArea
    }

    private fun positionKey(mode: OverlayDisplayMode, isMinimized: Boolean): String {
        val effectiveMin = isMinimized &&
                mode != OverlayDisplayMode.DISAMBIGUATION &&
                mode != OverlayDisplayMode.DISCONNECT_CONFIRM
        return if (effectiveMin) "MINIMIZED" else mode.name
    }

    private fun createComposeView(): ComposeView {
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(overlayLifecycleOwner)
            setViewTreeViewModelStoreOwner(overlayLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(overlayLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (isViewAttached) {
                    clampAttachedWindowInsideScreen(this, currentParams)
                    checkOcrOverlap()
                }
            }
            setContent {
                val uiState by OverlayStateHolder.state.collectAsStateWithLifecycle()
                PokemonChampionsBattleSupportTheme {
                    OverlayRootContent(
                        uiState = uiState,
                        onSelectMode = { mode ->
                            OverlayStateHolder.setMode(mode)
                            if (mode == OverlayDisplayMode.SELECTION) {
                                sessionManager.onSelectionModeEntered()
                            }
                        },
                        onSelectParty = { id, name ->
                            OverlayStateHolder.selectParty(id, name)
                            sessionManager.onSelectedPartyChanged()
                        },
                        onSelectPlanIndex = { OverlayStateHolder.setSelectionPlanIndex(it) },
                        onOpenSampleDisambiguation = {
                            OverlayStateHolder.openDisambiguation(
                                title = "フォルム／ニックネーム候補を選択",
                                candidates = listOf(
                                    OverlayDisambiguationCandidate(null, "ヒートロトム", "ほのお / でんき"),
                                    OverlayDisambiguationCandidate(null, "ウォッシュロトム", "みず / でんき"),
                                    OverlayDisambiguationCandidate(null, "カットロトム", "くさ / でんき"),
                                ),
                            )
                        },
                        onResolveCandidate = { candidate ->
                            sessionManager.applyDisambiguationResult(candidate)
                            OverlayStateHolder.resolveDisambiguation(candidate)
                        },
                        onOpenDisconnectConfirm = { OverlayStateHolder.openDisconnectConfirm() },
                        onConfirmDisconnectDiscard = {
                            sessionManager.resetSession()
                            OverlayStateHolder.discardSessionWithoutSaving()
                            stopOverlayService()
                        },
                        onDismissDialogMode = { OverlayStateHolder.dismissDialogMode() },
                        onHideOverlay = { OverlayStateHolder.setOverlayVisible(false) },
                        onStopService = { stopOverlayService() },
                        onToggleMinimize = { OverlayStateHolder.toggleMinimized() },
                        onToggleTranslucent = { OverlayStateHolder.toggleTranslucent() },
                        onSnapToSafePosition = { snapToSafePosition() },
                        onManualRecovery = { action -> sessionManager.applyManualRecovery(action) },
                        onDragDelta = { dx, dy -> moveOverlayBy(dx, dy) },
                    )
                }
            }
        }
    }

    private fun createOpponentComposeView(): ComposeView {
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(overlayLifecycleOwner)
            setViewTreeViewModelStoreOwner(overlayLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(overlayLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (isOpponentViewAttached) {
                    clampAttachedWindowInsideScreen(this, currentOpponentParams)
                }
            }
            setContent {
                val uiState by OverlayStateHolder.state.collectAsStateWithLifecycle()
                PokemonChampionsBattleSupportTheme {
                    TopOpponentIntelOverlay(
                        uiState = uiState,
                        onToggleCollapse = { OverlayStateHolder.toggleOpponentPanelCollapsed() },
                        onDragDelta = { dx, dy -> moveOpponentOverlayBy(dx, dy) },
                    )
                }
            }
        }
    }

    private fun getCurrentScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    /**
     * 画面サイズ × 手動設定割合（posX, posY）のみに一本化（画面外へのはみ出し防止のみ維持）。
     */
    private fun buildLayoutParams(
        mode: OverlayDisplayMode,
        isMinimized: Boolean,
    ): WindowManager.LayoutParams {
        val (screenW, screenH) = getCurrentScreenSize()
        val isLandscape = screenW >= screenH
        val settings = settingsRepo.settings.value

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            gravity = Gravity.TOP or Gravity.START
        }

        val effectiveMin = isMinimized &&
                mode != OverlayDisplayMode.DISAMBIGUATION &&
                mode != OverlayDisplayMode.DISCONNECT_CONFIRM

        val (widthPx, targetX, targetY) = if (effectiveMin) {
            val w = if (isLandscape) (screenW * 0.28f).roundToInt() else (screenW * 0.72f).roundToInt()
            val defaultY = if (isLandscape && mode == OverlayDisplayMode.IN_BATTLE) {
                (screenH * 0.37f).roundToInt()
            } else {
                (screenH * 0.04f).roundToInt()
            }
            val saved = savedPositions[positionKey(mode, true)]
            Triple(w, saved?.first ?: (screenW * 0.02f).roundToInt(), saved?.second ?: defaultY)
        } else {
            when (mode) {
                OverlayDisplayMode.PRE_BATTLE -> {
                    val w = if (isLandscape) (screenW * 0.42f).roundToInt() else (screenW * 0.88f).roundToInt()
                    val saved = savedPositions[positionKey(mode, false)]
                    Triple(
                        w,
                        saved?.first ?: ((screenW - w) / 2),
                        saved?.second ?: (screenH * 0.14f).roundToInt(),
                    )
                }
                OverlayDisplayMode.SELECTION -> {
                    val cfg = settings.selectionOverlay
                    val w = if (isLandscape) {
                        (screenW * OverlayTarget.SELECTION.defaultWidthRatio * cfg.scale)
                            .roundToInt()
                            .coerceIn((screenW * 0.22f).roundToInt(), (screenW * 0.60f).roundToInt())
                    } else {
                        (screenW * 0.90f).roundToInt()
                    }
                    Triple(
                        w,
                        (screenW * cfg.posX).roundToInt(),
                        (screenH * cfg.posY).roundToInt(),
                    )
                }
                OverlayDisplayMode.IN_BATTLE -> {
                    val cfg = settings.actionOverlay
                    val w = if (isLandscape) {
                        (screenW * OverlayTarget.ACTION_EVAL.defaultWidthRatio * cfg.scale)
                            .roundToInt()
                            .coerceIn((screenW * 0.22f).roundToInt(), (screenW * 0.62f).roundToInt())
                    } else {
                        (screenW * 0.86f).roundToInt()
                    }
                    Triple(
                        w,
                        (screenW * cfg.posX).roundToInt(),
                        (screenH * cfg.posY).roundToInt(),
                    )
                }
                OverlayDisplayMode.DISAMBIGUATION,
                OverlayDisplayMode.DISCONNECT_CONFIRM,
                    -> {
                    val w = if (isLandscape) (screenW * 0.46f).roundToInt() else (screenW * 0.90f).roundToInt()
                    Triple(w, (screenW - w) / 2, (screenH * 0.24f).roundToInt())
                }
            }
        }

        val estimatedH = composeView?.height?.takeIf { it > 0 }
            ?: (48 * resources.displayMetrics.density).roundToInt()
        val maxX = (screenW - widthPx).coerceAtLeast(0)
        val maxY = (screenH - estimatedH).coerceAtLeast(0)

        params.width = widthPx
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        params.x = targetX.coerceIn(0, maxX)
        params.y = targetY.coerceIn(0, maxY)
        return params
    }

    /**
     * 相手型予測ウィンドウも「画面サイズ × 手動設定割合（posX, posY）」のみに一本化。
     */
    private fun buildOpponentLayoutParams(
        collapsed: Boolean,
        cfg: OverlaySlotConfig,
    ): WindowManager.LayoutParams {
        val (screenW, screenH) = getCurrentScreenSize()
        val isLandscape = screenW >= screenH
        val density = resources.displayMetrics.density

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        val expandedW = if (isLandscape) {
            (screenW * OverlayTarget.OPPONENT_INTEL.defaultWidthRatio * cfg.scale)
                .roundToInt()
                .coerceIn((screenW * 0.24f).roundToInt(), (screenW * 0.65f).roundToInt())
        } else {
            (screenW * 0.86f).roundToInt()
        }
        val width = if (collapsed) (44 * density).roundToInt() else expandedW

        val estimatedH = opponentComposeView?.height?.takeIf { it > 0 }
            ?: (40 * density).roundToInt()
        val maxX = (screenW - width).coerceAtLeast(0)
        val maxY = (screenH - estimatedH).coerceAtLeast(0)

        val baseX = (screenW * cfg.posX).roundToInt()
        val x = if (collapsed) {
            (baseX + (expandedW - width) / 2).coerceIn(0, maxX)
        } else {
            baseX.coerceIn(0, maxX)
        }
        val y = (screenH * cfg.posY).roundToInt().coerceIn(0, maxY)

        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
    }

    private fun startForegroundInternal(
        isVisible: Boolean,
        withMediaProjection: Boolean,
    ) {
        val notification = buildNotification(isVisible, withMediaProjection)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgsType = if (withMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && withMediaProjection) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(isVisible: Boolean, isCaptureRunning: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(isVisible, isCaptureRunning))
    }

    private fun buildNotification(isVisible: Boolean, isCaptureRunning: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BattleOverlayService::class.java).apply {
                action = ACTION_TOGGLE_VISIBILITY
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BattleOverlayService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleLabel = if (isVisible) "非表示" else "表示"
        val ocrBadge = if (isCaptureRunning) "【OCR解析ON】" else "【OCR待機】"
        val statusText = if (isVisible) {
            "$ocrBadge オーバーレイ表示中"
        } else {
            "$ocrBadge 通知の「表示」で開けます"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("PCBS 対戦解析モード")
            .setContentText(statusText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, "終了", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "対戦解析オーバーレイ",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "対戦モードのオーバーレイ表示・終了を操作します"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractProjectionData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
        }
    }

    companion object {
        private const val CHANNEL_ID = "pcbs_battle_overlay_channel"
        private const val NOTIFICATION_ID = 8001

        const val ACTION_START_AND_SHOW = "com.example.pcbs.overlay.START_AND_SHOW"
        const val ACTION_START_STANDBY = "com.example.pcbs.overlay.START_STANDBY"
        const val ACTION_START_CAPTURE = "com.example.pcbs.overlay.START_CAPTURE"
        const val ACTION_STOP_CAPTURE = "com.example.pcbs.overlay.STOP_CAPTURE"
        const val ACTION_TOGGLE_VISIBILITY = "com.example.pcbs.overlay.TOGGLE_VISIBILITY"
        const val ACTION_HIDE = "com.example.pcbs.overlay.HIDE"
        const val ACTION_STOP = "com.example.pcbs.overlay.STOP"

        private const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        private const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        fun start(context: Context, showImmediately: Boolean = false) {
            val intent = Intent(context, BattleOverlayService::class.java).apply {
                action = if (showImmediately) ACTION_START_AND_SHOW else ACTION_START_STANDBY
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startCapture(context: Context, resultCode: Int, projectionData: Intent) {
            val intent = Intent(context, BattleOverlayService::class.java).apply {
                action = ACTION_START_CAPTURE
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, projectionData)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopCapture(context: Context) {
            val intent = Intent(context, BattleOverlayService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BattleOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}