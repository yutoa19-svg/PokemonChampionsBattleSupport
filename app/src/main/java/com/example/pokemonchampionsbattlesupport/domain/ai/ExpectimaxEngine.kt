package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver

data class WeightedBattleState(
    val state: BattleState,
    val probability: Double,
    val label: String = "",
)

data class OpponentBranchEvaluation(
    val opponentAction: WeightedAction,
    val score: Double,
    val winRate: Double = MatchEvaluator.scoreToWinRate(score),
)

data class ActionEvaluation(
    val action: BattleAction,
    val expectedScore: Double,
    val branches: List<OpponentBranchEvaluation>,
    val expectedWinRate: Double = MatchEvaluator.scoreToWinRate(expectedScore),
    val evaluatedDepth: Int = 1,
)

class ExpectimaxEngine(
    private val turnResolver: TurnResolver,
    private val opponentPolicy: OpponentPolicy,
    private val evaluator: MatchEvaluator,
) {
    /**
     * 単一盤面に対する反復深化（既存呼び出し元との互換用）。
     */
    fun evaluatePlayerActions(
        state: BattleState,
        depth: Int = DEFAULT_MAX_DEPTH,
        timeLimitMs: Long = DEFAULT_TIME_LIMIT_MS,
        shouldCancel: () -> Boolean = { false },
        onDepthCompleted: ((completedDepth: Int, results: List<ActionEvaluation>) -> Unit)? = null,
    ): List<ActionEvaluation> {
        return evaluatePlayerActionsAcrossHypotheses(
            hypotheses = listOf(WeightedBattleState(state = state, probability = 1.0)),
            depth = depth,
            timeLimitMs = timeLimitMs,
            shouldCancel = shouldCancel,
            onDepthCompleted = onDepthCompleted,
        )
    }

    /**
     * 複数仮説（相手型・持ち物パターンの世界線）を確率重み付きで同時評価する反復深化探索。
     * 各仮説の行動候補を統合し、Σ P(仮説k) * Score(手 | 仮説k) で安定択を選出する。
     */
    fun evaluatePlayerActionsAcrossHypotheses(
        hypotheses: List<WeightedBattleState>,
        depth: Int = DEFAULT_MAX_DEPTH,
        timeLimitMs: Long = DEFAULT_TIME_LIMIT_MS,
        shouldCancel: () -> Boolean = { false },
        onDepthCompleted: ((completedDepth: Int, results: List<ActionEvaluation>) -> Unit)? = null,
    ): List<ActionEvaluation> {
        val validHypotheses = normalizeHypotheses(hypotheses)
        if (validHypotheses.isEmpty()) return emptyList()

        val primaryState = validHypotheses.first().state
        val baseActions = buildPlayerActions(primaryState, expandMega = true)
        if (baseActions.isEmpty()) return emptyList()

        // 1探索内限定のキャッシュ（能力ランク・場状態・HP等すべてを含む BattleState をキーにする）
        val evalCache = HashMap<BattleState, Double>(4096)
        val policyCache = HashMap<BattleState, List<WeightedAction>>(2048)

        // 各仮説のルート相手行動分布を事前計算
        val oppDistPerHypothesis = validHypotheses.map { hyp ->
            val rawDist = cachedPredictActions(hyp.state, policyCache)
            val maxBranches = if (validHypotheses.size > 1) MAX_ROOT_BRANCHES_MULTI_HYP else MAX_ROOT_BRANCHES
            pruneAndRenormalize(rawDist, maxBranches = maxBranches, minProb = 0.02)
        }

        if (oppDistPerHypothesis.all { it.isEmpty() }) {
            val score = validHypotheses.sumOf { it.probability * cachedEvaluate(it.state, evalCache) }
            val winRate = MatchEvaluator.scoreToWinRate(score)
            val fallback = baseActions.map { ActionEvaluation(it, score, emptyList(), winRate, evaluatedDepth = 0) }
            onDepthCompleted?.invoke(0, fallback)
            return fallback
        }

        val targetMaxDepth = depth.coerceAtLeast(1)
        val deadlineNanos = if (timeLimitMs > 0L) {
            System.nanoTime() + timeLimitMs * 1_000_000L
        } else {
            Long.MAX_VALUE
        }

        var orderedActions = baseActions
        var lastCompletedResults: List<ActionEvaluation> = emptyList()

        for (currentDepth in 1..targetMaxDepth) {
            if (currentDepth > 1 && isAborted(deadlineNanos, shouldCancel)) {
                break
            }

            // 深度3以降は前深度の上位候補に絞って深掘りする（ルート段階的枝刈り）
            val actionsToSearch = if (currentDepth >= 3 && lastCompletedResults.size > 2) {
                val bestWr = lastCompletedResults.first().expectedWinRate
                val maxKeep = if (currentDepth >= 5) MAX_ROOT_ACTIONS_DEPTH_5 else MAX_ROOT_ACTIONS_DEPTH_3_4
                val kept = lastCompletedResults
                    .filter { bestWr - it.expectedWinRate <= ROOT_PRUNE_WINRATE_MARGIN }
                    .take(maxKeep)
                    .map { it.action }
                if (kept.size >= 2) kept else lastCompletedResults.take(2).map { it.action }
            } else {
                orderedActions
            }

            val currentResults = evaluateHypothesesAtFixedDepth(
                hypotheses = validHypotheses,
                oppDistPerHypothesis = oppDistPerHypothesis,
                playerActions = actionsToSearch,
                depth = currentDepth,
                deadlineNanos = if (currentDepth == 1) Long.MAX_VALUE else deadlineNanos,
                shouldCancel = if (currentDepth == 1) ({ false }) else shouldCancel,
                evalCache = evalCache,
                policyCache = policyCache,
            ) ?: break

            // 枝刈りして探索しなかった手も前深度の結果として末尾に保持し、UI表示の欠落を防ぐ
            val searchedActionSet = currentResults.map { it.action }.toSet()
            val prunedRemainder = lastCompletedResults.filter { it.action !in searchedActionSet }
            val mergedResults = (currentResults + prunedRemainder).sortedWith(
                compareByDescending<ActionEvaluation> { it.expectedWinRate }
                    .thenByDescending { it.expectedScore },
            )

            lastCompletedResults = mergedResults
            orderedActions = mergedResults.map { it.action }
            onDepthCompleted?.invoke(currentDepth, mergedResults)
        }

        return lastCompletedResults
    }

    private fun normalizeHypotheses(raw: List<WeightedBattleState>): List<WeightedBattleState> {
        val positive = raw.filter { it.probability > 0.0 }.sortedByDescending { it.probability }.take(MAX_HYPOTHESES)
        if (positive.isEmpty()) return emptyList()
        val sum = positive.sumOf { it.probability }.coerceAtLeast(1e-9)
        return positive.map { it.copy(probability = it.probability / sum) }
    }

    private fun evaluateHypothesesAtFixedDepth(
        hypotheses: List<WeightedBattleState>,
        oppDistPerHypothesis: List<List<WeightedAction>>,
        playerActions: List<BattleAction>,
        depth: Int,
        deadlineNanos: Long,
        shouldCancel: () -> Boolean,
        evalCache: MutableMap<BattleState, Double>,
        policyCache: MutableMap<BattleState, List<WeightedAction>>,
    ): List<ActionEvaluation>? {
        val evaluations = ArrayList<ActionEvaluation>(playerActions.size)

        for (pAction in playerActions) {
            if (isAborted(deadlineNanos, shouldCancel)) return null

            var totalExpectedScore = 0.0
            var totalExpectedWinRate = 0.0
            val primaryBranches = mutableListOf<OpponentBranchEvaluation>()

            for (hIdx in hypotheses.indices) {
                val hyp = hypotheses[hIdx]
                val oppDist = oppDistPerHypothesis[hIdx]
                if (oppDist.isEmpty()) {
                    val s = cachedEvaluate(hyp.state, evalCache)
                    totalExpectedScore += hyp.probability * s
                    totalExpectedWinRate += hyp.probability * MatchEvaluator.scoreToWinRate(s)
                    continue
                }

                var hypScore = 0.0
                var hypWinRate = 0.0
                for (oppWeighted in oppDist) {
                    val pair = evaluateActionPair(
                        state = hyp.state,
                        playerAction = pAction,
                        opponentAction = oppWeighted.action,
                        remainingDepth = depth - 1,
                        useFivePointRolls = hypotheses.size == 1,
                        deadlineNanos = deadlineNanos,
                        shouldCancel = shouldCancel,
                        evalCache = evalCache,
                        policyCache = policyCache,
                    ) ?: return null

                    hypScore += oppWeighted.probability * pair.first
                    hypWinRate += oppWeighted.probability * pair.second
                    if (hIdx == 0) {
                        primaryBranches.add(OpponentBranchEvaluation(oppWeighted, pair.first, pair.second))
                    }
                }
                totalExpectedScore += hyp.probability * hypScore
                totalExpectedWinRate += hyp.probability * hypWinRate
            }

            evaluations.add(
                ActionEvaluation(
                    action = pAction,
                    expectedScore = totalExpectedScore,
                    branches = primaryBranches,
                    expectedWinRate = totalExpectedWinRate.coerceIn(0.0, 1.0),
                    evaluatedDepth = depth,
                ),
            )
        }

        return evaluations.sortedWith(
            compareByDescending<ActionEvaluation> { it.expectedWinRate }
                .thenByDescending { it.expectedScore },
        )
    }

    private fun buildPlayerActions(
        state: BattleState,
        expandMega: Boolean,
    ): List<BattleAction> {
        val baseActions = state.player.legalActions()
        if (!expandMega) return baseActions

        val active = state.player.active
        val canMega = !state.player.hasUsedMegaEvolution &&
                !active.hasMegaEvolved &&
                !active.isFainted &&
                hasMegaStone(active)

        if (!canMega) return baseActions

        val expanded = ArrayList<BattleAction>(baseActions.size * 2)
        for (action in baseActions) {
            if (action is BattleAction.UseMove) {
                expanded.add(action.copy(shouldMegaEvolve = true))
                expanded.add(action.copy(shouldMegaEvolve = false))
            } else {
                expanded.add(action)
            }
        }
        return expanded
    }

    private fun hasMegaStone(pokemon: BattlePokemonState): Boolean {
        val itemName = pokemon.participant.itemName.orEmpty()
        return itemName.contains("ナイト")
    }

    private fun evaluateActionPair(
        state: BattleState,
        playerAction: BattleAction,
        opponentAction: BattleAction,
        remainingDepth: Int,
        useFivePointRolls: Boolean = false,
        deadlineNanos: Long = Long.MAX_VALUE,
        shouldCancel: () -> Boolean = { false },
        evalCache: MutableMap<BattleState, Double>,
        policyCache: MutableMap<BattleState, List<WeightedAction>>,
    ): Pair<Double, Double>? {
        if (isAborted(deadlineNanos, shouldCancel)) return null

        val outcomes = turnResolver.resolveTurn(
            state = state,
            playerAction = playerAction,
            opponentAction = opponentAction,
            useFivePointRolls = useFivePointRolls,
        )
        // 5段階乱数展開時は1分岐が 0.2*0.2=0.04 になるため再帰打ち切り閾値を下げる
        val minProbForRecursion = if (useFivePointRolls) {
            MIN_OUTCOME_PROB_FOR_RECURSION_FIVE_POINT
        } else {
            MIN_OUTCOME_PROB_FOR_RECURSION
        }

        var expectedScore = 0.0
        var expectedWinRate = 0.0
        for (outcome in outcomes) {
            if (outcome.probability <= 0.0) continue
            val pair = if (
                remainingDepth <= 0 ||
                outcome.state.isTerminal ||
                outcome.probability < minProbForRecursion
            ) {
                val s = cachedEvaluate(outcome.state, evalCache)
                s to MatchEvaluator.scoreToWinRate(s)
            } else {
                bestPlayerValue(
                    state = outcome.state,
                    depth = remainingDepth,
                    deadlineNanos = deadlineNanos,
                    shouldCancel = shouldCancel,
                    evalCache = evalCache,
                    policyCache = policyCache,
                ) ?: return null
            }
            expectedScore += outcome.probability * pair.first
            expectedWinRate += outcome.probability * pair.second
        }
        return expectedScore to expectedWinRate.coerceIn(0.0, 1.0)
    }

    private fun bestPlayerValue(
        state: BattleState,
        depth: Int,
        deadlineNanos: Long,
        shouldCancel: () -> Boolean,
        evalCache: MutableMap<BattleState, Double>,
        policyCache: MutableMap<BattleState, List<WeightedAction>>,
    ): Pair<Double, Double>? {
        if (isAborted(deadlineNanos, shouldCancel)) return null

        val rawPlayerActions = buildPlayerActions(state, expandMega = false)
        if (rawPlayerActions.isEmpty()) {
            val s = cachedEvaluate(state, evalCache)
            return s to MatchEvaluator.scoreToWinRate(s)
        }

        val rawDist = cachedPredictActions(state, policyCache)
        val opponentDist = pruneAndRenormalize(
            rawDist,
            maxBranches = if (depth >= 2) MAX_DEEP_BRANCHES else MAX_LEAF_BRANCHES,
            minProb = MIN_DEEP_OPP_PROB,
        )
        if (opponentDist.isEmpty()) {
            val s = cachedEvaluate(state, evalCache)
            return s to MatchEvaluator.scoreToWinRate(s)
        }

        val prunedPlayerActions = pruneDeepPlayerActions(
            state = state,
            actions = rawPlayerActions,
            topOpponentAction = opponentDist.first().action,
            evalCache = evalCache,
        )

        val totalOppProb = opponentDist.sumOf { it.probability }
        var bestScore = Double.NEGATIVE_INFINITY
        var bestWinRate = Double.NEGATIVE_INFINITY
        for (pAction in prunedPlayerActions) {
            if (isAborted(deadlineNanos, shouldCancel)) return null

            var expectedScore = 0.0
            var expectedWinRate = 0.0
            var remainingOppProb = totalOppProb
            var cutByUpperBound = false
            for (oppWeighted in opponentDist) {
                // Star1 上界カット: 残り全分岐が勝率100%でも暫定1位に届かない場合は打ち切る
                if (bestWinRate > Double.NEGATIVE_INFINITY &&
                    expectedWinRate + remainingOppProb < bestWinRate - STAR1_EPSILON
                ) {
                    cutByUpperBound = true
                    break
                }

                val pair = evaluateActionPair(
                    state = state,
                    playerAction = pAction,
                    opponentAction = oppWeighted.action,
                    remainingDepth = depth - 1,
                    useFivePointRolls = false,
                    deadlineNanos = deadlineNanos,
                    shouldCancel = shouldCancel,
                    evalCache = evalCache,
                    policyCache = policyCache,
                ) ?: return null

                expectedScore += oppWeighted.probability * pair.first
                expectedWinRate += oppWeighted.probability * pair.second
                remainingOppProb = (remainingOppProb - oppWeighted.probability).coerceAtLeast(0.0)
            }
            if (!cutByUpperBound && (expectedWinRate > bestWinRate || (expectedWinRate == bestWinRate && expectedScore > bestScore))) {
                bestWinRate = expectedWinRate
                bestScore = expectedScore
            }
        }
        return if (bestWinRate == Double.NEGATIVE_INFINITY) {
            val s = cachedEvaluate(state, evalCache)
            s to MatchEvaluator.scoreToWinRate(s)
        } else {
            bestScore to bestWinRate.coerceIn(0.0, 1.0)
        }
    }

    private fun pruneDeepPlayerActions(
        state: BattleState,
        actions: List<BattleAction>,
        topOpponentAction: BattleAction,
        evalCache: MutableMap<BattleState, Double>,
    ): List<BattleAction> {
        if (actions.size <= 1) return actions

        val pActive = state.player.active
        val oActive = state.opponent.active

        val nonImmune = actions.filter { action ->
            if (action !is BattleAction.UseMove) return@filter true
            val move = action.move
            val isStatus = (move.power ?: 0) <= 0 || move.category.contains("変化")
            if (isStatus || pActive.isFainted || oActive.isFainted) return@filter true

            val dmg = turnResolver.calculateDamage(
                attacker = pActive,
                defender = oActive,
                move = move,
                field = state.field,
                defenderTeam = state.opponent,
                attackerTeam = state.player,
            )
            (dmg.rolls.maxOrNull() ?: 0) > 0
        }.ifEmpty { actions }

        if (nonImmune.size <= 1) return nonImmune

        val scored = nonImmune.map { action ->
            val outcomes = turnResolver.resolveTurn(
                state = state,
                playerAction = action,
                opponentAction = topOpponentAction,
                useFivePointRolls = false,
            )
            val quickScore = outcomes.sumOf { o ->
                if (o.probability <= 0.0) 0.0 else o.probability * cachedEvaluate(o.state, evalCache)
            }
            action to quickScore
        }.sortedByDescending { it.second }

        val bestQuickScore = scored.first().second
        val threshold = bestQuickScore - DEEP_PRUNE_SCORE_MARGIN

        return scored
            .filter { it.second >= threshold }
            .take(MAX_DEEP_PLAYER_ACTIONS)
            .map { it.first }
            .ifEmpty { listOf(scored.first().first) }
    }

    private fun isAborted(deadlineNanos: Long, shouldCancel: () -> Boolean): Boolean {
        return System.nanoTime() >= deadlineNanos || shouldCancel()
    }

    private fun pruneAndRenormalize(
        actions: List<WeightedAction>,
        maxBranches: Int,
        minProb: Double,
    ): List<WeightedAction> {
        if (actions.size <= maxBranches) return actions
        val filtered = actions
            .filter { it.probability >= minProb }
            .take(maxBranches)
            .ifEmpty { actions.take(maxBranches) }
        val total = filtered.sumOf { it.probability }.coerceAtLeast(1e-9)
        return filtered.map { it.copy(probability = it.probability / total) }
    }

    private fun cachedEvaluate(
        state: BattleState,
        evalCache: MutableMap<BattleState, Double>,
    ): Double {
        return evalCache.getOrPut(state) { evaluator.evaluate(state) }
    }

    private fun cachedPredictActions(
        state: BattleState,
        policyCache: MutableMap<BattleState, List<WeightedAction>>,
    ): List<WeightedAction> {
        return policyCache.getOrPut(state) { opponentPolicy.predictActions(state) }
    }

    private companion object {
        const val DEFAULT_MAX_DEPTH = 5
        const val DEFAULT_TIME_LIMIT_MS = 40_000L
        const val MAX_HYPOTHESES = 3
        const val MAX_ROOT_BRANCHES = 6
        const val MAX_ROOT_BRANCHES_MULTI_HYP = 4
        const val MAX_ROOT_ACTIONS_DEPTH_3_4 = 4
        const val MAX_ROOT_ACTIONS_DEPTH_5 = 3
        const val ROOT_PRUNE_WINRATE_MARGIN = 0.18
        const val MAX_DEEP_BRANCHES = 3
        const val MAX_LEAF_BRANCHES = 2
        const val MAX_DEEP_PLAYER_ACTIONS = 3
        const val DEEP_PRUNE_SCORE_MARGIN = 70.0
        const val MIN_DEEP_OPP_PROB = 0.08
        const val MIN_OUTCOME_PROB_FOR_RECURSION = 0.08
        const val MIN_OUTCOME_PROB_FOR_RECURSION_FIVE_POINT = 0.01
        const val STAR1_EPSILON = 1e-6
    }
}