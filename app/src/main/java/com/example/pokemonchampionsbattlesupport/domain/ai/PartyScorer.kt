package com.example.pokemonchampionsbattlesupport.domain.ai

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonMetaPrior
import com.example.pokemonchampionsbattlesupport.domain.estimator.PokemonStatBelief
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleFieldState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import kotlin.math.roundToInt

/**
 * パーティ採点の全基準を1箇所に集約した設定クラス。
 * 配点・ランクボーダー・仮想敵数・各種閾値はここを書き換えるだけで即時反映される。
 */
data class PartyScoringConfig(
    // 5項目の配点（合計100点推奨・変更時は自動で100点満点にスケーリング）
    val metaWeight: Int = 35,
    val typeBalanceWeight: Int = 20,
    val speedBalanceWeight: Int = 15,
    val roleBalanceWeight: Int = 15,
    val integrityWeight: Int = 15,

    // S〜Dランクのボーダー点数
    val rankSMin: Int = 88,
    val rankAMin: Int = 76,
    val rankBMin: Int = 64,
    val rankCMin: Int = 50,

    // 対環境メタ評価の設定
    val metaTopCount: Int = 25,
    val heavyThreatCount: Int = 3,
    val threatMatchupThreshold: Double = -0.15,

    // Sライン評価の閾値（Lv50実効S：スカーフ込み）
    val topSpeedThreshold: Int = 175,
    val fastSpeedThreshold: Int = 150,
    val midSpeedThreshold: Int = 115,

    // タイプ一貫・ステロ弱点の基準
    val stackedWeaknessMemberThreshold: Int = 3,
    val stealthRockWeakWarningCount: Int = 3,

    // 整合性ペナルティ設定
    val duplicateItemPenalty: Int = 6,
    val duplicateSpeciesPenalty: Int = 6,
    val missingItemPenalty: Int = 2,
    val extraMegaStoneWarningThreshold: Int = 2,
) {
    val totalMaxWeight: Int
        get() = (metaWeight + typeBalanceWeight + speedBalanceWeight + roleBalanceWeight + integrityWeight)
            .coerceAtLeast(1)

    fun resolveRank(totalScore: Int): String = when {
        totalScore >= rankSMin -> "S"
        totalScore >= rankAMin -> "A"
        totalScore >= rankBMin -> "B"
        totalScore >= rankCMin -> "C"
        else -> "D"
    }

    companion object {
        val DEFAULT = PartyScoringConfig()
    }
}

data class PartyScoreCategory(
    val title: String,
    val score: Int,
    val maxScore: Int,
    val summary: String,
)

data class HeavyThreatInfo(
    val pokemonId: Int?,
    val pokemonName: String,
    val metaRank: Int?,
    val unfavorableMemberCount: Int,
    val totalMembers: Int,
    val bestCounterName: String?,
    val note: String,
)

data class PartyScoreReport(
    val partyName: String,
    val memberCount: Int,
    val totalScore: Int,
    val rank: String,
    val categories: List<PartyScoreCategory>,
    val heavyThreats: List<HeavyThreatInfo>,
    val strengths: List<String>,
    val improvements: List<String>,
    val evaluatedMetaCount: Int,
)

class PartyScorer(
    private val typeChart: TypeChartLookup,
    private val config: PartyScoringConfig = PartyScoringConfig.DEFAULT,
) {
    private val turnResolver = TurnResolver(typeChart)

    /**
     * 編成メンバー（1〜6体）を多角的に採点し、100点満点の診断レポートを返す。
     */
    fun scoreParty(
        partyName: String,
        members: List<BattlePokemonState>,
        metaPriors: List<PokemonMetaPrior>,
        pokemonById: Map<Int, PokemonEntity>,
        pokemonByName: Map<String, PokemonEntity>,
        moveByName: Map<String, MoveEntity>,
        abilityNameById: Map<Int, String>,
        moveCatalog: List<MoveEntity>,
    ): PartyScoreReport {
        if (members.isEmpty()) {
            return PartyScoreReport(
                partyName = partyName.ifBlank { "未設定パーティ" },
                memberCount = 0,
                totalScore = 0,
                rank = "D",
                categories = emptyList(),
                heavyThreats = emptyList(),
                strengths = emptyList(),
                improvements = listOf("ポケモンが1体も編成されていません。育成個体を編成してから採点してください。"),
                evaluatedMetaCount = 0,
            )
        }

        val strengths = mutableListOf<String>()
        val improvements = mutableListOf<String>()

        // 1. 対環境メタ耐性（サイクル受け・行動保証・自己対戦勝率込み）
        val metaResult = evaluateMetaCoverage(
            members = members,
            metaPriors = metaPriors,
            pokemonById = pokemonById,
            pokemonByName = pokemonByName,
            moveByName = moveByName,
            abilityNameById = abilityNameById,
            moveCatalog = moveCatalog,
            strengths = strengths,
            improvements = improvements,
        )

        // 2. タイプ一貫性・受け補完
        val typeCategory = evaluateTypeBalance(
            members = members,
            strengths = strengths,
            improvements = improvements,
        )

        // 3. Sライン・先制技バランス
        val speedCategory = evaluateSpeedBalance(
            members = members,
            strengths = strengths,
            improvements = improvements,
        )

        // 4. 役割・場づくり・崩しバランス
        val roleCategory = evaluateRoleBalance(
            members = members,
            strengths = strengths,
            improvements = improvements,
        )

        // 5. 持ち物・メガ枠・編成整合性
        val integrityCategory = evaluateIntegrity(
            members = members,
            strengths = strengths,
            improvements = improvements,
        )

        val categories = listOf(
            metaResult.category,
            typeCategory,
            speedCategory,
            roleCategory,
            integrityCategory,
        )

        val rawSum = categories.sumOf { it.score }
        val normalizedScore = ((rawSum * 100.0) / config.totalMaxWeight.toDouble())
            .roundToInt()
            .coerceIn(0, 100)

        return PartyScoreReport(
            partyName = partyName.ifBlank { "編成中のパーティ" },
            memberCount = members.size,
            totalScore = normalizedScore,
            rank = config.resolveRank(normalizedScore),
            categories = categories,
            heavyThreats = metaResult.heavyThreats,
            strengths = strengths.distinct().take(4),
            improvements = improvements.distinct().take(5),
            evaluatedMetaCount = metaResult.evaluatedMetaCount,
        )
    }

    private data class MetaEvalResult(
        val category: PartyScoreCategory,
        val heavyThreats: List<HeavyThreatInfo>,
        val evaluatedMetaCount: Int,
    )

    private fun evaluateMetaCoverage(
        members: List<BattlePokemonState>,
        metaPriors: List<PokemonMetaPrior>,
        pokemonById: Map<Int, PokemonEntity>,
        pokemonByName: Map<String, PokemonEntity>,
        moveByName: Map<String, MoveEntity>,
        abilityNameById: Map<Int, String>,
        moveCatalog: List<MoveEntity>,
        strengths: MutableList<String>,
        improvements: MutableList<String>,
    ): MetaEvalResult {
        val maxScore = config.metaWeight
        val rankedPriors = metaPriors
            .sortedBy { it.rank ?: Int.MAX_VALUE }
            .take(config.metaTopCount)

        val threatPairs = rankedPriors.mapNotNull { prior ->
            val entity = prior.pokemonId?.let { pokemonById[it] }
                ?: pokemonByName[prior.pokemonName.trim()]
                ?: return@mapNotNull null
            prior to buildMetaThreatState(entity, prior, moveByName, abilityNameById, moveCatalog)
        }

        if (threatPairs.isEmpty()) {
            val fallbackScore = (maxScore * 0.65).roundToInt()
            improvements.add("使用率データ（meta_priors.json）が未読込のため、対環境評価は暫定値です。")
            return MetaEvalResult(
                category = PartyScoreCategory(
                    title = "対環境メタ耐性",
                    score = fallbackScore,
                    maxScore = maxScore,
                    summary = "環境データ未読込（暫定評価）",
                ),
                heavyThreats = emptyList(),
                evaluatedMetaCount = 0,
            )
        }

        val field = BattleFieldState()
        var weightedCoverageSum = 0.0
        var totalMetaWeight = 0.0
        var wellCoveredCount = 0

        data class ThreatAssessment(
            val info: HeavyThreatInfo,
            val severity: Double,
        )

        val threatAssessments = mutableListOf<ThreatAssessment>()

        threatPairs.forEachIndexed { idx, (prior, threatState) ->
            // 上位ポケモンほど重みを高くする
            val rankWeight = 1.0 / (1.0 + idx * 0.08)
            totalMetaWeight += rankWeight

            val memberScores = members.map { member ->
                member to evaluateOneOnOneMatchup(member, threatState, field)
            }
            val sortedScores = memberScores.sortedByDescending { it.second }
            val bestPair = sortedScores.first()
            val secondScore = sortedScores.getOrNull(1)?.second ?: (bestPair.second - 0.35)

            // 1体だけ勝てる（選出縛り）より2体以上で対応できる方が高評価
            val combinedMatchup = bestPair.second * 0.68 + secondScore * 0.32
            val coverageUnit = ((combinedMatchup + 0.55) / 1.15).coerceIn(0.0, 1.0)
            weightedCoverageSum += coverageUnit * rankWeight

            val favorableCount = memberScores.count { it.second >= 0.05 }
            val unfavorableCount = memberScores.count { it.second < config.threatMatchupThreshold }
            if (favorableCount >= 2 || bestPair.second >= 0.25) {
                wellCoveredCount += 1
            }

            if (bestPair.second < 0.10 || unfavorableCount >= (members.size * 0.65)) {
                val severity = (-bestPair.second * 1.4 + (unfavorableCount.toDouble() / members.size)) * rankWeight
                val note = when {
                    bestPair.second < -0.25 -> "明確に勝てる枠が不在（最大対策: ${bestPair.first.displayName} でも不利）"
                    favorableCount == 0 -> "全員が五分〜不利（選出が強く縛られやすい）"
                    else -> "${members.size}体中${unfavorableCount}体が不利（${bestPair.first.displayName}頼み）"
                }
                threatAssessments.add(
                    ThreatAssessment(
                        info = HeavyThreatInfo(
                            pokemonId = threatState.participant.pokemon.pokemonId,
                            pokemonName = prior.pokemonName,
                            metaRank = prior.rank,
                            unfavorableMemberCount = unfavorableCount,
                            totalMembers = members.size,
                            bestCounterName = bestPair.first.displayName,
                            note = note,
                        ),
                        severity = severity,
                    ),
                )
            }
        }

        val coverageRatio = (weightedCoverageSum / totalMetaWeight.coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)

        // 自己対戦勝率（self_play_priors.json）に基づくパーティ全体の環境パワー微補正（±5%以内）
        val selfPlayRates = members.mapNotNull { m ->
            MetaPriorRegistry.getSelfPlayWinRate(
                pokemonId = m.participant.pokemon.pokemonId,
                minGames = SELF_PLAY_MIN_GAMES,
            )
        }
        val selfPlayAdjust = if (selfPlayRates.isNotEmpty()) {
            ((selfPlayRates.average() - 0.5) * 0.35).coerceIn(-0.05, 0.05)
        } else {
            0.0
        }

        // 6体未満の場合は環境対応の幅が狭いため係数調整
        val sizeFactor = (members.size.coerceAtMost(6) / 6.0) * 0.25 + 0.75
        val adjustedRatio = (coverageRatio + selfPlayAdjust).coerceIn(0.0, 1.0)
        val score = (maxScore * adjustedRatio * sizeFactor).roundToInt().coerceIn(0, maxScore)

        val heavyThreats = threatAssessments
            .sortedByDescending { it.severity }
            .take(config.heavyThreatCount)
            .map { it.info }

        if (coverageRatio >= 0.78) {
            strengths.add("環境上位${threatPairs.size}体のうち${wellCoveredCount}体に安定対応できる高いメタ耐性")
        } else if (heavyThreats.isNotEmpty()) {
            val topHeavy = heavyThreats.first()
            improvements.add("環境上位の「${topHeavy.pokemonName}」が重めです（${topHeavy.note}）。")
        }

        return MetaEvalResult(
            category = PartyScoreCategory(
                title = "対環境メタ耐性",
                score = score,
                maxScore = maxScore,
                summary = "上位${threatPairs.size}体中 ${wellCoveredCount}体に安定対応（カバー率 ${(coverageRatio * 100).roundToInt()}%）",
            ),
            heavyThreats = heavyThreats,
            evaluatedMetaCount = threatPairs.size,
        )
    }

    private fun evaluateTypeBalance(
        members: List<BattlePokemonState>,
        strengths: MutableList<String>,
        improvements: MutableList<String>,
    ): PartyScoreCategory {
        val maxScore = config.typeBalanceWeight

        // 1. 防御一貫性と弱点被り（全18タイプを走査）
        val unresistedTypes = mutableListOf<String>()
        val stackedWeakTypes = mutableListOf<String>()

        for ((typeId, typeName) in ALL_TYPES) {
            var weakCount = 0
            var resistOrImmuneCount = 0
            for (member in members) {
                val eff = effectiveDefensiveMultiplier(typeId, member)
                if (eff >= 2.0) weakCount += 1
                if (eff <= 0.5) resistOrImmuneCount += 1
            }
            if (resistOrImmuneCount == 0 && typeId != TYPE_NORMAL) {
                unresistedTypes.add(typeName)
            }
            if (weakCount >= config.stackedWeaknessMemberThreshold && resistOrImmuneCount == 0) {
                stackedWeakTypes.add(typeName)
            } else if (weakCount >= config.stackedWeaknessMemberThreshold + 1) {
                stackedWeakTypes.add(typeName)
            }
        }

        // ステルスロック弱点（ブーツ・マジックガード持ちは除外）
        val srWeakCount = members.count { m ->
            val ignoresHazards = m.participant.itemName.orEmpty().contains("ブーツ") ||
                    m.participant.abilityName == "マジックガード"
            if (ignoresHazards) {
                false
            } else {
                typeChart.getMultiplier(
                    moveTypeId = TYPE_ROCK,
                    defenderType1Id = m.participant.pokemon.type1Id,
                    defenderType2Id = m.participant.pokemon.type2Id,
                ) >= 2.0
            }
        }

        val hasHazardRemoval = members.any { m ->
            m.moves.any { it.moveName == "きりばらい" || it.moveName == "こうそくスピン" }
        }

        // 2. 攻撃面の技範囲カバー率（全18単タイプに対して抜群を取れる割合）
        val attackingMoveTypes = members.flatMap { m ->
            m.moves
                .filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
                .map { it.typeId }
        }.distinct()

        val superEffectiveCoveredTypes = ALL_TYPES.keys.count { defTypeId ->
            attackingMoveTypes.any { atkTypeId ->
                typeChart.getMultiplier(atkTypeId, defTypeId, null) >= 2.0
            }
        }
        val offenseCoverageRatio = superEffectiveCoveredTypes.toDouble() / ALL_TYPES.size.toDouble()

        // 防御スコア (62%) + 攻撃範囲スコア (38%)
        val srPenalty = when {
            srWeakCount >= config.stealthRockWeakWarningCount && !hasHazardRemoval -> 0.12
            srWeakCount >= config.stealthRockWeakWarningCount -> 0.05
            else -> 0.0
        }
        val defensePenalty = (unresistedTypes.size * 0.07) +
                (stackedWeakTypes.size * 0.14) +
                srPenalty
        val defenseRatio = (1.0 - defensePenalty).coerceIn(0.1, 1.0)
        val combinedRatio = (defenseRatio * 0.62 + offenseCoverageRatio * 0.38).coerceIn(0.0, 1.0)
        val score = (maxScore * combinedRatio).roundToInt().coerceIn(0, maxScore)

        if (stackedWeakTypes.isEmpty() && unresistedTypes.size <= 2) {
            strengths.add("主要タイプの受け補完が綺麗で一貫を切れている")
        }
        if (stackedWeakTypes.isNotEmpty()) {
            improvements.add("${stackedWeakTypes.take(2).joinToString("・")}タイプの弱点が偏っています（耐性枠の追加を検討）。")
        } else if (unresistedTypes.size >= 4) {
            improvements.add("${unresistedTypes.take(3).joinToString("・")}の一貫が強めです。")
        }
        if (srWeakCount >= config.stealthRockWeakWarningCount && !hasHazardRemoval) {
            improvements.add("ステルスロック弱点が${srWeakCount}体と多めです（あつぞこブーツや除去手段を検討）。")
        }

        val summary = buildString {
            append("技範囲 ${superEffectiveCoveredTypes}/${ALL_TYPES.size}タイプ抜群")
            if (stackedWeakTypes.isNotEmpty()) {
                append(" / 弱点偏り: ${stackedWeakTypes.take(2).joinToString("・")}")
            } else if (unresistedTypes.isNotEmpty()) {
                append(" / 一貫: ${unresistedTypes.take(2).joinToString("・")}")
            } else {
                append(" / 耐性バランス良好")
            }
        }

        return PartyScoreCategory(
            title = "タイプ一貫・補完",
            score = score,
            maxScore = maxScore,
            summary = summary,
        )
    }

    private fun evaluateSpeedBalance(
        members: List<BattlePokemonState>,
        strengths: MutableList<String>,
        improvements: MutableList<String>,
    ): PartyScoreCategory {
        val maxScore = config.speedBalanceWeight
        val speeds = members.map { it.effectiveSpeed }
        val maxSpeed = speeds.maxOrNull() ?: 0
        val fastCount = speeds.count { it >= config.fastSpeedThreshold }
        val midOrFastCount = speeds.count { it >= config.midSpeedThreshold }

        val priorityMoveCount = members.count { m ->
            m.moves.any { (it.power ?: 0) > 0 && it.priority > 0 }
        }
        val speedControlUsers = members.count { m ->
            m.moves.any { it.moveName in SPEED_CONTROL_MOVES }
        }
        val hasTrickRoom = members.any { m -> m.moves.any { it.moveName == "トリックルーム" } }
        val slowCount = speeds.count { it <= 95 }

        var ratio = 0.0
        // 最速帯・高速枠の確保 (45%)
        ratio += when {
            maxSpeed >= config.topSpeedThreshold -> 0.45
            maxSpeed >= config.fastSpeedThreshold -> 0.36
            hasTrickRoom && slowCount >= 2 -> 0.42
            maxSpeed >= config.midSpeedThreshold -> 0.22
            else -> 0.10
        }
        // 速度帯の厚み (20%)
        ratio += when {
            fastCount >= 2 || (hasTrickRoom && slowCount >= 3) -> 0.20
            midOrFastCount >= 2 -> 0.14
            else -> 0.06
        }
        // 先制技の採用 (20%)
        ratio += when {
            priorityMoveCount >= 2 -> 0.20
            priorityMoveCount == 1 -> 0.14
            else -> 0.0
        }
        // S操作手段（電磁波・おいかぜ・トリル・こごえるかぜ・がんせきふうじ等）(15%)
        ratio += when {
            speedControlUsers >= 2 -> 0.15
            speedControlUsers == 1 -> 0.10
            else -> 0.02
        }

        val score = (maxScore * ratio.coerceIn(0.0, 1.0)).roundToInt().coerceIn(0, maxScore)

        if (maxSpeed >= config.topSpeedThreshold && priorityMoveCount >= 1) {
            strengths.add("最高S$maxSpeed ＋先制技持ち${priorityMoveCount}体でスイープ力が高い")
        }
        if (maxSpeed < config.fastSpeedThreshold && !hasTrickRoom) {
            improvements.add("最速Sが${maxSpeed}とやや低めです（スカーフ枠・高速枠・トリルの検討）。")
        }
        if (priorityMoveCount == 0) {
            improvements.add("先制技（しんそく・ふいうち・アクアジェット等）が0枠のため、タスキ・ミリ残し処理に注意。")
        }

        val summary = "最高S $maxSpeed / 先制技 ${priorityMoveCount}体 / S操作 ${speedControlUsers}体"
        return PartyScoreCategory(
            title = "Sライン・先制技",
            score = score,
            maxScore = maxScore,
            summary = summary,
        )
    }

    private fun evaluateRoleBalance(
        members: List<BattlePokemonState>,
        strengths: MutableList<String>,
        improvements: MutableList<String>,
    ): PartyScoreCategory {
        val maxScore = config.roleBalanceWeight

        var physicalAttackers = 0
        var specialAttackers = 0
        var stallBreakers = 0
        var bulkyOrSupport = 0
        var fieldOrPivotUsers = 0

        for (member in members) {
            val stats = member.participant.actualStats
            val moveNames = member.moves.map { it.moveName }
            val ability = member.participant.abilityName.orEmpty()
            val physMoves = member.moves.count { (it.power ?: 0) > 0 && it.category.contains("物理") }
            val specMoves = member.moves.count { (it.power ?: 0) > 0 && it.category.contains("特殊") }
            val hasPhysicalPresence = physMoves >= 2 || (physMoves >= 1 && stats.attack >= stats.spAttack)
            val hasSpecialPresence = specMoves >= 2 || (specMoves >= 1 && stats.spAttack >= stats.attack)

            if (hasPhysicalPresence) physicalAttackers += 1
            if (hasSpecialPresence) specialAttackers += 1

            if (moveNames.any { it in BREAKER_MOVES }) {
                stallBreakers += 1
            }
            val isBulkyStat = stats.hp >= 180 && (stats.defense >= 115 || stats.spDefense >= 115)
            val hasSupportMove = moveNames.any { it in SUPPORT_OR_HEAL_MOVES }
            if (isBulkyStat || hasSupportMove) {
                bulkyOrSupport += 1
            }
            if (moveNames.any { it in FIELD_OR_PIVOT_MOVES } || ability in FIELD_SETTER_ABILITIES) {
                fieldOrPivotUsers += 1
            }
        }

        // 1. 物理・特殊バランス (35%)
        val attackMixRatio = when {
            physicalAttackers >= 2 && specialAttackers >= 2 -> 0.35
            physicalAttackers >= 1 && specialAttackers >= 1 -> 0.26
            else -> 0.08
        }
        // 2. 高耐久崩し手段（積み・挑発・アンコ・毒・ステロ・トリック等）(30%)
        val breakerRatio = when {
            stallBreakers >= 2 -> 0.30
            stallBreakers == 1 -> 0.20
            else -> 0.04
        }
        // 3. クッション・耐久・回復枠 (20%)
        val supportRatio = when {
            bulkyOrSupport >= 2 -> 0.20
            bulkyOrSupport == 1 -> 0.14
            else -> 0.05
        }
        // 4. 場づくり・対面操作（ステロ・壁・あくび・とんぼ・ボルチェン等）(15%)
        val cycleControlRatio = when {
            fieldOrPivotUsers >= 2 -> 0.15
            fieldOrPivotUsers == 1 -> 0.10
            else -> 0.03
        }

        val score = (maxScore * (attackMixRatio + breakerRatio + supportRatio + cycleControlRatio).coerceIn(0.0, 1.0))
            .roundToInt()
            .coerceIn(0, maxScore)

        if (physicalAttackers == 0) {
            improvements.add("物理アタッカーが不在で特殊受け（ハピナス等）に詰みやすい構成です。")
        } else if (specialAttackers == 0) {
            improvements.add("特殊アタッカーが不在で物理受け（ヘイラッシャ・アーマーガア等）に詰みやすい構成です。")
        }
        if (stallBreakers == 0) {
            improvements.add("積み技・挑発・アンコールなどの崩し手段が不足しています。")
        }
        if (bulkyOrSupport == 0) {
            improvements.add("耐久クッション・補助枠が0体のため、不利対面で引き先を作りにくい構成です。")
        } else if (physicalAttackers >= 2 && specialAttackers >= 2 && stallBreakers >= 2 && fieldOrPivotUsers >= 1) {
            strengths.add("物理${physicalAttackers}・特殊${specialAttackers}＋崩し${stallBreakers}・場づくり${fieldOrPivotUsers}で対応力が高い")
        }

        val summary = "物理${physicalAttackers} / 特殊${specialAttackers} / 崩し${stallBreakers} / 耐久・場づくり${bulkyOrSupport}"
        return PartyScoreCategory(
            title = "役割・崩しバランス",
            score = score,
            maxScore = maxScore,
            summary = summary,
        )
    }

    private fun evaluateIntegrity(
        members: List<BattlePokemonState>,
        strengths: MutableList<String>,
        improvements: MutableList<String>,
    ): PartyScoreCategory {
        val maxScore = config.integrityWeight
        var score = maxScore

        // 6体未満の減点
        val emptySlots = (6 - members.size).coerceAtLeast(0)
        if (emptySlots > 0) {
            score -= (emptySlots * 2).coerceAtMost(maxScore / 2)
            improvements.add("まだ${members.size}/6体編成です。6体揃えると選出の幅とスコアが上がります。")
        }

        // ポケモン種族重複チェック
        val speciesCounts = members.groupingBy { it.participant.pokemon.pokemonId }.eachCount()
        val duplicateSpecies = speciesCounts.filterValues { it > 1 }
        if (duplicateSpecies.isNotEmpty()) {
            score -= duplicateSpecies.size * config.duplicateSpeciesPenalty
            improvements.add("同一ポケモンが重複しています（ランクバトルのルール違反に注意）。")
        }

        // 持ち物重複・未設定・メガストーン競合チェック
        val itemNames = members.mapNotNull { it.participant.itemName?.trim()?.takeIf { n -> n.isNotEmpty() } }
        val duplicateItems = itemNames.groupingBy { it }.eachCount().filterValues { it > 1 }
        if (duplicateItems.isNotEmpty()) {
            score -= duplicateItems.size * config.duplicateItemPenalty
            improvements.add("持ち物「${duplicateItems.keys.joinToString("・")}」が重複しています。")
        }

        val missingItems = members.count { it.participant.itemName.isNullOrBlank() }
        if (missingItems > 0) {
            score -= missingItems * config.missingItemPenalty
            improvements.add("持ち物未設定のポケモンが${missingItems}体います。")
        }

        val megaStoneHolders = members.count { it.participant.itemName.orEmpty().contains("ナイト") }
        if (megaStoneHolders > config.extraMegaStoneWarningThreshold) {
            score -= (megaStoneHolders - config.extraMegaStoneWarningThreshold) * 2
            improvements.add("メガストーン持ちが${megaStoneHolders}体と多く、同時選出時に持ち物が腐りやすくなります。")
        }

        val finalScore = score.coerceIn(0, maxScore)
        val summary = when {
            duplicateItems.isNotEmpty() -> "持ち物重複あり（${duplicateItems.keys.first()}）"
            duplicateSpecies.isNotEmpty() -> "ポケモン重複あり"
            missingItems > 0 -> "持ち物未設定 ${missingItems}体 / メガ枠 ${megaStoneHolders}体"
            else -> "重複なし / メガ枠 ${megaStoneHolders}体 / 整合性良好"
        }
        if (finalScore == maxScore) {
            strengths.add("持ち物・種族の重複や未設定がなく、6体の完成度が高い")
        }

        return PartyScoreCategory(
            title = "持ち物・整合性",
            score = finalScore,
            maxScore = maxScore,
            summary = summary,
        )
    }

    private fun evaluateOneOnOneMatchup(
        member: BattlePokemonState,
        threat: BattlePokemonState,
        field: BattleFieldState,
    ): Double {
        val memberOffense = bestExpectedDamageRatio(member, threat, field)
        val threatOffense = bestExpectedDamageRatio(threat, member, field)

        val memberSpeed = member.computeEffectiveSpeed(field, null)
        val threatSpeed = threat.computeEffectiveSpeed(field, null)
        val speedEdge = when {
            memberSpeed > threatSpeed -> 0.14
            memberSpeed < threatSpeed -> -0.14
            else -> 0.0
        }

        val memberItem = member.participant.itemName.orEmpty()
        val memberAbility = member.participant.abilityName.orEmpty()
        val memberMoveNames = member.moves.map { it.moveName }
        val memberHasSash = memberItem.contains("タスキ") || memberAbility == "がんじょう"
        val threatIsPhysical = threat.participant.actualStats.attack >= threat.participant.actualStats.spAttack

        // 先制ワンパン・行動保証・受け切りのボーナスを加味
        val koEdge = when {
            memberOffense >= 0.95 && memberSpeed > threatSpeed -> 0.25
            threatOffense >= 0.95 && threatSpeed > memberSpeed && !memberHasSash -> -0.25
            threatOffense <= 0.35 && memberOffense >= 0.45 -> 0.18
            memberOffense <= 0.35 && threatOffense >= 0.45 -> -0.18
            else -> 0.0
        }

        // サイクル受け成立ボーナス（回復技・物理へのおにび／ゴツメ／いかく）
        var cycleEdge = 0.0
        if (threatOffense < 0.46 && memberMoveNames.any { it in RECOVERY_MOVES }) {
            cycleEdge += 0.16
        }
        if (threatIsPhysical && threatOffense < 0.55) {
            if ("おにび" in memberMoveNames) cycleEdge += 0.12
            if (memberItem.contains("ゴツゴツ") || memberAbility == "いかく") cycleEdge += 0.08
        }

        return (memberOffense - threatOffense) + speedEdge + koEdge + cycleEdge
    }

    private fun bestExpectedDamageRatio(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        field: BattleFieldState,
    ): Double {
        val attacks = attacker.moves.filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
        if (attacks.isEmpty()) return 0.0
        return attacks.maxOf { move ->
            val dmg = turnResolver.calculateDamage(
                attacker = attacker,
                defender = defender,
                move = move,
                field = field,
            )
            val median = dmg.rolls[dmg.rolls.size / 2]
            val acc = (move.accuracy ?: 100).coerceIn(1, 100) / 100.0
            ((median.toDouble() / defender.maxHp.toDouble()) * acc).coerceAtMost(1.25)
        }
    }

    private fun effectiveDefensiveMultiplier(
        attackTypeId: Int,
        defender: BattlePokemonState,
    ): Double {
        val ability = defender.participant.abilityName.orEmpty()
        val item = defender.participant.itemName.orEmpty()
        val isImmune = when {
            attackTypeId == TYPE_GROUND && (ability == "ふゆう" || ability == "どしょく" || item == "ふうせん") -> true
            attackTypeId == TYPE_FIRE && ability == "もらいび" -> true
            attackTypeId == TYPE_WATER && (ability == "ちょすい" || ability == "よびみず" || ability == "かんそうはだ") -> true
            attackTypeId == TYPE_ELECTRIC && (ability == "ちくでん" || ability == "ひらいしん" || ability == "でんきエンジン") -> true
            attackTypeId == TYPE_GRASS && ability == "そうしょく" -> true
            else -> false
        }
        if (isImmune) return 0.0

        var mult = typeChart.getMultiplier(
            moveTypeId = attackTypeId,
            defenderType1Id = defender.participant.pokemon.type1Id,
            defenderType2Id = defender.participant.pokemon.type2Id,
        )
        if (ability == "あついしぼう" && (attackTypeId == TYPE_FIRE || attackTypeId == TYPE_ICE)) {
            mult *= 0.5
        }
        return mult
    }

    private fun buildMetaThreatState(
        pokemon: PokemonEntity,
        prior: PokemonMetaPrior,
        moveByName: Map<String, MoveEntity>,
        abilityNameById: Map<Int, String>,
        moveCatalog: List<MoveEntity>,
    ): BattlePokemonState {
        val belief = PokemonStatBelief.initial(pokemon)
        val (ev, nature) = belief.toEstimatedEvAndNature(prior.spreads.firstOrNull())
        val itemName = prior.topItems.firstOrNull()
        val abilityName = prior.topAbilities.firstOrNull()
            ?: pokemon.ability1Id?.let { abilityNameById[it] }

        val participant = BattleParticipant(
            pokemon = pokemon,
            level = 50,
            iv = StatSet.MAX_IV,
            ev = ev,
            nature = nature,
            itemName = itemName,
            abilityName = abilityName,
        )
        val priorMoves = prior.topMoves.mapNotNull { moveByName[it] }
        val moves = if (priorMoves.isNotEmpty()) {
            priorMoves.take(4)
        } else {
            val preferPhysical = pokemon.baseAtk >= pokemon.baseSpa
            val preferredCat = if (preferPhysical) "物理" else "特殊"
            val stabTypes = setOfNotNull(pokemon.type1Id, pokemon.type2Id)
            moveCatalog
                .filter { it.typeId in stabTypes && (it.power ?: 0) in 60..120 && it.category.contains(preferredCat) }
                .sortedByDescending { it.power ?: 0 }
                .take(4)
                .ifEmpty { moveCatalog.filter { (it.power ?: 0) > 0 }.take(4) }
        }
        return BattlePokemonState(
            displayName = pokemon.pokemonName,
            participant = participant,
            currentHp = participant.actualStats.hp.coerceAtLeast(1),
            moves = moves,
            isRevealedInMatch = true,
        )
    }

    private companion object {
        const val SELF_PLAY_MIN_GAMES = 50

        const val TYPE_NORMAL = 400000
        const val TYPE_FIRE = 400001
        const val TYPE_WATER = 400002
        const val TYPE_ELECTRIC = 400003
        const val TYPE_GRASS = 400004
        const val TYPE_ICE = 400005
        const val TYPE_FIGHTING = 400006
        const val TYPE_POISON = 400007
        const val TYPE_GROUND = 400008
        const val TYPE_FLYING = 400009
        const val TYPE_PSYCHIC = 400010
        const val TYPE_BUG = 400011
        const val TYPE_ROCK = 400012
        const val TYPE_GHOST = 400013
        const val TYPE_DRAGON = 400014
        const val TYPE_DARK = 400015
        const val TYPE_STEEL = 400016
        const val TYPE_FAIRY = 400017

        val ALL_TYPES = linkedMapOf(
            TYPE_NORMAL to "ノーマル",
            TYPE_FIRE to "ほのお",
            TYPE_WATER to "みず",
            TYPE_ELECTRIC to "でんき",
            TYPE_GRASS to "くさ",
            TYPE_ICE to "こおり",
            TYPE_FIGHTING to "かくとう",
            TYPE_POISON to "どく",
            TYPE_GROUND to "じめん",
            TYPE_FLYING to "ひこう",
            TYPE_PSYCHIC to "エスパー",
            TYPE_BUG to "むし",
            TYPE_ROCK to "いわ",
            TYPE_GHOST to "ゴースト",
            TYPE_DRAGON to "ドラゴン",
            TYPE_DARK to "あく",
            TYPE_STEEL to "はがね",
            TYPE_FAIRY to "フェアリー",
        )

        val SPEED_CONTROL_MOVES = setOf(
            "でんじは", "おいかぜ", "トリックルーム", "こごえるかぜ",
            "がんせきふうじ", "じならし", "ローキック", "エレキネット",
            "ねばねばネット", "へびにらみ", "ほっぺすりすり",
            "ニトロチャージ", "りゅうのまい", "ちょうのまい", "からをやぶる",
            "こうそくいどう", "スケイルショット", "くさわけ",
        )

        val BREAKER_MOVES = setOf(
            "つるぎのまい", "わるだくみ", "りゅうのまい", "めいそう",
            "ビルドアップ", "てっぺき", "ちょうのまい", "からをやぶる",
            "はらだいこ", "のろい", "ちょうはつ", "アンコール",
            "トリック", "すりかえ", "どくどく", "やどりぎのタネ",
            "ステルスロック", "みがわり", "ぜったいれいど", "じわれ",
            "ハサミギロチン", "つのドリル", "いかりのまえば",
        )

        val RECOVERY_MOVES = setOf(
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり",
            "あさのひざし", "こうごうせい", "ねむる", "ミルクのみ", "タマゴうみ",
        )

        val FIELD_OR_PIVOT_MOVES = setOf(
            "ステルスロック", "まきびし", "どくびし", "リフレクター", "ひかりのかべ",
            "オーロラベール", "おいかぜ", "トリックルーム", "あくび",
            "とんぼがえり", "ボルトチェンジ", "クイックターン", "すてゼリフ", "バトンタッチ",
        )

        val FIELD_SETTER_ABILITIES = setOf(
            "すなおこし", "あめふらし", "ひでり", "ゆきふらし",
            "エレキメイカー", "グラスメイカー", "サイコメイカー", "ミストメイカー",
        )

        val SUPPORT_OR_HEAL_MOVES = RECOVERY_MOVES + FIELD_OR_PIVOT_MOVES + setOf(
            "おにび", "でんじは",
        )
    }
}