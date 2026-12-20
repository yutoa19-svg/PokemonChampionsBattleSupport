package com.example.pokemonchampionsbattlesupport.domain.simulator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.DamageResult
import kotlin.math.floor
import kotlin.math.roundToInt

fun interface TypeChartLookup {
    fun getMultiplier(
        moveTypeId: Int,
        defenderType1Id: Int,
        defenderType2Id: Int?,
    ): Double
}

/**
 * メガシンカ実行時に、種族値・実数値・タイプ・特性を更新した BattlePokemonState を返すコールバック。
 */
fun interface MegaEvolutionLookup {
    fun evolve(pokemon: BattlePokemonState): BattlePokemonState?
}

data class TurnOutcome(
    val state: BattleState,
    val probability: Double,
    val log: List<String> = emptyList(),
)

class TurnResolver(
    private val typeChart: TypeChartLookup,
    private val statusCatalog: Map<Int, StatusEntity> = emptyMap(),
    private val megaEvolutionLookup: MegaEvolutionLookup? = null,
) {
    /**
     * 1ターンの行動ペアを確率分岐付きで解決する（Expectimax探索用）。
     * useFivePointRolls = true の場合、ダメージ乱数を最小・最大＋均等3点の計5段階で分岐する。
     */
    /**
     * 死に出し・交代技（クイックターン等）着地専用の無償交代処理（相手攻撃・ターン経過なし）。
     */
    fun applyFreeSwitchOnly(
        state: BattleState,
        side: BattleSide,
        switchAction: BattleAction.SwitchTo,
    ): TurnOutcome {
        val initial = TurnOutcome(state = state, probability = 1.0, log = emptyList())
        return applySwitches(
            outcome = initial,
            playerAction = if (side == BattleSide.PLAYER) switchAction else null,
            opponentAction = if (side == BattleSide.OPPONENT) switchAction else null,
        )
    }

    fun resolveTurn(
        state: BattleState,
        playerAction: BattleAction,
        opponentAction: BattleAction,
        useFivePointRolls: Boolean = false,
    ): List<TurnOutcome> {
        if (state.isTerminal) {
            return listOf(TurnOutcome(state, 1.0))
        }

        val initial = TurnOutcome(state = state, probability = 1.0, log = emptyList())

        // 0. 死に出しフェーズ（ひんし側の繰り出し＋設置技・登場特性のみ実行し、相手攻撃・ターン経過は行わない）
        val isPlayerDeadSwap = state.player.active.isFainted && playerAction is BattleAction.SwitchTo
        val isOpponentDeadSwap = state.opponent.active.isFainted && opponentAction is BattleAction.SwitchTo
        if (isPlayerDeadSwap || isOpponentDeadSwap) {
            val deadSwapped = applySwitches(
                outcome = initial,
                playerAction = if (isPlayerDeadSwap) playerAction else null,
                opponentAction = if (isOpponentDeadSwap) opponentAction else null,
            )
            return listOf(deadSwapped)
        }

        // 1. 交代フェーズ（ステルスロック・まきびし・どくびし・登場時特性を適用）
        val afterSwitches = applySwitches(initial, playerAction, opponentAction)

        // 2. メガシンカフェーズ（行動順決定の前に適用し、メガ後の素早さを即時反映）
        val afterMega = applyMegaEvolutions(afterSwitches, playerAction, opponentAction)

        // 3. 技フェーズの行動順を決定
        val pMove = playerAction as? BattleAction.UseMove
        val oMove = opponentAction as? BattleAction.UseMove

        val orderBranches: List<Pair<List<Pair<BattleSide, BattleAction.UseMove>>, Double>> = when {
            pMove == null && oMove == null -> listOf(emptyList<Pair<BattleSide, BattleAction.UseMove>>() to 1.0)
            pMove != null && oMove == null -> listOf(listOf(BattleSide.PLAYER to pMove) to 1.0)
            pMove == null && oMove != null -> listOf(listOf(BattleSide.OPPONENT to oMove) to 1.0)
            else -> determineMoveOrder(afterMega.state, pMove!!, oMove!!)
        }

        val protectedSides = buildSet {
            if (pMove != null && pMove.move.moveName in PROTECT_MOVES) add(BattleSide.PLAYER)
            if (oMove != null && oMove.move.moveName in PROTECT_MOVES) add(BattleSide.OPPONENT)
        }

        val results = mutableListOf<TurnOutcome>()
        for ((order, orderProb) in orderBranches) {
            var currentBranches = listOf(
                afterMega.copy(probability = afterMega.probability * orderProb),
            )
            for ((side, moveAction) in order) {
                currentBranches = currentBranches.flatMap { branch ->
                    applyMoveAction(
                        outcome = branch,
                        attackerSide = side,
                        action = moveAction,
                        protectedSides = protectedSides,
                        useFivePointRolls = useFivePointRolls,
                    )
                }
            }
            results.addAll(currentBranches)
        }

        // 4. ターン終了時の定数ダメージ・回復・状態カウントダウン・継続ターン経過
        return results.map { outcome ->
            applyEndOfTurnEffects(outcome)
        }
    }

    private fun applyMegaEvolutions(
        outcome: TurnOutcome,
        playerAction: BattleAction,
        opponentAction: BattleAction,
    ): TurnOutcome {
        val lookup = megaEvolutionLookup ?: return outcome
        var nextState = outcome.state
        val logs = outcome.log.toMutableList()

        val sidesToMega = listOfNotNull(
            BattleSide.PLAYER.takeIf { (playerAction as? BattleAction.UseMove)?.shouldMegaEvolve == true },
            BattleSide.OPPONENT.takeIf { (opponentAction as? BattleAction.UseMove)?.shouldMegaEvolve == true },
        )

        for (side in sidesToMega) {
            val team = nextState.getTeam(side)
            val active = team.active
            if (team.hasUsedMegaEvolution || active.hasMegaEvolved || active.isFainted) continue

            val evolved = lookup.evolve(active) ?: continue
            nextState = nextState.updateTeam(side) { t ->
                t.copy(hasUsedMegaEvolution = true).updateActive {
                    evolved.copy(hasMegaEvolved = true)
                }
            }
            val sideLabel = if (side == BattleSide.PLAYER) "自分" else "相手"
            logs.add("$sideLabel: ${active.displayName}がメガシンカ！")
            nextState = applySwitchInAbility(nextState, side)
        }

        return outcome.copy(state = nextState, log = logs)
    }

    /**
     * 1回の攻撃によるダメージ結果（16段階乱数）を同期計算する。
     */
    fun calculateDamage(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        move: MoveEntity,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
        field: BattleFieldState = BattleFieldState(),
        defenderTeam: TeamState? = null,
        attackerTeam: TeamState? = null,
    ): DamageResult {
        val categoryNormalized = move.category.trim().lowercase()
        if (categoryNormalized == "変化" || categoryNormalized == "status") {
            return DamageCalculator.calculate(
                power = 0,
                attackStat = 1,
                defenseStat = 1,
                targetMaxHp = defender.maxHp,
            )
        }

        val isPhysical = categoryNormalized == "物理" || categoryNormalized == "physical"
        val atkAbility = attacker.participant.abilityName.orEmpty()
        val defAbility = defender.participant.abilityName.orEmpty()
        val atkItem = attacker.participant.itemName.orEmpty()
        val defItem = defender.participant.itemName.orEmpty()

        // 1. 技タイプ・威力の動的計算（ウェザーボール・威力変動技・連続技）
        var effectiveMoveTypeId = move.typeId
        var multiplier = otherMultiplier

        if (move.moveName == "ウェザーボール" && field.weather != BattleWeather.NONE) {
            effectiveMoveTypeId = when (field.weather) {
                BattleWeather.SUN -> TYPE_FIRE
                BattleWeather.RAIN -> TYPE_WATER
                BattleWeather.SNOW -> TYPE_ICE
                BattleWeather.SANDSTORM -> TYPE_ROCK
                BattleWeather.NONE -> move.typeId
            }
            multiplier *= 2.0
        }

        // スキン系特性によるノーマル技のタイプ変化＋1.2倍補正
        if (effectiveMoveTypeId == TYPE_NORMAL) {
            when (atkAbility) {
                "スカイスキン" -> { effectiveMoveTypeId = TYPE_FLYING; multiplier *= 1.2 }
                "フェアリースキン" -> { effectiveMoveTypeId = TYPE_FAIRY; multiplier *= 1.2 }
                "フリーズスキン" -> { effectiveMoveTypeId = TYPE_ICE; multiplier *= 1.2 }
                "ドラゴンスキン" -> { effectiveMoveTypeId = TYPE_DRAGON; multiplier *= 1.2 }
                "エレキスキン" -> { effectiveMoveTypeId = TYPE_ELECTRIC; multiplier *= 1.2 }
            }
        }

        val basePower = computeDynamicPower(
            attacker = attacker,
            defender = defender,
            move = move,
            field = field,
            attackerTeam = attackerTeam,
            defenderTeam = defenderTeam,
        )
        if (basePower <= 0) {
            return DamageCalculator.calculate(
                power = 0,
                attackStat = 1,
                defenseStat = 1,
                targetMaxHp = defender.maxHp,
            )
        }

        // 2. 特性によるタイプ無効判定（かたやぶり持ちは防御特性を貫通）
        val ignoresDefAbility = atkAbility == "かたやぶり" || atkAbility == "テラボルテージ" || atkAbility == "ターボブレイズ"
        val isImmuneByBalloon = effectiveMoveTypeId == TYPE_GROUND && defItem == "ふうせん"
        if (isImmuneByBalloon || !ignoresDefAbility) {
            val isImmuneByAbility = when {
                isImmuneByBalloon -> true
                ignoresDefAbility -> false
                effectiveMoveTypeId == TYPE_GROUND && (!defender.isGroundedOn(field) || defAbility == "どしょく") -> true
                effectiveMoveTypeId == TYPE_FIRE && defAbility == "もらいび" -> true
                effectiveMoveTypeId == TYPE_WATER && (defAbility == "ちょすい" || defAbility == "よびみず" || defAbility == "かんそうはだ") -> true
                effectiveMoveTypeId == TYPE_ELECTRIC && (defAbility == "ちくでん" || defAbility == "ひらいしん" || defAbility == "でんきエンジン") -> true
                effectiveMoveTypeId == TYPE_GRASS && defAbility == "そうしょく" -> true
                else -> false
            }
            if (isImmuneByAbility) {
                return DamageCalculator.calculate(
                    power = 0,
                    attackStat = 1,
                    defenseStat = 1,
                    targetMaxHp = defender.maxHp,
                )
            }
        }

        // 3. タイプ相性計算（フリーズドライ・きもったま対応）
        val effectiveness = computeEffectiveness(
            moveTypeId = effectiveMoveTypeId,
            moveName = move.moveName,
            atkAbility = atkAbility,
            defType1Id = defender.participant.pokemon.type1Id,
            defType2Id = defender.participant.pokemon.type2Id,
        )
        if (effectiveness <= 0.0) {
            return DamageCalculator.calculate(
                power = 0,
                attackStat = 1,
                defenseStat = 1,
                targetMaxHp = defender.maxHp,
            )
        }

        // 4. 確定急所判定（探索では通常4.2%急所は除外、確定急所技・ひとでなしのみ適用）
        val defenderPoisoned = defender.participant.statusCondition == "どく" ||
                defender.participant.statusCondition == "もうどく" ||
                defender.hasStatus(STATUS_POISON) ||
                defender.hasStatus(STATUS_BAD_POISON)
        val critImmune = !ignoresDefAbility && (defAbility == "カブトアーマー" || defAbility == "シェルアーマー")
        val guaranteedCrit = !critImmune && (
                isCritical ||
                        move.effectCode.contains("CRIT_ALWAYS:1") ||
                        (atkAbility == "ひとでなし" && defenderPoisoned)
                )

        // 5. 攻撃・防御実数値とランクの参照（ボディプレス・イカサマ・サイコショック・せいなるつるぎ等）
        val atkStats = attacker.participant.actualStats
        val defStats = defender.participant.actualStats

        var attackStat = when {
            move.effectCode.contains("USE_SELF_DEF:1") -> atkStats.defense
            move.effectCode.contains("USE_TARGET_ATK:1") -> defStats.attack
            isPhysical -> atkStats.attack
            else -> atkStats.spAttack
        }
        var defenseStat = when {
            move.effectCode.contains("USE_TARGET_DEF:1") -> defStats.defense
            isPhysical -> defStats.defense
            else -> defStats.spDefense
        }

        var attackRank = when {
            move.effectCode.contains("USE_SELF_DEF:1") -> attacker.participant.defenseRank
            move.effectCode.contains("USE_TARGET_ATK:1") -> defender.participant.attackRank
            isPhysical -> attacker.participant.attackRank
            else -> attacker.participant.spAttackRank
        }
        var defenseRank = when {
            move.effectCode.contains("USE_TARGET_DEF:1") -> defender.participant.defenseRank
            isPhysical -> defender.participant.defenseRank
            else -> defender.participant.spDefenseRank
        }

        // てんねん・せいなるつるぎ・DDラリアットによるランク無視
        if (!ignoresDefAbility && defAbility == "てんねん") {
            attackRank = 0
        }
        if (atkAbility == "てんねん" || move.effectCode.contains("IGNORE_TARGET_RANKS:1")) {
            defenseRank = 0
        }

        val defTypes = setOfNotNull(
            defender.participant.pokemon.type1Id,
            defender.participant.pokemon.type2Id,
        )

        // 天候による防御・特防補正（砂あらし岩D1.5倍 / 雪氷B1.5倍）
        if (!isPhysical && !move.effectCode.contains("USE_TARGET_DEF:1") && field.weather == BattleWeather.SANDSTORM && TYPE_ROCK in defTypes) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }
        if ((isPhysical || move.effectCode.contains("USE_TARGET_DEF:1")) && field.weather == BattleWeather.SNOW && TYPE_ICE in defTypes) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }

        // 防御側アイテム（とつげきチョッキ）
        if (!isPhysical && !move.effectCode.contains("USE_TARGET_DEF:1") && defItem.contains("チョッキ")) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }

        // 攻撃側特性（ちからもち・ヨガパワー等）
        if (isPhysical && (atkAbility == "ちからもち" || atkAbility == "ヨガパワー")) {
            attackStat *= 2
        }

        val isStab = (effectiveMoveTypeId == attacker.participant.pokemon.type1Id) ||
                (attacker.participant.pokemon.type2Id != null && effectiveMoveTypeId == attacker.participant.pokemon.type2Id)

        if (isStab && atkAbility == "てきおうりょく") {
            multiplier *= (4.0 / 3.0)
        }

        // 状態による威力アップ（300008: ほのお威力アップ / 300009: でんき威力アップ）
        if (effectiveMoveTypeId == TYPE_FIRE && attacker.hasStatus(STATUS_FIRE_BOOST)) {
            multiplier *= 1.5
        }
        if (effectiveMoveTypeId == TYPE_ELECTRIC && attacker.hasStatus(STATUS_ELECTRIC_BOOST)) {
            multiplier *= 2.0
        }

        // 天候による炎・水技の威力補正
        when (field.weather) {
            BattleWeather.SUN -> when (effectiveMoveTypeId) {
                TYPE_FIRE -> multiplier *= 1.5
                TYPE_WATER -> multiplier *= 0.5
            }
            BattleWeather.RAIN -> when (effectiveMoveTypeId) {
                TYPE_WATER -> multiplier *= 1.5
                TYPE_FIRE -> multiplier *= 0.5
            }
            else -> Unit
        }

        // フィールドによる補正
        when (field.terrain) {
            BattleTerrain.ELECTRIC -> if (attacker.isGroundedOn(field) && effectiveMoveTypeId == TYPE_ELECTRIC) multiplier *= 1.3
            BattleTerrain.GRASSY -> {
                if (attacker.isGroundedOn(field) && effectiveMoveTypeId == TYPE_GRASS) multiplier *= 1.3
                if (move.moveName == "じしん" || move.moveName == "じならし") multiplier *= 0.5
            }
            BattleTerrain.PSYCHIC -> if (attacker.isGroundedOn(field) && effectiveMoveTypeId == TYPE_PSYCHIC) multiplier *= 1.3
            BattleTerrain.MISTY -> if (defender.isGroundedOn(field) && effectiveMoveTypeId == TYPE_DRAGON) multiplier *= 0.5
            BattleTerrain.NONE -> Unit
        }

        // 壁補正（リフレクター / ひかりのかべ / オーロラベール）
        if (!guaranteedCrit && atkAbility != "すりぬけ" && defenderTeam != null) {
            if (isPhysical && defenderTeam.hasPhysicalScreen) {
                multiplier *= 0.5
            } else if (!isPhysical && defenderTeam.hasSpecialScreen) {
                multiplier *= 0.5
            }
        }

        // 攻撃側アイテム補正（こだわり・いのちのたま・タイプ強化18種等）
        when {
            isPhysical && atkItem.contains("ハチマキ") && atkItem.contains("こだわり") -> multiplier *= 1.5
            !isPhysical && atkItem.contains("メガネ") && atkItem.contains("こだわり") -> multiplier *= 1.5
            atkItem.contains("いのちのたま") -> multiplier *= 1.3
            atkItem.contains("たつじん") && effectiveness > 1.0 -> multiplier *= 1.2
            isPhysical && atkItem.contains("ちからのハチマキ") -> multiplier *= 1.1
            !isPhysical && atkItem.contains("ものしりメガネ") -> multiplier *= 1.1
            atkItem == "ノーマルジュエル" && effectiveMoveTypeId == TYPE_NORMAL -> multiplier *= 1.3
        }
        val boostedType = TYPE_BOOST_ITEMS[atkItem]
        if (boostedType != null && boostedType == effectiveMoveTypeId) {
            multiplier *= 1.2
        }

        // 防御側半減きのみ補正（オッカのみ〜ホズのみ）
        if (isResistBerryTriggered(defItem, effectiveMoveTypeId, effectiveness)) {
            multiplier *= 0.5
        }

        // 攻撃側特性の倍率補正
        val isPoisoned = attacker.participant.statusCondition == "どく" ||
                attacker.participant.statusCondition == "もうどく" ||
                attacker.hasStatus(STATUS_POISON) ||
                attacker.hasStatus(STATUS_BAD_POISON)

        when (atkAbility) {
            "テクニシャン" -> if (basePower <= 60) multiplier *= 1.5
            "かたいツメ" -> if (move.isContact) multiplier *= 1.3
            "ちからずく" -> multiplier *= 1.3
            "おやこあい" -> multiplier *= 1.25
            "すいほう" -> if (effectiveMoveTypeId == TYPE_WATER) multiplier *= 2.0
            "ほのおのたてがみ" -> if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 1.5
            "りゅうのあぎと" -> if (effectiveMoveTypeId == TYPE_DRAGON) multiplier *= 1.5
            "トランジスタ" -> if (effectiveMoveTypeId == TYPE_ELECTRIC) multiplier *= 1.3
            "フェアリーオーラ" -> if (effectiveMoveTypeId == TYPE_FAIRY) multiplier *= 1.3
            "どくぼうそう" -> if (isPhysical && isPoisoned) multiplier *= 2.0
            "こんじょう" -> if (isPhysical && (attacker.participant.effectivelyBurned || !attacker.participant.statusCondition.isNullOrBlank())) multiplier *= 1.5
            "もうか" -> if (effectiveMoveTypeId == TYPE_FIRE && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
            "げきりゅう" -> if (effectiveMoveTypeId == TYPE_WATER && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
            "しんりょく" -> if (effectiveMoveTypeId == TYPE_GRASS && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
            "むしのしらせ" -> if (effectiveMoveTypeId == TYPE_BUG && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
        }

        // 防御側特性の軽減補正
        if (!ignoresDefAbility) {
            when (defAbility) {
                "マルチスケイル", "ファントムガード" -> if (defender.currentHp == defender.maxHp) multiplier *= 0.5
                "あついしぼう" -> if (effectiveMoveTypeId == TYPE_FIRE || effectiveMoveTypeId == TYPE_ICE) multiplier *= 0.5
                "ハードロック", "フィルター" -> if (effectiveness > 1.0) multiplier *= 0.75
                "きよめのしお" -> if (effectiveMoveTypeId == TYPE_GHOST) multiplier *= 0.5
                "すいほう" -> if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 0.5
                "たいねつ" -> if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 0.5
                "はどうのぼうご" -> if (isPhysical) multiplier *= 0.5
                "ファーコート" -> if (isPhysical) multiplier *= 0.5
                "もふもふ" -> {
                    if (isPhysical) multiplier *= 0.5
                    if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 2.0
                }
                "かんそうはだ" -> if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 1.25
            }
        }

        // こんじょう・からげんきはやけどの物理半減を無視
        val isBurnedPhysical = isPhysical &&
                attacker.participant.effectivelyBurned &&
                atkAbility != "こんじょう" &&
                !move.effectCode.contains("IGNORE_BURN_HALVE:1")

        return DamageCalculator.calculate(
            level = attacker.participant.level,
            power = basePower,
            attackStat = attackStat,
            defenseStat = defenseStat,
            targetMaxHp = defender.maxHp,
            attackRank = attackRank,
            defenseRank = defenseRank,
            isCritical = guaranteedCrit,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = isBurnedPhysical,
            otherMultiplier = multiplier,
        )
    }

    /**
     * 威力変動技・条件倍率技・連続技の実効威力を算出する（SV準拠）。
     */
    private fun computeDynamicPower(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        move: MoveEntity,
        field: BattleFieldState,
        attackerTeam: TeamState?,
        defenderTeam: TeamState?,
    ): Int {
        val code = move.effectCode
        var power = move.power ?: 0
        val atkAbility = attacker.participant.abilityName.orEmpty()
        val atkItem = attacker.participant.itemName.orEmpty()
        val defItem = defender.participant.itemName.orEmpty()

        when {
            code.contains("POWER_SCALE_SPEED_SLOWER") -> {
                val myS = attacker.computeEffectiveSpeed(field, attackerTeam).coerceAtLeast(1)
                val oppS = defender.computeEffectiveSpeed(field, defenderTeam).coerceAtLeast(1)
                power = (floor(25.0 * oppS / myS).toInt() + 1).coerceIn(1, 150)
            }
            code.contains("POWER_SCALE_SPEED_FASTER") -> {
                val myS = attacker.computeEffectiveSpeed(field, attackerTeam).coerceAtLeast(1)
                val oppS = defender.computeEffectiveSpeed(field, defenderTeam).coerceAtLeast(1)
                val ratio = myS.toDouble() / oppS.toDouble()
                power = when {
                    ratio >= 4.0 -> 150
                    ratio >= 3.0 -> 120
                    ratio >= 2.0 -> 80
                    ratio >= 1.0 -> 60
                    else -> 40
                }
            }
            code.contains("POWER_SCALE_SELF_HP_LOW") -> {
                val pct = (attacker.currentHp * 48) / attacker.maxHp.coerceAtLeast(1)
                power = when {
                    pct <= 1 -> 200
                    pct <= 4 -> 150
                    pct <= 9 -> 100
                    pct <= 16 -> 80
                    pct <= 32 -> 40
                    else -> 20
                }
            }
            code.contains("POWER_SCALE_SELF_HP_HIGH") -> {
                power = floor(150.0 * attacker.currentHp / attacker.maxHp.coerceAtLeast(1)).toInt().coerceIn(1, 150)
            }
            code.contains("POWER_SCALE_TARGET_HP:120") -> {
                power = floor(120.0 * defender.currentHp / defender.maxHp.coerceAtLeast(1)).toInt().coerceIn(1, 120)
            }
            code.contains("POWER_SCALE_TARGET_HP:100") -> {
                power = floor(100.0 * defender.currentHp / defender.maxHp.coerceAtLeast(1)).toInt().coerceIn(1, 100)
            }
            code.contains("POWER_SCALE_STAT_UP:20") -> {
                val p = attacker.participant
                val totalUp = listOf(p.attackRank, p.defenseRank, p.spAttackRank, p.spDefenseRank, p.speedRank)
                    .filter { it > 0 }
                    .sum()
                power = (20 + 20 * totalUp).coerceAtMost(860)
            }
            code.contains("POWER_SCALE_WEIGHT_TARGET") -> {
                val w = effectiveWeightKg(defender)
                power = when {
                    w >= 200.0 -> 120
                    w >= 100.0 -> 100
                    w >= 50.0 -> 80
                    w >= 25.0 -> 60
                    w >= 10.0 -> 40
                    else -> 20
                }
            }
            code.contains("POWER_SCALE_WEIGHT_RATIO") -> {
                val myW = effectiveWeightKg(attacker)
                val oppW = effectiveWeightKg(defender).coerceAtLeast(0.1)
                val ratio = myW / oppW
                power = when {
                    ratio >= 5.0 -> 120
                    ratio >= 4.0 -> 100
                    ratio >= 3.0 -> 80
                    ratio >= 2.0 -> 60
                    else -> 40
                }
            }
            code.contains("POWER_SCALE_FAINTED:50") -> {
                val faintedCount = attackerTeam?.team?.count { it.isFainted } ?: 0
                power = (50 + 50 * faintedCount).coerceAtMost(300)
            }
            code.contains("MULTI_HIT_TRIPLE_AXEL") -> {
                power = 120
            }
            code.contains("MULTI_HIT:2-5") -> {
                val hits = if (atkAbility == "スキルリンク") 5.0 else 3.1
                power = (power * hits).roundToInt()
            }
            code.contains("MULTI_HIT:2") -> {
                power *= 2
            }
        }

        // 条件付き威力倍率
        if (move.moveName == "はたきおとす" && defItem.isNotBlank() && !defItem.contains("ナイト")) {
            power = (power * 1.5).roundToInt()
        }
        if (code.contains("POWER_MULT_IF_NO_ITEM:2.0") && atkItem.isBlank()) {
            power *= 2
        }
        if (code.contains("POWER_MULT_IF_SELF_STATUS:2.0") && !attacker.participant.statusCondition.isNullOrBlank()) {
            power *= 2
        }
        if (code.contains("POWER_MULT_IF_TARGET_STATUS:2.0") && !defender.participant.statusCondition.isNullOrBlank()) {
            power *= 2
        }
        if (code.contains("POWER_MULT_IF_TARGET_POISON:2.0")) {
            val poisoned = defender.participant.statusCondition == "どく" ||
                    defender.participant.statusCondition == "もうどく" ||
                    defender.hasStatus(STATUS_POISON) ||
                    defender.hasStatus(STATUS_BAD_POISON)
            if (poisoned) power *= 2
        }
        if (code.contains("POWER_MULT_IF_TARGET_TERRAIN:300022:2.0") &&
            field.terrain == BattleTerrain.ELECTRIC &&
            defender.isGroundedOn(field)
        ) {
            power *= 2
        }
        if ((move.moveName == "ソーラービーム" || move.moveName == "ソーラーブレード") &&
            atkAbility != "メガソーラー" &&
            (field.weather == BattleWeather.RAIN || field.weather == BattleWeather.SANDSTORM || field.weather == BattleWeather.SNOW)
        ) {
            power /= 2
        }
        if (code.contains("POWER_MULT_IF_TERRAIN:300024:1.5") &&
            field.terrain == BattleTerrain.PSYCHIC &&
            attacker.isGroundedOn(field)
        ) {
            power = (power * 1.5).roundToInt()
        }

        return power
    }

    private fun effectiveWeightKg(pokemon: BattlePokemonState): Double {
        var w = pokemon.participant.pokemon.weightKg.coerceAtLeast(0.1)
        when (pokemon.participant.abilityName) {
            "ヘヴィメタル" -> w *= 2.0
            "ライトメタル" -> w *= 0.5
        }
        return w
    }

    fun getTypeMultiplier(
        moveTypeId: Int,
        defenderType1Id: Int,
        defenderType2Id: Int?,
    ): Double {
        return typeChart.getMultiplier(moveTypeId, defenderType1Id, defenderType2Id)
    }

    private fun computeEffectiveness(
        moveTypeId: Int,
        moveName: String,
        atkAbility: String,
        defType1Id: Int,
        defType2Id: Int?,
    ): Double {
        val m1 = singleTypeEffectiveness(moveTypeId, moveName, atkAbility, defType1Id)
        val m2 = if (defType2Id != null && defType2Id != defType1Id) {
            singleTypeEffectiveness(moveTypeId, moveName, atkAbility, defType2Id)
        } else {
            1.0
        }
        return m1 * m2
    }

    private fun singleTypeEffectiveness(
        moveTypeId: Int,
        moveName: String,
        atkAbility: String,
        defTypeId: Int,
    ): Double {
        if (moveName == "フリーズドライ" && defTypeId == TYPE_WATER) return 2.0
        if (atkAbility == "きもったま" && defTypeId == TYPE_GHOST && (moveTypeId == TYPE_NORMAL || moveTypeId == TYPE_FIGHTING)) {
            return 1.0
        }
        return typeChart.getMultiplier(moveTypeId, defTypeId, null)
    }

    private fun isResistBerryTriggered(itemName: String, moveTypeId: Int, effectiveness: Double): Boolean {
        val berryType = RESIST_BERRIES[itemName] ?: return false
        if (berryType != moveTypeId) return false
        return if (itemName == "ホズのみ") effectiveness > 0.0 else effectiveness > 1.0
    }

    private fun applySwitches(
        outcome: TurnOutcome,
        playerAction: BattleAction?,
        opponentAction: BattleAction?,
    ): TurnOutcome {
        var nextState = outcome.state
        val logs = outcome.log.toMutableList()

        if (playerAction is BattleAction.SwitchTo) {
            nextState = nextState.updateTeam(BattleSide.PLAYER) { it.switchTo(playerAction.targetIndex) }
            logs.add("自分: ${playerAction.targetName}に交代")
            nextState = applyEntryEffects(nextState, BattleSide.PLAYER, logs)
        }
        if (opponentAction is BattleAction.SwitchTo) {
            nextState = nextState.updateTeam(BattleSide.OPPONENT) { it.switchTo(opponentAction.targetIndex) }
            logs.add("相手: ${opponentAction.targetName}に交代")
            nextState = applyEntryEffects(nextState, BattleSide.OPPONENT, logs)
        }
        return outcome.copy(state = nextState, log = logs)
    }

    private fun applyEntryEffects(
        state: BattleState,
        incomingSide: BattleSide,
        logs: MutableList<String>,
    ): BattleState {
        var next = state
        val team = next.getTeam(incomingSide)
        val incoming = team.active
        if (incoming.isFainted) next = applyImposterTransform(next, incomingSide, logs)
        return next

        val hasBoots = incoming.participant.itemName.orEmpty().contains("ブーツ")
        val ignoresDamageHazards = hasBoots || incoming.participant.abilityName == "マジックガード"
        val isGrounded = incoming.isGroundedOn(next.field)
        val types = setOfNotNull(incoming.participant.pokemon.type1Id, incoming.participant.pokemon.type2Id)

        // 1. ステルスロック
        if (team.hasStealthRock && !ignoresDamageHazards) {
            val eff = typeChart.getMultiplier(
                moveTypeId = TYPE_ROCK,
                defenderType1Id = incoming.participant.pokemon.type1Id,
                defenderType2Id = incoming.participant.pokemon.type2Id,
            )
            val srDamage = floor(incoming.maxHp * eff / 8.0).toInt().coerceAtLeast(1)
            next = next.updateTeam(incomingSide) { t -> t.updateActive { it.takeDamage(srDamage) } }
            logs.add("ステルスロック: ${incoming.displayName}に${srDamage}ダメージ")
        }

        // 2. まきびし（接地ポケモン対象：1層 1/8、2層 1/6、3層 1/4）
        if (team.spikesLayers > 0 && isGrounded && !ignoresDamageHazards && !next.getTeam(incomingSide).active.isFainted) {
            val divisor = when (team.spikesLayers) {
                1 -> 8
                2 -> 6
                else -> 4
            }
            val spikeDmg = (incoming.maxHp / divisor).coerceAtLeast(1)
            next = next.updateTeam(incomingSide) { t -> t.updateActive { it.takeDamage(spikeDmg) } }
            logs.add("まきびし: ${incoming.displayName}に${spikeDmg}ダメージ")
        }

        // 3. どくびし（接地どくタイプは回収、それ以外の接地ポケモンは毒／猛毒）
        if (team.toxicSpikesLayers > 0 && isGrounded && !next.getTeam(incomingSide).active.isFainted) {
            if (TYPE_POISON in types) {
                next = next.updateTeam(incomingSide) { it.copy(toxicSpikesLayers = 0) }
                logs.add("どくびし: ${incoming.displayName}が回収")
            } else if (!hasBoots) {
                val statusId = if (team.toxicSpikesLayers >= 2) STATUS_BAD_POISON else STATUS_POISON
                next = applyStatusById(next, incomingSide, statusId)
            }
        }

        return applySwitchInAbility(next, incomingSide)
    }

    private fun applyImposterTransform(
        state: BattleState,
        incomingSide: BattleSide,
        logs: MutableList<String>,
    ): BattleState {
        val incoming = state.getTeam(incomingSide).active
        val isImposter = incoming.participant.abilityName == "かわりもの" ||
            (incoming.participant.pokemon.pokemonId == 100132 && incoming.participant.abilityName != "じゅうなん")
        if (!isImposter || incoming.isFainted) return state

        val oppSide = if (incomingSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
        val target = state.getTeam(oppSide).active
        if (target.isFainted || target.substituteHp > 0 || target.participant.pokemon.pokemonId == 100132) return state

        val tp = target.participant.pokemon
        val copiedPokemon = incoming.participant.pokemon.copy(
            type1Id = tp.type1Id,
            type2Id = tp.type2Id,
            baseAtk = tp.baseAtk,
            baseDef = tp.baseDef,
            baseSpa = tp.baseSpa,
            baseSpd = tp.baseSpd,
            baseSpe = tp.baseSpe,
        )
        val copiedEv = target.participant.ev.copy(hp = incoming.participant.ev.hp)
        val sideLabel = if (incomingSide == BattleSide.PLAYER) "自分" else "相手"
        logs.add("$sideLabel: かわりもの発動（${target.displayName}に変身）")
        return state.updateTeam(incomingSide) { team ->
            team.updateActive { self ->
                self.copy(
                    participant = self.participant.copy(
                        pokemon = copiedPokemon,
                        ev = copiedEv,
                        nature = target.participant.nature,
                        abilityName = target.participant.abilityName ?: self.participant.abilityName,
                        attackRank = target.participant.attackRank,
                        defenseRank = target.participant.defenseRank,
                        spAttackRank = target.participant.spAttackRank,
                        spDefenseRank = target.participant.spDefenseRank,
                        speedRank = target.participant.speedRank,
                    ),
                    moves = if (target.moves.isNotEmpty()) target.moves else self.moves,
                )
            }
        }
    }

    private fun applySwitchInAbility(
        state: BattleState,
        incomingSide: BattleSide,
    ): BattleState {
        var next = state
        val updatedIncoming = next.getTeam(incomingSide).active
        if (updatedIncoming.isFainted) return next

        val oppSide = if (incomingSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
        val incomingItem = updatedIncoming.participant.itemName.orEmpty()
        when (updatedIncoming.participant.abilityName) {
            "いかく" -> {
                val oppAbility = next.getTeam(oppSide).active.participant.abilityName.orEmpty()
                if (oppAbility != "クリアボディ" && oppAbility != "しろいけむり" && oppAbility != "せいしんりょく" && oppAbility != "きもったま" && oppAbility != "どんかん" && oppAbility != "マイペース") {
                    next = next.updateTeam(oppSide) { t ->
                        t.updateActive { p ->
                            val delta = if (oppAbility == "ばんけん") 1 else -1
                            p.copy(participant = p.participant.withRankDelta(attack = delta))
                        }
                    }
                }
            }
            "とくじょう" -> {
                next = next.updateTeam(incomingSide) { t ->
                    t.updateActive { p -> p.copy(participant = p.participant.withRankDelta(spAttack = 1)) }
                }
            }
            "ひでり" -> {
                val turns = if (incomingItem.contains("あついいわ")) 8 else 5
                if (next.field.weather != BattleWeather.SUN || next.field.weatherTurns <= 0) next = next.copy(field = next.field.copy(weather = BattleWeather.SUN, weatherTurns = turns))
            }
            "あめふらし" -> {
                val turns = if (incomingItem.contains("しめったいわ")) 8 else 5
                if (next.field.weather != BattleWeather.RAIN || next.field.weatherTurns <= 0) next = next.copy(field = next.field.copy(weather = BattleWeather.RAIN, weatherTurns = turns))
            }
            "すなおこし" -> {
                val turns = if (incomingItem.contains("さらさらいわ")) 8 else 5
                if (next.field.weather != BattleWeather.SANDSTORM || next.field.weatherTurns <= 0) next = next.copy(field = next.field.copy(weather = BattleWeather.SANDSTORM, weatherTurns = turns))
            }
            "ゆきふらし" -> {
                val turns = if (incomingItem.contains("つめたいいわ")) 8 else 5
                if (next.field.weather != BattleWeather.SNOW || next.field.weatherTurns <= 0) next = next.copy(field = next.field.copy(weather = BattleWeather.SNOW, weatherTurns = turns))
            }
            "エレキメイカー" -> {
                val turns = if (incomingItem.contains("グランドコート")) 8 else 5
                if (next.field.terrain != BattleTerrain.ELECTRIC || next.field.terrainTurns <= 0) next = next.copy(field = next.field.copy(terrain = BattleTerrain.ELECTRIC, terrainTurns = turns))
            }
            "グラスメイカー" -> {
                val turns = if (incomingItem.contains("グランドコート")) 8 else 5
                if (next.field.terrain != BattleTerrain.GRASSY || next.field.terrainTurns <= 0) next = next.copy(field = next.field.copy(terrain = BattleTerrain.GRASSY, terrainTurns = turns))
            }
            "サイコメイカー" -> {
                val turns = if (incomingItem.contains("グランドコート")) 8 else 5
                if (next.field.terrain != BattleTerrain.PSYCHIC || next.field.terrainTurns <= 0) {
                    next = next.copy(field = next.field.copy(terrain = BattleTerrain.PSYCHIC, terrainTurns = turns))
                }
            }
            "ミストメイカー" -> {
                val turns = if (incomingItem.contains("グランドコート")) 8 else 5
                if (next.field.terrain != BattleTerrain.MISTY || next.field.terrainTurns <= 0) {
                    next = next.copy(field = next.field.copy(terrain = BattleTerrain.MISTY, terrainTurns = turns))
                }
            }
            "バリアフリー" -> {
                next = next.copy(
                    player = next.player.copy(reflectTurns = 0, lightScreenTurns = 0, auroraVeilTurns = 0),
                    opponent = next.opponent.copy(reflectTurns = 0, lightScreenTurns = 0, auroraVeilTurns = 0),
                )
            }
        }
        return next
    }

    private fun performPivotSwitch(
        state: BattleState,
        switchingSide: BattleSide,
        passRanks: Boolean,
        logs: MutableList<String>,
    ): BattleState {
        val team = state.getTeam(switchingSide)
        val oppSide = if (switchingSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
        val oppActive = state.getTeam(oppSide).active
        val currentActive = team.active

        val benchCandidates = team.team.indices.filter { idx ->
            idx != team.activeIndex && !team.team[idx].isFainted
        }
        if (benchCandidates.isEmpty()) return state

        val bestBenchIdx = benchCandidates.maxByOrNull { idx ->
            val cand = team.team[idx]
            val oppMaxPct = oppActive.moves.maxOfOrNull { m ->
                val d = calculateDamage(oppActive, cand, m, field = state.field, defenderTeam = team)
                (d.rolls[d.rolls.size / 2].toDouble() / cand.maxHp.coerceAtLeast(1))
            } ?: 0.3
            val batonSynergy = if (passRanks) {
                val src = currentActive.participant
                val stats = cand.participant.actualStats
                var syn = 0.0
                if (src.attackRank > 0) syn += (stats.attack / 200.0) * 0.25 * src.attackRank
                if (src.spAttackRank > 0) syn += (stats.spAttack / 200.0) * 0.25 * src.spAttackRank
                if (src.speedRank > 0) syn += (maxOf(stats.attack, stats.spAttack) / 200.0) * 0.22 * src.speedRank
                if (src.defenseRank > 0 || src.spDefenseRank > 0) syn += 0.15
                syn.coerceAtMost(0.9)
            } else 0.0
            cand.hpRatio - oppMaxPct * (if (passRanks) 0.65 else 1.0) + batonSynergy
        } ?: benchCandidates.first()

        var next = state.updateTeam(switchingSide) { it.switchTo(bestBenchIdx) }
        if (passRanks) {
            val src = currentActive.participant
            val subHp = currentActive.substituteHp
            next = next.updateTeam(switchingSide) { t ->
                t.updateActive { incoming ->
                    incoming.copy(
                        participant = incoming.participant.copy(
                            attackRank = src.attackRank,
                            defenseRank = src.defenseRank,
                            spAttackRank = src.spAttackRank,
                            spDefenseRank = src.spDefenseRank,
                            speedRank = src.speedRank,
                        ),
                        substituteHp = subHp,
                    )
                }
            }
        }
        val sideLabel = if (switchingSide == BattleSide.PLAYER) "自分" else "相手"
        logs.add("$sideLabel: 交代技で${next.getTeam(switchingSide).active.displayName}へ交代")
        return applyEntryEffects(next, switchingSide, logs)
    }

    private fun determineMoveOrder(
        state: BattleState,
        playerMove: BattleAction.UseMove,
        opponentMove: BattleAction.UseMove,
    ): List<Pair<List<Pair<BattleSide, BattleAction.UseMove>>, Double>> {
        val pPrio = effectivePriority(state.player.active, playerMove.move)
        val oPrio = effectivePriority(state.opponent.active, opponentMove.move)
        if (pPrio != oPrio) {
            return if (pPrio > oPrio) {
                listOf(listOf(BattleSide.PLAYER to playerMove, BattleSide.OPPONENT to opponentMove) to 1.0)
            } else {
                listOf(listOf(BattleSide.OPPONENT to opponentMove, BattleSide.PLAYER to playerMove) to 1.0)
            }
        }

        val pSpeed = state.player.active.computeEffectiveSpeed(state.field, state.player)
        val oSpeed = state.opponent.active.computeEffectiveSpeed(state.field, state.opponent)
        val trickRoom = state.field.trickRoomTurns > 0

        val playerFirst = if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed
        val opponentFirst = if (trickRoom) oSpeed < pSpeed else oSpeed > pSpeed

        return when {
            playerFirst -> listOf(
                listOf(BattleSide.PLAYER to playerMove, BattleSide.OPPONENT to opponentMove) to 1.0,
            )
            opponentFirst -> listOf(
                listOf(BattleSide.OPPONENT to opponentMove, BattleSide.PLAYER to playerMove) to 1.0,
            )
            else -> listOf(
                listOf(BattleSide.PLAYER to playerMove, BattleSide.OPPONENT to opponentMove) to 0.5,
                listOf(BattleSide.OPPONENT to opponentMove, BattleSide.PLAYER to playerMove) to 0.5,
            )
        }
    }

    fun effectivePriority(attacker: BattlePokemonState, move: MoveEntity): Int {
        var prio = move.priority
        val ability = attacker.participant.abilityName.orEmpty()
        val isStatus = (move.power ?: 0) <= 0 || move.category.trim().lowercase() in setOf("変化", "status")
        if (ability == "いたずらごころ" && isStatus) prio += 1
        if (ability == "はやてのつばさ" && attacker.currentHp == attacker.maxHp && move.typeId == TYPE_FLYING) prio += 1
        return prio
    }

    private fun applyMoveAction(
        outcome: TurnOutcome,
        attackerSide: BattleSide,
        action: BattleAction.UseMove,
        protectedSides: Set<BattleSide>,
        useFivePointRolls: Boolean,
    ): List<TurnOutcome> {
        val defenderSide = if (attackerSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
        val attacker = outcome.state.getTeam(attackerSide).active
        val defender = outcome.state.getTeam(defenderSide).active

        if (attacker.isFainted || defender.isFainted) {
            return listOf(outcome)
        }

        val atkItem = attacker.participant.itemName.orEmpty()
        val isChoiceItem = atkItem.contains("こだわり")

        var stateWithRevealed = outcome.state.updateTeam(attackerSide) { team ->
            team.updateActive { p ->
                val revealed = p.markMoveRevealed(action.move.moveId)
                    .copy(lastUsedMoveId = action.move.moveId)
                if (isChoiceItem && revealed.lockedMoveId == null) {
                    revealed.copy(lockedMoveId = action.move.moveId)
                } else {
                    revealed
                }
            }
        }

        val sideLabel = if (attackerSide == BattleSide.PLAYER) "自分" else "相手"
        val moveName = action.move.moveName

        if (moveName in PROTECT_MOVES) {
            return listOf(
                TurnOutcome(
                    state = stateWithRevealed,
                    probability = outcome.probability,
                    log = outcome.log + "$sideLabel: ${attacker.displayName}の$moveName",
                ),
            )
        }

        val atkAbilityEarly = attacker.participant.abilityName.orEmpty()
        val isSolarChargeMove = moveName == "ソーラービーム" || moveName == "ソーラーブレード"
        if (isSolarChargeMove) {
            val isChargingNow = attacker.chargingMoveId == action.move.moveId
            val weather = stateWithRevealed.field.weather
            val skipByWeatherOrAbility = weather == BattleWeather.SUN || atkAbilityEarly == "メガソーラー"
            val skipByHerb = !isChargingNow && !skipByWeatherOrAbility && atkItem.contains("パワフルハーブ")
            if (isChargingNow) {
                stateWithRevealed = stateWithRevealed.updateTeam(attackerSide) { t ->
                    t.updateActive { it.copy(chargingMoveId = null) }
                }
            } else if (skipByHerb) {
                stateWithRevealed = stateWithRevealed.updateTeam(attackerSide) { t ->
                    t.updateActive { it.copy(participant = it.participant.copy(itemName = null)) }
                }
            } else if (!skipByWeatherOrAbility) {
                val chargedState = stateWithRevealed.updateTeam(attackerSide) { t ->
                    t.updateActive { it.copy(chargingMoveId = action.move.moveId) }
                }
                return listOf(
                    TurnOutcome(
                        state = chargedState,
                        probability = outcome.probability,
                        log = outcome.log + "$sideLabel: ${attacker.displayName}の$moveName(ため)",
                    ),
                )
            }
        }

        val accuracy = action.move.accuracy ?: 100
        val hitProb = (accuracy.coerceIn(1, 100)) / 100.0
        val missProb = 1.0 - hitProb

        val categoryNorm = action.move.category.trim().lowercase()
        val isStatusMove = moveName != "メタルバースト" &&
                (((action.move.power ?: 0) <= 0 && !action.move.effectCode.contains("POWER_SCALE")) ||
                        categoryNorm == "変化" || categoryNorm == "status")
        val isPhysical = categoryNorm == "物理" || categoryNorm == "physical"

        val atkAbility = attacker.participant.abilityName.orEmpty()
        val piercesProtectQuarter = !isStatusMove &&
                isPhysical &&
                (atkAbility == "ふかしのこぶし" || atkAbility == "かんつうドリル")

        val blockedByProtect = defenderSide in protectedSides &&
                !piercesProtectQuarter &&
                (!isStatusMove || moveName in TARGETED_STATUS_MOVES)
        if (blockedByProtect) {
            return listOf(
                TurnOutcome(
                    state = stateWithRevealed,
                    probability = outcome.probability,
                    log = outcome.log + "$sideLabel: ${attacker.displayName}の$moveName → まもられた",
                ),
            )
        }

        if (moveName == "メタルバースト") {
            val taken = attacker.lastDamageTakenThisTurn
            if (taken <= 0) {
                return listOf(
                    TurnOutcome(
                        state = stateWithRevealed,
                        probability = outcome.probability,
                        log = outcome.log + "$sideLabel: ${attacker.displayName}のメタルバースト → 失敗",
                    ),
                )
            }
            val reflectDmg = (taken * 1.5).toInt().coerceAtLeast(1)
            val hitOutcome = applySingleDamageRoll(
                baseState = stateWithRevealed,
                baseProb = outcome.probability * hitProb,
                baseLog = outcome.log,
                attackerSide = attackerSide,
                defenderSide = defenderSide,
                attacker = attacker,
                defender = defender,
                action = action,
                isPhysical = true,
                rawDamage = reflectDmg,
                effectiveness = 1.0,
                sideLabel = sideLabel,
            )
            if (missProb <= 0.0) return listOf(hitOutcome)
            return listOf(
                hitOutcome,
                TurnOutcome(
                    state = stateWithRevealed,
                    probability = outcome.probability * missProb,
                    log = outcome.log + "$sideLabel: ${attacker.displayName}のメタルバースト → 外れ",
                ),
            )
        }

        if (isStatusMove) {
            val statusLogs = outcome.log.toMutableList()
            statusLogs.add("$sideLabel: ${attacker.displayName}の$moveName")
            val hitState = applyStatusMoveEffect(stateWithRevealed, attackerSide, defenderSide, action.move, statusLogs)
            val hitOutcome = TurnOutcome(
                state = hitState,
                probability = outcome.probability * hitProb,
                log = statusLogs,
            )
            if (missProb <= 0.0) return listOf(hitOutcome)
            val missOutcome = TurnOutcome(
                state = stateWithRevealed,
                probability = outcome.probability * missProb,
                log = outcome.log + "$sideLabel: ${attacker.displayName}の$moveName → 外れ",
            )
            return listOf(hitOutcome, missOutcome)
        }

        val attackerTeam = stateWithRevealed.getTeam(attackerSide)
        val defenderTeam = stateWithRevealed.getTeam(defenderSide)
        val protectMult = if (defenderSide in protectedSides && piercesProtectQuarter) 0.25 else 1.0
        val damageResult = calculateDamage(
            attacker = attacker,
            defender = defender,
            move = action.move,
            otherMultiplier = protectMult,
            field = stateWithRevealed.field,
            defenderTeam = defenderTeam,
            attackerTeam = attackerTeam,
        )

        val eff = computeEffectiveness(
            moveTypeId = action.move.typeId,
            moveName = action.move.moveName,
            atkAbility = atkAbility,
            defType1Id = defender.participant.pokemon.type1Id,
            defType2Id = defender.participant.pokemon.type2Id,
        )

        val rollSamples: List<Pair<Int, Double>> = sampleDamageRolls(
            rolls = damageResult.rolls,
            defender = defender,
            useFivePointRolls = useFivePointRolls,
        )

        val outcomes = mutableListOf<TurnOutcome>()
        for ((rawDamage, rollWeight) in rollSamples) {
            val hitOutcome = applySingleDamageRoll(
                baseState = stateWithRevealed,
                baseProb = outcome.probability * hitProb * rollWeight,
                baseLog = outcome.log,
                attackerSide = attackerSide,
                defenderSide = defenderSide,
                attacker = attacker,
                defender = defender,
                action = action,
                isPhysical = isPhysical,
                rawDamage = rawDamage,
                effectiveness = eff,
                sideLabel = sideLabel,
            )
            outcomes.add(hitOutcome)
        }

        if (missProb > 0.0) {
            outcomes.add(
                TurnOutcome(
                    state = stateWithRevealed,
                    probability = outcome.probability * missProb,
                    log = outcome.log + "$sideLabel: ${attacker.displayName}の$moveName → 外れ",
                ),
            )
        }
        return outcomes
    }

    private fun sampleDamageRolls(
        rolls: List<Int>,
        defender: BattlePokemonState,
        useFivePointRolls: Boolean,
    ): List<Pair<Int, Double>> {
        if (rolls.isEmpty()) return listOf(0 to 1.0)
        if (!useFivePointRolls || rolls.size < 16) {
            // 2手目以降・複数仮説時は厳密な中央値 0.925（idx 7.5）を使用
            val mid = if (rolls.size >= 16) (rolls[7] + rolls[8] + 1) / 2 else rolls[rolls.size / 2]
            return listOf(mid.coerceAtMost(defender.currentHp) to 1.0)
        }

        // 等間隔5段階: 0.85 (0.0), 0.8875 (3.75), 0.925 (7.5), 0.9625 (11.25), 1.00 (15.0)
        val fivePoints = intArrayOf(
            rolls[0],
            (rolls[3] + rolls[4] * 3 + 2) / 4,
            (rolls[7] + rolls[8] + 1) / 2,
            (rolls[11] * 3 + rolls[12] + 2) / 4,
            rolls[15],
        )
        val grouped = LinkedHashMap<Int, Double>()
        for (raw in fivePoints) {
            val dmg = raw.coerceAtMost(defender.currentHp)
            grouped[dmg] = (grouped[dmg] ?: 0.0) + 0.2
        }
        return grouped.entries.map { it.key to it.value }
    }

    private fun applySingleDamageRoll(
        baseState: BattleState,
        baseProb: Double,
        baseLog: List<String>,
        attackerSide: BattleSide,
        defenderSide: BattleSide,
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        action: BattleAction.UseMove,
        isPhysical: Boolean,
        rawDamage: Int,
        effectiveness: Double,
        sideLabel: String,
    ): TurnOutcome {
        val atkAbility = attacker.participant.abilityName.orEmpty()
        val defAbility = defender.participant.abilityName.orEmpty()
        val atkItem = attacker.participant.itemName.orEmpty()
        val defItem = defender.participant.itemName.orEmpty()
        val moveName = action.move.moveName
        val ignoresDefAbility = atkAbility == "かたやぶり"

        // みがわり肩代わり判定（すりぬけは貫通）
        val hitSubstitute = defender.hasSubstitute && rawDamage > 0 && atkAbility != "すりぬけ"
        if (hitSubstitute) {
            val nextSubHp = (defender.substituteHp - rawDamage).coerceAtLeast(0)
            var hitState = baseState.updateTeam(defenderSide) { team ->
                team.updateActive { def -> def.copy(substituteHp = nextSubHp) }
            }
            if (atkItem.contains("いのちのたま") && atkAbility != "マジックガード" && atkAbility != "ちからずく") {
                val recoil = (attacker.maxHp / 10).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(recoil) } }
            }
            val hitLogs = baseLog.toMutableList()
            hitLogs.add(
                if (nextSubHp == 0) "$sideLabel: ${attacker.displayName}の$moveName → みがわり破壊"
                else "$sideLabel: ${attacker.displayName}の$moveName → みがわりが受けた",
            )
            if (moveName == "こうそくスピン") {
                hitState = hitState.updateTeam(attackerSide) {
                    it.copy(hasStealthRock = false, spikesLayers = 0, toxicSpikesLayers = 0)
                }
            }
            if (moveName in ATTACK_PIVOT_MOVES && !hitState.getTeam(attackerSide).active.isFainted) {
                hitState = performPivotSwitch(hitState, attackerSide, passRanks = false, logs = hitLogs)
            }
            return TurnOutcome(state = hitState, probability = baseProb, log = hitLogs)
        }

        var appliedDamage = rawDamage
        var brokeDisguise = false
        if (defAbility == "ばけのかわ" && !defender.disguiseBroken && !ignoresDefAbility && appliedDamage > 0) {
            appliedDamage = (defender.maxHp / 8).coerceAtLeast(1)
            brokeDisguise = true
        }

        val hasFocusSash = defItem.contains("タスキ")
        val hasSturdy = defAbility == "がんじょう" && !ignoresDefAbility
        var sashConsumed = false
        if (!brokeDisguise && defender.currentHp == defender.maxHp && appliedDamage >= defender.currentHp && (hasFocusSash || hasSturdy)) {
            appliedDamage = (defender.currentHp - 1).coerceAtLeast(0)
            if (hasFocusSash) sashConsumed = true
        }

        val resistBerryUsed = appliedDamage > 0 && isResistBerryTriggered(defItem, action.move.typeId, effectiveness)

        var hitState = baseState.updateTeam(defenderSide) { team ->
            team.updateActive { def ->
                var updated = def.takeDamage(appliedDamage)
                if (appliedDamage > 0 && !brokeDisguise) {
                    updated = updated.copy(
                        lastDamageTakenThisTurn = appliedDamage,
                        lastDamageTakenWasPhysical = isPhysical,
                    )
                }
                if (brokeDisguise) {
                    updated = updated.copy(disguiseBroken = true)
                }
                if (sashConsumed || resistBerryUsed || (appliedDamage > 0 && defItem == "ふうせん")) {
                    updated = updated.copy(participant = updated.participant.copy(itemName = null))
                }
                if (moveName == "はたきおとす" &&
                    appliedDamage > 0 &&
                    !updated.participant.itemName.orEmpty().contains("ナイト")
                ) {
                    updated = updated.copy(participant = updated.participant.copy(itemName = null))
                }
                // 被弾後の消費アイテム（じゃくてんほけん・オボンのみ）
                if (!updated.isFainted && appliedDamage > 0) {
                    val curItem = updated.participant.itemName.orEmpty()
                    if (curItem == "じゃくてんほけん" && effectiveness > 1.0) {
                        updated = updated.copy(
                            participant = updated.participant
                                .withRankDelta(attack = 2, spAttack = 2)
                                .copy(itemName = null),
                        )
                    }
                    if (updated.participant.itemName == "オボンのみ" && updated.currentHp * 2 <= updated.maxHp) {
                        updated = updated
                            .heal((updated.maxHp / 4).coerceAtLeast(1))
                            .copy(participant = updated.participant.copy(itemName = null))
                    }
                }
                if (appliedDamage > 0 && defAbility == "でんきにかえる" && !updated.isFainted) {
                    updated = updated.applyActiveStatus(resolveStatusEntity(STATUS_ELECTRIC_BOOST))
                }
                updated
            }
        }

        // ノーマルジュエル消費
        if (appliedDamage > 0 && atkItem == "ノーマルジュエル" && action.move.typeId == TYPE_NORMAL) {
            hitState = hitState.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.copy(itemName = null)) }
            }
        }

        if (action.move.typeId == TYPE_ELECTRIC && attacker.hasStatus(STATUS_ELECTRIC_BOOST)) {
            hitState = hitState.updateTeam(attackerSide) { t ->
                t.updateActive { it.removeActiveStatus(STATUS_ELECTRIC_BOOST) }
            }
        }

        if (appliedDamage > 0) {
            if (moveName == "こうそくスピン") {
                hitState = hitState.updateTeam(attackerSide) {
                    it.copy(hasStealthRock = false, spikesLayers = 0, toxicSpikesLayers = 0)
                }
            }
            if (atkItem.contains("いのちのたま") && atkAbility != "マジックガード" && atkAbility != "ちからずく") {
                val recoil = (attacker.maxHp / 10).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(recoil) } }
            }
            if (isPhysical && defItem.contains("ゴツゴツ")) {
                val chip = (attacker.maxHp / 6).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(chip) } }
            }
            if (isPhysical && defAbility == "さめはだ") {
                val chip = (attacker.maxHp / 8).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(chip) } }
            }
        }

        val hitLogs = baseLog.toMutableList()
        hitLogs.add("$sideLabel: ${attacker.displayName}の$moveName → ${appliedDamage}ダメージ")

        // 攻撃技の追加効果（おやこあいは追加効果確率2倍近似、実効確率50%以上のみ適用）
        if (appliedDamage > 0) {
            val chanceMult = if (atkAbility == "おやこあい") 2.0 else 1.0
            hitState = applyEffectCodeTokens(
                state = hitState,
                attackerSide = attackerSide,
                defenderSide = defenderSide,
                move = action.move,
                dealtDamage = appliedDamage,
                minChanceThreshold = 0.5,
                chanceMultiplier = chanceMult,
                logs = hitLogs,
            )
        }

        if (appliedDamage > 0 && moveName in ATTACK_PIVOT_MOVES && !hitState.getTeam(attackerSide).active.isFainted) {
            hitState = performPivotSwitch(
                state = hitState,
                switchingSide = attackerSide,
                passRanks = false,
                logs = hitLogs,
            )
        }

        return TurnOutcome(
            state = hitState,
            probability = baseProb,
            log = hitLogs,
        )
    }

    private fun applyStatusMoveEffect(
        state: BattleState,
        attackerSide: BattleSide,
        defenderSide: BattleSide,
        move: MoveEntity,
        logs: MutableList<String>,
    ): BattleState {
        val attacker = state.getTeam(attackerSide).active
        val defender = state.getTeam(defenderSide).active
        val atkAbility = attacker.participant.abilityName.orEmpty()
        val atkItem = attacker.participant.itemName.orEmpty()
        val screenTurns = if (atkItem.contains("ひかりのねんど")) 8 else 5

        // みがわり中への対象指定変化技をブロック（すりぬけ・ちょうはつ・アンコールは貫通）
        if (defender.hasSubstitute &&
            atkAbility != "すりぬけ" &&
            move.moveName in SUBSTITUTE_BLOCKED_STATUS_MOVES
        ) {
            logs.add("みがわりに防がれた")
            return state
        }

        val handledByName: BattleState? = when (move.moveName) {
            "ステルスロック" -> state.updateTeam(defenderSide) { it.copy(hasStealthRock = true) }
            "まきびし" -> state.updateTeam(defenderSide) { it.copy(spikesLayers = (it.spikesLayers + 1).coerceAtMost(3)) }
            "どくびし" -> state.updateTeam(defenderSide) { it.copy(toxicSpikesLayers = (it.toxicSpikesLayers + 1).coerceAtMost(2)) }
            "きりばらい" -> state
                .updateTeam(attackerSide) { it.copy(hasStealthRock = false, spikesLayers = 0, toxicSpikesLayers = 0) }
                .updateTeam(defenderSide) {
                    it.copy(
                        hasStealthRock = false,
                        spikesLayers = 0,
                        toxicSpikesLayers = 0,
                        reflectTurns = 0,
                        lightScreenTurns = 0,
                        auroraVeilTurns = 0,
                    )
                }
            "みがわり" -> {
                val cost = (attacker.maxHp / 4).coerceAtLeast(1)
                if (!attacker.hasSubstitute && attacker.currentHp > cost) {
                    state.updateTeam(attackerSide) { t ->
                        t.updateActive { self -> self.takeDamage(cost).copy(substituteHp = cost) }
                    }
                } else {
                    state
                }
            }
            "ちょうはつ" -> state.updateTeam(defenderSide) { t ->
                t.updateActive { target -> target.copy(tauntTurns = 3) }
            }
            "アンコール" -> {
                val lastId = defender.lastUsedMoveId
                if (lastId != null) {
                    state.updateTeam(defenderSide) { t ->
                        t.updateActive { target -> target.copy(encoreTurns = 3, encoreMoveId = lastId) }
                    }
                } else {
                    state
                }
            }
            "リフレクター" -> state.updateTeam(attackerSide) { it.copy(reflectTurns = screenTurns) }
            "ひかりのかべ" -> state.updateTeam(attackerSide) { it.copy(lightScreenTurns = screenTurns) }
            "オーロラベール" -> if (state.field.weather == BattleWeather.SNOW) {
                state.updateTeam(attackerSide) { it.copy(auroraVeilTurns = screenTurns) }
            } else {
                state
            }
            "おいかぜ" -> state.updateTeam(attackerSide) { it.copy(tailwindTurns = 4) }
            "トリックルーム" -> state.copy(
                field = state.field.copy(trickRoomTurns = if (state.field.trickRoomTurns > 0) 0 else 5),
            )
            "じゅうりょく" -> state.copy(field = state.field.copy(gravityTurns = 5))
            "にほんばれ" -> if (state.field.weather != BattleWeather.SUN || state.field.weatherTurns <= 0) state.copy(field = state.field.copy(weather = BattleWeather.SUN, weatherTurns = if (atkItem.contains("あついいわ")) 8 else 5)) else state
            "あまごい" -> if (state.field.weather != BattleWeather.RAIN || state.field.weatherTurns <= 0) state.copy(field = state.field.copy(weather = BattleWeather.RAIN, weatherTurns = if (atkItem.contains("しめったいわ")) 8 else 5)) else state
            "すなあらし" -> if (state.field.weather != BattleWeather.SANDSTORM || state.field.weatherTurns <= 0) state.copy(field = state.field.copy(weather = BattleWeather.SANDSTORM, weatherTurns = if (atkItem.contains("さらさらいわ")) 8 else 5)) else state
            "ゆきげしき" -> if (state.field.weather != BattleWeather.SNOW || state.field.weatherTurns <= 0) state.copy(field = state.field.copy(weather = BattleWeather.SNOW, weatherTurns = if (atkItem.contains("つめたいいわ")) 8 else 5)) else state
            "すてゼリフ" -> {
                val lowered = state.updateTeam(defenderSide) { t ->
                    t.updateActive { target ->
                        target.copy(participant = target.participant.withRankDelta(attack = -1, spAttack = -1))
                    }
                }
                performPivotSwitch(lowered, attackerSide, passRanks = false, logs = logs)
            }
            "バトンタッチ" -> performPivotSwitch(state, attackerSide, passRanks = true, logs = logs)
            "さむいギャグ" -> {
                val snowed = state.copy(field = state.field.copy(weather = BattleWeather.SNOW, weatherTurns = if (atkItem.contains("つめたいいわ")) 8 else 5))
                performPivotSwitch(snowed, attackerSide, passRanks = false, logs = logs)
            }
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし", "こうごうせい" -> {
                state.updateTeam(attackerSide) { t ->
                    t.updateActive { self -> self.heal((self.maxHp / 2).coerceAtLeast(1)) }
                }
            }
            else -> null
        }

        if (handledByName != null) return handledByName

        return applyEffectCodeTokens(
            state = state,
            attackerSide = attackerSide,
            defenderSide = defenderSide,
            move = move,
            dealtDamage = 0,
            minChanceThreshold = 0.0,
            chanceMultiplier = 1.0,
            logs = logs,
        )
    }

    private fun applyEffectCodeTokens(
        state: BattleState,
        attackerSide: BattleSide,
        defenderSide: BattleSide,
        move: MoveEntity,
        dealtDamage: Int,
        minChanceThreshold: Double,
        chanceMultiplier: Double = 1.0,
        logs: MutableList<String>,
    ): BattleState {
        val rawCode = move.effectCode.trim()
        if (rawCode.isEmpty() || rawCode == "NONE") return state

        var next = state
        val tokens = rawCode.split(";").map { it.trim() }.filter { it.isNotEmpty() }

        for (token in tokens) {
            val parts = token.split(":")
            when (parts[0]) {
                "SELF_STAT" -> {
                    val chance = ((parts.getOrNull(2)?.toDoubleOrNull() ?: 1.0) * chanceMultiplier).coerceAtMost(1.0)
                    if (chance >= minChanceThreshold) {
                        next = applyStatChanges(next, attackerSide, parts.getOrNull(1).orEmpty())
                    }
                }
                "TARGET_STAT" -> {
                    val chance = ((parts.getOrNull(2)?.toDoubleOrNull() ?: 1.0) * chanceMultiplier).coerceAtMost(1.0)
                    if (chance >= minChanceThreshold) {
                        next = applyStatChanges(next, defenderSide, parts.getOrNull(1).orEmpty())
                    }
                }
                "SELF_STATUS" -> {
                    val statusId = parts.getOrNull(1)?.toIntOrNull() ?: continue
                    val chance = ((parts.getOrNull(2)?.toDoubleOrNull() ?: 1.0) * chanceMultiplier).coerceAtMost(1.0)
                    val turns = parts.getOrNull(3)?.toIntOrNull()
                    if (chance >= minChanceThreshold) {
                        next = applyStatusById(next, attackerSide, statusId, turns)
                    }
                }
                "TARGET_STATUS" -> {
                    val statusId = parts.getOrNull(1)?.toIntOrNull() ?: continue
                    val chance = ((parts.getOrNull(2)?.toDoubleOrNull() ?: 1.0) * chanceMultiplier).coerceAtMost(1.0)
                    val turns = parts.getOrNull(3)?.toIntOrNull()
                    if (chance >= minChanceThreshold) {
                        next = applyStatusById(next, defenderSide, statusId, turns)
                    }
                }
                "BREAK_SCREENS" -> {
                    next = next.updateTeam(defenderSide) {
                        it.copy(reflectTurns = 0, lightScreenTurns = 0, auroraVeilTurns = 0)
                    }
                }
                "DRAIN" -> {
                    val ratio = parts.getOrNull(1)?.toDoubleOrNull() ?: 0.5
                    if (dealtDamage > 0) {
                        val healAmt = (dealtDamage * ratio).toInt().coerceAtLeast(1)
                        next = next.updateTeam(attackerSide) { t -> t.updateActive { it.heal(healAmt) } }
                    }
                }
                "RECOIL_DMG" -> {
                    val ratio = parts.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                    val atkAbility = next.getTeam(attackerSide).active.participant.abilityName.orEmpty()
                    if (dealtDamage > 0 && ratio > 0.0 && atkAbility != "いしあたま" && atkAbility != "マジックガード") {
                        val recoil = (dealtDamage * ratio).toInt().coerceAtLeast(1)
                        next = next.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(recoil) } }
                    }
                }
                "OPP_SIDE_HAZARD" -> {
                    if (parts.getOrNull(1)?.toIntOrNull() == STATUS_STEALTH_ROCK) {
                        next = next.updateTeam(defenderSide) { it.copy(hasStealthRock = true) }
                    }
                }
                "FIELD_TERRAIN" -> {
                    val terrainId = parts.getOrNull(1)?.toIntOrNull()
                    val atkItem = next.getTeam(attackerSide).active.participant.itemName.orEmpty()
                    val turns = if (atkItem.contains("グランドコート")) 8 else (parts.getOrNull(2)?.toIntOrNull() ?: 5)
                    val terrain = when (terrainId) {
                        300022 -> BattleTerrain.ELECTRIC
                        300023 -> BattleTerrain.GRASSY
                        300024 -> BattleTerrain.PSYCHIC
                        300025 -> BattleTerrain.MISTY
                        else -> null
                    }
                    if (terrain != null) {
                        if (next.field.terrain != terrain || next.field.terrainTurns <= 0) next = next.copy(field = next.field.copy(terrain = terrain, terrainTurns = turns))
                    }
                }
            }
        }
        return next
    }

    private fun applyStatChanges(state: BattleState, targetSide: BattleSide, spec: String): BattleState {
        var atk = 0
        var def = 0
        var spa = 0
        var spd = 0
        var spe = 0
        for (item in spec.split(",")) {
            val trimmed = item.trim()
            if (trimmed.length < 3) continue
            val statKey = trimmed.substring(0, 1).uppercase()
            val delta = trimmed.substring(1).toIntOrNull() ?: continue
            when (statKey) {
                "A" -> atk += delta
                "B" -> def += delta
                "C" -> spa += delta
                "D" -> spd += delta
                "S" -> spe += delta
            }
        }
        if (atk == 0 && def == 0 && spa == 0 && spd == 0 && spe == 0) return state
        return state.updateTeam(targetSide) { t ->
            t.updateActive { p ->
                val invert = if (p.participant.abilityName == "あまのじゃく") -1 else 1
                p.copy(
                    participant = p.participant.withRankDelta(
                        attack = atk * invert,
                        defense = def * invert,
                        spAttack = spa * invert,
                        spDefense = spd * invert,
                        speed = spe * invert,
                    ),
                )
            }
        }
    }

    private fun applyStatusById(
        state: BattleState,
        targetSide: BattleSide,
        statusId: Int,
        overrideTurns: Int? = null,
    ): BattleState {
        val statusEntity = resolveStatusEntity(statusId)
        return state.updateTeam(targetSide) { t ->
            t.updateActive { target ->
                if (target.isFainted) return@updateActive target
                val types = setOfNotNull(target.participant.pokemon.type1Id, target.participant.pokemon.type2Id)
                val ability = target.participant.abilityName.orEmpty()

                val blocked = when (statusId) {
                    STATUS_POISON, STATUS_BAD_POISON ->
                        TYPE_POISON in types || TYPE_STEEL in types || ability == "めんえき" || ability == "きよめのしお" || !target.participant.statusCondition.isNullOrBlank()
                    STATUS_PARALYSIS ->
                        TYPE_ELECTRIC in types || ability == "じゅうなん" || ability == "きよめのしお" || !target.participant.statusCondition.isNullOrBlank()
                    STATUS_BURN ->
                        TYPE_FIRE in types || ability == "みずのベール" || ability == "すいほう" || ability == "ねつこうかん" || ability == "きよめのしお" || !target.participant.statusCondition.isNullOrBlank()
                    STATUS_SLEEP, STATUS_DROWSY ->
                        ability == "ふみん" || ability == "やるき" || ability == "スイートベール" || ability == "きよめのしお" || (statusId == STATUS_SLEEP && !target.participant.statusCondition.isNullOrBlank())
                    STATUS_FREEZE ->
                        TYPE_ICE in types || ability == "マグマのよろい" || ability == "きよめのしお" || !target.participant.statusCondition.isNullOrBlank()
                    else -> false
                }
                if (blocked) return@updateActive target

                // ラムのみ等による即時回復・消費
                val isMajor = statusId in setOf(STATUS_POISON, STATUS_BAD_POISON, STATUS_PARALYSIS, STATUS_BURN, STATUS_SLEEP, STATUS_FREEZE)
                if (isMajor && target.participant.itemName == "ラムのみ") {
                    return@updateActive target.copy(participant = target.participant.copy(itemName = null))
                }

                val updatedParticipant = when (statusId) {
                    STATUS_POISON -> target.participant.copy(statusCondition = "どく")
                    STATUS_BAD_POISON -> target.participant.copy(statusCondition = "もうどく")
                    STATUS_PARALYSIS -> target.participant.copy(isParalyzed = true, statusCondition = "まひ")
                    STATUS_BURN -> target.participant.copy(isBurned = true, statusCondition = "やけど")
                    STATUS_SLEEP -> target.participant.copy(statusCondition = "ねむり")
                    STATUS_FREEZE -> target.participant.copy(statusCondition = "こおり")
                    else -> target.participant
                }
                target
                    .copy(participant = updatedParticipant)
                    .applyActiveStatus(statusEntity, overrideTurns)
            }
        }
    }

    private fun applyEndOfTurnEffects(outcome: TurnOutcome): TurnOutcome {
        var next = outcome.state
        for (side in listOf(BattleSide.PLAYER, BattleSide.OPPONENT)) {
            val active = next.getTeam(side).active
            if (active.isFainted) continue

            val types = setOfNotNull(active.participant.pokemon.type1Id, active.participant.pokemon.type2Id)
            val ability = active.participant.abilityName.orEmpty()
            val item = active.participant.itemName.orEmpty()
            val ignoresIndirect = ability == "マジックガード"

            var updated = active

            if (next.field.weather == BattleWeather.SANDSTORM &&
                !ignoresIndirect &&
                ability != "ぼうじん" &&
                TYPE_ROCK !in types && TYPE_GROUND !in types && TYPE_STEEL !in types
            ) {
                updated = updated.takeDamage((updated.maxHp / 16).coerceAtLeast(1))
            }
            if (!updated.isFainted && next.field.weather == BattleWeather.SNOW && ability == "アイスボディ") {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }
            if (!updated.isFainted && next.field.weather == BattleWeather.RAIN && ability == "あめうけざら") {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }

            if (!updated.isFainted && next.field.terrain == BattleTerrain.GRASSY && updated.isGroundedOn(next.field)) {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }
            if (!updated.isFainted && item.contains("たべのこし")) {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }

            if (!updated.isFainted && !ignoresIndirect) {
                val isPoisoned = updated.participant.statusCondition == "どく" ||
                        updated.participant.statusCondition == "もうどく" ||
                        updated.hasStatus(STATUS_POISON) ||
                        updated.hasStatus(STATUS_BAD_POISON)
                when {
                    isPoisoned && ability == "ポイズンヒール" -> {
                        updated = updated.heal((updated.maxHp / 8).coerceAtLeast(1))
                    }
                    updated.participant.effectivelyBurned -> {
                        val divisor = if (ability == "たいねつ") 32 else 16
                        updated = updated.takeDamage((updated.maxHp / divisor).coerceAtLeast(1))
                    }
                    isPoisoned -> {
                        updated = updated.takeDamage((updated.maxHp / 8).coerceAtLeast(1))
                    }
                }
            }

            if (!updated.isFainted && !ignoresIndirect && updated.hasStatus(STATUS_SALT_CURE)) {
                val divisor = if (TYPE_WATER in types || TYPE_STEEL in types) 8 else 16
                updated = updated.takeDamage((updated.maxHp / divisor).coerceAtLeast(1))
            }

            if (!updated.isFainted && !ignoresIndirect && updated.hasStatus(STATUS_BIND)) {
                updated = updated.takeDamage((updated.maxHp / 8).coerceAtLeast(1))
            }

            if (!updated.isFainted && ability == "かそく") {
                updated = updated.copy(participant = updated.participant.withRankDelta(speed = 1))
            }

            val drowsyEnding = updated.activeStatuses.any {
                it.master.statusId == STATUS_DROWSY && (it.remainingTurns ?: 1) <= 1
            }
            updated = updated.tickStatuses()
            if (!updated.isFainted && drowsyEnding && updated.participant.statusCondition.isNullOrBlank()) {
                updated = updated
                    .copy(participant = updated.participant.copy(statusCondition = "ねむり"))
                    .applyActiveStatus(resolveStatusEntity(STATUS_SLEEP))
            }

            next = next.updateTeam(side) { t -> t.updateActive { updated } }
        }

        next = next.copy(
            player = next.player.tickTurn(),
            opponent = next.opponent.tickTurn(),
            field = next.field.tickTurn(),
            turn = next.turn + 1,
        )
        return outcome.copy(state = next)
    }

    private fun resolveStatusEntity(statusId: Int): StatusEntity {
        return statusCatalog[statusId] ?: StatusEntity(
            statusId = statusId,
            statusName = when (statusId) {
                STATUS_POISON -> "どく"
                STATUS_BAD_POISON -> "もうどく"
                STATUS_PARALYSIS -> "まひ"
                STATUS_BURN -> "やけど"
                STATUS_SLEEP -> "ねむり"
                STATUS_FREEZE -> "こおり"
                STATUS_FIRE_BOOST -> "ほのお威力アップ"
                STATUS_ELECTRIC_BOOST -> "でんき威力アップ"
                STATUS_BIND -> "バインド"
                STATUS_SALT_CURE -> "しおづけ"
                STATUS_DROWSY -> "ねむけ"
                else -> "状態($statusId)"
            },
            target = "ポケモン",
            duration = if (statusId == STATUS_DROWSY) "1ターン" else "永続",
            defaultTurns = when (statusId) {
                STATUS_DROWSY -> 1
                STATUS_BIND -> 5
                else -> null
            },
            resetOnSwitch = statusId !in setOf(
                STATUS_POISON, STATUS_BAD_POISON, STATUS_PARALYSIS,
                STATUS_BURN, STATUS_SLEEP, STATUS_FREEZE,
            ),
            isMajorAilment = statusId in setOf(
                STATUS_POISON, STATUS_BAD_POISON, STATUS_PARALYSIS,
                STATUS_BURN, STATUS_SLEEP, STATUS_FREEZE,
            ),
            managementType = "技連動・自動処理",
            colorHex = "#6C7A89",
            effect = "",
            clearCondition = null,
        )
    }

    private companion object {
        val FIVE_POINT_ROLL_INDICES = intArrayOf(0, 4, 8, 11, 15)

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

        const val STATUS_POISON = 300001
        const val STATUS_BAD_POISON = 300002
        const val STATUS_PARALYSIS = 300003
        const val STATUS_BURN = 300004
        const val STATUS_SLEEP = 300005
        const val STATUS_FREEZE = 300006
        const val STATUS_FIRE_BOOST = 300008
        const val STATUS_ELECTRIC_BOOST = 300009
        const val STATUS_STEALTH_ROCK = 300019
        const val STATUS_BIND = 300035
        const val STATUS_SALT_CURE = 300037
        const val STATUS_DROWSY = 300071

        val TYPE_BOOST_ITEMS = mapOf(
            "シルクのスカーフ" to TYPE_NORMAL,
            "もくたん" to TYPE_FIRE,
            "しんぴのしずく" to TYPE_WATER,
            "じしゃく" to TYPE_ELECTRIC,
            "きせきのタネ" to TYPE_GRASS,
            "とけないこおり" to TYPE_ICE,
            "くろおび" to TYPE_FIGHTING,
            "どくバリ" to TYPE_POISON,
            "やわらかいすな" to TYPE_GROUND,
            "するどいくちばし" to TYPE_FLYING,
            "まがったスプーン" to TYPE_PSYCHIC,
            "ぎんのこな" to TYPE_BUG,
            "かたいいし" to TYPE_ROCK,
            "のろいのおふだ" to TYPE_GHOST,
            "りゅうのキバ" to TYPE_DRAGON,
            "くろいメガネ" to TYPE_DARK,
            "メタルコート" to TYPE_STEEL,
            "ようせいのハネ" to TYPE_FAIRY,
        )

        val RESIST_BERRIES = mapOf(
            "ホズのみ" to TYPE_NORMAL,
            "オッカのみ" to TYPE_FIRE,
            "イトケのみ" to TYPE_WATER,
            "ソクノのみ" to TYPE_ELECTRIC,
            "リンドのみ" to TYPE_GRASS,
            "ヤチェのみ" to TYPE_ICE,
            "ヨプのみ" to TYPE_FIGHTING,
            "ビアーのみ" to TYPE_POISON,
            "シュカのみ" to TYPE_GROUND,
            "バコウのみ" to TYPE_FLYING,
            "ウタンのみ" to TYPE_PSYCHIC,
            "タンガのみ" to TYPE_BUG,
            "ヨロギのみ" to TYPE_ROCK,
            "カシブのみ" to TYPE_GHOST,
            "ハバンのみ" to TYPE_DRAGON,
            "ナモのみ" to TYPE_DARK,
            "リリバのみ" to TYPE_STEEL,
            "ロゼルのみ" to TYPE_FAIRY,
        )

        val ATTACK_PIVOT_MOVES = setOf(
            "とんぼがえり", "ボルトチェンジ", "クイックターン",
        )

        val PROTECT_MOVES = setOf(
            "まもる", "みきり", "ニードルガード", "キングシールド",
            "トーチカ", "ブロッキング", "スレッドトラップ",
        )

        val TARGETED_STATUS_MOVES = setOf(
            "おにび", "でんじは", "どくどく", "ちょうはつ", "アンコール",
            "やどりぎのタネ", "すてゼリフ", "あくび",
        )

        val SUBSTITUTE_BLOCKED_STATUS_MOVES = setOf(
            "おにび", "でんじは", "どくどく", "やどりぎのタネ", "あくび",
            "きのこのほうし", "さいみんじゅつ", "ねむりごな", "へびにらみ",
        )
    }
}