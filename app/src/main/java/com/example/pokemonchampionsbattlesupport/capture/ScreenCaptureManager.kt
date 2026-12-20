package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToLong

class ScreenCaptureManager(
    private val context: Context,
    captureIntervalMs: Long = 850L,
    private val onFrameCaptured: (Bitmap) -> Unit,
    private val onProjectionStopped: () -> Unit,
) {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile
    private var baseIntervalMs: Long = captureIntervalMs.coerceIn(400L, 2500L)

    @Volatile
    private var currentScene: DetectedScene = DetectedScene.UNKNOWN

    @Volatile
    private var consecutiveUnknownCount: Int = 0

    @Volatile
    private var skipStaticFrames: Boolean = true

    @Volatile
    private var maxLongEdgePx: Int = 1280

    @Volatile
    private var currentWidth: Int = 0

    @Volatile
    private var currentHeight: Int = 0

    @Volatile
    private var lastCaptureElapsedMs: Long = 0L

    @Volatile
    private var lastAnalyzedElapsedMs: Long = 0L

    @Volatile
    private var isProcessingFrame: Boolean = false

    // 静止フレーム判定用の軽量輝度サンプルキャッシュ（全体36点＋下部ログ領域重点24点＝計60点）
    private var lastFrameLumaSamples: IntArray? = null
    private var lastSampledSize: Pair<Int, Int>? = null

    val isCapturing: Boolean
        get() = mediaProjection != null

    /**
     * 設定画面から解析間隔・静止フレーム間引き・キャプチャ解像度をリアルタイム反映する。
     */
    fun updatePerformanceConfig(
        captureIntervalMs: Long,
        skipStaticFrames: Boolean,
        lowPowerResolution: Boolean,
    ) {
        baseIntervalMs = captureIntervalMs.coerceIn(400L, 2500L)
        this.skipStaticFrames = skipStaticFrames
        val nextMaxEdge = if (lowPowerResolution) 960 else 1280
        val resolutionChanged = nextMaxEdge != maxLongEdgePx
        maxLongEdgePx = nextMaxEdge
        if (!skipStaticFrames) {
            lastFrameLumaSamples = null
        }
        if (resolutionChanged && isCapturing) {
            updateDisplaySizeIfNeeded()
        }
    }

    /**
     * 直近のシーン判定結果をフィードバックし、シーンに応じて解析間隔を動的に伸縮させる。
     */
    fun updateDetectedScene(scene: DetectedScene) {
        currentScene = scene
        if (scene == DetectedScene.UNKNOWN) {
            consecutiveUnknownCount = (consecutiveUnknownCount + 1).coerceAtMost(100)
        } else {
            consecutiveUnknownCount = 0
        }
    }

    fun start(resultCode: Int, data: Intent): Boolean {
        stop()
        val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (_: Exception) {
            null
        } ?: return false

        val thread = HandlerThread("PcbsScreenCapture").apply { start() }
        val bgHandler = Handler(thread.looper)
        handlerThread = thread
        handler = bgHandler

        // Android 14+ では createVirtualDisplay の前にコールバック登録が必須
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stop()
                    onProjectionStopped()
                }
            },
            bgHandler,
        )

        val (width, height) = calculateCaptureSize()
        val densityDpi = context.resources.displayMetrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener(
            { r -> handleImageAvailable(r) },
            bgHandler,
        )

        val display = projection.createVirtualDisplay(
            "PcbsCaptureDisplay",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            bgHandler,
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display
        currentWidth = width
        currentHeight = height
        currentScene = DetectedScene.UNKNOWN
        consecutiveUnknownCount = 0
        lastFrameLumaSamples = null
        lastSampledSize = null
        lastAnalyzedElapsedMs = 0L
        return true
    }

    /**
     * 画面の縦横回転や解像度設定変更に合わせて VirtualDisplay と ImageReader のサイズを動的に追従させる。
     */
    fun updateDisplaySizeIfNeeded() {
        val bgHandler = handler ?: return
        bgHandler.post {
            val display = virtualDisplay ?: return@post
            if (mediaProjection == null) return@post

            val (newW, newH) = calculateCaptureSize()
            if (newW == currentWidth && newH == currentHeight) return@post

            val densityDpi = context.resources.displayMetrics.densityDpi
            val oldReader = imageReader
            val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2)
            newReader.setOnImageAvailableListener(
                { r -> handleImageAvailable(r) },
                bgHandler,
            )

            try {
                display.resize(newW, newH, densityDpi)
                display.surface = newReader.surface
                imageReader = newReader
                currentWidth = newW
                currentHeight = newH
                lastFrameLumaSamples = null
                lastSampledSize = null
                oldReader?.setOnImageAvailableListener(null, null)
                oldReader?.close()
            } catch (_: Exception) {
                newReader.setOnImageAvailableListener(null, null)
                newReader.close()
            }
        }
    }

    fun stop() {
        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
            // 既に停止済みの場合は無視
        }
        mediaProjection = null

        handlerThread?.quitSafely()
        handlerThread = null
        handler = null
        currentWidth = 0
        currentHeight = 0
        currentScene = DetectedScene.UNKNOWN
        consecutiveUnknownCount = 0
        lastFrameLumaSamples = null
        lastSampledSize = null
        isProcessingFrame = false
    }

    /**
     * 現在の画面向きにおけるノッチ（DisplayCutout）インセット比率を取得する。
     */
    fun getCurrentCutoutInsets(): ScreenCutoutInsets {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ScreenCutoutInsets.NONE
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val w = bounds.width().coerceAtLeast(1)
        val h = bounds.height().coerceAtLeast(1)
        val cutout = metrics.windowInsets.displayCutout ?: return ScreenCutoutInsets.NONE
        return ScreenCutoutInsets(
            leftRatio = cutout.safeInsetLeft.toFloat() / w,
            topRatio = cutout.safeInsetTop.toFloat() / h,
            rightRatio = cutout.safeInsetRight.toFloat() / w,
            bottomRatio = cutout.safeInsetBottom.toFloat() / h,
        )
    }

    private fun handleImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return

        try {
            // 画面が回転して縦横が入れ替わっていたらリサイズして次フレームから追従する
            val (expectedW, expectedH) = calculateCaptureSize()
            if (expectedW != currentWidth || expectedH != currentHeight) {
                updateDisplaySizeIfNeeded()
                return
            }

            // 縦画面中は Bitmap 生成・メモリコピー自体をスキップして発熱・消費電力を大幅削減
            if (image.width < image.height) {
                return
            }

            val now = SystemClock.elapsedRealtime()
            val effectiveInterval = computeDynamicIntervalMs()
            if (isProcessingFrame || now - lastCaptureElapsedMs < effectiveInterval) {
                return
            }
            isProcessingFrame = true
            lastCaptureElapsedMs = now

            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            val rawBitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888,
            )
            rawBitmap.copyPixelsFromBuffer(buffer)

            val croppedBitmap = if (rawBitmap.width != image.width) {
                Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            try {
                // 静止フレーム間引き（バッテリー・発熱対策）：変化が小さく、シーン別強制再解析間隔以内なら OCR をスキップ
                val forceRefreshMs = computeForceRefreshIntervalMs()
                val shouldSkip = skipStaticFrames &&
                        isFrameNearlyIdentical(croppedBitmap) &&
                        (now - lastAnalyzedElapsedMs < forceRefreshMs)

                if (!shouldSkip) {
                    lastAnalyzedElapsedMs = now
                    onFrameCaptured(croppedBitmap)
                }
            } finally {
                if (!croppedBitmap.isRecycled) {
                    croppedBitmap.recycle()
                }
                isProcessingFrame = false
            }
        } catch (_: Exception) {
            isProcessingFrame = false
        } finally {
            image.close()
        }
    }

    /**
     * 現在のシーンに応じて解析間隔を動的に制御する。
     * - VS画面・演出ログ中：短めにしてレートや技ログの取りこぼしを防止
     * - コマンド待機・ロビー・対戦外：長めにして発熱と消費電力を抑制
     */
    private fun computeDynamicIntervalMs(): Long {
        val base = baseIntervalMs
        return when (currentScene) {
            DetectedScene.VS_SCREEN -> (base * 0.65).roundToLong().coerceIn(400L, 900L)
            DetectedScene.BATTLE_ANIMATION -> (base * 0.75).roundToLong().coerceIn(450L, 1000L)
            DetectedScene.TEAM_SELECTION -> (base * 0.55).roundToLong().coerceIn(350L, 650L)
            DetectedScene.BATTLE_COMMAND -> (base * 1.25).roundToLong().coerceIn(700L, 2000L)
            DetectedScene.PLAYER_SWITCH_SCREEN -> (base * 0.70).roundToLong().coerceIn(400L, 900L)
            DetectedScene.RANKED_LOBBY,
            DetectedScene.BATTLE_RESULT,
            DetectedScene.DISCONNECT_ERROR,
                -> (base * 1.60).roundToLong().coerceIn(1000L, 2500L)
            DetectedScene.UNKNOWN -> {
                if (consecutiveUnknownCount >= 4) {
                    (base * 1.80).roundToLong().coerceIn(1100L, 2500L)
                } else {
                    base
                }
            }
        }
    }

    private fun computeForceRefreshIntervalMs(): Long {
        return when (currentScene) {
            DetectedScene.VS_SCREEN -> 1_600L
            DetectedScene.BATTLE_ANIMATION -> 2_000L
            DetectedScene.TEAM_SELECTION -> 450L
            DetectedScene.BATTLE_COMMAND -> 4_500L
            DetectedScene.PLAYER_SWITCH_SCREEN -> 850L
            DetectedScene.RANKED_LOBBY,
            DetectedScene.BATTLE_RESULT,
            DetectedScene.DISCONNECT_ERROR,
                -> 5_500L
            DetectedScene.UNKNOWN -> if (consecutiveUnknownCount >= 4) 6_000L else 3_500L
        }
    }

    /**
     * 画面全体（6x6=36点）＋バトルログ領域重点（8x3=24点）の計60点の輝度差分で、
     * 静止画面の重複 OCR をスキップしつつ、ログ更新の取りこぼしを防ぐ。
     */
    private fun isFrameNearlyIdentical(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 64 || h < 64) return false

        val totalSamples = GLOBAL_GRID * GLOBAL_GRID + LOG_GRID_X * LOG_GRID_Y
        val current = IntArray(totalSamples)
        var idx = 0

        // 1. 画面全体サンプル
        for (gy in 1..GLOBAL_GRID) {
            val y = (h * gy) / (GLOBAL_GRID + 1)
            for (gx in 1..GLOBAL_GRID) {
                val x = (w * gx) / (GLOBAL_GRID + 1)
                current[idx++] = pixelLuma(bitmap.getPixel(x, y))
            }
        }

        // 2. 下部バトルログ帯の重点サンプル（x: 18%〜72%, y: 70%〜90%）
        for (ly in 0 until LOG_GRID_Y) {
            val yRatio = 0.72f + ly * 0.08f
            val y = (h * yRatio).toInt().coerceIn(0, h - 1)
            for (lx in 0 until LOG_GRID_X) {
                val xRatio = 0.18f + (lx.toFloat() / (LOG_GRID_X - 1)) * 0.54f
                val x = (w * xRatio).toInt().coerceIn(0, w - 1)
                current[idx++] = pixelLuma(bitmap.getPixel(x, y))
            }
        }

        val prev = lastFrameLumaSamples
        val prevSize = lastSampledSize
        lastFrameLumaSamples = current
        lastSampledSize = w to h

        if (prev == null || prevSize != (w to h) || prev.size != current.size) {
            return false
        }

        var sumDiff = 0
        var maxDiff = 0
        for (i in current.indices) {
            val d = abs(current[i] - prev[i])
            sumDiff += d
            if (d > maxDiff) maxDiff = d
        }
        val avgDiff = sumDiff.toFloat() / current.size.toFloat()
        return avgDiff <= STATIC_AVG_DIFF_THRESHOLD && maxDiff <= STATIC_MAX_DIFF_THRESHOLD
    }

    private fun pixelLuma(pixel: Int): Int {
        return (Color.red(pixel) * 30 + Color.green(pixel) * 59 + Color.blue(pixel) * 11) / 100
    }

    private fun calculateCaptureSize(): Pair<Int, Int> {
        val (rawW, rawH) = getCurrentScreenSize()
        val scale = (maxLongEdgePx.toFloat() / maxOf(rawW, rawH).coerceAtLeast(1)).coerceAtMost(1f)
        val width = (rawW * scale).toInt().coerceAtLeast(320)
        val height = (rawH * scale).toInt().coerceAtLeast(180)
        return width to height
    }

    private fun getCurrentScreenSize(): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = context.resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    companion object {
        private const val GLOBAL_GRID = 6
        private const val LOG_GRID_X = 8
        private const val LOG_GRID_Y = 3
        private const val STATIC_AVG_DIFF_THRESHOLD = 2.8f
        private const val STATIC_MAX_DIFF_THRESHOLD = 13
    }
}