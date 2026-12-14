package com.example.pokemonchampionsbattlesupport.capture

import android.graphics.Bitmap
import android.graphics.Color

/**
 * 1フレームの画面キャプチャを ROI 切り出し ＋ ML Kit OCR ／ アイコン照合で解析し、
 * ゲームシーンとバトルイベントへ変換するクラス。
 */
class BattleFrameAnalyzer(
    private val ocrEngine: JapaneseOcrEngine,
    private val iconMatcher: PokemonIconMatcher? = null,
) {
    /**
     * 横画面フレームを解析する。縦画面のフレームは対象外としてスキップする。
     * @param shouldReadPlayerSelectionTeam 選出画面で自分6枠の名前OCRを実行するか（取得済みなら false で省電力化）
     */
    suspend fun analyzeFrame(
        frame: Bitmap,
        knownOpponentName: String? = null,
        cutoutInsets: ScreenCutoutInsets = ScreenCutoutInsets.NONE,
        shouldReadPlayerSelectionTeam: Boolean = true,
    ): FrameAnalysisResult {
        if (frame.width < frame.height) {
            return FrameAnalysisResult(
                scene = DetectedScene.UNKNOWN,
                events = emptyList(),
                debugSummary = "縦画面のためスキップ",
            )
        }

        // 黒帯・ノッチ余白を除外した有効ゲーム領域を算出
        val viewport = GameViewportDetector.detect(frame, cutoutInsets)
        val events = mutableListOf<BattleOcrEvent>()

        // 1. コマンド画面チェック（背景の少ない「様子を見る」帯を前処理OCR、失敗時に広域コマンド欄へフォールバック）
        val yousuText = normalizeOcrText(
            ocrWhiteHudRoi(frame, BattleScreenRoi.COMMAND_YOUSU_BUTTON, deshearItalic = false, viewport = viewport),
        )
        val isCommandScreen = yousuText.contains("様子") ||
                yousuText.contains("見る") ||
                run {
                    val commandText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.BATTLE_COMMAND_AREA, viewport))
                    commandText.contains("たたかう") ||
                            commandText.contains("ポケモン") ||
                            commandText.contains("様子") ||
                            commandText.contains("COMMAND", ignoreCase = true)
                }

        if (isCommandScreen) {
            val playerNameRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.PLAYER_NAME_HUD, deshearItalic = true, viewport = viewport)
            val playerHpRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.PLAYER_HP_HUD, deshearItalic = true, viewport = viewport)
            val opponentNameRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.OPPONENT_NAME_HUD, deshearItalic = true, viewport = viewport)
            val opponentHpRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.OPPONENT_HP_HUD, deshearItalic = true, viewport = viewport)

            var playerName = extractKatakanaOrPokemonName(normalizeOcrText(playerNameRaw))
            var playerHpPair = parseHpFraction(playerHpRaw)

            if (playerName == null || playerHpPair == null) {
                val fallbackPlayerText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.PLAYER_STATUS_HUD, viewport))
                if (playerName == null) playerName = extractKatakanaOrPokemonName(fallbackPlayerText)
                if (playerHpPair == null) playerHpPair = parseHpFraction(fallbackPlayerText)
            }

            if (playerName != null || playerHpPair != null) {
                events.add(
                    BattleOcrEvent.PlayerHudUpdated(
                        pokemonName = playerName,
                        currentHp = playerHpPair?.first,
                        maxHp = playerHpPair?.second,
                    ),
                )
            }

            var opponentName = extractKatakanaOrPokemonName(normalizeOcrText(opponentNameRaw))
            var opponentHpPct = parseHpPercent(opponentHpRaw, allowBareNumber = true)

            if (opponentName == null || opponentHpPct == null) {
                val fallbackOppText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.OPPONENT_STATUS_HUD, viewport))
                if (opponentName == null) opponentName = extractKatakanaOrPokemonName(fallbackOppText)
                if (opponentHpPct == null) opponentHpPct = parseHpPercent(fallbackOppText, allowBareNumber = false)
            }

            if (opponentName != null || opponentHpPct != null) {
                events.add(
                    BattleOcrEvent.OpponentHudUpdated(
                        pokemonName = opponentName,
                        hpPercent = opponentHpPct,
                    ),
                )
            }

            val pHpLabel = playerHpPair?.let { "${it.first}/${it.second}" } ?: "-"
            val oHpLabel = opponentHpPct?.let { "${it}%" } ?: "-"
            return FrameAnalysisResult(
                scene = DetectedScene.BATTLE_COMMAND,
                events = events,
                debugSummary = "コマンド待機: 自分[${playerName ?: "?"} $pHpLabel] 相手[${opponentName ?: "?"} $oHpLabel]",
            )
        }

        // 2. 行動ログ領域（技・交代・繰り出し・メガシンカ・変化技・持ち物消費）をチェック
        val logText = ocrRoi(frame, BattleScreenRoi.BATTLE_LOG_TEXT, viewport)
        val normalizedLog = normalizeOcrText(logText)
        if (normalizedLog.length >= 4) {
            val logEvent = parseBattleLog(normalizedLog, knownOpponentName)
            if (logEvent != null) {
                events.add(logEvent)
            }
        }

        // 特性・持ち物ポップアップ（左：自分、右：相手）をチェック
        val playerPopup = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.PLAYER_POPUP_BADGE, viewport))
        parsePopupBadge(playerPopup, isPlayer = true)?.let(events::add)

        val opponentPopup = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.OPPONENT_POPUP_BADGE, viewport))
        parsePopupBadge(opponentPopup, isPlayer = false)?.let(events::add)

        if (events.isNotEmpty()) {
            return FrameAnalysisResult(
                scene = DetectedScene.BATTLE_ANIMATION,
                events = events,
                debugSummary = "ログ検知(${events.size}件): ${normalizedLog.compact()}",
            )
        }

        // 3. 行動ログが無いフレームでは、通信エラー・選出画面・勝敗画面・VS画面・ロビー画面を判定
        val centerText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.CENTER_BANNER, viewport))

        // 通信エラー検知
        if (isDisconnectErrorText(centerText)) {
            events.add(BattleOcrEvent.ConnectionErrorDetected(centerText))
            return FrameAnalysisResult(
                scene = DetectedScene.DISCONNECT_ERROR,
                events = events,
                debugSummary = "通信エラー検知",
            )
        }

        // 選出画面検知 ＋ 右側の相手6体アイコン照合 ＋ 左側の自分6枠自動読み取り ＋「待機中」選出確定検知
        val waitingText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.SELECTION_WAITING_BUTTON, viewport)) +
                " " +
                normalizeOcrText(ocrWhiteHudRoi(frame, BattleScreenRoi.SELECTION_WAITING_BUTTON, deshearItalic = false, viewport = viewport))
        val isWaitingState = waitingText.contains("待機") ||
                waitingText.contains("たいき") ||
                (waitingText.contains("待") && waitingText.contains("中"))

        if (isWaitingState || centerText.contains("選出") || centerText.contains("戦うポケモン") || centerText.contains("対戦準備中")) {
            val matchedIds = iconMatcher?.matchOpponentSelectionSlots(frame, viewport).orEmpty()
            val oppName = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.SELECTION_OPPONENT_NAME, viewport))
                .lines()
                .map { it.trim() }
                .firstOrNull { it.length >= 2 }

            if (matchedIds.isNotEmpty() || oppName != null) {
                events.add(
                    BattleOcrEvent.OpponentSelectionIconsDetected(
                        pokemonIds = matchedIds,
                        opponentName = oppName,
                    ),
                )
            }

            // 自分パーティ6枠の自動読み取り（未確定または「待機中」直前のみ実行して負荷を抑える）
            if (shouldReadPlayerSelectionTeam) {
                val playerSlotNames = readPlayerSelectionTeamNames(frame, viewport)
                if (playerSlotNames.any { !it.isNullOrBlank() }) {
                    events.add(BattleOcrEvent.PlayerSelectionTeamDetected(playerSlotNames))
                }
            }

            // 「待機中」を検知したら、左パーティ6枠から黄緑背景＋番号(1,2,3)で自分の選出3体を確定
            if (isWaitingState) {
                val confirmedSlots = detectConfirmedPlayerSelectionSlots(frame, viewport)
                if (confirmedSlots.size == 3) {
                    events.add(BattleOcrEvent.PlayerSelectionConfirmed(confirmedSlots))
                }
            }

            val detectedOwnCount = events
                .filterIsInstance<BattleOcrEvent.PlayerSelectionTeamDetected>()
                .firstOrNull()
                ?.slotNames
                ?.count { !it.isNullOrBlank() }
                ?: 0

            return FrameAnalysisResult(
                scene = DetectedScene.TEAM_SELECTION,
                events = events,
                debugSummary = if (isWaitingState) {
                    "選出確定(待機中) / 相手アイコン: ${matchedIds.size}体"
                } else if (detectedOwnCount > 0) {
                    "選出画面検知 (相手:${matchedIds.size}体 / 自分読取:${detectedOwnCount}体)"
                } else {
                    "選出画面検知 (相手アイコン: ${matchedIds.size}体)"
                },
            )
        }

        // 対戦終了（WIN / LOSE）検知
        val leftResultText = ocrRoi(frame, BattleScreenRoi.RESULT_LEFT, viewport).uppercase()
        val rightResultText = ocrRoi(frame, BattleScreenRoi.RESULT_RIGHT, viewport).uppercase()
        val leftWin = leftResultText.contains("WIN")
        val leftLose = leftResultText.contains("LOSE")
        val rightWin = rightResultText.contains("WIN")
        val rightLose = rightResultText.contains("LOSE")

        if ((leftWin && !leftLose) || (rightLose && !rightWin)) {
            events.add(BattleOcrEvent.MatchEnded(isPlayerWin = true))
            return FrameAnalysisResult(
                scene = DetectedScene.BATTLE_RESULT,
                events = events,
                debugSummary = "試合終了検知: WIN",
            )
        }
        if ((leftLose && !leftWin) || (rightWin && !rightLose)) {
            events.add(BattleOcrEvent.MatchEnded(isPlayerWin = false))
            return FrameAnalysisResult(
                scene = DetectedScene.BATTLE_RESULT,
                events = events,
                debugSummary = "試合終了検知: LOSE",
            )
        }

        // VS 画面（レート取得）検知：マスターボール級未満（レート非表示）もランク表記で検知する
        val vsLeftText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.VS_PLAYER_BAR, viewport))
        val vsRightText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.VS_OPPONENT_BAR, viewport))
        val playerRate = extractRate(vsLeftText)
        val opponentRate = extractRate(vsRightText)
        val hasRankLabel = isVsRankBarText(vsLeftText) || isVsRankBarText(vsRightText)

        if (playerRate != null || opponentRate != null || hasRankLabel) {
            events.add(
                BattleOcrEvent.RateDetected(
                    playerName = extractTrainerNameFromVsBar(vsLeftText),
                    playerRate = playerRate,
                    opponentName = extractTrainerNameFromVsBar(vsRightText),
                    opponentRate = opponentRate,
                ),
            )
            return FrameAnalysisResult(
                scene = DetectedScene.VS_SCREEN,
                events = events,
                debugSummary = "VS画面検知: 自分=${playerRate ?: "レートなし"} / 相手=${opponentRate ?: "レートなし"}",
            )
        }

        // 4. ランクバトル待機画面（ロビー）からのレート・ランク自動取得
        val lobbyRaw = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.LOBBY_RATE_CARD, viewport))
        val lobbyRate = extractLobbyRate(lobbyRaw)
        val lobbyRankLabel = extractRankLabel(lobbyRaw)
        val isLobbyCard = lobbyRate != null ||
                (lobbyRankLabel != null && (lobbyRaw.contains("ランク") || lobbyRaw.contains("勝") || lobbyRaw.contains("レート") || lobbyRaw.contains("級")))

        if (isLobbyCard) {
            events.add(
                BattleOcrEvent.LobbyRateDetected(
                    playerRate = lobbyRate,
                    rankLabel = lobbyRankLabel,
                    rawText = lobbyRaw,
                ),
            )
            val rateStr = lobbyRate?.let { String.format("%.1f", it) } ?: "レートなし"
            val rankStr = lobbyRankLabel ?: "ランクバトル"
            return FrameAnalysisResult(
                scene = DetectedScene.RANKED_LOBBY,
                events = events,
                debugSummary = "ロビー検知: $rankStr / 自レート=$rateStr",
            )
        }

        return FrameAnalysisResult(
            scene = DetectedScene.UNKNOWN,
            events = emptyList(),
            debugSummary = "待機中",
        )
    }

    /**
     * 選出画面左側の自分パーティ6枠（上→下）から各スロットのポケモン名を自動読み取りする。
     * 枠ごとのY座標を使って1〜6番目の対応を保ち、不足分は SELECTION_PLAYER_TEAM 全体OCRで補完する。
     */
    private suspend fun readPlayerSelectionTeamNames(
        frame: Bitmap,
        viewport: GameViewport,
    ): List<String?> {
        val teamLeft = BattleScreenRoi.SELECTION_PLAYER_TEAM.left
        val teamRight = BattleScreenRoi.SELECTION_PLAYER_TEAM.right

        val slotNames = MutableList<String?>(BattleScreenRoi.SELECTION_PLAYER_SLOTS.size) { null }
        BattleScreenRoi.SELECTION_PLAYER_SLOTS.forEachIndexed { idx, slotRoi ->
            val slotH = (slotRoi.bottom - slotRoi.top).coerceAtLeast(0.04f)
            // 名前行を主に捉えるため、左端〜右端の上側65%を切り出す（下の持ち物行との混在を軽減）
            val nameRoi = NormalizedRect(
                left = minOf(teamLeft, slotRoi.left),
                top = slotRoi.top,
                right = maxOf(teamRight, slotRoi.right),
                bottom = (slotRoi.top + slotH * 0.68f).coerceAtMost(slotRoi.bottom),
            )
            val raw = normalizeOcrText(ocrRoi(frame, nameRoi, viewport))
            var name = extractKatakanaOrPokemonName(raw)
            if (name == null) {
                val whiteRaw = normalizeOcrText(
                    ocrWhiteHudRoi(frame, nameRoi, deshearItalic = false, viewport = viewport),
                )
                name = extractKatakanaOrPokemonName(whiteRaw)
            }
            slotNames[idx] = name
        }

        // スロット別で3体未満しか取れなかった場合のみ、SELECTION_PLAYER_TEAM 一括OCRでフォールバック補完
        if (slotNames.count { !it.isNullOrBlank() } < 3) {
            val bulkRaw = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.SELECTION_PLAYER_TEAM, viewport))
            val bulkNames = bulkRaw.lines()
                .map { cleanPokemonToken(it) }
                .filter { line ->
                    line.length in 2..12 &&
                            KATAKANA_CONTAINS_REGEX.containsMatchIn(line) &&
                            !line.contains("Lv", ignoreCase = true) &&
                            !line.contains("%")
                }
                .take(6)
            if (bulkNames.size > slotNames.count { !it.isNullOrBlank() }) {
                for (i in slotNames.indices) {
                    if (slotNames[i].isNullOrBlank() && i < bulkNames.size) {
                        slotNames[i] = bulkNames[i]
                    }
                }
            }
        }

        return slotNames
    }

    private suspend fun ocrRoi(
        frame: Bitmap,
        roi: NormalizedRect,
        viewport: GameViewport? = null,
    ): String {
        val cropped = roi.crop(frame, viewport) ?: return ""
        return try {
            ocrEngine.recognizeText(cropped)
        } finally {
            if (!cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }

    private suspend fun ocrWhiteHudRoi(
        frame: Bitmap,
        roi: NormalizedRect,
        deshearItalic: Boolean,
        viewport: GameViewport? = null,
    ): String {
        val cropped = roi.crop(frame, viewport) ?: return ""
        return try {
            ocrEngine.recognizeWhiteHudText(
                bitmap = cropped,
                deshearItalic = deshearItalic,
            )
        } finally {
            if (!cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }

    // ---- パース処理群 ----

    private fun parseHpFraction(raw: String): Pair<Int, Int>? {
        val cleaned = normalizeDigitsForHp(raw)
        val match = HP_FRACTION_REGEX.find(cleaned) ?: return null
        val cur = match.groupValues[1].toIntOrNull() ?: return null
        val max = match.groupValues[2].toIntOrNull() ?: return null
        if (max !in 10..999 || cur !in 0..max) return null
        return cur to max
    }

    private fun parseHpPercent(raw: String, allowBareNumber: Boolean): Int? {
        val cleaned = normalizeDigitsForHp(raw)
        val pctMatch = HP_PERCENT_REGEX.find(cleaned)
        if (pctMatch != null) {
            val value = pctMatch.groupValues[1].toIntOrNull()
            if (value != null && value in 0..100) return value
        }
        if (allowBareNumber) {
            val bare = BARE_PERCENT_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (bare != null && bare in 0..100) return bare
        }
        return null
    }

    private fun normalizeDigitsForHp(raw: String): String {
        return normalizeOcrText(raw)
            .replace('O', '0')
            .replace('o', '0')
            .replace('〇', '0')
            .replace('I', '1')
            .replace('l', '1')
            .replace('|', '1')
            .replace('S', '5')
            .replace('s', '5')
            .replace('B', '8')
    }

    private fun parseBattleLog(
        text: String,
        knownOpponentName: String?,
    ): BattleOcrEvent? {
        val compact = text.replace("\n", " ").replace(Regex("\\s+"), " ").trim()
        val noSpace = compact.replace(" ", "")

        // 1. メガシンカ
        if (noSpace.contains("リングが") && noSpace.contains("反応した")) {
            val isOpponent = noSpace.contains("相手の") ||
                    (!knownOpponentName.isNullOrBlank() && noSpace.contains(knownOpponentName))
            val megaMatch = MEGA_REGEX.find(compact)
            val pokeName = cleanPokemonToken(megaMatch?.groupValues?.getOrNull(1).orEmpty())
            val stoneName = cleanToken(megaMatch?.groupValues?.getOrNull(2).orEmpty())
            if (pokeName.isNotBlank()) {
                return BattleOcrEvent.MegaEvolved(
                    isPlayer = !isOpponent,
                    pokemonName = pokeName,
                    megaStoneName = stoneName.ifBlank { "メガストーン" },
                    rawText = compact,
                )
            }
        }

        // 2. 交代技等での戻り（「○○は 戻っていった」「○○のところへ 戻った」）
        if (noSpace.contains("戻ってい") || noSpace.contains("もどってい") || noSpace.contains("戻った")) {
            val isOpponent = noSpace.contains("相手の") ||
                    (!knownOpponentName.isNullOrBlank() && noSpace.contains(knownOpponentName))
            val before = compact.substringBefore("は").substringBefore("戻")
            val pokeName = extractLastKatakanaToken(before) ?: cleanPokemonToken(before)
            if (pokeName.length >= 2 && !noSpace.contains("元に戻った") && !noSpace.contains("もとに戻った")) {
                return BattleOcrEvent.SwitchedOut(
                    isPlayer = !isOpponent,
                    pokemonName = pokeName,
                    rawText = compact,
                )
            }
        }

        // 3. 自分の交代: 「ロトム 戻れ!」
        if (noSpace.contains("戻れ") || noSpace.contains("もどれ")) {
            val before = compact.substringBefore("戻れ").substringBefore("もどれ")
            val pokeName = extractLastKatakanaToken(before) ?: cleanPokemonToken(before)
            if (pokeName.isNotBlank()) {
                return BattleOcrEvent.SwitchedOut(
                    isPlayer = true,
                    pokemonName = pokeName,
                    rawText = compact,
                )
            }
        }

        // 4. 相手の交代: 「YUYUは グソクムシャを 引っ込めた!」
        if (noSpace.contains("引っ込めた") || noSpace.contains("ひっこめた")) {
            val match = OPPONENT_SWITCH_OUT_REGEX.find(compact)
            val pokeName = cleanPokemonToken(match?.groupValues?.getOrNull(1).orEmpty())
            if (pokeName.isNotBlank()) {
                return BattleOcrEvent.SwitchedOut(
                    isPlayer = false,
                    pokemonName = pokeName,
                    rawText = compact,
                )
            }
        }

        // 5. 相手の繰り出し: 「YUYUは アシレーヌを 繰り出した!」
        if (noSpace.contains("繰り出した") || noSpace.contains("くりだした")) {
            val match = SENT_OUT_REGEX.find(compact)
            val pokeName = cleanPokemonToken(match?.groupValues?.getOrNull(1).orEmpty())
            if (pokeName.isNotBlank()) {
                return BattleOcrEvent.SentOut(
                    isPlayer = false,
                    pokemonName = pokeName,
                    rawText = compact,
                )
            }
        }

        // 6. 自分の繰り出し: 「ゆけっ! ボーマンダ!」「いけっ! ロトム!」「がんばれ! ○○!」
        val playerSendOut = PLAYER_SEND_OUT_REGEX.find(compact)
        if (playerSendOut != null && !noSpace.contains("相手の")) {
            val pokeName = cleanPokemonToken(playerSendOut.groupValues[1])
            if (pokeName.length >= 2) {
                return BattleOcrEvent.SentOut(
                    isPlayer = true,
                    pokemonName = pokeName,
                    rawText = compact,
                )
            }
        }

        // 7. 技発動
        val oppMoveMatch = OPPONENT_MOVE_REGEX.find(compact)
        if (oppMoveMatch != null) {
            val pokeName = cleanPokemonToken(oppMoveMatch.groupValues[1])
            val moveName = cleanToken(oppMoveMatch.groupValues[2])
            if (pokeName.isNotBlank() && moveName.isNotBlank()) {
                return BattleOcrEvent.MoveUsed(
                    isPlayer = false,
                    pokemonName = pokeName,
                    moveName = moveName,
                    rawText = compact,
                )
            }
        }

        val playerMoveMatch = PLAYER_MOVE_REGEX.find(compact)
        if (playerMoveMatch != null && !noSpace.contains("相手の")) {
            val pokeName = cleanPokemonToken(playerMoveMatch.groupValues[1])
            val moveName = cleanToken(playerMoveMatch.groupValues[2])
            if (pokeName.isNotBlank() && moveName.isNotBlank()) {
                return BattleOcrEvent.MoveUsed(
                    isPlayer = true,
                    pokemonName = pokeName,
                    moveName = moveName,
                    rawText = compact,
                )
            }
        }

        // 8. その他の意味のあるバトルメッセージ（天候・フィールド・壁・状態異常・変化技・持ち物消費）
        if (GENERIC_LOG_KEYWORDS.any { noSpace.contains(it) }) {
            return BattleOcrEvent.GenericBattleLog(compact)
        }

        return null
    }

    private fun parsePopupBadge(
        text: String,
        isPlayer: Boolean,
    ): BattleOcrEvent.AbilityOrItemTriggered? {
        if (text.length < 4) return null
        val compact = text.replace("\n", " ").replace(Regex("\\s+"), " ").trim()
        val match = POPUP_REGEX.find(compact) ?: return null
        val pokeName = cleanPokemonToken(match.groupValues[1])
        val effectName = cleanToken(match.groupValues[2])
        if (pokeName.length < 2 || effectName.length < 2) return null
        return BattleOcrEvent.AbilityOrItemTriggered(
            isPlayer = isPlayer,
            pokemonName = pokeName,
            effectName = effectName,
            rawText = compact,
        )
    }

    private fun extractRate(text: String): Double? {
        val match = RATE_REGEX.find(text) ?: return null
        return match.groupValues[1].toDoubleOrNull()
    }

    private fun extractLobbyRate(text: String): Double? {
        extractRate(text)?.let { if (it in 500.0..3500.0) return it }
        // ロビーカードでは「レート」と数値が改行されたり小数表記になる場合がある
        if (text.contains("レート") || text.contains("マスター") || text.contains("ランク")) {
            val decimalMatch = LOBBY_DECIMAL_RATE_REGEX.find(text)
            val valDec = decimalMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (valDec != null && valDec in 800.0..3200.0) return valDec
        }
        return null
    }

    private fun extractRankLabel(text: String): String? {
        return when {
            text.contains("マスターボール") -> "マスターボール級"
            text.contains("ハイパーボール") -> "ハイパーボール級"
            text.contains("スーパーボール") -> "スーパーボール級"
            text.contains("モンスターボール") -> "モンスターボール級"
            text.contains("ビギナー") -> "ビギナー級"
            else -> null
        }
    }

    private fun extractTrainerNameFromVsBar(text: String): String? {
        val lines = text.lines()
            .map { it.trim() }
            .filter { line ->
                line.length >= 2 &&
                        !line.contains("レート") &&
                        !line.contains("マスター") &&
                        !line.contains("ハイパー") &&
                        !line.contains("スーパー") &&
                        !line.contains("モンスター") &&
                        !line.contains("ランク") &&
                        !line.contains("級") &&
                        !line.all { it.isDigit() || it == '.' }
            }
        return lines.lastOrNull()
    }

    private fun isDisconnectErrorText(text: String): Boolean {
        val noSpace = text.replace(Regex("\\s+"), "")
        return noSpace.contains("通信エラー") ||
                noSpace.contains("通信が切断") ||
                noSpace.contains("接続が切れ") ||
                noSpace.contains("エラーが発生")
    }

    private fun extractKatakanaOrPokemonName(text: String): String? {
        val lines = text.lines()
            .map { cleanPokemonToken(it) }
            .filter { line ->
                line.length in 2..12 &&
                        !line.contains("%") &&
                        !line.contains("/") &&
                        !line.contains(":") &&
                        !line.all { it.isDigit() }
            }
        return lines.firstOrNull { KATAKANA_CONTAINS_REGEX.containsMatchIn(it) } ?: lines.firstOrNull()
    }

    private fun extractLastKatakanaToken(text: String): String? {
        return KATAKANA_TOKEN_REGEX.findAll(text).lastOrNull()?.value
    }

    private fun cleanPokemonToken(raw: String): String {
        return raw
            .replace("相手の", "")
            .replace("あいて", "")
            .replace("♂", "")
            .replace("♀", "")
            .replace(Regex("[!！。、\\s]"), "")
            .trim()
    }

    private fun cleanToken(raw: String): String {
        return raw
            .replace(Regex("[!！。、]"), "")
            .trim()
    }

    private fun normalizeOcrText(raw: String): String {
        return raw
            .replace('！', '!')
            .replace('／', '/')
            .replace('％', '%')
            .replace(' ', ' ')
            .replace(KATAKANA_LONG_VOWEL_FIX_REGEX, "$1ー")
            .trim()
    }

    private fun String.compact(): String = replace("\n", " ").take(40)

    /**
     * 左パーティ6枠の背景色（黄緑色）と左端の番号バッジ（1, 2, 3）から、
     * 確定した自分の選出3スロット（0〜5のインデックス、先発順）を返す。
     */
    private suspend fun detectConfirmedPlayerSelectionSlots(
        frame: Bitmap,
        viewport: GameViewport,
    ): List<Int> {
        val selectedWithOrder = mutableListOf<Pair<Int, Int>>() // (order 1..3, slotIndex 0..5)
        val fallbackSelected = mutableListOf<Int>()

        BattleScreenRoi.SELECTION_PLAYER_SLOTS.forEachIndexed { slotIdx, slotRoi ->
            val cropped = slotRoi.crop(frame, viewport) ?: return@forEachIndexed
            try {
                if (isYellowGreenSelectedSlot(cropped)) {
                    fallbackSelected.add(slotIdx)
                    // 枠の左端28%を切り出して番号「1 / 2 / 3」をOCR
                    val badgeW = (cropped.width * 0.28f).toInt().coerceAtLeast(8)
                    val badgeBmp = Bitmap.createBitmap(cropped, 0, 0, badgeW, cropped.height)
                    val badgeText = try {
                        normalizeDigitsForHp(ocrEngine.recognizeText(badgeBmp))
                    } finally {
                        if (!badgeBmp.isRecycled) badgeBmp.recycle()
                    }
                    val order = Regex("[123]").find(badgeText)?.value?.toIntOrNull()
                    if (order != null) {
                        selectedWithOrder.add(order to slotIdx)
                    }
                }
            } finally {
                if (!cropped.isRecycled) cropped.recycle()
            }
        }

        if (selectedWithOrder.size == 3 && selectedWithOrder.map { it.first }.distinct().size == 3) {
            return selectedWithOrder.sortedBy { it.first }.map { it.second }
        }
        return fallbackSelected.take(3)
    }

    /** 選出された枠の明るい黄緑色（HSV: 色相 55〜105°, 彩度 >= 0.35, 明度 >= 0.45）を判定 */
    private fun isYellowGreenSelectedSlot(bmp: Bitmap): Boolean {
        val hsv = FloatArray(3)
        var hit = 0
        var total = 0
        val stepX = (bmp.width / 12).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        for (y in stepY until bmp.height - stepY step stepY) {
            for (x in stepX until bmp.width - stepX step stepX) {
                Color.colorToHSV(bmp.getPixel(x, y), hsv)
                if (hsv[0] in 55f..105f && hsv[1] >= 0.35f && hsv[2] >= 0.45f) {
                    hit++
                }
                total++
            }
        }
        return total > 0 && (hit.toFloat() / total) >= 0.22f
    }

    private fun isVsRankBarText(text: String): Boolean {
        return text.contains("マスターボール") ||
                text.contains("ハイパーボール") ||
                text.contains("スーパーボール") ||
                text.contains("モンスターボール") ||
                text.contains("ビギナー") ||
                text.contains("ランク")
    }

    companion object {
        private val RATE_REGEX = Regex("レート\\s*([0-9]{3,4}(?:\\.[0-9]{1,3})?)")
        private val LOBBY_DECIMAL_RATE_REGEX = Regex("\\b([12]\\d{3}(?:\\.\\d{1,3})?)\\b")
        private val HP_FRACTION_REGEX = Regex("(\\d{1,3})\\s*/\\s*(\\d{1,3})")
        private val HP_PERCENT_REGEX = Regex("(\\d{1,3})\\s*%")
        private val BARE_PERCENT_REGEX = Regex("\\b(\\d{1,3})\\b")

        private val OPPONENT_MOVE_REGEX = Regex("相手の\\s*([^の\\s]{2,12})の\\s*([^!]{2,18})!")
        private val PLAYER_MOVE_REGEX = Regex("([ァ-ヶーa-zA-Z0-9一-龥]{2,12})の\\s*([^!]{2,18})!")
        private val OPPONENT_SWITCH_OUT_REGEX = Regex("は\\s*([^を\\s]{2,12})を\\s*(?:ひ|引)?っ?込めた")
        private val SENT_OUT_REGEX = Regex("は\\s*([^を\\s]{2,12})を\\s*(?:くり|繰).*出した")
        private val PLAYER_SEND_OUT_REGEX = Regex("(?:ゆけ|いけ|行け|がんばれ)っ?!\\s*([ァ-ヶーa-zA-Z0-9一-龥]{2,12})!")
        private val MEGA_REGEX = Regex("(?:相手の\\s*)?([^の\\s]{2,12})の\\s*([^と\\s]{2,18})と")
        private val POPUP_REGEX = Regex("([ァ-ヶー]{2,10})の\\s*([ァ-ヶーぁ-ん一-龥]{2,14})")

        private val KATAKANA_LONG_VOWEL_FIX_REGEX = Regex("([ァ-ヶ])[一―‐－-]")
        private val KATAKANA_CONTAINS_REGEX = Regex("[ァ-ヶー]{2,}")
        private val KATAKANA_TOKEN_REGEX = Regex("[ァ-ヶー]{2,10}")

        private val GENERIC_LOG_KEYWORDS = listOf(
            // 天候・フィールド・場の状態
            "砂あらし", "雨", "日差し", "雪",
            "エレキフィールド", "グラスフィールド", "サイコフィールド", "ミストフィールド",
            "ステルスロック", "とがった岩", "リフレクター", "ひかりのかべ", "オーロラベール",
            "おいかぜ", "トリックルーム", "時空",
            // 状態異常・回復
            "やけど", "まひ", "どく", "ねむり", "眠って", "こおり", "凍って",
            "目が覚めた", "とけた", "治った",
            // 能力ランク
            "上がった", "あがった", "下がった", "さがった", "ぐーんと", "がくっと",
            "元に戻った", "もとに戻った",
            // 変化技・行動制限
            "ちょうはつ", "挑発", "アンコール", "みがわり", "身代わり",
            "やどりぎ", "たねを植え", "まもった", "守った", "攻撃を防いだ",
            // 持ち物消費・喪失
            "持ちこたえた", "もちこたえた", "タスキ", "ふうせん", "割れた", "われた",
            "はたきおと", "落とした", "たべた", "食べた", "ブーストエナジー",
            "いのちのたま", "命が少し削られた", "たべのこし", "くろいヘドロ",
            "ゴツゴツメット", "オボンのみ", "ラムのみ",
            // その他
            "回復", "たおれた", "倒れた", "こうかばつぐん", "いまひとつ", "急所",
            "なくなった", "消えた", "きえた", "おさまった", "やんだ", "止んだ",
        )
    }
}