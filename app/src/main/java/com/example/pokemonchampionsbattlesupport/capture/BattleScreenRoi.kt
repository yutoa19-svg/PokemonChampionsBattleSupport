package com.example.pokemonchampionsbattlesupport.capture

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * 端末のノッチ（DisplayCutout）による画面端インセット（画面サイズに対する比率 0.0f ～ 1.0f）。
 */
data class ScreenCutoutInsets(
    val leftRatio: Float = 0f,
    val topRatio: Float = 0f,
    val rightRatio: Float = 0f,
    val bottomRatio: Float = 0f,
) {
    companion object {
        val NONE = ScreenCutoutInsets()
    }
}

/**
 * キャプチャー位置（ROI）の個別微調整グループ。
 */
enum class RoiRegionGroup(
    val key: String,
    val label: String,
) {
    OPPONENT_HUD("opponent_hud", "相手HUD"),
    PLAYER_HUD("player_hud", "自分HUD"),
    SELECTION("selection", "選出6体枠"),
    BATTLE_LOG("battle_log", "対戦ログ枠"),
}

/**
 * 領域別の個別オフセット（画面幅・高さに対する比率）。
 */
data class RoiRegionOffset(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/**
 * キャプチャ画像内で実際にゲーム画面が描画されている有効領域（黒帯・ノッチ余白を除外した矩形）。
 */
data class GameViewport(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
) {
    fun toScreenNormalized(roi: NormalizedRect): NormalizedRect {
        if (sourceWidth <= 0 || sourceHeight <= 0) return roi
        val cal = BattleScreenRoi.calibration
        val (effX, effY) = cal.effectiveOffset(roi.regionGroup)
        val l = (left + width * (roi.left * cal.scaleX + effX)) / sourceWidth.toFloat()
        val t = (top + height * (roi.top * cal.scaleY + effY)) / sourceHeight.toFloat()
        val r = (left + width * (roi.right * cal.scaleX + effX)) / sourceWidth.toFloat()
        val b = (top + height * (roi.bottom * cal.scaleY + effY)) / sourceHeight.toFloat()
        return NormalizedRect(
            left = l.coerceIn(0f, 1f),
            top = t.coerceIn(0f, 1f),
            right = r.coerceIn(0f, 1f),
            bottom = b.coerceIn(0f, 1f),
            regionGroup = roi.regionGroup,
        )
    }

    companion object {
        fun full(bitmap: Bitmap): GameViewport = GameViewport(
            left = 0,
            top = 0,
            width = bitmap.width,
            height = bitmap.height,
            sourceWidth = bitmap.width,
            sourceHeight = bitmap.height,
        )
    }
}

/**
 * 機種固有の微調整用キャリブレーション値（設定画面等から上書き可能）。
 */
data class RoiCalibrationConfig(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val regionOffsets: Map<RoiRegionGroup, RoiRegionOffset> = emptyMap(),
) {
    fun effectiveOffset(group: RoiRegionGroup?): Pair<Float, Float> {
        val reg = group?.let { regionOffsets[it] }
        return (offsetX + (reg?.offsetX ?: 0f)) to (offsetY + (reg?.offsetY ?: 0f))
    }
}

/**
 * 画面サイズ（または有効ゲーム領域）に対する正規化矩形（0.0f ～ 1.0f）。
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val regionGroup: RoiRegionGroup? = null,
) {
    fun adjusted(cal: RoiCalibrationConfig = BattleScreenRoi.calibration): NormalizedRect {
        val (effX, effY) = cal.effectiveOffset(regionGroup)
        return NormalizedRect(
            left = (left * cal.scaleX + effX).coerceIn(0f, 1f),
            top = (top * cal.scaleY + effY).coerceIn(0f, 1f),
            right = (right * cal.scaleX + effX).coerceIn(0f, 1f),
            bottom = (bottom * cal.scaleY + effY).coerceIn(0f, 1f),
            regionGroup = regionGroup,
        )
    }

    fun crop(
        source: Bitmap,
        viewport: GameViewport? = null,
    ): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val baseLeft = viewport?.left ?: 0
        val baseTop = viewport?.top ?: 0
        val baseWidth = viewport?.width ?: source.width
        val baseHeight = viewport?.height ?: source.height
        if (baseWidth <= 4 || baseHeight <= 4) return null

        val cal = BattleScreenRoi.calibration
        val (effX, effY) = cal.effectiveOffset(regionGroup)
        val adjLeft = (left * cal.scaleX + effX).coerceIn(0f, 1f)
        val adjTop = (top * cal.scaleY + effY).coerceIn(0f, 1f)
        val adjRight = (right * cal.scaleX + effX).coerceIn(0f, 1f)
        val adjBottom = (bottom * cal.scaleY + effY).coerceIn(0f, 1f)

        val x = (baseLeft + baseWidth * adjLeft).roundToInt().coerceIn(0, source.width - 1)
        val y = (baseTop + baseHeight * adjTop).roundToInt().coerceIn(0, source.height - 1)
        val r = (baseLeft + baseWidth * adjRight).roundToInt().coerceIn(x + 1, source.width)
        val b = (baseTop + baseHeight * adjBottom).roundToInt().coerceIn(y + 1, source.height)
        val w = r - x
        val h = b - y
        if (w <= 4 || h <= 4) return null
        return try {
            Bitmap.createBitmap(source, x, y, w, h)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * キャプチャフレームの左右・上下の黒帯（ピラーボックス／レターボックス）とノッチ余白を軽量検出し、
 * 有効なゲーム描画領域（GameViewport）を返す。
 */
object GameViewportDetector {
    private const val SAMPLE_POINTS = 16
    private const val BLACK_LUMA_THRESHOLD = 18
    private const val BLACK_RATIO_THRESHOLD = 0.90f
    private const val MAX_HORIZONTAL_SCAN_RATIO = 0.18f
    private const val MAX_VERTICAL_SCAN_RATIO = 0.14f

    fun detect(
        frame: Bitmap,
        cutout: ScreenCutoutInsets = ScreenCutoutInsets.NONE,
    ): GameViewport {
        val w = frame.width
        val h = frame.height
        if (w < 64 || h < 64) {
            return GameViewport.full(frame).also { BattleScreenRoi.lastDetectedViewport = it }
        }

        val maxScanX = (w * MAX_HORIZONTAL_SCAN_RATIO).toInt().coerceAtLeast(1)
        val maxScanY = (h * MAX_VERTICAL_SCAN_RATIO).toInt().coerceAtLeast(1)

        var leftTrim = scanDarkColumnsFromLeft(frame, maxScanX)
        var rightTrim = scanDarkColumnsFromRight(frame, maxScanX)
        val topTrim = scanDarkRowsFromTop(frame, maxScanY)
        val bottomTrim = scanDarkRowsFromBottom(frame, maxScanY)

        val cutoutLeftPx = (w * cutout.leftRatio).roundToInt().coerceIn(0, maxScanX)
        val cutoutRightPx = (w * cutout.rightRatio).roundToInt().coerceIn(0, maxScanX)
        if (leftTrim > 0 && cutoutLeftPx > leftTrim && isDarkColumn(frame, (cutoutLeftPx - 1).coerceAtLeast(0))) {
            leftTrim = cutoutLeftPx
        }
        if (rightTrim > 0 && cutoutRightPx > rightTrim && isDarkColumn(frame, (w - cutoutRightPx).coerceAtMost(w - 1))) {
            rightTrim = cutoutRightPx
        }

        val effWidth = (w - leftTrim - rightTrim).coerceAtLeast(w / 2)
        val effHeight = (h - topTrim - bottomTrim).coerceAtLeast(h / 2)

        return GameViewport(
            left = leftTrim,
            top = topTrim,
            width = effWidth,
            height = effHeight,
            sourceWidth = w,
            sourceHeight = h,
        ).also {
            BattleScreenRoi.lastDetectedViewport = it
        }
    }

    private fun scanDarkColumnsFromLeft(frame: Bitmap, maxScanX: Int): Int {
        var trim = 0
        val step = 2
        var x = 0
        while (x < maxScanX) {
            if (isDarkColumn(frame, x)) {
                trim = x + step
                x += step
            } else {
                break
            }
        }
        return trim.coerceAtMost(maxScanX)
    }

    private fun scanDarkColumnsFromRight(frame: Bitmap, maxScanX: Int): Int {
        val w = frame.width
        var trim = 0
        val step = 2
        var offset = 0
        while (offset < maxScanX) {
            val x = (w - 1 - offset).coerceAtLeast(0)
            if (isDarkColumn(frame, x)) {
                trim = offset + step
                offset += step
            } else {
                break
            }
        }
        return trim.coerceAtMost(maxScanX)
    }

    private fun scanDarkRowsFromTop(frame: Bitmap, maxScanY: Int): Int {
        var trim = 0
        val step = 2
        var y = 0
        while (y < maxScanY) {
            if (isDarkRow(frame, y)) {
                trim = y + step
                y += step
            } else {
                break
            }
        }
        return trim.coerceAtMost(maxScanY)
    }

    private fun scanDarkRowsFromBottom(frame: Bitmap, maxScanY: Int): Int {
        val h = frame.height
        var trim = 0
        val step = 2
        var offset = 0
        while (offset < maxScanY) {
            val y = (h - 1 - offset).coerceAtLeast(0)
            if (isDarkRow(frame, y)) {
                trim = offset + step
                offset += step
            } else {
                break
            }
        }
        return trim.coerceAtMost(maxScanY)
    }

    private fun isDarkColumn(frame: Bitmap, x: Int): Boolean {
        val h = frame.height
        var darkCount = 0
        for (i in 1..SAMPLE_POINTS) {
            val y = (h * i) / (SAMPLE_POINTS + 1)
            val c = frame.getPixel(x, y)
            if (luma(c) <= BLACK_LUMA_THRESHOLD) darkCount++
        }
        return darkCount.toFloat() / SAMPLE_POINTS >= BLACK_RATIO_THRESHOLD
    }

    private fun isDarkRow(frame: Bitmap, y: Int): Boolean {
        val w = frame.width
        var darkCount = 0
        for (i in 1..SAMPLE_POINTS) {
            val x = (w * i) / (SAMPLE_POINTS + 1)
            val c = frame.getPixel(x, y)
            if (luma(c) <= BLACK_LUMA_THRESHOLD) darkCount++
        }
        return darkCount.toFloat() / SAMPLE_POINTS >= BLACK_RATIO_THRESHOLD
    }

    private fun luma(pixel: Int): Int {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (r * 30 + g * 59 + b * 11) / 100
    }
}

/**
 * ポケモン チャンピオンズ（横画面）の各 UI 領域定義（実機スクショ基準で調整済み）。
 */
object BattleScreenRoi {
    @Volatile
    var lastDetectedViewport: GameViewport? = null

    @Volatile
    var calibration: RoiCalibrationConfig = RoiCalibrationConfig()

    // 画面中央（選出画面メッセージ / VS / WIN・LOSE / 通信エラーダイアログの共通検知）
    val CENTER_BANNER = NormalizedRect(left = 0.22f, top = 0.16f, right = 0.78f, bottom = 0.72f)

    // 勝敗表示（左側：自分の WIN/LOSE、右側：相手側 WIN/LOSE）
    val RESULT_LEFT = NormalizedRect(left = 0.155f, top = 0.525f, right = 0.395f, bottom = 0.745f)
    val RESULT_RIGHT = NormalizedRect(left = 0.605f, top = 0.525f, right = 0.845f, bottom = 0.745f)
    val RESULT_LEFT_RIBBON = NormalizedRect(left = 0.175f, top = 0.700f, right = 0.375f, bottom = 0.840f)
    val RESULT_RIGHT_RIBBON = NormalizedRect(left = 0.625f, top = 0.700f, right = 0.825f, bottom = 0.840f)
    val RESULT_LEFT_NAMEPLATE = NormalizedRect(left = 0.175f, top = 0.860f, right = 0.385f, bottom = 0.965f)
    val RESULT_RIGHT_NAMEPLATE = NormalizedRect(left = 0.615f, top = 0.860f, right = 0.825f, bottom = 0.965f)

    // VS 画面下部のレート・トレーナー名（左：自分、右：相手）
    val VS_PLAYER_BAR = NormalizedRect(left = 0.04f, top = 0.82f, right = 0.47f, bottom = 0.99f)
    val VS_OPPONENT_BAR = NormalizedRect(left = 0.53f, top = 0.82f, right = 0.96f, bottom = 0.99f)

    // 通常対戦画面：コマンド欄（背景の少ない「様子を見る」帯を最優先アンカーとし、広域をフォールバックに使用）
    val COMMAND_YOUSU_BUTTON = NormalizedRect(left = 0.795f, top = 0.312f, right = 0.945f, bottom = 0.368f)
    val BATTLE_COMMAND_AREA = NormalizedRect(left = 0.78f, top = 0.22f, right = 0.96f, bottom = 0.95f)

    // 通常対戦画面：自分 HUD（左端文字欠け・上端濁点欠けを防ぐ余白付き）
    val PLAYER_ICON_HUD = NormalizedRect(left = 0.062f, top = 0.878f, right = 0.112f, bottom = 0.980f, regionGroup = RoiRegionGroup.PLAYER_HUD)
    val PLAYER_NAME_HUD = NormalizedRect(left = 0.108f, top = 0.880f, right = 0.212f, bottom = 0.938f, regionGroup = RoiRegionGroup.PLAYER_HUD)
    val PLAYER_HP_HUD = NormalizedRect(left = 0.140f, top = 0.945f, right = 0.238f, bottom = 1.000f, regionGroup = RoiRegionGroup.PLAYER_HUD)
    val PLAYER_STATUS_HUD = NormalizedRect(left = 0.105f, top = 0.875f, right = 0.255f, bottom = 1.000f, regionGroup = RoiRegionGroup.PLAYER_HUD)

    // 通常対戦画面：相手 HUD（上端濁点欠けを防ぐ余白付き）
    val OPPONENT_ICON_HUD = NormalizedRect(left = 0.768f, top = 0.028f, right = 0.820f, bottom = 0.132f, regionGroup = RoiRegionGroup.OPPONENT_HUD)
    val OPPONENT_NAME_HUD = NormalizedRect(left = 0.795f, top = 0.036f, right = 0.905f, bottom = 0.092f, regionGroup = RoiRegionGroup.OPPONENT_HUD)
    val OPPONENT_HP_HUD = NormalizedRect(left = 0.835f, top = 0.105f, right = 0.920f, bottom = 0.153f, regionGroup = RoiRegionGroup.OPPONENT_HUD)
    val OPPONENT_STATUS_HUD = NormalizedRect(left = 0.780f, top = 0.020f, right = 0.940f, bottom = 0.160f, regionGroup = RoiRegionGroup.OPPONENT_HUD)
    // 通常対戦画面：相手HPバー直下の残数ボール（●●●）領域
    val OPPONENT_BALLS_HUD = NormalizedRect(left = 0.832f, top = 0.156f, right = 0.920f, bottom = 0.212f, regionGroup = RoiRegionGroup.OPPONENT_HUD)

    // 交代画面（死に出し含む）：右上「様子を見る / COMMAND」帯・上部中央「能力 / ステータス」タブ・左3枠
    val SWITCH_SCREEN_TOP_RIGHT = NormalizedRect(left = 0.740f, top = 0.015f, right = 0.905f, bottom = 0.148f)
    val SWITCH_SCREEN_TABS = NormalizedRect(left = 0.390f, top = 0.080f, right = 0.675f, bottom = 0.148f)
    val SWITCH_SCREEN_PLAYER_SLOTS = listOf(
        NormalizedRect(left = 0.125f, top = 0.210f, right = 0.335f, bottom = 0.312f),
        NormalizedRect(left = 0.125f, top = 0.326f, right = 0.335f, bottom = 0.428f),
        NormalizedRect(left = 0.125f, top = 0.442f, right = 0.335f, bottom = 0.544f),
    )

    // 行動ログテキスト領域
    val BATTLE_LOG_TEXT = NormalizedRect(left = 0.16f, top = 0.68f, right = 0.74f, bottom = 0.92f, regionGroup = RoiRegionGroup.BATTLE_LOG)

    // 特性・持ち物ポップアップ（左中段：自分、右中段：相手）
    val PLAYER_POPUP_BADGE = NormalizedRect(left = 0.03f, top = 0.32f, right = 0.34f, bottom = 0.52f)
    val OPPONENT_POPUP_BADGE = NormalizedRect(left = 0.66f, top = 0.32f, right = 0.97f, bottom = 0.52f)

    // 選出画面：自分のパーティ6体（名前・持ち物）と相手トレーナー名
    val SELECTION_PLAYER_TEAM = NormalizedRect(left = 0.12f, top = 0.14f, right = 0.31f, bottom = 0.83f, regionGroup = RoiRegionGroup.SELECTION)
    val SELECTION_OPPONENT_NAME = NormalizedRect(left = 0.75f, top = 0.08f, right = 0.90f, bottom = 0.13f, regionGroup = RoiRegionGroup.SELECTION)

    // 選出画面：右側の相手パーティ6体アイコン（赤枠内のポケモン本体領域のみ・相性マーク除外）
    val SELECTION_OPPONENT_ICON_SLOTS = listOf(
        NormalizedRect(left = 0.766f, top = 0.146f, right = 0.822f, bottom = 0.244f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.766f, top = 0.262f, right = 0.822f, bottom = 0.360f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.766f, top = 0.379f, right = 0.822f, bottom = 0.477f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.766f, top = 0.495f, right = 0.822f, bottom = 0.593f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.766f, top = 0.612f, right = 0.822f, bottom = 0.710f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.766f, top = 0.728f, right = 0.822f, bottom = 0.826f, regionGroup = RoiRegionGroup.SELECTION),
    )

    // 選出画面：右側の相手パーティ6体・正方形タイプアイコン領域（各スロット右上のタイプ1・タイプ2）
    val SELECTION_OPPONENT_TYPE_SLOTS: List<Pair<NormalizedRect, NormalizedRect>> =
        SELECTION_OPPONENT_ICON_SLOTS.map { iconSlot ->
            val top = iconSlot.top + 0.008f
            val bottom = iconSlot.top + 0.052f
            val type1 = NormalizedRect(left = 0.823f, top = top, right = 0.844f, bottom = bottom, regionGroup = RoiRegionGroup.SELECTION)
            val type2 = NormalizedRect(left = 0.845f, top = top, right = 0.866f, bottom = bottom, regionGroup = RoiRegionGroup.SELECTION)
            type1 to type2
        }

    // 選出画面：右側の相手パーティ6体・右上タイプ帯全体（単タイプ右詰め・アスペクト比差をスライディング検出で吸収）
    val SELECTION_OPPONENT_TYPE_BANDS: List<NormalizedRect> =
        SELECTION_OPPONENT_ICON_SLOTS.map { iconSlot ->
            NormalizedRect(
                left = 0.816f,
                top = iconSlot.top + 0.004f,
                right = 0.876f,
                bottom = iconSlot.top + 0.058f,
                regionGroup = RoiRegionGroup.SELECTION,
            )
        }

    // ランクバトル待機画面：レート・ランク表示カード
    val LOBBY_RATE_CARD = NormalizedRect(left = 0.50f, top = 0.12f, right = 0.86f, bottom = 0.44f)

    // 選出画面：左下の「選出完了 / 待機中」ボタン領域
    val SELECTION_WAITING_BUTTON = NormalizedRect(left = 0.145f, top = 0.840f, right = 0.340f, bottom = 0.895f, regionGroup = RoiRegionGroup.SELECTION)

    // 選出画面：左側の自分パーティ6枠（左端の「1/2/3」番号バッジを含む全幅）
    val SELECTION_PLAYER_SLOTS = listOf(
        NormalizedRect(left = 0.132f, top = 0.146f, right = 0.340f, bottom = 0.244f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.132f, top = 0.262f, right = 0.340f, bottom = 0.360f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.132f, top = 0.379f, right = 0.340f, bottom = 0.477f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.132f, top = 0.495f, right = 0.340f, bottom = 0.593f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.132f, top = 0.612f, right = 0.340f, bottom = 0.710f, regionGroup = RoiRegionGroup.SELECTION),
        NormalizedRect(left = 0.132f, top = 0.728f, right = 0.340f, bottom = 0.826f, regionGroup = RoiRegionGroup.SELECTION),
    )
}