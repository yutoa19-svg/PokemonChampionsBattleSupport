package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.overlay.OverlaySelectionPlan
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 選出画面（6体 → 3体）の最適選出を評価する高度化エンジン。
 * - 使用率順位・相方シナジー・自陣への刺さり度・自己対戦勝率から相手6体の脅威度重みを算出
 * - 対面有利度（確定数・先制技・タスキ／がんじょう）とサイクル受け出し適性（回復・ゴツメ・おにび・対面操作）を別マトリクスで評価
 * - 3体全体の受け出し補完・役割シナジー（展開＋エース・攻めバランス・受け崩し）・初手適正・引き先・メガ枠重複を統合スコア化
 */
class TeamSelectionEvaluator(
    private val turnResolver: TurnResolver,
) {
    suspend fun evaluateSelectionPlans(
        playerRoster: List<BattlePokemonState>,
        opponentRoster: List<BattlePokemonState>,
        opponentPriors: List<PokemonMetaPrior?> = emptyList(),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<OverlaySelectionPlan> {
        if (playerRoster.isEmpty()) return emptyList()

        if (opponentRoster.isEmpty()) {
            return buildRosterFallbackPlans(playerRoster)
        }

        val players = playerRoster.take(6)
        val opponents = opponentRoster.take(6)
        val priors = List(opponents.size) { idx -> opponentPriors.getOrNull(idx) }

        val result = withTimeoutOrNull(timeoutMs) {
            computePlansInternal(players, opponents, priors)
        }
        return result ?: buildRosterFallbackPlans(playerRoster)
    }

    private fun computePlansInternal(
        players: List<BattlePokemonState>,
        opponents: List<BattlePokemonState>,
        opponentPriors: List<PokemonMetaPrior?>,
    ): List<OverlaySelectionPlan> {
        val pCount = players.size
        val oCount = opponents.size

        // 1. 事前計算: 対面有利度マトリクス (-1.0 ～ +1.0) と受け出し適性マトリクス (-1.0 ～ +1.0)
        val matchup = Array(pCount) { DoubleArray(oCount) }
        val switchIn = Array(pCount) { DoubleArray(oCount) }
        for (i in 0 until pCount) {
            for (j in 0 until oCount) {
                val pairScore = evaluatePair(players[i], opponents[j])
                matchup[i][j] = pairScore.duelScore
                switchIn[i][j] = pairScore.switchInScore
            }
        }

        // 2. 相手6体ごとの脅威度・選出期待重みを算出
        val oppWeights = computeOpponentWeights(opponents, opponentPriors, matchup)
        val weightSum = oppWeights.sum().coerceAtLeast(1e-6)
        val oppHasBulkyStall = opponents.any { hasRecoveryMove(it) }

        // 3. 自陣各ポケモンの役割適性を事前計算
        val leadUtility = DoubleArray(pCount) { i -> computeLeadUtilityBonus(players[i]) }
        val sweeperScore = DoubleArray(pCount) { i -> computeSweeperScore(players[i]) }
        val breakerScore = DoubleArray(pCount) { i -> computeBreakerScore(players[i]) }
        val isMegaHolder = BooleanArray(pCount) { i -> isMegaStoneHolder(players[i]) }
        val isPhysicalAttacker = BooleanArray(pCount) { i -> isPhysicalOriented(players[i]) }
        val selfPlayPower = DoubleArray(pCount) { i ->
            calcSelfPlayPowerDelta(players[i].participant.pokemon.pokemonId)
        }

        // 4. 3体選出の組み合わせを生成（3体未満の場合は手持ち全員）
        val combos = generateCombinations(pCount, minOf(3, pCount))
        if (combos.isEmpty()) return emptyList()

        data class ScoredPlan(
            val orderedIndices: List<Int>,
            val totalScore: Double,
            val leadIndex: Int,
            val bestOppName: String,
            val keyThreatName: String?,
            val hasReliablePivot: Boolean,
            val hasLeadUtility: Boolean,
            val hasStrongCycle: Boolean,
            val hasMegaConflict: Boolean,
        )

        val scoredPlans = ArrayList<ScoredPlan>(combos.size * 3)
        for (trio in combos) {
            var weightedCoverage = 0.0
            var weightedSwitchCoverage = 0.0
            var worstWeightedCover = Double.POSITIVE_INFINITY
            var sweepHolePenalty = 0.0
            var worstOppIdx = 0

            for (j in 0 until oCount) {
                val bestAgainstJ = trio.maxOf { i -> matchup[i][j] }
                val bestSwitchAgainstJ = trio.maxOf { i -> switchIn[i][j] }
                val w = oppWeights[j]
                weightedCoverage += bestAgainstJ * w
                weightedSwitchCoverage += bestSwitchAgainstJ * w
                if (bestAgainstJ < worstWeightedCover) {
                    worstWeightedCover = bestAgainstJ
                    worstOppIdx = j
                }
                // 3体全員が明確に不利な相手がいる場合は一貫ペナルティ
                if (bestAgainstJ < -0.15) {
                    sweepHolePenalty += (-0.15 - bestAgainstJ) * (w / weightSum) * 1.4
                }
            }
            val avgCoverage = weightedCoverage / weightSum
            val cycleSwitchCoverage = weightedSwitchCoverage / weightSum

            // 役割・攻守バランス（展開＋エース・物理特殊バランス・対受け崩し）
            val roleSynergyBonus = computeTrioRoleSynergy(
                trio = trio,
                players = players,
                leadUtility = leadUtility,
                sweeperScore = sweeperScore,
                breakerScore = breakerScore,
                isPhysicalAttacker = isPhysicalAttacker,
                oppHasBulkyStall = oppHasBulkyStall,
            )

            // 選出3体の自己対戦勝率による微小なパワー補正（互角時のタイブレーカー）
            val selfPlayBonus = (trio.map { selfPlayPower[it] }.average() * SELF_PLAY_TRIO_WEIGHT)
                .coerceIn(-SELF_PLAY_MAX_TRIO_BONUS, SELF_PLAY_MAX_TRIO_BONUS)

            // メガ枠の重複チェック（2体以上で同時選出ペナルティ）
            val megaCount = trio.count { isMegaHolder[it] }
            val megaPenalty = when {
                megaCount >= 3 -> 0.26
                megaCount == 2 -> 0.13
                else -> 0.0
            }

            // 最重要脅威（重み最大の相手）を特定
            val topThreatIdx = oppWeights.indices.maxByOrNull { oppWeights[it] } ?: 0
            val topThreatCovered = trio.maxOf { i -> matchup[i][topThreatIdx] } >= 0.15

            for (leadIdx in trio) {
                val backline = trio.filter { it != leadIdx }

                // 初手の重み付き平均有利度 + 出し負けにくさ（下位2体の平均）
                var leadWeightedSum = 0.0
                val leadScores = DoubleArray(oCount)
                for (j in 0 until oCount) {
                    val s = matchup[leadIdx][j]
                    leadScores[j] = s
                    leadWeightedSum += s * oppWeights[j]
                }
                val leadAvg = leadWeightedSum / weightSum
                val leadWorstAvg = leadScores.sorted().take(minOf(2, oCount)).average()
                val leadFitness = (leadAvg * 0.65 + leadWorstAvg * 0.35 + leadUtility[leadIdx])
                    .coerceIn(-1.0, 1.0)

                // 初手が不利な相手に対する「控えの引き先（受け出し）安定度」
                var pivotSum = 0.0
                var pivotWeightSum = 0.0
                for (j in 0 until oCount) {
                    if (matchup[leadIdx][j] < 0.05 && backline.isNotEmpty()) {
                        val bestSwitch = backline.maxOf { b -> switchIn[b][j] }
                        val severity = (0.05 - matchup[leadIdx][j]).coerceAtLeast(0.1) * oppWeights[j]
                        pivotSum += bestSwitch * severity
                        pivotWeightSum += severity
                    }
                }
                val pivotSafety = if (pivotWeightSum > 0.0) {
                    pivotSum / pivotWeightSum
                } else {
                    0.35
                }

                // 控えの詰め筋（スイーパー性能）
                val backlineSweep = if (backline.isNotEmpty()) {
                    backline.maxOf { b -> sweeperScore[b] }
                } else {
                    0.0
                }

                // 総合スコア（対面補完＋3体サイクル受け出し＋初手適性＋引き先＋詰め筋＋役割シナジー）
                val totalScore = avgCoverage * 0.36 +
                        cycleSwitchCoverage * 0.12 +
                        leadFitness * 0.22 +
                        pivotSafety * 0.14 +
                        worstWeightedCover * 0.08 +
                        backlineSweep * 0.08 +
                        roleSynergyBonus +
                        selfPlayBonus -
                        sweepHolePenalty -
                        megaPenalty

                val ordered = listOf(leadIdx) + backline
                val bestOppIdx = (0 until oCount).maxByOrNull { j -> matchup[leadIdx][j] * oppWeights[j] } ?: 0
                val keyThreatName = if (topThreatCovered) {
                    opponents[topThreatIdx].displayName
                } else {
                    opponents[worstOppIdx].displayName
                }

                scoredPlans.add(
                    ScoredPlan(
                        orderedIndices = ordered,
                        totalScore = totalScore,
                        leadIndex = leadIdx,
                        bestOppName = opponents[bestOppIdx].displayName,
                        keyThreatName = if (topThreatCovered) keyThreatName else null,
                        hasReliablePivot = pivotSafety >= 0.18,
                        hasLeadUtility = leadUtility[leadIdx] >= 0.10,
                        hasStrongCycle = cycleSwitchCoverage >= 0.20,
                        hasMegaConflict = megaCount >= 2,
                    ),
                )
            }
        }

        // 候補が3通り未満の場合は作れた分だけを返して終了
        return scoredPlans
            .sortedByDescending { it.totalScore }
            .take(3)
            .mapIndexed { rankIdx, plan ->
                val names = plan.orderedIndices.map { players[it].displayName }
                val ids = plan.orderedIndices.map { players[it].participant.pokemon.pokemonId }
                val winPct = (50.0 + plan.totalScore * 38.0).roundToInt().coerceIn(22, 86)
                val leadName = players[plan.leadIndex].displayName

                val reasonParts = buildList {
                    if (plan.hasLeadUtility) {
                        add("初手${leadName}展開")
                    } else {
                        add("初手${leadName}(対${plan.bestOppName})")
                    }
                    when {
                        plan.hasMegaConflict -> add("メガ枠重複注意")
                        plan.keyThreatName != null && plan.hasStrongCycle -> add("${plan.keyThreatName}対策＆サイクル◎")
                        plan.keyThreatName != null && plan.hasReliablePivot -> add("${plan.keyThreatName}対策＆引き先◎")
                        plan.keyThreatName != null -> add("対${plan.keyThreatName}重視")
                        plan.hasStrongCycle -> add("受け出し補完◎")
                        plan.hasReliablePivot -> add("引き先安定")
                        else -> add("3体補完◎")
                    }
                }

                OverlaySelectionPlan(
                    rank = rankIdx + 1,
                    pokemonNames = names,
                    pokemonIds = ids,
                    scoreText = "勝率期待 ${winPct}%",
                    reason = reasonParts.joinToString(" / "),
                )
            }
    }

    private fun computeTrioRoleSynergy(
        trio: List<Int>,
        players: List<BattlePokemonState>,
        leadUtility: DoubleArray,
        sweeperScore: DoubleArray,
        breakerScore: DoubleArray,
        isPhysicalAttacker: BooleanArray,
        oppHasBulkyStall: Boolean,
    ): Double {
        if (trio.size < 3) return 0.0
        var bonus = 0.0

        // 1. 場づくり役（ステロ・壁・あくび等）＋抜きエースの噛み合い
        val hasSetupLead = trio.any { leadUtility[it] >= 0.10 }
        val hasSweeper = trio.any { sweeperScore[it] >= 0.16 }
        if (hasSetupLead && hasSweeper) {
            bonus += 0.045
        }

        // 2. 対面操作（とんぼがえり・ボルトチェンジ等）によるサイクル潤滑
        val hasPivotUser = trio.any { idx ->
            players[idx].moves.any { it.moveName in PIVOT_MOVES }
        }
        if (hasPivotUser) {
            bonus += 0.03
        }

        // 3. 物理・特殊の攻めバランス（3体全員が片方に偏ると単一受けで止まりやすい）
        val physCount = trio.count { isPhysicalAttacker[it] }
        if (physCount == 0 || physCount == trio.size) {
            bonus -= 0.035
        } else {
            bonus += 0.02
        }

        // 4. 相手に高耐久・回復持ちがいる場合の崩し手段（ちょうはつ・アンコール・積み技・みがわり）
        if (oppHasBulkyStall) {
            val bestBreaker = trio.maxOf { breakerScore[it] }
            if (bestBreaker >= 0.14) {
                bonus += 0.04
            } else {
                bonus -= 0.03
            }
        }

        return bonus.coerceIn(-0.08, 0.10)
    }

    private data class PairEvaluation(
        val duelScore: Double,
        val switchInScore: Double,
    )

    private fun evaluatePair(
        player: BattlePokemonState,
        opponent: BattlePokemonState,
    ): PairEvaluation {
        val myNormal = bestDamageRatio(player, opponent, priorityOnly = false)
        val myPrio = bestDamageRatio(player, opponent, priorityOnly = true)
        val oppNormal = bestDamageRatio(opponent, player, priorityOnly = false)
        val oppPrio = bestDamageRatio(opponent, player, priorityOnly = true)

        val myMovesFirst = player.effectiveSpeed > opponent.effectiveSpeed
        val oppMovesFirst = opponent.effectiveSpeed > player.effectiveSpeed

        val myHasSash = hasFocusProtection(player)
        val oppHasSash = hasFocusProtection(opponent)

        val myTurnsToKo = estimateTurnsToKo(myNormal, myPrio, oppHasSash)
        val oppTurnsToKo = estimateTurnsToKo(oppNormal, oppPrio, myHasSash)

        // 先制技による縛り補正（相手を先制技圏内に入れられる／一撃で縛れる）
        val prioEdge = when {
            myPrio >= 0.45 && myNormal + myPrio >= 1.0 && !oppHasSash -> 0.14
            oppPrio >= 0.45 && oppNormal + oppPrio >= 1.0 && !myHasSash -> -0.14
            else -> 0.0
        }

        // 確定数と行動順に基づく勝敗スコア
        val koExchangeScore = when {
            myTurnsToKo < oppTurnsToKo -> 0.32 + (oppTurnsToKo - myTurnsToKo).coerceAtMost(2) * 0.12
            myTurnsToKo > oppTurnsToKo -> -0.32 - (myTurnsToKo - oppTurnsToKo).coerceAtMost(2) * 0.12
            myMovesFirst -> 0.24
            oppMovesFirst -> -0.24
            else -> 0.0
        }

        val rawDiff = (myNormal.coerceAtMost(1.2) - oppNormal.coerceAtMost(1.2)) * 0.45
        val duelScore = (koExchangeScore + rawDiff + prioEdge).coerceIn(-1.0, 1.0)

        // 受け出し適性: 相手の最大打点を2回以上耐えられるか＋返しで圧力をかけられるか
        val survivalScore = when {
            oppNormal < 0.30 -> 0.55
            oppNormal < 0.44 -> 0.35
            oppNormal < 0.55 -> 0.05
            oppNormal < 0.85 -> -0.35
            else -> -0.75
        }
        val counterPressure = when {
            myNormal >= 0.95 -> 0.35
            myNormal >= 0.50 -> 0.18
            myNormal >= 0.32 -> 0.05
            else -> -0.15
        }

        // サイクル受け出しボーナス（回復・ゴツメ・おにび・いかく・対面操作・ブーツ／たべのこし）
        val item = player.participant.itemName.orEmpty()
        val ability = player.participant.abilityName.orEmpty()
        val moveNames = player.moves.map { it.moveName }
        val oppIsPhysical = isPhysicalOriented(opponent)

        var cycleBonus = 0.0
        if (hasRecoveryMove(player) && oppNormal < 0.48) cycleBonus += 0.18
        if (oppIsPhysical && oppNormal < 0.55) {
            if ("おにび" in moveNames) cycleBonus += 0.14
            if (item.contains("ゴツゴツ") || ability == "いかく") cycleBonus += 0.10
        }
        if (oppNormal < 0.50 && moveNames.any { it in PIVOT_MOVES }) cycleBonus += 0.10
        if (oppNormal < 0.50 && (item.contains("たべのこし") || item.contains("ブーツ") || item.contains("きせき"))) {
            cycleBonus += 0.08
        }

        val switchInScore = (survivalScore + counterPressure + cycleBonus).coerceIn(-1.0, 1.0)

        return PairEvaluation(duelScore = duelScore, switchInScore = switchInScore)
    }

    private fun bestDamageRatio(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        priorityOnly: Boolean,
    ): Double {
        val candidates = if (priorityOnly) {
            attacker.moves.filter { it.priority > 0 && (it.power ?: 0) > 0 }
        } else {
            attacker.moves.filter { (it.power ?: 0) > 0 }
        }
        if (candidates.isEmpty()) return if (priorityOnly) 0.0 else 0.20

        return candidates.maxOf { move ->
            val dmg = turnResolver.calculateDamage(attacker, defender, move)
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            (median.toDouble() / defender.maxHp.coerceAtLeast(1).toDouble()) * acc
        }
    }

    private fun estimateTurnsToKo(
        normalRatio: Double,
        prioRatio: Double,
        defenderHasSash: Boolean,
    ): Int {
        val best = maxOf(normalRatio, prioRatio)
        if (best <= 0.01) return 6
        var hits = ceil(1.0 / best).toInt().coerceIn(1, 6)
        if (defenderHasSash && hits == 1) {
            hits = 2
        }
        return hits
    }

    private fun computeOpponentWeights(
        opponents: List<BattlePokemonState>,
        priors: List<PokemonMetaPrior?>,
        matchup: Array<DoubleArray>,
    ): DoubleArray {
        val oppNames = opponents.map { it.displayName }
        return DoubleArray(opponents.size) { j ->
            val prior = priors.getOrNull(j)
            val rankWeight = when (val r = prior?.rank) {
                null -> 1.00
                in 1..10 -> 1.32
                in 11..30 -> 1.20
                in 31..60 -> 1.10
                else -> 1.00
            }

            // 相手6体の中に相方候補（topTeammates）が多く含まれるほど軸として選出されやすい
            val teammates = prior?.topTeammates.orEmpty()
            val synergyMatches = oppNames.count { other ->
                other != opponents[j].displayName && teammates.any { tm -> tm == other }
            }
            val synergyBonus = (synergyMatches * 0.07).coerceAtMost(0.21)

            // 自陣6体全体に対して刺さっている（平均不利が大きい）相手は選出確率が高い
            val avgAgainstMyTeam = if (matchup.isNotEmpty()) {
                matchup.indices.sumOf { i -> matchup[i][j] } / matchup.size.toDouble()
            } else {
                0.0
            }
            val threatBonus = (-avgAgainstMyTeam).coerceIn(0.0, 0.35)

            // 自己対戦勝率が高い相手は環境パワーが高いため脅威度を微増
            val selfPlayDelta = calcSelfPlayPowerDelta(opponents[j].participant.pokemon.pokemonId)
            val selfPlayThreatBonus = (selfPlayDelta * SELF_PLAY_OPP_WEIGHT_SCALE)
                .coerceIn(-0.10, 0.15)

            (rankWeight + synergyBonus + threatBonus + selfPlayThreatBonus).coerceAtLeast(0.8)
        }
    }

    private fun calcSelfPlayPowerDelta(pokemonId: Int): Double {
        val winRate = MetaPriorRegistry.getSelfPlayWinRate(
            pokemonId = pokemonId,
            minGames = SELF_PLAY_MIN_GAMES,
        ) ?: return 0.0
        return winRate - 0.5
    }

    private fun computeLeadUtilityBonus(pokemon: BattlePokemonState): Double {
        var bonus = 0.0
        val moveNames = pokemon.moves.map { it.moveName }
        val ability = pokemon.participant.abilityName.orEmpty()
        if (moveNames.any { it in LEAD_SETUP_MOVES }) bonus += 0.10
        if (moveNames.any { it in LEAD_DISRUPT_MOVES }) bonus += 0.06
        if (moveNames.any { it in PIVOT_MOVES }) bonus += 0.07
        if (hasFocusProtection(pokemon)) bonus += 0.08
        if (ability == "いかく" || ability in FIELD_SETTER_ABILITIES) bonus += 0.06
        return bonus.coerceAtMost(0.24)
    }

    private fun computeSweeperScore(pokemon: BattlePokemonState): Double {
        var score = 0.0
        if (pokemon.effectiveSpeed >= 150) score += 0.16
        else if (pokemon.effectiveSpeed >= 130) score += 0.08
        if (pokemon.moves.any { it.priority > 0 && (it.power ?: 0) > 0 }) score += 0.12
        if (pokemon.moves.any { it.moveName in SETUP_SWEEP_MOVES }) score += 0.14
        return score.coerceAtMost(0.35)
    }

    private fun computeBreakerScore(pokemon: BattlePokemonState): Double {
        var score = 0.0
        val moveNames = pokemon.moves.map { it.moveName }
        if (moveNames.any { it in BREAKER_MOVES }) score += 0.14
        if (moveNames.any { it in SETUP_SWEEP_MOVES }) score += 0.10
        return score.coerceAtMost(0.24)
    }

    private fun isPhysicalOriented(pokemon: BattlePokemonState): Boolean {
        val stats = pokemon.participant.actualStats
        return stats.attack >= stats.spAttack
    }

    private fun hasFocusProtection(pokemon: BattlePokemonState): Boolean {
        val item = pokemon.participant.itemName.orEmpty()
        val ability = pokemon.participant.abilityName.orEmpty()
        return item.contains("タスキ") || ability == "がんじょう"
    }

    private fun hasRecoveryMove(pokemon: BattlePokemonState): Boolean {
        return pokemon.moves.any { it.moveName in RECOVERY_MOVES }
    }

    private fun isMegaStoneHolder(pokemon: BattlePokemonState): Boolean {
        val item = pokemon.participant.itemName.orEmpty()
        return item.contains("ナイト") && !item.contains("しんかのきせき")
    }

    private fun generateCombinations(n: Int, k: Int): List<List<Int>> {
        val result = mutableListOf<List<Int>>()
        fun dfs(start: Int, current: MutableList<Int>) {
            if (current.size == k) {
                result.add(current.toList())
                return
            }
            for (i in start until n) {
                current.add(i)
                dfs(i + 1, current)
                current.removeAt(current.lastIndex)
            }
        }
        if (k > 0 && n >= k) dfs(0, mutableListOf())
        return result
    }

    private fun buildRosterFallbackPlans(
        playerRoster: List<BattlePokemonState>,
    ): List<OverlaySelectionPlan> {
        val top3 = playerRoster.take(3)
        return listOf(
            OverlaySelectionPlan(
                rank = 1,
                pokemonNames = top3.map { it.displayName },
                pokemonIds = top3.map { it.participant.pokemon.pokemonId },
                scoreText = "基本選出",
                reason = "相手6体を認識すると相性ベースで自動再計算します",
            ),
        )
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 45_000L

        private const val SELF_PLAY_MIN_GAMES = 50
        private const val SELF_PLAY_TRIO_WEIGHT = 0.25
        private const val SELF_PLAY_MAX_TRIO_BONUS = 0.06
        private const val SELF_PLAY_OPP_WEIGHT_SCALE = 0.60

        private val LEAD_SETUP_MOVES = setOf(
            "ステルスロック", "リフレクター", "ひかりのかべ", "オーロラベール",
            "おいかぜ", "トリックルーム", "どくびし", "まきびし", "ねばねばネット",
        )
        private val LEAD_DISRUPT_MOVES = setOf(
            "あくび", "ちょうはつ", "おにび", "でんじは", "へびにらみ",
        )
        private val PIVOT_MOVES = setOf(
            "とんぼがえり", "ボルトチェンジ", "クイックターン", "すてゼリフ", "バトンタッチ",
        )
        private val SETUP_SWEEP_MOVES = setOf(
            "つるぎのまい", "りゅうのまい", "わるだくみ", "めいそう",
            "ちょうのまい", "からをやぶる", "ビルドアップ", "こうそくいどう",
        )
        private val BREAKER_MOVES = setOf(
            "ちょうはつ", "アンコール", "みがわり", "トリック", "すりかえ", "はたきおとす",
        )
        private val RECOVERY_MOVES = setOf(
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり",
            "あさのひざし", "こうごうせい", "ねむる", "ミルクのみ", "タマゴうみ",
        )
        private val FIELD_SETTER_ABILITIES = setOf(
            "すなおこし", "あめふらし", "ひでり", "ゆきふらし",
            "エレキメイカー", "グラスメイカー", "サイコメイカー", "ミストメイカー",
        )
    }
}