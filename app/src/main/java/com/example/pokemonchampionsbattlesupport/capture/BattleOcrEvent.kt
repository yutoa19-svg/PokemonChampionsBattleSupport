package com.example.pokemonchampionsbattlesupport.capture

enum class DetectedScene {
    UNKNOWN,
    RANKED_LOBBY,
    TEAM_SELECTION,
    VS_SCREEN,
    BATTLE_COMMAND,
    PLAYER_SWITCH_SCREEN,
    BATTLE_ANIMATION,
    BATTLE_RESULT,
    DISCONNECT_ERROR,
}

sealed interface BattleOcrEvent {
    /** ランクバトル待機画面（ロビー）で自分のレート・ランク帯を検知 */
    data class LobbyRateDetected(
        val playerRate: Double?,
        val rankLabel: String?,
        val rawText: String,
    ) : BattleOcrEvent

    /** 選出画面で自分のパーティ6枠（上→下）のポケモン名OCR結果を検知 */
    data class PlayerSelectionTeamDetected(
        val slotNames: List<String?>,
    ) : BattleOcrEvent

    /** 選出画面で相手パーティのアイコン照合結果とトレーナー名を検知 */
    data class OpponentSelectionIconsDetected(
        val pokemonIds: List<Int>,
        val opponentName: String? = null,
        val slotMatches: List<Pair<Int, Float>?> = emptyList(),
    ) : BattleOcrEvent

    /** 選出画面で確定した自分の選出3スロット（0〜5のインデックス、先発順）と確定フレーム再OCR名を取得 */
    data class PlayerSelectionConfirmed(
        val selectedSlotIndices: List<Int>,
        val selectedSlotNames: List<String?> = emptyList(),
        val isWaitingLocked: Boolean = false,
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
        val detectedMegaPokemonId: Int? = null,
    ) : BattleOcrEvent

    /** 相手の場のポケモン名・HP（%）を検知 */
    data class OpponentHudUpdated(
        val pokemonName: String?,
        val hpPercent: Int?,
        val detectedMegaPokemonId: Int? = null,
        val aliveBallsCount: Int? = null,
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

    /** ポケモンのひんし（「〜は たおれた!」）を検知 */
    data class Fainted(
        val isPlayer: Boolean,
        val pokemonName: String,
        val rawText: String,
    ) : BattleOcrEvent

    /** 交代画面（死に出し含む）左3枠のポケモン名と現在/最大HP */
    data class SwitchScreenSlotInfo(
        val slotIndex: Int,
        val pokemonName: String?,
        val currentHp: Int?,
        val maxHp: Int?,
    )

    /** 交代画面（能力/ステータス・左3枠HP一覧）を検知 */
    data class SwitchScreenDetected(
        val slots: List<SwitchScreenSlotInfo>,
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