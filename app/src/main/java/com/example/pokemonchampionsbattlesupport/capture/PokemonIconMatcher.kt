package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class IconMatchResult(
    val pokemonId: Int,
    val distance: Float,
)

/**
 * assets/icons/pokemon/ 内のアイコン画像と画面キャプチャを照合し、
 * 選出画面の相手パーティ6体を特定する軽量マッチャー。
 */
class PokemonIconMatcher(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var templates: List<IconTemplate> = emptyList()

    private class IconTemplate(
        val pokemonId: Int,
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val opaqueIndices: IntArray,
    )

    suspend fun ensureLoaded() {
        if (templates.isNotEmpty()) return
        withContext(Dispatchers.IO) {
            if (templates.isNotEmpty()) return@withContext
            val files = appContext.assets.list(ASSET_DIR).orEmpty()
            val loaded = ArrayList<IconTemplate>(files.size)

            for (fileName in files) {
                if (!fileName.endsWith(".png", ignoreCase = true)) continue
                val pid = fileName.removeSuffix(".png").toIntOrNull() ?: continue
                val raw = try {
                    appContext.assets.open("$ASSET_DIR/$fileName").use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (_: Exception) {
                    null
                } ?: continue

                try {
                    val template = buildTemplate(pid, raw)
                    if (template != null) {
                        loaded.add(template)
                    }
                } finally {
                    if (!raw.isRecycled) raw.recycle()
                }
            }
            templates = loaded
        }
    }

    /**
     * 選出画面フレームから右側の相手6体アイコンを切り出して照合し、特定できた図鑑IDリストを返す。
     */
    suspend fun matchOpponentSelectionSlots(frame: Bitmap): List<Int> {
        ensureLoaded()
        if (templates.isEmpty()) return emptyList()

        return withContext(Dispatchers.Default) {
            val matchedIds = mutableListOf<Int>()
            for (roi in BattleScreenRoi.SELECTION_OPPONENT_ICON_SLOTS) {
                val crop = roi.crop(frame) ?: continue
                val result = try {
                    matchSingleSlot(crop)
                } finally {
                    if (!crop.isRecycled) crop.recycle()
                }
                if (result != null && result.distance <= MAX_ACCEPTABLE_DISTANCE) {
                    matchedIds.add(result.pokemonId)
                }
            }
            matchedIds.distinct()
        }
    }

    private fun matchSingleSlot(slotBitmap: Bitmap): IconMatchResult? {
        val square = toCenterSquareScaled(slotBitmap)
        val pixels = IntArray(GRID_PIXELS)
        square.getPixels(pixels, 0, GRID_SIZE, 0, 0, GRID_SIZE, GRID_SIZE)
        if (!square.isRecycled) square.recycle()

        val sr = IntArray(GRID_PIXELS)
        val sg = IntArray(GRID_PIXELS)
        val sb = IntArray(GRID_PIXELS)
        val srFlip = IntArray(GRID_PIXELS)
        val sgFlip = IntArray(GRID_PIXELS)
        val sbFlip = IntArray(GRID_PIXELS)

        for (y in 0 until GRID_SIZE) {
            val rowOffset = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                val idx = rowOffset + x
                val c = pixels[idx]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                sr[idx] = r
                sg[idx] = g
                sb[idx] = b

                val flipIdx = rowOffset + (GRID_SIZE - 1 - x)
                srFlip[flipIdx] = r
                sgFlip[flipIdx] = g
                sbFlip[flipIdx] = b
            }
        }

        var bestId = -1
        var bestDist = Float.MAX_VALUE

        for (tpl in templates) {
            val dNormal = computeMinShiftedDistance(tpl, sr, sg, sb, bestDist)
            val dFlip = computeMinShiftedDistance(tpl, srFlip, sgFlip, sbFlip, min(bestDist, dNormal))
            val d = min(dNormal, dFlip)
            if (d < bestDist) {
                bestDist = d
                bestId = tpl.pokemonId
            }
        }

        return if (bestId != -1) IconMatchResult(bestId, bestDist) else null
    }

    /**
     * テンプレートの不透明ピクセルのみを対象に、±1px の位置ズレを許容しながら RGB 平均距離を算出する。
     */
    private fun computeMinShiftedDistance(
        tpl: IconTemplate,
        sr: IntArray,
        sg: IntArray,
        sb: IntArray,
        cutoff: Float,
    ): Float {
        var best = cutoff
        val indices = tpl.opaqueIndices
        val count = indices.size
        if (count == 0) return Float.MAX_VALUE

        for (shift in SHIFTS) {
            val dx = shift[0]
            val dy = shift[1]
            var sum = 0
            var matchedCount = 0
            val maxSumAllowed = (best * count * 3f).toInt() + 255

            for (i in 0 until count) {
                val tidx = indices[i]
                val tx = tidx % GRID_SIZE
                val ty = tidx / GRID_SIZE
                val sx = tx + dx
                val sy = ty + dy
                if (sx !in 0 until GRID_SIZE || sy !in 0 until GRID_SIZE) continue

                val sidx = sy * GRID_SIZE + sx
                sum += abs(tpl.r[tidx] - sr[sidx]) +
                        abs(tpl.g[tidx] - sg[sidx]) +
                        abs(tpl.b[tidx] - sb[sidx])
                matchedCount++
                if (sum > maxSumAllowed) break
            }

            if (matchedCount > 0) {
                val avg = sum.toFloat() / (matchedCount * 3f)
                if (avg < best) {
                    best = avg
                }
            }
        }
        return best
    }

    private fun buildTemplate(pokemonId: Int, raw: Bitmap): IconTemplate? {
        val w = raw.width
        val h = raw.height
        if (w <= 0 || h <= 0) return null

        val rawPixels = IntArray(w * h)
        raw.getPixels(rawPixels, 0, w, 0, 0, w, h)

        // 透過余白をトリミングする外接矩形を取得
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (Color.alpha(rawPixels[row + x]) >= 32) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null

        val cropW = maxX - minX + 1
        val cropH = maxY - minY + 1
        val canvasBitmap = Bitmap.createBitmap(GRID_SIZE, GRID_SIZE, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            val scale = (GRID_SIZE - 2).toFloat() / max(cropW, cropH).toFloat()
            val dstW = max(1, (cropW * scale).toInt())
            val dstH = max(1, (cropH * scale).toInt())
            val dstLeft = (GRID_SIZE - dstW) / 2
            val dstTop = (GRID_SIZE - dstH) / 2
            val srcRect = Rect(minX, minY, maxX + 1, maxY + 1)
            val dstRect = Rect(dstLeft, dstTop, dstLeft + dstW, dstTop + dstH)
            canvas.drawBitmap(raw, srcRect, dstRect, null)

            val gridPixels = IntArray(GRID_PIXELS)
            canvasBitmap.getPixels(gridPixels, 0, GRID_SIZE, 0, 0, GRID_SIZE, GRID_SIZE)

            val r = IntArray(GRID_PIXELS)
            val g = IntArray(GRID_PIXELS)
            val b = IntArray(GRID_PIXELS)
            val opaqueList = ArrayList<Int>(GRID_PIXELS)

            for (i in 0 until GRID_PIXELS) {
                val c = gridPixels[i]
                if (Color.alpha(c) >= 128) {
                    r[i] = Color.red(c)
                    g[i] = Color.green(c)
                    b[i] = Color.blue(c)
                    opaqueList.add(i)
                }
            }
            if (opaqueList.size < 16) return null

            return IconTemplate(
                pokemonId = pokemonId,
                r = r,
                g = g,
                b = b,
                opaqueIndices = opaqueList.toIntArray(),
            )
        } finally {
            if (!canvasBitmap.isRecycled) canvasBitmap.recycle()
        }
    }

    private fun toCenterSquareScaled(src: Bitmap): Bitmap {
        val side = min(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, x, y, side, side)
        return try {
            Bitmap.createScaledBitmap(cropped, GRID_SIZE, GRID_SIZE, true)
        } finally {
            if (cropped != src && !cropped.isRecycled) cropped.recycle()
        }
    }

    companion object {
        private const val ASSET_DIR = "icons/pokemon"
        private const val GRID_SIZE = 24
        private const val GRID_PIXELS = GRID_SIZE * GRID_SIZE

        // 0〜255 の平均RGB誤差の上限（これを超える誤検出スロットは除外）
        private const val MAX_ACCEPTABLE_DISTANCE = 68f

        private val SHIFTS = arrayOf(
            intArrayOf(0, 0),
            intArrayOf(-1, 0),
            intArrayOf(1, 0),
            intArrayOf(0, -1),
            intArrayOf(0, 1),
        )
    }
}