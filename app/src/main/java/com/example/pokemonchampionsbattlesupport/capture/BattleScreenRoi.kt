package com.example.pokemonchampionsbattlesupport.capture

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * 画面サイズに対する正規化矩形（0.0f ～ 1.0f）。
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun crop(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val x = (source.width * left).roundToInt().coerceIn(0, source.width - 1)
        val y = (source.height * top).roundToInt().coerceIn(0, source.height - 1)
        val r = (source.width * right).roundToInt().coerceIn(x + 1, source.width)
        val b = (source.height * bottom).roundToInt().coerceIn(y + 1, source.height)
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
 * ポケモン チャンピオンズ（横画面）の各 UI 領域定義（実機スクショ基準で調整済み）。
 */
object BattleScreenRoi {
    // 画面中央（選出画面メッセージ / VS / WIN・LOSE / 通信エラーダイアログの共通検知）
    val CENTER_BANNER = NormalizedRect(left = 0.22f, top = 0.16f, right = 0.78f, bottom = 0.72f)

    // 勝敗表示（左側：自分の WIN/LOSE、右側：相手側 WIN/LOSE）
    val RESULT_LEFT = NormalizedRect(left = 0.12f, top = 0.44f, right = 0.44f, bottom = 0.74f)
    val RESULT_RIGHT = NormalizedRect(left = 0.56f, top = 0.44f, right = 0.88f, bottom = 0.74f)

    // VS 画面下部のレート・トレーナー名（左：自分、右：相手）
    val VS_PLAYER_BAR = NormalizedRect(left = 0.04f, top = 0.82f, right = 0.47f, bottom = 0.99f)
    val VS_OPPONENT_BAR = NormalizedRect(left = 0.53f, top = 0.82f, right = 0.96f, bottom = 0.99f)

    // 通常対戦画面：コマンド欄（背景の少ない「様子を見る」帯を最優先アンカーとし、広域をフォールバックに使用）
    val COMMAND_YOUSU_BUTTON = NormalizedRect(left = 0.795f, top = 0.312f, right = 0.945f, bottom = 0.368f)
    val BATTLE_COMMAND_AREA = NormalizedRect(left = 0.78f, top = 0.22f, right = 0.96f, bottom = 0.95f)

    // 通常対戦画面：自分 HUD（アイコン・性別マークを除外した名前／実数値HP専用ROI ＋ フォールバック用広域ROI）
    val PLAYER_NAME_HUD = NormalizedRect(left = 0.125f, top = 0.898f, right = 0.223f, bottom = 0.939f)
    val PLAYER_HP_HUD = NormalizedRect(left = 0.148f, top = 0.955f, right = 0.245f, bottom = 1.000f)
    val PLAYER_STATUS_HUD = NormalizedRect(left = 0.11f, top = 0.88f, right = 0.27f, bottom = 1.00f)

    // 通常対戦画面：相手 HUD（アイコン・性別マークを除外した名前／割合HP専用ROI ＋ フォールバック用広域ROI）
    val OPPONENT_NAME_HUD = NormalizedRect(left = 0.798f, top = 0.047f, right = 0.897f, bottom = 0.089f)
    val OPPONENT_HP_HUD = NormalizedRect(left = 0.835f, top = 0.105f, right = 0.920f, bottom = 0.153f)
    val OPPONENT_STATUS_HUD = NormalizedRect(left = 0.78f, top = 0.02f, right = 0.94f, bottom = 0.16f)

    // 行動ログテキスト領域（技発動・交代・繰り出し・メガシンカ・追加効果）
    val BATTLE_LOG_TEXT = NormalizedRect(left = 0.16f, top = 0.68f, right = 0.74f, bottom = 0.92f)

    // 特性・持ち物ポップアップ（左中段：自分、右中段：相手）
    val PLAYER_POPUP_BADGE = NormalizedRect(left = 0.03f, top = 0.32f, right = 0.34f, bottom = 0.52f)
    val OPPONENT_POPUP_BADGE = NormalizedRect(left = 0.66f, top = 0.32f, right = 0.97f, bottom = 0.52f)

    // 選出画面：自分のパーティ6体（名前・持ち物）と相手トレーナー名
    val SELECTION_PLAYER_TEAM = NormalizedRect(left = 0.12f, top = 0.14f, right = 0.31f, bottom = 0.83f)
    val SELECTION_OPPONENT_NAME = NormalizedRect(left = 0.75f, top = 0.08f, right = 0.90f, bottom = 0.13f)

    // 選出画面：右側の相手パーティ6体アイコン（タイプアイコンを除外した左半分）
    val SELECTION_OPPONENT_ICON_SLOTS = listOf(
        NormalizedRect(left = 0.765f, top = 0.145f, right = 0.835f, bottom = 0.245f),
        NormalizedRect(left = 0.765f, top = 0.260f, right = 0.835f, bottom = 0.360f),
        NormalizedRect(left = 0.765f, top = 0.375f, right = 0.835f, bottom = 0.475f),
        NormalizedRect(left = 0.765f, top = 0.490f, right = 0.835f, bottom = 0.590f),
        NormalizedRect(left = 0.765f, top = 0.605f, right = 0.835f, bottom = 0.705f),
        NormalizedRect(left = 0.765f, top = 0.720f, right = 0.835f, bottom = 0.820f),
    )

    // ランクバトル待機画面：レート・ランク表示カード
    val LOBBY_RATE_CARD = NormalizedRect(left = 0.50f, top = 0.12f, right = 0.86f, bottom = 0.44f)
}