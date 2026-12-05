package com.example.pokemonchampionsbattlesupport.capture

enum class DetectedScene {
    UNKNOWN,
    TEAM_SELECTION,
    VS_SCREEN,
    BATTLE_COMMAND,
    BATTLE_ANIMATION,
    BATTLE_RESULT,
    DISCONNECT_ERROR,
}

sealed interface BattleOcrEvent {
    /** 選出画面で相手パーティのアイコン照合結果とトレーナー名を検知 */
    data class OpponentSelectionIconsDetected(
        val pokemonIds: List<Int>,
        val opponentName: String? = null,
    ) : BattleOcrEvent

    /** VS 画面でレートとトレーナー名を検知 */
    data class RateDetected(
        val playerName: String?,
        val playerRate: Double?,
        val opponentName: String?,
        val opponentRate: Double?,
    ) : BattleOcrEvent

    /** 自分の場のポケモン名・HP（現在値 / 最大値）を検知 */
    data class PlayerHudUpdated(
        val pokemonName: String?,
        val currentHp: Int?,
        val maxHp: Int?,
    ) : BattleOcrEvent

    /** 相手の場のポケモン名・HP（%）を検知 */
    data class OpponentHudUpdated(
        val pokemonName: String?,
        val hpPercent: Int?,
    ) : BattleOcrEvent

    /** 技の発動を検知 */
    data class MoveUsed(
        val isPlayer: Boolean,
        val pokemonName: String,
        val moveName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** ポケモンの交代（引っ込め）を検知 */
    data class SwitchedOut(
        val isPlayer: Boolean,
        val pokemonName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** ポケモンの繰り出しを検知 */
    data class SentOut(
        val isPlayer: Boolean,
        val pokemonName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** メガシンカを検知 */
    data class MegaEvolved(
        val isPlayer: Boolean,
        val pokemonName: String,
        val megaStoneName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** 特性・持ち物のポップアップ発動を検知（左＝自分、右＝相手） */
    data class AbilityOrItemTriggered(
        val isPlayer: Boolean,
        val pokemonName: String,
        val effectName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** その他の追加効果・天候・状態異常などのメッセージ */
    data class GenericBattleLog(
        val text: String,
    ) : BattleOcrEvent

    /** 試合終了（WIN / LOSE）を検知 */
    data class MatchEnded(
        val isPlayerWin: Boolean,
    ) : BattleOcrEvent

    /** 通信エラー・強制切断を検知 */
    data class ConnectionErrorDetected(
        val rawText: String,
    ) : BattleOcrEvent
}

data class FrameAnalysisResult(
    val scene: DetectedScene,
    val events: List<BattleOcrEvent>,
    val debugSummary: String,
)