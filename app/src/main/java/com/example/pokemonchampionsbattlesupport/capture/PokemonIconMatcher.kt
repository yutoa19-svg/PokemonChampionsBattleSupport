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

    @Volatile
    private var templatesById: Map<Int, IconTemplate> = emptyMap()

    @Volatile
    private var megaFormsBySpeciesKey: Map<String, Pair<Int, List<Int>>> = emptyMap()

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
                val baseBySpecies = mutableMapOf<String, Int>()
                val megasBySpecies = mutableMapOf<String, MutableList<Int>>()
                for (p in allPokemon) {
                    val key = normalizeSpeciesKeyForHud(MegaStoneHelper.extractBaseSpeciesName(p.pokemonName))
                    if (key.length < 2) continue
                    if (MegaStoneHelper.isMegaFormPokemon(p)) {
                        megasBySpecies.getOrPut(key) { mutableListOf() }.add(p.pokemonId)
                    } else if (key !in baseBySpecies || p.pokemonName.contains("通常")) {
                        baseBySpecies[key] = p.pokemonId
                    }
                }
                megaFormsBySpeciesKey = megasBySpecies.mapNotNull { (k, mList) ->
                    val bId = baseBySpecies[k] ?: return@mapNotNull null
                    k to (bId to mList.distinct())
                }.toMap()
            }

            if (typeTemplates.isEmpty()) {
                typeTemplates = loadTypeTemplates()
            }

            if (templates.isEmpty()) {
                templates = loadPokemonTemplates()
                templatesById = templates.associateBy { it.pokemonId }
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

    /**
     * バトル中HUD（左下：自分 / 右上：相手）のアイコン領域から、通常姿とメガ姿のテンプレートを比較し、
     * メガ姿の方が明確に近い場合にメガシンカ後の図鑑IDを返す。
     */
    suspend fun detectMegaFormInHud(
        frame: Bitmap,
        viewport: GameViewport?,
        iconRoi: NormalizedRect,
        rawPokemonName: String?,
    ): Int? {
        if (rawPokemonName.isNullOrBlank()) return null
        ensureLoaded()
        val key = normalizeSpeciesKeyForHud(rawPokemonName)
        if (key.length < 2) return null
        val (baseId, megaIds) = megaFormsBySpeciesKey[key]
            ?: megaFormsBySpeciesKey.entries.firstOrNull { (k, _) ->
                k.length >= 3 && (k.contains(key) || key.contains(k))
            }?.value
            ?: return null
        val baseTpl = templatesById[baseId] ?: return null
        val megaTpls = megaIds.mapNotNull { templatesById[it] }
        if (megaTpls.isEmpty()) return null

        val crop = iconRoi.crop(frame, viewport) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val square = toCenterSquareScaled(crop, GRID_SIZE)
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
                    val row = y * GRID_SIZE
                    for (x in 0 until GRID_SIZE) {
                        val idx = row + x
                        val c = pixels[idx]
                        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                        sr[idx] = r; sg[idx] = g; sb[idx] = b
                        val fIdx = row + (GRID_SIZE - 1 - x)
                        srFlip[fIdx] = r; sgFlip[fIdx] = g; sbFlip[fIdx] = b
                    }
                }

                fun distOf(tpl: IconTemplate): Float {
                    val d1 = computeMinShiftedDistance(
                        tpl.r, tpl.g, tpl.b, tpl.opaqueIndices, GRID_SIZE,
                        sr, sg, sb, Float.MAX_VALUE, TYPE_SHIFTS,
                    )
                    val d2 = computeMinShiftedDistance(
                        tpl.r, tpl.g, tpl.b, tpl.opaqueIndices, GRID_SIZE,
                        srFlip, sgFlip, sbFlip, d1, TYPE_SHIFTS,
                    )
                    return min(d1, d2)
                }

                val baseDist = distOf(baseTpl)
                var bestMegaId: Int? = null
                var bestMegaDist = Float.MAX_VALUE
                for (mTpl in megaTpls) {
                    val d = distOf(mTpl)
                    if (d < bestMegaDist) {
                        bestMegaDist = d
                        bestMegaId = mTpl.pokemonId
                    }
                }

                if (bestMegaId != null && bestMegaDist <= 78f && bestMegaDist + 5.5f < baseDist) {
                    bestMegaId
                } else {
                    null
                }
            } finally {
                if (!crop.isRecycled) crop.recycle()
            }
        }
    }

    private fun normalizeSpeciesKeyForHud(raw: String): String {
        val cleaned = raw
            .replace("(通常)", "")
            .replace("（通常）", "")
            .replace("メガ", "")
            .substringBefore("(")
            .substringBefore("（")
        val smallMap = mapOf(
            'ガ' to 'カ', 'ギ' to 'キ', 'グ' to 'ク', 'ゲ' to 'ケ', 'ゴ' to 'コ',
            'ザ' to 'サ', 'ジ' to 'シ', 'ズ' to 'ス', 'ゼ' to 'セ', 'ゾ' to 'ソ',
            'ダ' to 'タ', 'ヂ' to 'チ', 'ヅ' to 'ツ', 'デ' to 'テ', 'ド' to 'ト',
            'バ' to 'ハ', 'ビ' to 'ヒ', 'ブ' to 'フ', 'ベ' to 'ヘ', 'ボ' to 'ホ',
            'パ' to 'ハ', 'ピ' to 'ヒ', 'プ' to 'フ', 'ペ' to 'ヘ', 'ポ' to 'ホ',
            'ヴ' to 'ウ', 'ァ' to 'ア', 'ィ' to 'イ', 'ゥ' to 'ウ', 'ェ' to 'エ', 'ォ' to 'オ',
            'ャ' to 'ヤ', 'ュ' to 'ユ', 'ョ' to 'ヨ', 'ッ' to 'ツ',
        )
        return buildString(cleaned.length) {
            for (ch in cleaned) {
                when (ch) {
                    ' ', ' ', '・', '．', '.', 'ー', '一', '―', '‐', '－', '-' -> continue
                    in 'ぁ'..'ゖ' -> {
                        val k = (ch.code + 0x60).toChar()
                        append(smallMap[k] ?: k)
                    }
                    else -> append(smallMap[ch] ?: ch)
                }
            }
        }
    }

    suspend fun matchOpponentSelectionSlots(
        frame: Bitmap,
        viewport: GameViewport? = null,
    ): List<Int> {
        return matchOpponentSelectionSlotsDetailed(frame, viewport)
            .mapNotNull { it?.pokemonId }
            .distinct()
    }

    /**
     * 選出画面フレームから右側の相手6体（スロット0〜5）を照合し、各スロットの一致結果(長さ6)を返す。
     */
    suspend fun matchOpponentSelectionSlotsDetailed(
        frame: Bitmap,
        viewport: GameViewport? = null,
    ): List<IconMatchResult?> {
        ensureLoaded()
        val iconSlots = BattleScreenRoi.SELECTION_OPPONENT_ICON_SLOTS
        if (templates.isEmpty()) return List(iconSlots.size) { null }

        val baseTemplates = templates.filter { it.pokemonId !in megaPokemonIds }.ifEmpty { templates }

        return withContext(Dispatchers.Default) {
            val slotResults = MutableList<IconMatchResult?>(iconSlots.size) { null }
            val typeBands = BattleScreenRoi.SELECTION_OPPONENT_TYPE_BANDS

            for (idx in iconSlots.indices) {
                val iconCrop = iconSlots[idx].crop(frame, viewport) ?: continue
                val typeDetection = typeBands.getOrNull(idx)?.let { bandRoi ->
                    detectSlotTypesFromBand(frame, viewport, bandRoi)
                } ?: SlotTypeDetection(emptyList(), isConfirmedMonoType = false)

                val result = try {
                    matchSingleSlotWithTypePrior(iconCrop, typeDetection, baseTemplates)
                } finally {
                    if (!iconCrop.isRecycled) iconCrop.recycle()
                }
                val acceptThreshold = if (typeDetection.types.isNotEmpty()) {
                    MAX_ACCEPTABLE_DISTANCE_TYPE_LOCKED
                } else {
                    MAX_ACCEPTABLE_DISTANCE
                }
                if (result != null && result.distance <= acceptThreshold) {
                    slotResults[idx] = result
                }
            }
            slotResults
        }
    }

    private class TypeBandHit(
        val typeId: Int,
        val distance: Float,
        val centerXRatio: Float,
        val leftX: Int,
        val rightX: Int,
    )

    private class SlotTypeDetection(
        val types: List<Int>,
        val isConfirmedMonoType: Boolean,
    )

    /**
     * スロット右上のタイプ帯全体から、スライディング窓照合＋NMSで1〜2個のタイプアイコンを検出する。
     * 単タイプの右詰め配置・機種ごとの横アスペクト比差を吸収する。
     */
    private fun detectSlotTypesFromBand(
        frame: Bitmap,
        viewport: GameViewport?,
        bandRoi: NormalizedRect,
    ): SlotTypeDetection {
        if (typeTemplates.isEmpty()) return SlotTypeDetection(emptyList(), isConfirmedMonoType = false)
        val crop = bandRoi.crop(frame, viewport) ?: return SlotTypeDetection(emptyList(), isConfirmedMonoType = false)
        try {
            val allHits = mutableListOf<TypeBandHit>()
            var refW = 0
            var refH = 0
            var refPixels: IntArray? = null

            // アイコン高さ比のわずかな差異を吸収するため2スケールで探索
            for (targetH in intArrayOf(18, 20, 22)) {
                val targetW = max(TYPE_GRID_SIZE, (crop.width.toFloat() * targetH / max(1, crop.height)).toInt())
                val scaled = Bitmap.createScaledBitmap(crop, targetW, targetH, true)
                val pixels = IntArray(targetW * targetH)
                scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                if (!scaled.isRecycled) scaled.recycle()

                if (targetH == 20) {
                    refW = targetW
                    refH = targetH
                    refPixels = pixels
                }

                val sr = IntArray(TYPE_GRID_PIXELS)
                val sg = IntArray(TYPE_GRID_PIXELS)
                val sb = IntArray(TYPE_GRID_PIXELS)
                val maxWx = targetW - TYPE_GRID_SIZE
                val maxWy = targetH - TYPE_GRID_SIZE

                var wy = 0
                while (wy <= maxWy) {
                    var wx = 0
                    while (wx <= maxWx) {
                        var whiteCount = 0
                        var bgCount = 0
                        var minLuma = 255
                        var maxLuma = 0

                        var idx = 0
                        for (dy in 0 until TYPE_GRID_SIZE) {
                            val rowStart = (wy + dy) * targetW + wx
                            for (dx in 0 until TYPE_GRID_SIZE) {
                                val c = pixels[rowStart + dx]
                                val r = Color.red(c)
                                val g = Color.green(c)
                                val b = Color.blue(c)
                                sr[idx] = r
                                sg[idx] = g
                                sb[idx] = b
                                idx++

                                val luma = (r * 30 + g * 59 + b * 11) / 100
                                if (luma < minLuma) minLuma = luma
                                if (luma > maxLuma) maxLuma = luma
                                if (r >= 175 && g >= 175 && b >= 175 && max(r, max(g, b)) - min(r, min(g, b)) <= 55) {
                                    whiteCount++
                                }
                                if (isCardBgColorPixel(r, g, b)) {
                                    bgCount++
                                }
                            }
                        }

                        // 白シンボルがあり、赤カード空き背景ではない窓のみテンプレート照合
                        if (whiteCount >= 7 && (maxLuma - minLuma) >= MIN_TYPE_ICON_LUMA_RANGE && bgCount < 185) {
                            var bestTypeId = -1
                            var bestDist = TYPE_MATCH_THRESHOLD
                            for (tpl in typeTemplates) {
                                val d = computeZeroShiftDistance(
                                    tplR = tpl.r,
                                    tplG = tpl.g,
                                    tplB = tpl.b,
                                    opaqueIndices = tpl.opaqueIndices,
                                    sr = sr,
                                    sg = sg,
                                    sb = sb,
                                    cutoff = bestDist,
                                )
                                if (d < bestDist) {
                                    bestDist = d
                                    bestTypeId = tpl.typeId
                                }
                            }
                            if (bestTypeId != -1) {
                                val centerRatio = (wx + TYPE_GRID_SIZE * 0.5f) / targetW.toFloat()
                                allHits.add(
                                    TypeBandHit(
                                        typeId = bestTypeId,
                                        distance = bestDist,
                                        centerXRatio = centerRatio,
                                        leftX = wx,
                                        rightX = wx + TYPE_GRID_SIZE,
                                    ),
                                )
                            }
                        }
                        wx += 1
                    }
                    wy += 1
                }
            }

            if (allHits.isEmpty()) return SlotTypeDetection(emptyList(), isConfirmedMonoType = false)

            // 1D Non-Maximum Suppression（隣接する2アイコンの最小中心間隔 >= 帯幅の27%）
            val kept = mutableListOf<TypeBandHit>()
            for (hit in allHits.sortedBy { it.distance }) {
                val overlaps = kept.any { prev ->
                    abs(prev.centerXRatio - hit.centerXRatio) < 0.27f || prev.typeId == hit.typeId
                }
                if (!overlaps) {
                    kept.add(hit)
                    if (kept.size >= 2) break
                }
            }

            val ordered = kept.sortedBy { it.centerXRatio }
            val types = ordered.map { it.typeId }.distinct()

            // 1タイプのみ検出時：もう片側が純粋な赤カード空き背景なら「純単タイプ確定」
            val isMono = if (types.size == 1 && refPixels != null && refW > TYPE_GRID_SIZE) {
                val onlyHit = ordered.first()
                val checkStartX: Int
                val checkEndX: Int
                if (onlyHit.centerXRatio >= 0.50f) {
                    // 単タイプ右詰め配置：左側領域が空の赤背景か確認
                    checkStartX = (refW * 0.14f).toInt().coerceIn(0, refW - 1)
                    checkEndX = (refW * 0.44f).toInt().coerceIn(checkStartX + 1, refW)
                } else {
                    // 左詰め配置：右側領域が空の赤背景か確認
                    checkStartX = (refW * 0.56f).toInt().coerceIn(0, refW - 1)
                    checkEndX = (refW * 0.86f).toInt().coerceIn(checkStartX + 1, refW)
                }
                isRegionEmptyCardBg(refPixels, refW, refH, checkStartX, checkEndX)
            } else {
                false
            }

            return SlotTypeDetection(types = types, isConfirmedMonoType = isMono)
        } finally {
            if (!crop.isRecycled) crop.recycle()
        }
    }

    private fun computeZeroShiftDistance(
        tplR: IntArray,
        tplG: IntArray,
        tplB: IntArray,
        opaqueIndices: IntArray,
        sr: IntArray,
        sg: IntArray,
        sb: IntArray,
        cutoff: Float,
    ): Float {
        val count = opaqueIndices.size
        if (count == 0) return Float.MAX_VALUE
        var sum = 0f
        val maxSumAllowed = cutoff * count * 3f + 255f
        for (i in 0 until count) {
            val idx = opaqueIndices[i]
            val tr = tplR[idx]; val tg = tplG[idx]; val tb = tplB[idx]
            val cr = sr[idx]; val cg = sg[idx]; val cb = sb[idx]
            val rgbDiff = (abs(tr - cr) + abs(tg - cg) + abs(tb - cb)).toFloat()
            val tplIsWhite = tr >= 195 && tg >= 195 && tb >= 195 && (max(tr, max(tg, tb)) - min(tr, min(tg, tb))) <= 35
            val srcIsWhite = cr >= 175 && cg >= 175 && cb >= 175 && (max(cr, max(cg, cb)) - min(cr, min(cg, cb))) <= 55
            val chromaDiff = (abs((tr - tg) - (cr - cg)) + abs((tg - tb) - (cg - cb)) + abs((tb - tr) - (cb - cr))) * 0.25f
            sum += when {
                tplIsWhite != srcIsWhite -> rgbDiff * 2.1f + 70f
                !tplIsWhite -> rgbDiff + chromaDiff
                else -> rgbDiff
            }
            if (sum > maxSumAllowed) return Float.MAX_VALUE
        }
        return sum / (count * 3f)
    }

    private fun isCardBgColorPixel(r: Int, g: Int, b: Int): Boolean {
        // 選出カードの赤紫（マゼンタ）背景のみに限定し、じめん(茶)・ほのお(橙)・かくとう(赤茶)の誤棄却を防ぐ
        return r in 75..210 && g <= 62 && b in 32..125 && (r - b) >= 20 && (b - g) >= 8
    }

    private fun isRegionEmptyCardBg(
        pixels: IntArray,
        w: Int,
        h: Int,
        startX: Int,
        endX: Int,
    ): Boolean {
        var bgCount = 0
        var whiteCount = 0
        var total = 0
        val yStart = (h * 0.15f).toInt()
        val yEnd = (h * 0.85f).toInt().coerceAtLeast(yStart + 1)
        for (y in yStart until yEnd) {
            val row = y * w
            for (x in startX until endX) {
                val c = pixels[row + x]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                if (isCardBgColorPixel(r, g, b)) bgCount++
                if (r >= 175 && g >= 175 && b >= 175 && max(r, max(g, b)) - min(r, min(g, b)) <= 55) {
                    whiteCount++
                }
                total++
            }
        }
        return total > 0 && whiteCount <= 2 && (bgCount.toFloat() / total) >= 0.78f
    }

    /**
     * 認識できたタイプをハード制約として候補を厳密に絞り込んでからアイコン照合を行う。
     * タイプが1つでも検出できた場合、そのタイプを持たないポケモンには絶対にフォールバックしない。
     */
    private fun computeTypePenalty(pokemonId: Int, typeDetection: SlotTypeDetection): Float {
        val detectedTypes = typeDetection.types
        if (detectedTypes.isEmpty() || pokemonTypeMap.isEmpty()) return 0f
        val pair = pokemonTypeMap[pokemonId] ?: return 28f
        val monTypes = setOfNotNull(pair.first, pair.second)
        if (detectedTypes.size >= 2) {
            val detSet = setOf(detectedTypes[0], detectedTypes[1])
            val overlap = monTypes.intersect(detSet).size
            return when {
                monTypes == detSet -> 0f
                overlap >= 1 -> 32f
                else -> 92f
            }
        }
        val primary = detectedTypes.first()
        val hasPrimary = primary in monTypes
        return when {
            typeDetection.isConfirmedMonoType && hasPrimary && pair.second == null -> 0f
            typeDetection.isConfirmedMonoType && hasPrimary -> 24f
            !typeDetection.isConfirmedMonoType && hasPrimary -> 0f
            else -> 86f
        }
    }

    private fun matchSingleSlotWithTypePrior(
        slotBitmap: Bitmap,
        typeDetection: SlotTypeDetection,
        allBaseTemplates: List<IconTemplate>,
    ): IconMatchResult? {
        val pre = preprocessSlotExcludingCardBg(slotBitmap)
        val sr = pre.r
        val sg = pre.g
        val sb = pre.b
        val fgMask = pre.fgMask
        val fgCount = pre.fgCount

        val srFlip = IntArray(GRID_PIXELS)
        val sgFlip = IntArray(GRID_PIXELS)
        val sbFlip = IntArray(GRID_PIXELS)
        val fgFlip = BooleanArray(GRID_PIXELS)

        for (y in 0 until GRID_SIZE) {
            val rowOffset = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                val idx = rowOffset + x
                val flipIdx = rowOffset + (GRID_SIZE - 1 - x)
                srFlip[flipIdx] = sr[idx]
                sgFlip[flipIdx] = sg[idx]
                sbFlip[flipIdx] = sb[idx]
                fgFlip[flipIdx] = fgMask[idx]
            }
        }

        // タイプ一致度が高い候補を先に評価して早期枝刈りを効かせつつ、タイプ誤読時も視覚一致で救済する
        val ordered = if (typeDetection.types.isNotEmpty() && pokemonTypeMap.isNotEmpty()) {
            allBaseTemplates.sortedBy { computeTypePenalty(it.pokemonId, typeDetection) }
        } else {
            allBaseTemplates
        }

        var bestId = -1
        var bestTotal = Float.MAX_VALUE

        for (tpl in ordered) {
            val typePen = computeTypePenalty(tpl.pokemonId, typeDetection)
            if (typePen >= bestTotal) continue
            val visualCutoff = bestTotal - typePen
            val dNormal = computeMinShiftedDistance(
                tplR = tpl.r,
                tplG = tpl.g,
                tplB = tpl.b,
                opaqueIndices = tpl.opaqueIndices,
                gridSize = GRID_SIZE,
                sr = sr,
                sg = sg,
                sb = sb,
                cutoff = visualCutoff,
                shifts = SHIFTS,
                srcFgMask = fgMask,
                srcFgCount = fgCount,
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
                cutoff = min(visualCutoff, dNormal),
                shifts = SHIFTS,
                srcFgMask = fgFlip,
                srcFgCount = fgCount,
            )
            val total = min(dNormal, dFlip) + typePen
            if (total < bestTotal) {
                bestTotal = total
                bestId = tpl.pokemonId
            }
        }

        return if (bestId != -1) IconMatchResult(bestId, bestTotal) else null
    }

    private fun matchSingleSlot(
        slotBitmap: Bitmap,
        candidateTemplates: List<IconTemplate>,
    ): IconMatchResult? {
        val pre = preprocessSlotExcludingCardBg(slotBitmap)
        val sr = pre.r
        val sg = pre.g
        val sb = pre.b
        val fgMask = pre.fgMask
        val fgCount = pre.fgCount

        val srFlip = IntArray(GRID_PIXELS)
        val sgFlip = IntArray(GRID_PIXELS)
        val sbFlip = IntArray(GRID_PIXELS)
        val fgFlip = BooleanArray(GRID_PIXELS)

        for (y in 0 until GRID_SIZE) {
            val rowOffset = y * GRID_SIZE
            for (x in 0 until GRID_SIZE) {
                val idx = rowOffset + x
                val flipIdx = rowOffset + (GRID_SIZE - 1 - x)
                srFlip[flipIdx] = sr[idx]
                sgFlip[flipIdx] = sg[idx]
                sbFlip[flipIdx] = sb[idx]
                fgFlip[flipIdx] = fgMask[idx]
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
                srcFgMask = fgMask,
                srcFgCount = fgCount,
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
                srcFgMask = fgFlip,
                srcFgCount = fgCount,
            )
            val d = min(dNormal, dFlip)
            if (d < bestDist) {
                bestDist = d
                bestId = tpl.pokemonId
            }
        }

        return if (bestId != -1) IconMatchResult(bestId, bestDist) else null
    }

    private class PreprocessedSlot(
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val fgMask: BooleanArray,
        val fgCount: Int,
    )

    /**
     * 赤枠カードの背景色（濃い赤紫）を枠端からのフラッドフィルで除去し、
     * ポケモン本体のみをタイト切り抜きしてテンプレートと同幾何へ正規化する。
     */
    private fun preprocessSlotExcludingCardBg(slotBitmap: Bitmap): PreprocessedSlot {
        val w = slotBitmap.width
        val h = slotBitmap.height
        val raw = IntArray(w * h)
        slotBitmap.getPixels(raw, 0, w, 0, 0, w, h)

        var bgRSum = 0L
        var bgGSum = 0L
        var bgBSum = 0L
        var bgSampleCount = 0
        var redRSum = 0L
        var redGSum = 0L
        var redBSum = 0L
        var redCount = 0

        fun sampleBorder(x: Int, y: Int) {
            val c = raw[y * w + x]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            bgRSum += r; bgGSum += g; bgBSum += b; bgSampleCount++
            if (r > g + 25 && g < 95) {
                redRSum += r; redGSum += g; redBSum += b; redCount++
            }
        }
        for (x in 0 until w) { sampleBorder(x, 0); sampleBorder(x, h - 1) }
        for (y in 1 until h - 1) { sampleBorder(0, y); sampleBorder(w - 1, y) }

        val bgR = if (redCount >= 4) (redRSum / redCount).toInt() else if (bgSampleCount > 0) (bgRSum / bgSampleCount).toInt() else 140
        val bgG = if (redCount >= 4) (redGSum / redCount).toInt() else if (bgSampleCount > 0) (bgGSum / bgSampleCount).toInt() else 25
        val bgB = if (redCount >= 4) (redBSum / redCount).toInt() else if (bgSampleCount > 0) (bgBSum / bgSampleCount).toInt() else 65

        fun isCardBgColor(c: Int): Boolean {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            // 選出カードの赤紫（マゼンタ）背景のみ除外し、赤/オレンジ(b<=g)や紫(b>=r-20)のポケモン本体を保護
            val isMagentaCard = r in 85..200 && g <= 58 && b in 35..122 && (r - b) >= 28 && (b - g) >= 8
            if (isMagentaCard) return true
            val dist = abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
            return dist <= 62 && (r - g) >= 35 && (b - g) >= 5
        }

        val isBg = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var qHead = 0
        var qTail = 0
        fun tryPush(x: Int, y: Int) {
            val idx = y * w + x
            if (!isBg[idx] && isCardBgColor(raw[idx])) {
                isBg[idx] = true
                queue[qTail++] = idx
            }
        }
        for (x in 0 until w) { tryPush(x, 0); tryPush(x, h - 1) }
        for (y in 1 until h - 1) { tryPush(0, y); tryPush(w - 1, y) }

        while (qHead < qTail) {
            val idx = queue[qHead++]
            val x = idx % w
            val y = idx / w
            if (x > 0) tryPush(x - 1, y)
            if (x + 1 < w) tryPush(x + 1, y)
            if (y > 0) tryPush(x, y - 1)
            if (y + 1 < h) tryPush(x, y + 1)
        }

        var minX = w; var minY = h; var maxX = -1; var maxY = -1; var rawFg = 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (!isBg[row + x]) {
                    rawFg++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val sr = IntArray(GRID_PIXELS)
        val sg = IntArray(GRID_PIXELS)
        val sb = IntArray(GRID_PIXELS)
        val fgMask = BooleanArray(GRID_PIXELS)

        val useTightCrop = rawFg >= (w * h * 0.08f).toInt() && maxX - minX + 1 >= 6 && maxY - minY + 1 >= 6
        if (!useTightCrop) {
            val square = toCenterSquareScaled(slotBitmap, GRID_SIZE)
            val pixels = IntArray(GRID_PIXELS)
            square.getPixels(pixels, 0, GRID_SIZE, 0, 0, GRID_SIZE, GRID_SIZE)
            if (!square.isRecycled) square.recycle()
            var cnt = 0
            for (i in 0 until GRID_PIXELS) {
                val c = pixels[i]
                sr[i] = Color.red(c); sg[i] = Color.green(c); sb[i] = Color.blue(c)
                if (!isCardBgColor(c)) { fgMask[i] = true; cnt++ }
            }
            return PreprocessedSlot(sr, sg, sb, fgMask, cnt)
        }

        val cropW = maxX - minX + 1
        val cropH = maxY - minY + 1
        val usable = (GRID_SIZE - 2).coerceAtLeast(1)
        val scale = usable.toFloat() / max(cropW, cropH).toFloat()
        val dstW = max(1, (cropW * scale).toInt())
        val dstH = max(1, (cropH * scale).toInt())
        val offX = (GRID_SIZE - dstW) / 2
        val offY = (GRID_SIZE - dstH) / 2

        var gridFg = 0
        for (gy in 0 until dstH) {
            val sy = (minY + ((gy + 0.5f) / dstH * cropH).toInt()).coerceIn(minY, maxY)
            for (gx in 0 until dstW) {
                val sx = (minX + ((gx + 0.5f) / dstW * cropW).toInt()).coerceIn(minX, maxX)
                val sIdx = sy * w + sx
                val gIdx = (offY + gy) * GRID_SIZE + (offX + gx)
                val c = raw[sIdx]
                sr[gIdx] = Color.red(c)
                sg[gIdx] = Color.green(c)
                sb[gIdx] = Color.blue(c)
                if (!isBg[sIdx]) {
                    fgMask[gIdx] = true
                    gridFg++
                }
            }
        }
        return PreprocessedSlot(sr, sg, sb, fgMask, gridFg)
    }

    /**
     * テンプレートの不透明ピクセルのみを対象に、位置ズレを許容しながら RGB 平均距離を算出する。
     * srcFgMask 指定時は背景ヒットペナルティとシルエット被覆率ペナルティを加味する。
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
        srcFgMask: BooleanArray? = null,
        srcFgCount: Int = 0,
    ): Float {
        var best = cutoff
        val count = opaqueIndices.size
        if (count == 0) return Float.MAX_VALUE

        for (shift in shifts) {
            val dx = shift[0]
            val dy = shift[1]
            var sum = 0
            var matchedCount = 0
            var fgHitCount = 0
            val maxSumAllowed = (best * count * 3f).toInt() + 255

            for (i in 0 until count) {
                val tidx = opaqueIndices[i]
                val tx = tidx % gridSize
                val ty = tidx / gridSize
                val sx = tx + dx
                val sy = ty + dy
                if (sx !in 0 until gridSize || sy !in 0 until gridSize) continue

                val sidx = sy * gridSize + sx
                if (srcFgMask != null && !srcFgMask[sidx]) {
                    sum += 195
                } else {
                    sum += abs(tplR[tidx] - sr[sidx]) +
                            abs(tplG[tidx] - sg[sidx]) +
                            abs(tplB[tidx] - sb[sidx])
                    fgHitCount++
                }
                matchedCount++
                if (sum > maxSumAllowed) break
            }

            if (matchedCount > 0) {
                var avg = sum.toFloat() / (matchedCount * 3f)
                if (srcFgMask != null && srcFgCount > 0) {
                    val missedFgRatio = (1f - (fgHitCount.toFloat() / srcFgCount.toFloat())).coerceIn(0f, 1f)
                    avg += missedFgRatio * 26f
                }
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

        // ポケモンアイコン照合の許容RGB誤差上限（タイプ未検出時）
        private const val MAX_ACCEPTABLE_DISTANCE = 80f

        // タイプ制約が効いている場合の許容RGB誤差上限（背景除外＋シルエットペナルティ込み）
        private const val MAX_ACCEPTABLE_DISTANCE_TYPE_LOCKED = 128f

        // 正方形タイプアイコン照合の許容RGB誤差上限（空き赤背景は専用判定で事前除外）
        private const val TYPE_MATCH_THRESHOLD = 68f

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