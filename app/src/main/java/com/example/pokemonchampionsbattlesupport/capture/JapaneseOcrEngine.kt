package com.example.pokemonchampionsbattlesupport.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.roundToInt

class JapaneseOcrEngine {
    private val recognizer: TextRecognizer = TextRecognition.getClient(
        JapaneseTextRecognizerOptions.Builder().build(),
    )

    suspend fun recognizeText(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) {
                    cont.resume(result.text.orEmpty())
                }
            }
            .addOnFailureListener {
                if (cont.isActive) {
                    cont.resume("")
                }
            }
    }

    /**
     * カラー背景上の白抜き文字（名前プレート・HP数値・ボタンラベル）向けの前処理付き OCR。
     * 3倍拡大 → 斜体逆傾き補正 → min(R,G,B)白文字抽出・反転 → 白余白付与 を行ってから認識する。
     */
    suspend fun recognizeWhiteHudText(
        bitmap: Bitmap,
        deshearItalic: Boolean = true,
        scale: Float = 3.0f,
    ): String {
        val processed = preprocessWhiteHudBitmap(
            source = bitmap,
            deshearItalic = deshearItalic,
            scale = scale,
        ) ?: return recognizeText(bitmap)

        return try {
            recognizeText(processed)
        } finally {
            if (!processed.isRecycled) {
                processed.recycle()
            }
        }
    }

    private fun preprocessWhiteHudBitmap(
        source: Bitmap,
        deshearItalic: Boolean,
        scale: Float,
    ): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null

        val scaledW = (source.width * scale).roundToInt().coerceAtLeast(16)
        val scaledH = (source.height * scale).roundToInt().coerceAtLeast(16)
        val pad = HUD_PADDING_PX
        val outW = scaledW + pad * 2
        val outH = scaledH + pad * 2

        val warped = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(warped)
        // 外側余白は黒（min(R,G,B)=0 → 反転後に純白背景になる）
        canvas.drawColor(Color.BLACK)

        val matrix = Matrix().apply {
            postScale(scale, scale)
            if (deshearItalic) {
                postSkew(ITALIC_DESHEAR_X, 0f)
                postTranslate(pad - ITALIC_DESHEAR_X * scaledH * 0.5f, pad.toFloat())
            } else {
                postTranslate(pad.toFloat(), pad.toFloat())
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)

        val pixels = IntArray(outW * outH)
        warped.getPixels(pixels, 0, outW, 0, 0, outW, outH)

        val range = (WHITE_HIGH_THRESHOLD - WHITE_LOW_THRESHOLD).toFloat()
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            // 青・赤・緑・黄の背景バーはいずれかのRGBチャンネルが低いため、min(R,G,B)で白文字のみ抽出できる
            val minRgb = min(r, min(g, b))
            val gray = when {
                minRgb <= WHITE_LOW_THRESHOLD -> 255
                minRgb >= WHITE_HIGH_THRESHOLD -> 0
                else -> (255f - ((minRgb - WHITE_LOW_THRESHOLD) / range) * 255f)
                    .roundToInt()
                    .coerceIn(0, 255)
            }
            pixels[i] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }

        warped.setPixels(pixels, 0, outW, 0, 0, outW, outH)
        return warped
    }

    fun close() {
        recognizer.close()
    }

    private companion object {
        const val ITALIC_DESHEAR_X = 0.22f
        const val HUD_PADDING_PX = 24
        const val WHITE_LOW_THRESHOLD = 140
        const val WHITE_HIGH_THRESHOLD = 220
    }
}