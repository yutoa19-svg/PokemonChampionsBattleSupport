package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.ui.common.MegaStoneHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class IconMatchResult(
    val pokemonId: Int,
    val distance: Float,
)

/**
 * assets/icons/pokemon/ と assets/icons/types_square/ のテンプレートを照合し、
 * 選出画面の相手パーティ6体を「タイプ特定 → 候補絞り込み → アイコン照合」の2段階で特定するマッチャー。
 */
class PokemonIconMatcher(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var templates: List<IconTemplate> = emptyList()

    @Volatile
    private var typeTemplates: List<TypeTemplate> = emptyList()

    @Volatile
    private var pokemonTypeMap: Map<Int, Pair<Int, Int?>> = emptyMap()

    @Volatile
    private var megaPokemonIds: Set<Int> = emptySet()

    private class IconTemplate(
        val pokemonId: Int,
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val opaqueIndices: IntArray,
    )

    private class TypeTemplate(
        val typeId: Int, // 400000..400017
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val opaqueIndices: IntArray,
    )

    suspend fun ensureLoaded() {
        if (templates.isNotEmpty() && typeTemplates.isNotEmpty() && pokemonTypeMap.isNotEmpty()) return
        withContext(Dispatchers.IO) {
            if (pokemonTypeMap.isEmpty()) {
                val allPokemon = AppDatabase.getInstance(appContext)
                    .pokemonDao()
                    .observeAll()
                    .first()
                pokemonTypeMap = allPokemon.associate { it.pokemonId to (it.type1Id to it.type2Id) }
                megaPokemonIds = allPokemon
                    .filter { MegaStoneHelper.isMegaFormPokemon(it) }
                    .map { it.pokemonId }
                    .toSet()
            }

            if (typeTemplates.isEmpty()) {
                typeTemplates = loadTypeTemplates()
            }

            if (templates.isEmpty()) {
                templates = loadPokemonTemplates()
            }
        }
    }

    private fun loadPokemonTemplates(): List<IconTemplate> {
        val files = appContext.assets.list(POKEMON_ASSET_DIR).orEmpty()
        val loaded = ArrayList<IconTemplate>(files.size)

        for (fileName in files) {
            if (!fileName.endsWith(".png", ignoreCase = true)) continue
            val pid = fileName.removeSuffix(".png").toIntOrNull() ?: continue
            val raw = try {
                appContext.assets.open("$POKEMON_ASSET_DIR/$fileName").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } catch (_: Exception) {
                null
            } ?: continue

            try {
                val template = buildPokemonTemplate(pid, raw)
                if (template != null) {
                    loaded.add(template)
                }
            } finally {
                if (!raw.isRecycled) raw.recycle()
            }
        }
        return loaded
    }

    private fun loadTypeTemplates(): List<TypeTemplate> {
        val files = appContext.assets.list(TYPE_SQUARE_ASSET_DIR).orEmpty()
        val loaded = ArrayList<TypeTemplate>(files.size)

        for (fileName in files) {
            if (!fileName.endsWith(".png", ignoreCase = true)) continue
            val squareId = fileName.removeSuffix(".png").toIntOrNull() ?: continue
            val normalizedTypeId = if (squareId in 410000..410017) squareId - 10000 else squareId
            if (normalizedTypeId !in 400000..400017) continue

            val raw = try {
                appContext.assets.open("$TYPE_SQUARE_ASSET_DIR/$fileName").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } catch (_: Exception) {
                null
            } ?: continue

            try {
                val template = buildTypeTemplate(normalizedTypeId, raw)
                if (template != null) {
                    loaded.add(template)
                }
            } finally {
                if (!raw.isRecycled) raw.recycle()
            }
        }
        return loaded
    }

    /**
     * 選出画面フレームから右側の相手6体（アイコン＋正方形タイプアイコン）を照合し、特定できた図鑑IDリストを返す。
     */
    suspend fun matchOpponentSelectionSlots(
        frame: Bitmap,
        viewport: GameViewport? = null,
    ): List<Int> {
        ensureLoaded()
        if (templates.isEmpty()) return emptyList()

        // 選出画面ではメガシンカ前の通常姿のみが出現するためメガ姿を除外
        val baseTemplates = templates.filter { it.pokemonId !in megaPokemonIds }.ifEmpty { templates }

        return withContext(Dispatchers.Default) {
            val matchedIds = mutableListOf<Int>()
            val iconSlots = BattleScreenRoi.SELECTION_OPPONENT_ICON_SLOTS
            val typeSlots = BattleScreenRoi.SELECTION_OPPONENT_TYPE_SLOTS

            for (idx in iconSlots.indices) {
                val iconCrop = iconSlots[idx].crop(frame, viewport) ?: continue
                val detectedTypes = typeSlots.getOrNull(idx)?.let { (t1Roi, t2Roi) ->
                    detectSlotTypes(frame, viewport, t1Roi, t2Roi)
                }.orEmpty()

                val result = try {
                    matchSingleSlotWithTypePrior(iconCrop, detectedTypes, baseTemplates)
                } finally {
                    if (!iconCrop.isRecycled) iconCrop.recycle()
                }
                if (result != null && result.distance <= MAX_ACCEPTABLE_DISTANCE) {
                    matchedIds.add(result.pokemonId)
                }
            }
            matchedIds.distinct()
        }
    }

    /**
     * 1スロット分の正方形タイプアイコン（最大2つ）を認識する。
     */
    private fun detectSlotTypes(
        frame: Bitmap,
        viewport: GameViewport?,
        type1Roi: NormalizedRect,
        type2Roi: NormalizedRect,
    ): List<Int> {
        if (typeTemplates.isEmpty()) return emptyList()
        val detected = mutableListOf<Int>()

        matchSingleTypeIcon(frame, viewport, type1Roi)?.let { detected.add(it) }
        matchSingleTypeIcon(frame, viewport, type2Roi)?.let { t2 ->
            if (t2 !in detected) detected.add(t2)
        }
        return detected
    }

    private fun matchSingleTypeIcon(
        frame: Bitmap,
        viewport: GameViewport?,
        roi: NormalizedRect,
    ): Int? {
        val crop = roi.crop(frame, viewport) ?: return null
        return try {
            val scaled = toCenterSquareScaled(crop, TYPE_GRID_SIZE)
            val pixels = IntArray(TYPE_GRID_PIXELS)
            scaled.getPixels(pixels, 0, TYPE_GRID_SIZE, 0, 0, TYPE_GRID_SIZE, TYPE_GRID_SIZE)
            if (!scaled.isRecycled) scaled.recycle()

            // 単タイプ時の2枠目（カード地のべた塗り背景）を早期除外
            if (isUniformBackground(pixels)) return null

            val sr = IntArray(TYPE_GRID_PIXELS)
            val sg = IntArray(TYPE_GRID_PIXELS)
            val sb = IntArray(TYPE_GRID_PIXELS)
            for (i in 0 until TYPE_GRID_PIXELS) {
                val c = pixels[i]
                sr[i] = Color.red(c)
                sg[i] = Color.green(c)
                sb[i] = Color.blue(c)
            }

            var bestTypeId = -1
            var bestDist = TYPE_MATCH_THRESHOLD

            for (tpl in typeTemplates) {
                val d = computeMinShiftedDistance(
                    tplR = tpl.r,
                    tplG = tpl.g,
                    tplB = tpl.b,
                    opaqueIndices = tpl.opaqueIndices,
                    gridSize = TYPE_GRID_SIZE,
                    sr = sr,
                    sg = sg,
                    sb = sb,
                    cutoff = bestDist,
                    shifts = TYPE_SHIFTS,
                )
                if (d < bestDist) {
                    bestDist = d
                    bestTypeId = tpl.typeId
                }
            }
            bestTypeId.takeIf { it != -1 }
        } finally {
            if (!crop.isRecycled) crop.recycle()
        }
    }

    /**
     * 切り出し領域の色幅が極端に狭い（タイプアイコンが存在しない単色背景）か判定する。
     */
    private fun isUniformBackground(pixels: IntArray): Boolean {
        var minLuma = 255
        var maxLuma = 0
        for (c in pixels) {
            val luma = (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100
            if (luma < minLuma) minLuma = luma
            if (luma > maxLuma) maxLuma = luma
        }
        return (maxLuma - minLuma) < MIN_TYPE_ICON_LUMA_RANGE
    }

    /**
     * 認識できたタイプで候補を絞り込んでからアイコン照合を行い、
     * 一致度が不十分な場合は自動的に広い候補へフォールバックする。
     */
    private fun matchSingleSlotWithTypePrior(
        slotBitmap: Bitmap,
        detectedTypes: List<Int>,
        allBaseTemplates: List<IconTemplate>,
    ): IconMatchResult? {
        if (detectedTypes.isEmpty() || pokemonTypeMap.isEmpty()) {
            return matchSingleSlot(slotBitmap, allBaseTemplates)
        }

        // 1. 2タイプ特定時：完全一致（順不同）で最優先照合
        if (detectedTypes.size >= 2) {
            val tSet = setOf(detectedTypes[0], detectedTypes[1])
            val exactCandidates = allBaseTemplates.filter { tpl ->
                val pair = pokemonTypeMap[tpl.pokemonId] ?: return@filter false
                val pSet = setOfNotNull(pair.first, pair.second)
                pSet == tSet
            }
            if (exactCandidates.isNotEmpty()) {
                val res = matchSingleSlot(slotBitmap, exactCandidates)
                if (res != null && res.distance <= MAX_ACCEPTABLE_DISTANCE) {
                    return res
                }
            }
        }

        // 2. 1タイプ特定時（または2タイプ完全一致のフォールバック）：検出タイプを含む候補で照合
        val primaryType = detectedTypes.first()
        val partialCandidates = allBaseTemplates.filter { tpl ->
            val pair = pokemonTypeMap[tpl.pokemonId] ?: return@filter false
            pair.first == primaryType || pair.second == primaryType
        }
        if (partialCandidates.isNotEmpty()) {
            val res = matchSingleSlot(slotBitmap, partialCandidates)
            if (res != null && res.distance <= MAX_ACCEPTABLE_DISTANCE) {
                return res
            }
        }

        // 3. 最終フォールバック：全通常姿から照合
        return matchSingleSlot(slotBitmap, allBaseTemplates)
    }

    private fun matchSingleSlot(
        slotBitmap: Bitmap,
        candidateTemplates: List<IconTemplate>,
    ): IconMatchResult? {
        val square = toCenterSquareScaled(slotBitmap, GRID_SIZE)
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

        for (tpl in candidateTemplates) {
            val dNormal = computeMinShiftedDistance(
                tplR = tpl.r,
                tplG = tpl.g,
                tplB = tpl.b,
                opaqueIndices = tpl.opaqueIndices,
                gridSize = GRID_SIZE,
                sr = sr,
                sg = sg,
                sb = sb,
                cutoff = bestDist,
                shifts = SHIFTS,
            )
            val dFlip = computeMinShiftedDistance(
                tplR = tpl.r,
                tplG = tpl.g,
                tplB = tpl.b,
                opaqueIndices = tpl.opaqueIndices,
                gridSize = GRID_SIZE,
                sr = srFlip,
                sg = sgFlip,
                sb = sbFlip,
                cutoff = min(bestDist, dNormal),
                shifts = SHIFTS,
            )
            val d = min(dNormal, dFlip)
            if (d < bestDist) {
                bestDist = d
                bestId = tpl.pokemonId
            }
        }

        return if (bestId != -1) IconMatchResult(bestId, bestDist) else null
    }

    /**
     * テンプレートの不透明ピクセルのみを対象に、位置ズレを許容しながら RGB 平均距離を算出する。
     */
    private fun computeMinShiftedDistance(
        tplR: IntArray,
        tplG: IntArray,
        tplB: IntArray,
        opaqueIndices: IntArray,
        gridSize: Int,
        sr: IntArray,
        sg: IntArray,
        sb: IntArray,
        cutoff: Float,
        shifts: Array<IntArray>,
    ): Float {
        var best = cutoff
        val count = opaqueIndices.size
        if (count == 0) return Float.MAX_VALUE

        for (shift in shifts) {
            val dx = shift[0]
            val dy = shift[1]
            var sum = 0
            var matchedCount = 0
            val maxSumAllowed = (best * count * 3f).toInt() + 255

            for (i in 0 until count) {
                val tidx = opaqueIndices[i]
                val tx = tidx % gridSize
                val ty = tidx / gridSize
                val sx = tx + dx
                val sy = ty + dy
                if (sx !in 0 until gridSize || sy !in 0 until gridSize) continue

                val sidx = sy * gridSize + sx
                sum += abs(tplR[tidx] - sr[sidx]) +
                        abs(tplG[tidx] - sg[sidx]) +
                        abs(tplB[tidx] - sb[sidx])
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

    private fun buildPokemonTemplate(pokemonId: Int, raw: Bitmap): IconTemplate? {
        val built = buildGridTemplate(raw, GRID_SIZE, padding = 1, minOpaquePixels = 16) ?: return null
        return IconTemplate(pokemonId, built.r, built.g, built.b, built.opaqueIndices)
    }

    private fun buildTypeTemplate(typeId: Int, raw: Bitmap): TypeTemplate? {
        val built = buildGridTemplate(raw, TYPE_GRID_SIZE, padding = 0, minOpaquePixels = 24) ?: return null
        return TypeTemplate(typeId, built.r, built.g, built.b, built.opaqueIndices)
    }

    private class RawGridData(
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val opaqueIndices: IntArray,
    )

    private fun buildGridTemplate(
        raw: Bitmap,
        gridSize: Int,
        padding: Int,
        minOpaquePixels: Int,
    ): RawGridData? {
        val w = raw.width
        val h = raw.height
        if (w <= 0 || h <= 0) return null

        val rawPixels = IntArray(w * h)
        raw.getPixels(rawPixels, 0, w, 0, 0, w, h)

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
        val gridPixelsCount = gridSize * gridSize
        val canvasBitmap = Bitmap.createBitmap(gridSize, gridSize, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            val usableSize = (gridSize - padding * 2).coerceAtLeast(1)
            val scale = usableSize.toFloat() / max(cropW, cropH).toFloat()
            val dstW = max(1, (cropW * scale).toInt())
            val dstH = max(1, (cropH * scale).toInt())
            val dstLeft = (gridSize - dstW) / 2
            val dstTop = (gridSize - dstH) / 2
            val srcRect = Rect(minX, minY, maxX + 1, maxY + 1)
            val dstRect = Rect(dstLeft, dstTop, dstLeft + dstW, dstTop + dstH)
            canvas.drawBitmap(raw, srcRect, dstRect, null)

            val gridPixels = IntArray(gridPixelsCount)
            canvasBitmap.getPixels(gridPixels, 0, gridSize, 0, 0, gridSize, gridSize)

            val r = IntArray(gridPixelsCount)
            val g = IntArray(gridPixelsCount)
            val b = IntArray(gridPixelsCount)
            val opaqueList = ArrayList<Int>(gridPixelsCount)

            for (i in 0 until gridPixelsCount) {
                val c = gridPixels[i]
                if (Color.alpha(c) >= 128) {
                    r[i] = Color.red(c)
                    g[i] = Color.green(c)
                    b[i] = Color.blue(c)
                    opaqueList.add(i)
                }
            }
            if (opaqueList.size < minOpaquePixels) return null

            return RawGridData(r, g, b, opaqueList.toIntArray())
        } finally {
            if (!canvasBitmap.isRecycled) canvasBitmap.recycle()
        }
    }

    private fun toCenterSquareScaled(src: Bitmap, size: Int): Bitmap {
        val side = min(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, x, y, side, side)
        return try {
            Bitmap.createScaledBitmap(cropped, size, size, true)
        } finally {
            if (cropped != src && !cropped.isRecycled) cropped.recycle()
        }
    }

    companion object {
        private const val POKEMON_ASSET_DIR = "icons/pokemon"
        private const val TYPE_SQUARE_ASSET_DIR = "icons/types_square"

        private const val GRID_SIZE = 24
        private const val GRID_PIXELS = GRID_SIZE * GRID_SIZE

        private const val TYPE_GRID_SIZE = 16
        private const val TYPE_GRID_PIXELS = TYPE_GRID_SIZE * TYPE_GRID_SIZE

        // ポケモンアイコン照合の許容RGB誤差上限
        private const val MAX_ACCEPTABLE_DISTANCE = 68f

        // 正方形タイプアイコン照合の許容RGB誤差上限（単タイプ2枠目の背景を弾くため厳しめに設定）
        private const val TYPE_MATCH_THRESHOLD = 48f

        // タイプアイコンとみなす最小輝度差（白いシンボルと背景色のコントラスト）
        private const val MIN_TYPE_ICON_LUMA_RANGE = 45

        private val SHIFTS = arrayOf(
            intArrayOf(0, 0),
            intArrayOf(-1, 0),
            intArrayOf(1, 0),
            intArrayOf(0, -1),
            intArrayOf(0, 1),
        )

        private val TYPE_SHIFTS = arrayOf(
            intArrayOf(0, 0),
            intArrayOf(-1, 0),
            intArrayOf(1, 0),
            intArrayOf(0, -1),
            intArrayOf(0, 1),
            intArrayOf(-2, 0),
            intArrayOf(2, 0),
            intArrayOf(0, -2),
            intArrayOf(0, 2),
        )
    }
}