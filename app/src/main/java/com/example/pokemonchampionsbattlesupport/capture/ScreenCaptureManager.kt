package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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

class ScreenCaptureManager(
    private val context: Context,
    private val captureIntervalMs: Long = 800L,
    private val onFrameCaptured: (Bitmap) -> Unit,
    private val onProjectionStopped: () -> Unit,
) {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile
    private var currentWidth: Int = 0

    @Volatile
    private var currentHeight: Int = 0

    @Volatile
    private var lastCaptureElapsedMs: Long = 0L

    @Volatile
    private var isProcessingFrame: Boolean = false

    val isCapturing: Boolean
        get() = mediaProjection != null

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
        return true
    }

    /**
     * 画面の縦横回転に合わせて VirtualDisplay と ImageReader のサイズを動的に追従させる。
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
        isProcessingFrame = false
    }

    private fun handleImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return

        try {
            // 画面が回転して縦横が入れ替わっていたらリサイズして次フレームから横長で取得する
            val (expectedW, expectedH) = calculateCaptureSize()
            if (expectedW != currentWidth || expectedH != currentHeight) {
                updateDisplaySizeIfNeeded()
                return
            }

            val now = SystemClock.elapsedRealtime()
            if (isProcessingFrame || now - lastCaptureElapsedMs < captureIntervalMs) {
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
                onFrameCaptured(croppedBitmap)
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

    private fun calculateCaptureSize(): Pair<Int, Int> {
        val (rawW, rawH) = getCurrentScreenSize()
        // OCR に十分な解像度（長辺最大 1280px）へ縮小してメモリ・CPU 負荷を抑える
        val scale = (1280f / maxOf(rawW, rawH).coerceAtLeast(1)).coerceAtMost(1f)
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
}