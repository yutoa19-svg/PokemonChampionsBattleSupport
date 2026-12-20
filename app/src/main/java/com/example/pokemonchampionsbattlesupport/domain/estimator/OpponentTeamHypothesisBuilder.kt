package com.example.pokemonchampionsbattlesupport.domain.estimator

import kotlin.math.ln
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonPriorStat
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
    val moveNames: List<String> = emptyList(),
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
    val selfPlayStat: PokemonPriorStat? = null,
    val revealedMoveNames: Set<String> = emptySet(),
    val isLead: Boolean = false,
    val excludedItems: Set<String> = emptySet(),
    val excludeMegaStones: Boolean = false,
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
                bannedItems = confirmedByOtherSlot[obs.slotIndex].orEmpty() + obs.excludedItems,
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
        val prior = obs.metaPrior
        val confirmed = obs.confirmedItemName?.trim()?.takeIf { it.isNotEmpty() }
        val revealed = obs.revealedMoveNames

        val candidates = mutableListOf<MemberSetHypothesis>()
        val seenKeys = mutableSetOf<String>()

        // 1. 自己対戦の強い型(top_sets)のうち信頼度が高く観測情報と矛盾しない候補を優先採用
        val spStat = obs.selfPlayStat
        if (spStat != null && spStat.topSets.isNotEmpty()) {
            val reliableSets = spStat.topSets.filter { s ->
                val itemOk = when {
                    confirmed != null -> s.item == confirmed
                    s.item != null -> !isItemBanned(s.item, bannedItems, obs.excludeMegaStones)
                    else -> true
                }
                val sampleOk = s.games >= 3 || (spStat.games >= 12 && s.games >= 2 && s.winRate > 0.0)
                itemOk && sampleOk && s.moves.size >= 3
            }
            val scoredSets = reliableSets.map { s ->
                val baseWeight = (s.winRate.coerceIn(0.15, 0.85) + 0.25) * ln(s.games.toDouble() + 1.5)
                val moveCompat = if (revealed.isNotEmpty()) {
                    val hits = revealed.count { it in s.moves }
                    0.35 + 1.65 * ((hits + 0.5) / (revealed.size + 0.5))
                } else 1.0
                val leadFactor = if (obs.isLead) (0.75 + 0.50 * s.leadRate.coerceIn(0.0, 1.0)) else 1.0
                s to (baseWeight * moveCompat * leadFactor)
            }.sortedByDescending { it.second }

            for ((s, weight) in scoredSets) {
                if (candidates.size >= maxCandidates) break
                val mergedMoves = (revealed.toList() + s.moves).distinct().take(4)
                val key = "${s.item.orEmpty()}|${mergedMoves.sorted().joinToString(",")}"
                if (key in seenKeys) continue
                seenKeys.add(key)
                val role = resolveSelfPlayRole(s.role, obs.pokemon, s.item)
                candidates.add(
                    MemberSetHypothesis(
                        slotIndex = obs.slotIndex,
                        itemName = s.item,
                        role = role,
                        spreadHint = pickSpreadForItem(spreads, role),
                        probability = weight,
                        moveNames = mergedMoves,
                    ),
                )
            }
        }

        // 2. 自己対戦サンプル不足分（ウインディ通常など）や持ち物確定時の技バリエーションを metaPrior からロール整合補完
        if (candidates.size < maxCandidates) {
            val itemPairs: List<Pair<String?, Double>> = when {
                confirmed != null -> listOf(confirmed to 1.0, confirmed to 0.55)
                prior != null && prior.itemRates.isNotEmpty() -> {
                    prior.itemRates.entries
                        .filter { it.key.isNotBlank() && !isItemBanned(it.key, bannedItems, obs.excludeMegaStones) && it.value > 0.0 }
                        .sortedByDescending { it.value }
                        .take(maxCandidates + 1)
                        .map { it.key to it.value }
                }
                prior != null && prior.topItems.isNotEmpty() -> {
                    prior.topItems
                        .filter { it.isNotBlank() && !isItemBanned(it, bannedItems, obs.excludeMegaStones) }
                        .take(maxCandidates + 1)
                        .mapIndexed { idx, name -> name to (1.0 / (idx + 1)) }
                }
                else -> {
                    val fallbackItem = obs.currentEstimatedItemName?.takeIf { it.isNotBlank() && !isItemBanned(it, bannedItems, obs.excludeMegaStones) }
                    listOf(fallbackItem to 1.0)
                }
            }

            var variantIndex = 0
            for ((itemName, weight) in itemPairs) {
                if (candidates.size >= maxCandidates) break
                val role = classifyRole(obs.pokemon, itemName)
                val roleMoves = buildRoleCoherentMoves(
                    prior = prior,
                    role = role,
                    itemName = itemName,
                    revealedMoveNames = revealed,
                    variantIndex = variantIndex,
                )
                variantIndex++
                val key = "${itemName.orEmpty()}|${roleMoves.sorted().joinToString(",")}"
                if (key in seenKeys) continue
                seenKeys.add(key)
                candidates.add(
                    MemberSetHypothesis(
                        slotIndex = obs.slotIndex,
                        itemName = itemName,
                        role = role,
                        spreadHint = pickSpreadForItem(spreads, role),
                        probability = weight.coerceAtLeast(0.05),
                        moveNames = roleMoves,
                    ),
                )
            }
        }

        if (candidates.isEmpty()) {
            val role = classifyRole(obs.pokemon, confirmed)
            return listOf(
                MemberSetHypothesis(
                    slotIndex = obs.slotIndex,
                    itemName = confirmed,
                    role = role,
                    spreadHint = spreads.firstOrNull(),
                    probability = 1.0,
                    moveNames = buildRoleCoherentMoves(prior, role, confirmed, revealed, 0),
                ),
            )
        }

        val total = candidates.sumOf { it.probability }.coerceAtLeast(1e-9)
        return candidates.map { it.copy(probability = it.probability / total) }
    }

    private fun resolveSelfPlayRole(roleStr: String, pokemon: PokemonEntity, itemName: String?): InferredRole {
        if (itemName.orEmpty().contains("ナイト")) return InferredRole.MEGA
        return when (roleStr.lowercase()) {
            "cushion", "wall", "support" -> InferredRole.CUSHION
            "sweeper" -> InferredRole.SWEEPER
            else -> classifyRole(pokemon, itemName)
        }
    }

    private fun buildRoleCoherentMoves(
        prior: PokemonMetaPrior?,
        role: InferredRole,
        itemName: String?,
        revealedMoveNames: Set<String>,
        variantIndex: Int,
    ): List<String> {
        val pool = prior?.topMoves?.filter { it.isNotBlank() }.orEmpty()
        if (pool.isEmpty()) return revealedMoveNames.take(4)

        val item = itemName.orEmpty()
        val isAssaultVest = item.contains("チョッキ")
        val isChoice = item.contains("こだわり")
        val supportKeywords = setOf(
            "あさのひざし", "はねやすめ", "じこさいせい", "つきのひかり", "こうごうせい", "ねがいごと",
            "おにび", "でんじは", "どくどく", "あくび", "キノコのほうし", "ねむりごな",
            "ステルスロック", "まきびし", "どくびし", "まもる", "みがわり", "アンコール", "ちょうはつ",
            "リフレクター", "ひかりのかべ", "オーロラベール", "おいかぜ", "トリックルーム",
            "ほえる", "ふきとばし", "すてゼリフ", "つるぎのまい", "わるだくみ", "りゅうのまい",
            "めいそう", "ビルドアップ", "からをやぶる", "てっぺき", "ドわすれ", "コスモパワー",
        )

        val filteredPool = if (isAssaultVest) {
            pool.filterNot { it in supportKeywords }.ifEmpty { pool }
        } else {
            pool
        }

        val picked = mutableListOf<String>()
        revealedMoveNames.forEach { if (it !in picked) picked.add(it) }

        val offensivePool = filteredPool.filterNot { it in supportKeywords }
        val supportPool = filteredPool.filter { it in supportKeywords }

        when {
            isAssaultVest || isChoice -> {
                // 攻撃・範囲重視：variant 1以降は5〜10位のサブウェポン（ねっさのだいち/インファイト等）も組み込む
                val core = if (variantIndex == 0) offensivePool else (offensivePool.take(2) + offensivePool.drop(3) + offensivePool)
                for (mv in core) {
                    if (picked.size >= 4) break
                    if (mv !in picked) picked.add(mv)
                }
            }
            role == InferredRole.CUSHION -> {
                // クッション型：補助2枠＋攻撃/範囲2枠（variant 1以降はサブウェポン優先）
                for (mv in supportPool.take(2)) {
                    if (picked.size >= 4) break
                    if (mv !in picked) picked.add(mv)
                }
                val atkOrder = if (variantIndex == 0) offensivePool else (offensivePool.drop(2) + offensivePool)
                for (mv in atkOrder) {
                    if (picked.size >= 4) break
                    if (mv !in picked) picked.add(mv)
                }
            }
            else -> {
                // アタッカー/スイーパー/メガ：上位攻撃技＋variantごとのサブウェポン変化
                val ordered = if (variantIndex == 0) {
                    offensivePool.take(3) + filteredPool
                } else {
                    offensivePool.take(2) + offensivePool.drop(2).take(4) + filteredPool
                }
                for (mv in ordered) {
                    if (picked.size >= 4) break
                    if (mv !in picked) picked.add(mv)
                }
            }
        }

        for (mv in filteredPool) {
            if (picked.size >= 4) break
            if (mv !in picked) picked.add(mv)
        }
        return picked.take(4)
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
                            .filter { it.itemName == item }
                            .sumOf { it.probability }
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

        if (megaCount >= 2) {
            multiplier *= 0.20
        }
        when {
            cushionCount >= 3 -> multiplier *= 0.25
            cushionCount == 2 -> multiplier *= 0.65
        }
        return multiplier
    }

    private fun isItemBanned(
        itemName: String,
        bannedItems: Set<String>,
        excludeMegaStones: Boolean,
    ): Boolean {
        if (itemName in bannedItems) return true
        if (excludeMegaStones && (itemName.contains("ナイト") || itemName.contains("メガストーン"))) return true
        return false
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