package com.example.pokemonchampionsbattlesupport.capture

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
     */
    suspend fun analyzeFrame(
        frame: android.graphics.Bitmap,
        knownOpponentName: String? = null,
    ): FrameAnalysisResult {
        if (frame.width < frame.height) {
            return FrameAnalysisResult(
                scene = DetectedScene.UNKNOWN,
                events = emptyList(),
                debugSummary = "縦画面のためスキップ",
            )
        }

        val events = mutableListOf<BattleOcrEvent>()

        // 1. コマンド画面チェック（まず背景の少ない「様子を見る」帯を前処理OCR、失敗時に広域コマンド欄へフォールバック）
        val yousuText = normalizeOcrText(
            ocrWhiteHudRoi(frame, BattleScreenRoi.COMMAND_YOUSU_BUTTON, deshearItalic = false),
        )
        val isCommandScreen = yousuText.contains("様子") ||
                yousuText.contains("見る") ||
                run {
                    val commandText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.BATTLE_COMMAND_AREA))
                    commandText.contains("たたかう") ||
                            commandText.contains("ポケモン") ||
                            commandText.contains("様子") ||
                            commandText.contains("COMMAND", ignoreCase = true)
                }

        if (isCommandScreen) {
            // 自分・相手の名前とHPをそれぞれ専用ROI（白文字抽出＋斜体補正）で高精度抽出
            val playerNameRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.PLAYER_NAME_HUD, deshearItalic = true)
            val playerHpRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.PLAYER_HP_HUD, deshearItalic = true)
            val opponentNameRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.OPPONENT_NAME_HUD, deshearItalic = true)
            val opponentHpRaw = ocrWhiteHudRoi(frame, BattleScreenRoi.OPPONENT_HP_HUD, deshearItalic = true)

            var playerName = extractKatakanaOrPokemonName(normalizeOcrText(playerNameRaw))
            var playerHpPair = parseHpFraction(playerHpRaw)

            // 画面比率の違い等で専用ROIから取りこぼした場合のみ、広域HUDで補完
            if (playerName == null || playerHpPair == null) {
                val fallbackPlayerText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.PLAYER_STATUS_HUD))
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
                val fallbackOppText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.OPPONENT_STATUS_HUD))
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

        // 2. 行動ログ領域（技・交代・繰り出し・メガシンカ）をチェック
        val logText = ocrRoi(frame, BattleScreenRoi.BATTLE_LOG_TEXT)
        val normalizedLog = normalizeOcrText(logText)
        if (normalizedLog.length >= 4) {
            val logEvent = parseBattleLog(normalizedLog, knownOpponentName)
            if (logEvent != null) {
                events.add(logEvent)
            }
        }

        // 特性・持ち物ポップアップ（左：自分、右：相手）をチェック
        val playerPopup = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.PLAYER_POPUP_BADGE))
        parsePopupBadge(playerPopup, isPlayer = true)?.let(events::add)

        val opponentPopup = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.OPPONENT_POPUP_BADGE))
        parsePopupBadge(opponentPopup, isPlayer = false)?.let(events::add)

        if (events.isNotEmpty()) {
            return FrameAnalysisResult(
                scene = DetectedScene.BATTLE_ANIMATION,
                events = events,
                debugSummary = "ログ検知(${events.size}件): ${normalizedLog.compact()}",
            )
        }

        // 3. 行動ログが無いフレームでは、選出画面・VS画面・勝敗画面・通信エラーを判定
        val centerText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.CENTER_BANNER))

        // 通信エラー検知
        if (isDisconnectErrorText(centerText)) {
            events.add(BattleOcrEvent.ConnectionErrorDetected(centerText))
            return FrameAnalysisResult(
                scene = DetectedScene.DISCONNECT_ERROR,
                events = events,
                debugSummary = "通信エラー検知",
            )
        }

        // 選出画面検知 ＋ 右側の相手6体アイコン照合
        if (centerText.contains("選出") || centerText.contains("戦うポケモン")) {
            val matchedIds = iconMatcher?.matchOpponentSelectionSlots(frame).orEmpty()
            val oppName = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.SELECTION_OPPONENT_NAME))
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
            return FrameAnalysisResult(
                scene = DetectedScene.TEAM_SELECTION,
                events = events,
                debugSummary = "選出画面検知 (相手アイコン: ${matchedIds.size}体)",
            )
        }

        // 対戦終了（WIN / LOSE）検知
        val leftResultText = ocrRoi(frame, BattleScreenRoi.RESULT_LEFT).uppercase()
        val rightResultText = ocrRoi(frame, BattleScreenRoi.RESULT_RIGHT).uppercase()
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

        // VS 画面（レート取得）検知
        val vsLeftText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.VS_PLAYER_BAR))
        val vsRightText = normalizeOcrText(ocrRoi(frame, BattleScreenRoi.VS_OPPONENT_BAR))
        val playerRate = extractRate(vsLeftText)
        val opponentRate = extractRate(vsRightText)
        if (playerRate != null || opponentRate != null) {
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
                debugSummary = "VSレート検知: 自分=${playerRate ?: "-"} / 相手=${opponentRate ?: "-"}",
            )
        }

        return FrameAnalysisResult(
            scene = DetectedScene.UNKNOWN,
            events = emptyList(),
            debugSummary = "待機中",
        )
    }

    private suspend fun ocrRoi(
        frame: android.graphics.Bitmap,
        roi: NormalizedRect,
    ): String {
        val cropped = roi.crop(frame) ?: return ""
        return try {
            ocrEngine.recognizeText(cropped)
        } finally {
            if (!cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }

    private suspend fun ocrWhiteHudRoi(
        frame: android.graphics.Bitmap,
        roi: NormalizedRect,
        deshearItalic: Boolean,
    ): String {
        val cropped = roi.crop(frame) ?: return ""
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

        // 2. 自分の交代: 「ロトム 戻れ!」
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

        // 3. 相手の交代: 「YUYUは グソクムシャを 引っ込めた!」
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

        // 4. 繰り出し: 「YUYUは アシレーヌを 繰り出した!」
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

        // 5. 技発動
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

        // 6. その他の意味のあるバトルメッセージ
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
            // カタカナ直後の「一」「―」「-」などの誤認識を長音記号「ー」に補正
            .replace(KATAKANA_LONG_VOWEL_FIX_REGEX, "$1ー")
            .trim()
    }

    private fun String.compact(): String = replace("\n", " ").take(40)

    companion object {
        private val RATE_REGEX = Regex("レート\\s*([0-9]{3,4}(?:\\.[0-9]{1,3})?)")
        private val HP_FRACTION_REGEX = Regex("(\\d{1,3})\\s*/\\s*(\\d{1,3})")
        private val HP_PERCENT_REGEX = Regex("(\\d{1,3})\\s*%")
        private val BARE_PERCENT_REGEX = Regex("\\b(\\d{1,3})\\b")

        private val OPPONENT_MOVE_REGEX = Regex("相手の\\s*([^の\\s]{2,12})の\\s*([^!]{2,18})!")
        private val PLAYER_MOVE_REGEX = Regex("([ァ-ヶーa-zA-Z0-9一-龥]{2,12})の\\s*([^!]{2,18})!")
        private val OPPONENT_SWITCH_OUT_REGEX = Regex("は\\s*([^を\\s]{2,12})を\\s*(?:ひ|引)?っ?込めた")
        private val SENT_OUT_REGEX = Regex("は\\s*([^を\\s]{2,12})を\\s*(?:くり|繰).*出した")
        private val MEGA_REGEX = Regex("(?:相手の\\s*)?([^の\\s]{2,12})の\\s*([^と\\s]{2,18})と")
        private val POPUP_REGEX = Regex("([ァ-ヶー]{2,10})の\\s*([ァ-ヶーぁ-ん一-龥]{2,14})")

        private val KATAKANA_LONG_VOWEL_FIX_REGEX = Regex("([ァ-ヶ])[一―‐－-]")
        private val KATAKANA_CONTAINS_REGEX = Regex("[ァ-ヶー]{2,}")
        private val KATAKANA_TOKEN_REGEX = Regex("[ァ-ヶー]{2,10}")

        private val GENERIC_LOG_KEYWORDS = listOf(
            "砂あらし", "雨", "日差し", "雪",
            "ステルスロック", "リフレクター", "ひかりのかべ",
            "やけど", "まひ", "どく", "ねむり", "こおり",
            "上がった", "下がった", "ぐーんと", "がくっと",
            "回復", "たおれた", "倒れた", "こうかばつぐん", "いまひとつ", "急所",
        )
    }
}