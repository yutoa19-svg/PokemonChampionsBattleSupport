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
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.pokemonchampionsbattlesupport.MainActivity
import com.example.pokemonchampionsbattlesupport.capture.BattleFrameAnalyzer
import com.example.pokemonchampionsbattlesupport.capture.JapaneseOcrEngine
import com.example.pokemonchampionsbattlesupport.capture.LiveBattleSessionManager
import com.example.pokemonchampionsbattlesupport.capture.PokemonIconMatcher
import com.example.pokemonchampionsbattlesupport.capture.ScreenCaptureManager
import com.example.pokemonchampionsbattlesupport.ui.theme.PokemonChampionsBattleSupportTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class BattleOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var overlayLifecycleOwner: OverlayLifecycleOwner
    private lateinit var ocrEngine: JapaneseOcrEngine
    private lateinit var iconMatcher: PokemonIconMatcher
    private lateinit var frameAnalyzer: BattleFrameAnalyzer
    private lateinit var sessionManager: LiveBattleSessionManager
    private lateinit var captureManager: ScreenCaptureManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var composeView: ComposeView? = null
    private var isViewAttached = false
    private var currentParams: WindowManager.LayoutParams? = null
    private var lastAppliedMode: OverlayDisplayMode? = null
    private var lastAppliedMinimized: Boolean? = null
    private var lastAppliedScreenSize: Pair<Int, Int>? = null
    private val savedPositions = mutableMapOf<String, Pair<Int, Int>>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayLifecycleOwner = OverlayLifecycleOwner().apply { onCreate() }
        ocrEngine = JapaneseOcrEngine()
        iconMatcher = PokemonIconMatcher(this)
        frameAnalyzer = BattleFrameAnalyzer(ocrEngine, iconMatcher)
        sessionManager = LiveBattleSessionManager(this)
        captureManager = ScreenCaptureManager(
            context = this,
            captureIntervalMs = 850L,
            onFrameCaptured = { bitmap ->
                // 専用キャプチャスレッド上で同期解析することでフレーム滞留と早期recycleを防ぐ
                runBlocking(Dispatchers.Default) {
                    val result = frameAnalyzer.analyzeFrame(
                        frame = bitmap,
                        knownOpponentName = sessionManager.knownOpponentName,
                    )
                    sessionManager.onFrameAnalyzed(result)
                }
            },
            onProjectionStopped = {
                OverlayStateHolder.setCaptureRunning(false)
            },
        )

        // 選出画面に入る前にアイコンテンプレートと図鑑データを事前ロード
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
            OverlayStateHolder.state.collect { uiState ->
                if (!uiState.isServiceRunning) return@collect
                syncOverlayWindow(uiState)
                updateNotification(uiState.isOverlayVisible, uiState.isCaptureRunning)
            }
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
                    // Android 14+ 対応：MediaProjection 取得前に FGS 種別を昇格させる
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
    }

    override fun onDestroy() {
        captureManager.stop()
        ocrEngine.close()
        serviceScope.cancel()
        detachOverlayView()
        overlayLifecycleOwner.onDestroy()
        OverlayStateHolder.setServiceRunning(false)
        super.onDestroy()
    }

    private fun stopOverlayService() {
        captureManager.stop()
        detachOverlayView()
        OverlayStateHolder.setServiceRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun syncOverlayWindow(uiState: OverlayUiState) {
        if (uiState.isOverlayVisible) {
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

    private fun attachOverlayView(uiState: OverlayUiState) {
        if (isViewAttached) return
        val view = composeView ?: createComposeView().also { composeView = it }
        val params = buildLayoutParams(uiState.mode, uiState.isMinimized)
        currentParams = params
        lastAppliedMode = uiState.mode
        lastAppliedMinimized = uiState.isMinimized
        lastAppliedScreenSize = getCurrentScreenSize()
        try {
            windowManager.addView(view, params)
            isViewAttached = true
            overlayLifecycleOwner.onShow()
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
                // 既に切り離されている場合は無視
            }
        }
        isViewAttached = false
        lastAppliedMode = null
        lastAppliedMinimized = null
        overlayLifecycleOwner.onHide()
    }

    private fun applyWindowParams(uiState: OverlayUiState, forceUpdate: Boolean) {
        val view = composeView ?: return
        if (!isViewAttached) return

        val screenSize = getCurrentScreenSize()
        val effectiveMinimized = uiState.isMinimized &&
                uiState.mode != OverlayDisplayMode.DISAMBIGUATION &&
                uiState.mode != OverlayDisplayMode.DISCONNECT_CONFIRM

        // モード・ミニバー状態・画面サイズが変わっていない場合は、ドラッグ済み座標を維持する
        if (!forceUpdate &&
            lastAppliedMode == uiState.mode &&
            lastAppliedMinimized == effectiveMinimized &&
            lastAppliedScreenSize == screenSize
        ) {
            return
        }

        val params = buildLayoutParams(uiState.mode, effectiveMinimized)
        currentParams = params
        lastAppliedMode = uiState.mode
        lastAppliedMinimized = effectiveMinimized
        lastAppliedScreenSize = screenSize
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
            // レイアウト更新失敗時は無視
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
        } catch (_: Exception) {
            // 移動反映失敗時は無視
        }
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
                        onDragDelta = { dx, dy -> moveOverlayBy(dx, dy) },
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

    private fun buildLayoutParams(
        mode: OverlayDisplayMode,
        isMinimized: Boolean,
    ): WindowManager.LayoutParams {
        val (screenW, screenH) = getCurrentScreenSize()
        val isLandscape = screenW >= screenH
        val marginPx = (8 * resources.displayMetrics.density).toInt()

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            // 全モードを TOP|START 基準に統一し、ドラッグ時の差分移動を常に正方向で一致させる
            gravity = Gravity.TOP or Gravity.START
        }

        val effectiveMin = isMinimized &&
                mode != OverlayDisplayMode.DISAMBIGUATION &&
                mode != OverlayDisplayMode.DISCONNECT_CONFIRM

        val (defaultW, defaultX, defaultY) = if (effectiveMin) {
            val w = if (isLandscape) (screenW * 0.30f).toInt() else (screenW * 0.72f).toInt()
            Triple(w, marginPx, marginPx)
        } else {
            when (mode) {
                OverlayDisplayMode.PRE_BATTLE -> {
                    val w = if (isLandscape) (screenW * 0.44f).toInt() else (screenW * 0.88f).toInt()
                    Triple(w, marginPx, (screenH * 0.16f).toInt())
                }
                OverlayDisplayMode.SELECTION -> {
                    val w = if (isLandscape) (screenW * 0.38f).toInt() else (screenW * 0.90f).toInt()
                    val x = if (isLandscape) (screenW * 0.36f).toInt() else ((screenW - w) / 2)
                    val y = if (isLandscape) (screenH * 0.34f).toInt() else (screenH * 0.28f).toInt()
                    Triple(w, x, y)
                }
                OverlayDisplayMode.IN_BATTLE -> {
                    val w = if (isLandscape) (screenW * 0.36f).toInt() else (screenW * 0.86f).toInt()
                    val y = if (isLandscape) (screenH * 0.44f).toInt() else (screenH * 0.56f).toInt()
                    Triple(w, marginPx, y)
                }
                OverlayDisplayMode.DISAMBIGUATION,
                OverlayDisplayMode.DISCONNECT_CONFIRM,
                    -> {
                    val w = if (isLandscape) (screenW * 0.46f).toInt() else (screenW * 0.90f).toInt()
                    val x = ((screenW - w) / 2).coerceAtLeast(marginPx)
                    val y = (screenH * 0.24f).toInt()
                    Triple(w, x, y)
                }
            }
        }

        val saved = savedPositions[positionKey(mode, effectiveMin)]
        params.width = defaultW
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        params.x = (saved?.first ?: defaultX).coerceIn(0, (screenW - defaultW).coerceAtLeast(0))
        params.y = (saved?.second ?: defaultY).coerceIn(0, (screenH - marginPx * 6).coerceAtLeast(0))
        return params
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