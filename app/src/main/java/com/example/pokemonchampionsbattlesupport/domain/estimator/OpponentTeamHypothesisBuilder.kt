package com.example.pokemonchampionsbattlesupport.domain.estimator

import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior

enum class InferredRole {
    MEGA,
    CUSHION,
    SWEEPER,
    ATTACKER,
}

/**
 * 1体のポケモンに対する単一仮説（持ち物・役割・配分ヒント・事前確率）。
 */
data class MemberSetHypothesis(
    val slotIndex: Int,
    val itemName: String?,
    val role: InferredRole,
    val spreadHint: UsageSpreadHint?,
    val probability: Double,
)

/**
 * 相手パーティ全体の1つの世界線（各スロットの仮説と、パーティ整合性込みの事後確率）。
 */
data class OpponentTeamHypothesis(
    val membersBySlot: Map<Int, MemberSetHypothesis>,
    val probability: Double,
    val summaryLabel: String,
)

/**
 * 相手チーム各枠の入力情報。
 */
data class OpponentMemberObservation(
    val slotIndex: Int,
    val pokemon: PokemonEntity,
    val metaPrior: PokemonMetaPrior?,
    val confirmedItemName: String?,
    val currentEstimatedItemName: String?,
)

/**
 * 1体ずつの決め打ちを避け、相手パーティ全体で
 * - 持ち物重複禁止（ハード排他・ソフト排他）
 * - 役割バランス（クッション過多・メガ枠重複ペナルティ）
 * を考慮した上位 K 個の仮説（世界線）を生成するビルダー。
 */
object OpponentTeamHypothesisBuilder {

    fun buildTopHypotheses(
        members: List<OpponentMemberObservation>,
        maxHypotheses: Int = 3,
        maxCandidatesPerMember: Int = 3,
    ): List<OpponentTeamHypothesis> {
        if (members.isEmpty()) return emptyList()

        // 1. 他スロットで確定済みの持ち物を収集（ハード排他用）
        val confirmedByOtherSlot: Map<Int, Set<String>> = members.associate { target ->
            target.slotIndex to members
                .filter { it.slotIndex != target.slotIndex }
                .mapNotNull { it.confirmedItemName?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .toSet()
        }

        // 2. 各メンバーの個別仮説候補を生成
        val rawCandidatesBySlot: List<List<MemberSetHypothesis>> = members.map { obs ->
            buildMemberCandidates(
                obs = obs,
                bannedItems = confirmedByOtherSlot[obs.slotIndex].orEmpty(),
                maxCandidates = maxCandidatesPerMember,
            )
        }

        // 3. 他メンバーの最有力持ち物確率に基づくソフト排他補正
        val softAdjustedBySlot = applySoftItemExclusion(rawCandidatesBySlot)

        // 4. パーティ全体の組み合わせを展開し、重複禁止＋役割バランスでスコアリング
        val combinations = mutableListOf<Pair<List<MemberSetHypothesis>, Double>>()
        fun dfs(depth: Int, picked: MutableList<MemberSetHypothesis>, usedItems: MutableSet<String>, accProb: Double) {
            if (depth == softAdjustedBySlot.size) {
                val roleMultiplier = evaluateTeamRoleBalance(picked)
                val finalScore = accProb * roleMultiplier
                if (finalScore > 0.0) {
                    combinations.add(picked.toList() to finalScore)
                }
                return
            }
            for (cand in softAdjustedBySlot[depth]) {
                val itemKey = cand.itemName?.trim()?.takeIf { it.isNotEmpty() }
                // 同一パーティ内での持ち物重複は禁止
                if (itemKey != null && itemKey in usedItems) continue

                if (itemKey != null) usedItems.add(itemKey)
                picked.add(cand)
                dfs(depth + 1, picked, usedItems, accProb * cand.probability)
                picked.removeAt(picked.lastIndex)
                if (itemKey != null) usedItems.remove(itemKey)
            }
        }

        dfs(0, mutableListOf(), mutableSetOf(), 1.0)

        // 全組み合わせが重複で弾かれた場合の安全フォールバック
        if (combinations.isEmpty()) {
            val fallback = softAdjustedBySlot.map { it.first() }
            return listOf(
                OpponentTeamHypothesis(
                    membersBySlot = fallback.associateBy { it.slotIndex },
                    probability = 1.0,
                    summaryLabel = buildSummaryLabel(fallback),
                ),
            )
        }

        val topK = combinations
            .sortedByDescending { it.second }
            .take(maxHypotheses.coerceAtLeast(1))
        val probSum = topK.sumOf { it.second }.coerceAtLeast(1e-9)

        return topK.map { (picked, score) ->
            OpponentTeamHypothesis(
                membersBySlot = picked.associateBy { it.slotIndex },
                probability = score / probSum,
                summaryLabel = buildSummaryLabel(picked),
            )
        }
    }

    private fun buildMemberCandidates(
        obs: OpponentMemberObservation,
        bannedItems: Set<String>,
        maxCandidates: Int,
    ): List<MemberSetHypothesis> {
        val spreads = obs.metaPrior?.spreads.orEmpty()
        val confirmed = obs.confirmedItemName?.trim()?.takeIf { it.isNotEmpty() }
        if (confirmed != null) {
            val role = classifyRole(obs.pokemon, confirmed)
            return listOf(
                MemberSetHypothesis(
                    slotIndex = obs.slotIndex,
                    itemName = confirmed,
                    role = role,
                    spreadHint = pickSpreadForItem(spreads, role),
                    probability = 1.0,
                ),
            )
        }

        val prior = obs.metaPrior
        val itemPairs: List<Pair<String, Double>> = when {
            prior != null && prior.itemRates.isNotEmpty() -> {
                prior.itemRates.entries
                    .filter { it.key.isNotBlank() && it.key !in bannedItems && it.value > 0.0 }
                    .sortedByDescending { it.value }
                    .take(maxCandidates)
                    .map { it.key to it.value }
            }
            prior != null && prior.topItems.isNotEmpty() -> {
                prior.topItems
                    .filter { it.isNotBlank() && it !in bannedItems }
                    .take(maxCandidates)
                    .mapIndexed { idx, name -> name to (1.0 / (idx + 1)) }
            }
            else -> {
                val fallbackItem = obs.currentEstimatedItemName?.takeIf { it.isNotBlank() && it !in bannedItems }
                if (fallbackItem != null) listOf(fallbackItem to 1.0) else emptyList()
            }
        }

        if (itemPairs.isEmpty()) {
            val role = classifyRole(obs.pokemon, null)
            return listOf(
                MemberSetHypothesis(
                    slotIndex = obs.slotIndex,
                    itemName = null,
                    role = role,
                    spreadHint = spreads.firstOrNull(),
                    probability = 1.0,
                ),
            )
        }

        val total = itemPairs.sumOf { it.second }.coerceAtLeast(1e-9)
        return itemPairs.map { (itemName, weight) ->
            val role = classifyRole(obs.pokemon, itemName)
            MemberSetHypothesis(
                slotIndex = obs.slotIndex,
                itemName = itemName,
                role = role,
                spreadHint = pickSpreadForItem(spreads, role),
                probability = weight / total,
            )
        }
    }

    private fun applySoftItemExclusion(
        candidatesBySlot: List<List<MemberSetHypothesis>>,
    ): List<List<MemberSetHypothesis>> {
        if (candidatesBySlot.size <= 1) return candidatesBySlot

        return candidatesBySlot.mapIndexed { myIdx, myList ->
            if (myList.size <= 1) return@mapIndexed myList

            val adjusted = myList.map { cand ->
                val item = cand.itemName
                if (item.isNullOrBlank()) {
                    cand
                } else {
                    var penalty = 1.0
                    for (otherIdx in candidatesBySlot.indices) {
                        if (otherIdx == myIdx) continue
                        val otherProb = candidatesBySlot[otherIdx]
                            .firstOrNull { it.itemName == item }
                            ?.probability ?: 0.0
                        if (otherProb > 0.0) {
                            penalty *= (1.0 - 0.75 * otherProb).coerceAtLeast(0.15)
                        }
                    }
                    cand.copy(probability = cand.probability * penalty)
                }
            }
            val sum = adjusted.sumOf { it.probability }.coerceAtLeast(1e-9)
            adjusted.map { it.copy(probability = it.probability / sum) }
        }
    }

    private fun evaluateTeamRoleBalance(picked: List<MemberSetHypothesis>): Double {
        var multiplier = 1.0
        val megaCount = picked.count { it.role == InferredRole.MEGA }
        val cushionCount = picked.count { it.role == InferredRole.CUSHION }

        // 選出3体中にメガ枠が2体以上いる可能性は低い
        if (megaCount >= 2) {
            multiplier *= 0.20
        }
        // クッション役が2体ならやや減衰、3体全員クッションは極めて稀
        when {
            cushionCount >= 3 -> multiplier *= 0.25
            cushionCount == 2 -> multiplier *= 0.65
        }
        return multiplier
    }

    private fun classifyRole(pokemon: PokemonEntity, itemName: String?): InferredRole {
        val item = itemName.orEmpty()
        if (item.contains("ナイト")) return InferredRole.MEGA
        if (CUSHION_ITEM_KEYWORDS.any { item.contains(it) }) return InferredRole.CUSHION
        if (SWEEPER_ITEM_KEYWORDS.any { item.contains(it) }) return InferredRole.SWEEPER

        val bulk = pokemon.baseHp + pokemon.baseDef + pokemon.baseSpd
        val offense = maxOf(pokemon.baseAtk, pokemon.baseSpa) + pokemon.baseSpe
        return if (bulk >= offense + 70) InferredRole.CUSHION else InferredRole.ATTACKER
    }

    private fun pickSpreadForItem(
        spreads: List<UsageSpreadHint>,
        role: InferredRole,
    ): UsageSpreadHint? {
        if (spreads.isEmpty()) return null
        return when (role) {
            InferredRole.CUSHION -> spreads.maxByOrNull { it.ev.hp + it.ev.defense + it.ev.spDefense }
            InferredRole.SWEEPER -> spreads.maxByOrNull { it.ev.speed + maxOf(it.ev.attack, it.ev.spAttack) }
            else -> spreads.firstOrNull()
        }
    }

    private fun buildSummaryLabel(picked: List<MemberSetHypothesis>): String {
        return picked.joinToString(" / ") { h ->
            h.itemName ?: "持ち物なし"
        }
    }

    private val CUSHION_ITEM_KEYWORDS = listOf(
        "たべのこし", "ゴツゴツ", "オボン", "チョッキ", "ブーツ", "きせき", "ヘドロ", "おんみつ",
    )
    private val SWEEPER_ITEM_KEYWORDS = listOf(
        "スカーフ", "タスキ", "いのちのたま", "ハチマキ", "メガネ", "ブーストエナジー",
    )
}