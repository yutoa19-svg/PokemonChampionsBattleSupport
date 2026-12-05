package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver

data class OpponentBranchEvaluation(
    val opponentAction: WeightedAction,
    val score: Double,
)

data class ActionEvaluation(
    val action: BattleAction,
    val expectedScore: Double,
    val branches: List<OpponentBranchEvaluation>,
)

class ExpectimaxEngine(
    private val turnResolver: TurnResolver,
    private val opponentPolicy: OpponentPolicy,
    private val evaluator: MatchEvaluator,
) {
    /**
     * 現在の盤面で自分が取れる全行動を評価し、期待スコア降順で返す。
     * depth = 1 で1ターン先読み、depth = 2 で2ターン先読みを行う。
     */
    fun evaluatePlayerActions(
        state: BattleState,
        depth: Int = 1,
    ): List<ActionEvaluation> {
        val playerActions = state.player.legalActions()
        if (playerActions.isEmpty()) return emptyList()

        val opponentDist = opponentPolicy.predictActions(state)
        if (opponentDist.isEmpty()) {
            val score = evaluator.evaluate(state)
            return playerActions.map { ActionEvaluation(it, score, emptyList()) }
        }

        return playerActions.map { pAction ->
            var totalExpected = 0.0
            val branches = mutableListOf<OpponentBranchEvaluation>()

            for (oppWeighted in opponentDist) {
                val branchScore = evaluateActionPair(
                    state = state,
                    playerAction = pAction,
                    opponentAction = oppWeighted.action,
                    remainingDepth = depth - 1,
                )
                totalExpected += oppWeighted.probability * branchScore
                branches.add(OpponentBranchEvaluation(oppWeighted, branchScore))
            }

            ActionEvaluation(
                action = pAction,
                expectedScore = totalExpected,
                branches = branches,
            )
        }.sortedByDescending { it.expectedScore }
    }

    private fun evaluateActionPair(
        state: BattleState,
        playerAction: BattleAction,
        opponentAction: BattleAction,
        remainingDepth: Int,
    ): Double {
        val outcomes = turnResolver.resolveTurn(state, playerAction, opponentAction)
        var expected = 0.0
        for (outcome in outcomes) {
            if (outcome.probability <= 0.0) continue
            val value = if (remainingDepth <= 0 || outcome.state.isTerminal || outcome.probability < 0.05) {
                evaluator.evaluate(outcome.state)
            } else {
                bestPlayerScore(outcome.state, remainingDepth)
            }
            expected += outcome.probability * value
        }
        return expected
    }

    private fun bestPlayerScore(
        state: BattleState,
        depth: Int,
    ): Double {
        val playerActions = state.player.legalActions()
        if (playerActions.isEmpty()) return evaluator.evaluate(state)

        val opponentDist = opponentPolicy.predictActions(state)
        if (opponentDist.isEmpty()) return evaluator.evaluate(state)

        var best = Double.NEGATIVE_INFINITY
        for (pAction in playerActions) {
            var expected = 0.0
            for (oppWeighted in opponentDist) {
                expected += oppWeighted.probability * evaluateActionPair(
                    state = state,
                    playerAction = pAction,
                    opponentAction = oppWeighted.action,
                    remainingDepth = depth - 1,
                )
            }
            if (expected > best) {
                best = expected
            }
        }
        return if (best == Double.NEGATIVE_INFINITY) evaluator.evaluate(state) else best
    }
}