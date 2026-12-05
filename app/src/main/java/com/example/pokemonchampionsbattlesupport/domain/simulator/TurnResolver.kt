package com.example.pokemonchampionsbattlesupport.domain.simulator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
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

data class TurnOutcome(
    val state: BattleState,
    val probability: Double,
    val log: List<String> = emptyList(),
)

class TurnResolver(
    private val typeChart: TypeChartLookup,
) {
    /**
     * 1ターンの行動ペアを確率分岐付きで解決する（Expectimax探索用）。
     */
    fun resolveTurn(
        state: BattleState,
        playerAction: BattleAction,
        opponentAction: BattleAction,
    ): List<TurnOutcome> {
        if (state.isTerminal) {
            return listOf(TurnOutcome(state, 1.0))
        }

        val initial = TurnOutcome(state = state, probability = 1.0, log = emptyList())

        // 1. 交代フェーズ（交代は常に技より先に発生。ステルスロック・いかく等を適用）
        val afterSwitches = applySwitches(initial, playerAction, opponentAction)

        // 2. 技フェーズの行動順を決定（優先度・実効素早さ・トリックルーム対応、同速時は50%/50%分岐）
        val pMove = playerAction as? BattleAction.UseMove
        val oMove = opponentAction as? BattleAction.UseMove

        val orderBranches: List<Pair<List<Pair<BattleSide, BattleAction.UseMove>>, Double>> = when {
            pMove == null && oMove == null -> listOf(emptyList<Pair<BattleSide, BattleAction.UseMove>>() to 1.0)
            pMove != null && oMove == null -> listOf(listOf(BattleSide.PLAYER to pMove) to 1.0)
            pMove == null && oMove != null -> listOf(listOf(BattleSide.OPPONENT to oMove) to 1.0)
            else -> determineMoveOrder(afterSwitches.state, pMove!!, oMove!!)
        }

        val results = mutableListOf<TurnOutcome>()
        for ((order, orderProb) in orderBranches) {
            var currentBranches = listOf(
                afterSwitches.copy(probability = afterSwitches.probability * orderProb),
            )
            for ((side, moveAction) in order) {
                currentBranches = currentBranches.flatMap { branch ->
                    applyMoveAction(branch, side, moveAction)
                }
            }
            results.addAll(currentBranches)
        }

        // 3. ターン終了時の定数ダメージ・回復・継続ターン経過
        return results.map { outcome ->
            applyEndOfTurnEffects(outcome)
        }
    }

    /**
     * 1回の攻撃によるダメージ結果（16段階乱数）を同期計算する。
     * 天候・フィールド・壁・持ち物・特性・状態異常・ランク変化をすべて反映する。
     */
    fun calculateDamage(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        move: MoveEntity,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
        field: BattleFieldState = BattleFieldState(),
        defenderTeam: TeamState? = null,
    ): DamageResult {
        val basePower = move.power ?: 0
        val categoryNormalized = move.category.trim().lowercase()
        if (basePower <= 0 || categoryNormalized == "変化" || categoryNormalized == "status") {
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

        // スキン系特性によるノーマル技のタイプ変化＋1.2倍補正
        var effectiveMoveTypeId = move.typeId
        var multiplier = otherMultiplier
        if (move.typeId == TYPE_NORMAL) {
            when (atkAbility) {
                "スカイスキン" -> {
                    effectiveMoveTypeId = TYPE_FLYING
                    multiplier *= 1.2
                }
                "フェアリースキン" -> {
                    effectiveMoveTypeId = TYPE_FAIRY
                    multiplier *= 1.2
                }
                "フリーズスキン" -> {
                    effectiveMoveTypeId = TYPE_ICE
                    multiplier *= 1.2
                }
                "エレキスキン" -> {
                    effectiveMoveTypeId = TYPE_ELECTRIC
                    multiplier *= 1.2
                }
            }
        }

        // 特性によるタイプ無効判定（かたやぶり持ちは防御特性を貫通）
        val ignoresDefAbility = atkAbility == "かたやぶり" || atkAbility == "テラボルテージ" || atkAbility == "ターボブレイズ"
        if (!ignoresDefAbility) {
            val isImmuneByAbility = when {
                effectiveMoveTypeId == TYPE_GROUND && (defAbility == "ふゆう" || defAbility == "どしょく" || defItem == "ふうせん") -> true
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

        val effectiveness = typeChart.getMultiplier(
            moveTypeId = effectiveMoveTypeId,
            defenderType1Id = defender.participant.pokemon.type1Id,
            defenderType2Id = defender.participant.pokemon.type2Id,
        )

        val atkStats = attacker.participant.actualStats
        val defStats = defender.participant.actualStats

        var attackStat = if (isPhysical) atkStats.attack else atkStats.spAttack
        var defenseStat = if (isPhysical) defStats.defense else defStats.spDefense
        val attackRank = if (isPhysical) attacker.participant.attackRank else attacker.participant.spAttackRank
        val defenseRank = if (isPhysical) defender.participant.defenseRank else defender.participant.spDefenseRank

        val defTypes = setOfNotNull(
            defender.participant.pokemon.type1Id,
            defender.participant.pokemon.type2Id,
        )

        // 天候による防御・特防補正（砂あらし岩D1.5倍 / 雪氷B1.5倍）
        if (!isPhysical && field.weather == BattleWeather.SANDSTORM && TYPE_ROCK in defTypes) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }
        if (isPhysical && field.weather == BattleWeather.SNOW && TYPE_ICE in defTypes) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }

        // 防御側アイテム（とつげきチョッキ / しんかのきせき）
        if (!isPhysical && defItem.contains("チョッキ")) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }
        if (defItem.contains("きせき")) {
            defenseStat = (defenseStat * 1.5).roundToInt()
        }

        // 攻撃側特性（ちからもち・ヨガパワー等）
        if (isPhysical && (atkAbility == "ちからもち" || atkAbility == "ヨガパワー")) {
            attackStat *= 2
        }

        val isStab = (effectiveMoveTypeId == attacker.participant.pokemon.type1Id) ||
                (attacker.participant.pokemon.type2Id != null && effectiveMoveTypeId == attacker.participant.pokemon.type2Id)

        // てきおうりょく（STAB 1.5 → 2.0 相当）
        if (isStab && atkAbility == "てきおうりょく") {
            multiplier *= (4.0 / 3.0)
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
            BattleTerrain.ELECTRIC -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_ELECTRIC) multiplier *= 1.3
            BattleTerrain.GRASSY -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_GRASS) multiplier *= 1.3
            BattleTerrain.PSYCHIC -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_PSYCHIC) multiplier *= 1.3
            BattleTerrain.MISTY -> if (defender.isGrounded && effectiveMoveTypeId == TYPE_DRAGON) multiplier *= 0.5
            BattleTerrain.NONE -> Unit
        }

        // 壁補正（リフレクター / ひかりのかべ / オーロラベール）
        if (!isCritical && atkAbility != "すりぬけ" && defenderTeam != null) {
            if (isPhysical && defenderTeam.hasPhysicalScreen) {
                multiplier *= 0.5
            } else if (!isPhysical && defenderTeam.hasSpecialScreen) {
                multiplier *= 0.5
            }
        }

        // 攻撃側アイテム補正
        when {
            isPhysical && atkItem.contains("ハチマキ") && atkItem.contains("こだわり") -> multiplier *= 1.5
            !isPhysical && atkItem.contains("メガネ") && atkItem.contains("こだわり") -> multiplier *= 1.5
            atkItem.contains("いのちのたま") -> multiplier *= 1.3
            atkItem.contains("たつじん") && effectiveness > 1.0 -> multiplier *= 1.2
            isPhysical && atkItem.contains("ちからのハチマキ") -> multiplier *= 1.1
            !isPhysical && atkItem.contains("ものしりメガネ") -> multiplier *= 1.1
        }

        // 攻撃側特性の倍率補正
        when (atkAbility) {
            "テクニシャン" -> if (basePower <= 60) multiplier *= 1.5
            "かたいツメ" -> if (isPhysical) multiplier *= 1.3
            "ちからずく" -> multiplier *= 1.3
            "おやこあい" -> multiplier *= 1.25
            "こんじょう" -> if (isPhysical && (attacker.participant.effectivelyBurned || !attacker.participant.statusCondition.isNullOrBlank())) multiplier *= 1.5
            "もうか" -> if (effectiveMoveTypeId == TYPE_FIRE && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
            "げきりゅう" -> if (effectiveMoveTypeId == TYPE_WATER && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
            "しんりょく" -> if (effectiveMoveTypeId == TYPE_GRASS && attacker.hpRatio <= 1.0 / 3.0) multiplier *= 1.5
        }

        // 防御側特性の軽減補正
        if (!ignoresDefAbility) {
            when (defAbility) {
                "マルチスケイル", "ファントムガード" -> if (defender.currentHp == defender.maxHp) multiplier *= 0.5
                "あついしぼう" -> if (effectiveMoveTypeId == TYPE_FIRE || effectiveMoveTypeId == TYPE_ICE) multiplier *= 0.5
                "ハードロック", "フィルター" -> if (effectiveness > 1.0) multiplier *= 0.75
                "こおりのりんぷん" -> if (!isPhysical) multiplier *= 0.5
                "もふもふ" -> {
                    if (isPhysical) multiplier *= 0.5
                    if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 2.0
                }
                "かんそうはだ" -> if (effectiveMoveTypeId == TYPE_FIRE) multiplier *= 1.25
            }
        }

        // こんじょう持ちはやけどの物理半減を無視
        val isBurnedPhysical = isPhysical && attacker.participant.effectivelyBurned && atkAbility != "こんじょう"

        return DamageCalculator.calculate(
            level = attacker.participant.level,
            power = basePower,
            attackStat = attackStat,
            defenseStat = defenseStat,
            targetMaxHp = defender.maxHp,
            attackRank = attackRank,
            defenseRank = defenseRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = isBurnedPhysical,
            otherMultiplier = multiplier,
        )
    }

    private fun applySwitches(
        outcome: TurnOutcome,
        playerAction: BattleAction,
        opponentAction: BattleAction,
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

    /**
     * 交代で場に出た直後の効果（ステルスロック・いかく・天候特性）を適用する。
     */
    private fun applyEntryEffects(
        state: BattleState,
        incomingSide: BattleSide,
        logs: MutableList<String>,
    ): BattleState {
        var next = state
        val team = next.getTeam(incomingSide)
        val incoming = team.active

        // ステルスロック定数ダメージ
        val ignoresHazards = incoming.participant.itemName.orEmpty().contains("ブーツ") ||
                incoming.participant.abilityName == "マジックガード"
        if (team.hasStealthRock && !ignoresHazards && !incoming.isFainted) {
            val eff = typeChart.getMultiplier(
                moveTypeId = TYPE_ROCK,
                defenderType1Id = incoming.participant.pokemon.type1Id,
                defenderType2Id = incoming.participant.pokemon.type2Id,
            )
            val srDamage = floor(incoming.maxHp * eff / 8.0).toInt().coerceAtLeast(1)
            next = next.updateTeam(incomingSide) { t -> t.updateActive { it.takeDamage(srDamage) } }
            logs.add("ステルスロック: ${incoming.displayName}に${srDamage}ダメージ")
        }

        // 場に出たポケモンの登場時特性（いかく・天候特性）
        val updatedIncoming = next.getTeam(incomingSide).active
        if (!updatedIncoming.isFainted) {
            val oppSide = if (incomingSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
            when (updatedIncoming.participant.abilityName) {
                "いかく" -> {
                    val oppAbility = next.getTeam(oppSide).active.participant.abilityName.orEmpty()
                    if (oppAbility != "クリアボディ" && oppAbility != "しろいけむり" && oppAbility != "せいしんりょく") {
                        next = next.updateTeam(oppSide) { t ->
                            t.updateActive { p ->
                                p.copy(participant = p.participant.withRankDelta(attack = -1))
                            }
                        }
                    }
                }
                "ひでり" -> next = next.copy(field = next.field.copy(weather = BattleWeather.SUN, weatherTurns = 5))
                "あめふらし" -> next = next.copy(field = next.field.copy(weather = BattleWeather.RAIN, weatherTurns = 5))
                "すなおこし" -> next = next.copy(field = next.field.copy(weather = BattleWeather.SANDSTORM, weatherTurns = 5))
                "ゆきふらし" -> next = next.copy(field = next.field.copy(weather = BattleWeather.SNOW, weatherTurns = 5))
                "エレキメイカー" -> next = next.copy(field = next.field.copy(terrain = BattleTerrain.ELECTRIC, terrainTurns = 5))
                "グラスメイカー" -> next = next.copy(field = next.field.copy(terrain = BattleTerrain.GRASSY, terrainTurns = 5))
                "サイコメイカー" -> next = next.copy(field = next.field.copy(terrain = BattleTerrain.PSYCHIC, terrainTurns = 5))
                "ミストメイカー" -> next = next.copy(field = next.field.copy(terrain = BattleTerrain.MISTY, terrainTurns = 5))
            }
        }
        return next
    }

    private fun determineMoveOrder(
        state: BattleState,
        playerMove: BattleAction.UseMove,
        opponentMove: BattleAction.UseMove,
    ): List<Pair<List<Pair<BattleSide, BattleAction.UseMove>>, Double>> {
        val pPrio = playerMove.move.priority
        val oPrio = opponentMove.move.priority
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

    private fun applyMoveAction(
        outcome: TurnOutcome,
        attackerSide: BattleSide,
        action: BattleAction.UseMove,
    ): List<TurnOutcome> {
        val defenderSide = if (attackerSide == BattleSide.PLAYER) BattleSide.OPPONENT else BattleSide.PLAYER
        val attacker = outcome.state.getTeam(attackerSide).active
        val defender = outcome.state.getTeam(defenderSide).active

        // 攻撃側または防御側がすでに倒れていれば行動スキップ
        if (attacker.isFainted || defender.isFainted) {
            return listOf(outcome)
        }

        val stateWithRevealed = outcome.state.updateTeam(attackerSide) { team ->
            team.updateActive { it.markMoveRevealed(action.move.moveId) }
        }

        val sideLabel = if (attackerSide == BattleSide.PLAYER) "自分" else "相手"
        val accuracy = action.move.accuracy ?: 100
        val hitProb = (accuracy.coerceIn(1, 100)) / 100.0
        val missProb = 1.0 - hitProb

        val categoryNorm = action.move.category.trim().lowercase()
        val isStatusMove = (action.move.power ?: 0) <= 0 || categoryNorm == "変化" || categoryNorm == "status"

        if (isStatusMove) {
            val hitState = applyStatusMoveEffect(stateWithRevealed, attackerSide, defenderSide, action.move)
            val hitOutcome = TurnOutcome(
                state = hitState,
                probability = outcome.probability * hitProb,
                log = outcome.log + "$sideLabel: ${attacker.displayName}の${action.move.moveName}",
            )
            if (missProb <= 0.0) return listOf(hitOutcome)
            val missOutcome = TurnOutcome(
                state = stateWithRevealed,
                probability = outcome.probability * missProb,
                log = outcome.log + "$sideLabel: ${attacker.displayName}の${action.move.moveName} → 外れ",
            )
            return listOf(hitOutcome, missOutcome)
        }

        val defenderTeam = stateWithRevealed.getTeam(defenderSide)
        val damageResult = calculateDamage(
            attacker = attacker,
            defender = defender,
            move = action.move,
            field = stateWithRevealed.field,
            defenderTeam = defenderTeam,
        )
        // 探索の高速化のため、16乱数の中央値（平均付近）を代表ダメージとして使用
        var appliedDamage = damageResult.rolls[damageResult.rolls.size / 2]

        // きあいのタスキ・がんじょう（満タンから一撃耐え）
        val hasFocusSash = defender.participant.itemName.orEmpty().contains("タスキ")
        val hasSturdy = defender.participant.abilityName == "がんじょう"
        if (defender.currentHp == defender.maxHp && appliedDamage >= defender.currentHp && (hasFocusSash || hasSturdy)) {
            appliedDamage = (defender.currentHp - 1).coerceAtLeast(0)
        }

        var hitState = stateWithRevealed.updateTeam(defenderSide) { team ->
            team.updateActive { it.takeDamage(appliedDamage) }
        }

        // いのちのたま反動・ゴツゴツメット反撃
        if (appliedDamage > 0) {
            val atkItem = attacker.participant.itemName.orEmpty()
            val defItem = defender.participant.itemName.orEmpty()
            val atkAbility = attacker.participant.abilityName.orEmpty()
            if (atkItem.contains("いのちのたま") && atkAbility != "マジックガード" && atkAbility != "ちからずく") {
                val recoil = (attacker.maxHp / 10).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(recoil) } }
            }
            val isPhysical = categoryNorm == "物理" || categoryNorm == "physical"
            if (isPhysical && defItem.contains("ゴツゴツ")) {
                val chip = (attacker.maxHp / 6).coerceAtLeast(1)
                hitState = hitState.updateTeam(attackerSide) { t -> t.updateActive { it.takeDamage(chip) } }
            }
        }

        val hitOutcome = TurnOutcome(
            state = hitState,
            probability = outcome.probability * hitProb,
            log = outcome.log + "$sideLabel: ${attacker.displayName}の${action.move.moveName} → ${appliedDamage}ダメージ",
        )

        if (missProb <= 0.0) {
            return listOf(hitOutcome)
        }

        val missOutcome = TurnOutcome(
            state = stateWithRevealed,
            probability = outcome.probability * missProb,
            log = outcome.log + "$sideLabel: ${attacker.displayName}の${action.move.moveName} → 外れ",
        )
        return listOf(hitOutcome, missOutcome)
    }

    /**
     * 主要な変化技（積み技・壁・ステルスロック・状態異常・回復・天候）をシミュレーションに反映する。
     */
    private fun applyStatusMoveEffect(
        state: BattleState,
        attackerSide: BattleSide,
        defenderSide: BattleSide,
        move: MoveEntity,
    ): BattleState {
        return when (move.moveName) {
            "ステルスロック" -> state.updateTeam(defenderSide) { it.copy(hasStealthRock = true) }
            "リフレクター" -> state.updateTeam(attackerSide) { it.copy(reflectTurns = 5) }
            "ひかりのかべ" -> state.updateTeam(attackerSide) { it.copy(lightScreenTurns = 5) }
            "オーロラベール" -> if (state.field.weather == BattleWeather.SNOW) {
                state.updateTeam(attackerSide) { it.copy(auroraVeilTurns = 5) }
            } else {
                state
            }
            "おいかぜ" -> state.updateTeam(attackerSide) { it.copy(tailwindTurns = 4) }
            "トリックルーム" -> state.copy(
                field = state.field.copy(trickRoomTurns = if (state.field.trickRoomTurns > 0) 0 else 5),
            )
            "にほんばれ" -> state.copy(field = state.field.copy(weather = BattleWeather.SUN, weatherTurns = 5))
            "あまごい" -> state.copy(field = state.field.copy(weather = BattleWeather.RAIN, weatherTurns = 5))
            "すなあらし" -> state.copy(field = state.field.copy(weather = BattleWeather.SANDSTORM, weatherTurns = 5))
            "ゆきげしき" -> state.copy(field = state.field.copy(weather = BattleWeather.SNOW, weatherTurns = 5))

            "つるぎのまい" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(attack = 2)) }
            }
            "りゅうのまい" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(attack = 1, speed = 1)) }
            }
            "わるだくみ" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(spAttack = 2)) }
            }
            "めいそう" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(spAttack = 1, spDefense = 1)) }
            }
            "ビルドアップ" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(attack = 1, defense = 1)) }
            }
            "ちょうのまい" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(spAttack = 1, spDefense = 1, speed = 1)) }
            }
            "からをやぶる" -> state.updateTeam(attackerSide) { t ->
                t.updateActive {
                    it.copy(
                        participant = it.participant.withRankDelta(
                            attack = 2,
                            spAttack = 2,
                            speed = 2,
                            defense = -1,
                            spDefense = -1,
                        ),
                    )
                }
            }
            "てっぺき" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(defense = 2)) }
            }
            "こうそくいどう" -> state.updateTeam(attackerSide) { t ->
                t.updateActive { it.copy(participant = it.participant.withRankDelta(speed = 2)) }
            }

            "おにび" -> state.updateTeam(defenderSide) { t ->
                t.updateActive { target ->
                    val types = setOfNotNull(target.participant.pokemon.type1Id, target.participant.pokemon.type2Id)
                    if (TYPE_FIRE in types || !target.participant.statusCondition.isNullOrBlank()) {
                        target
                    } else {
                        target.copy(participant = target.participant.copy(isBurned = true, statusCondition = "やけど"))
                    }
                }
            }
            "でんじは" -> state.updateTeam(defenderSide) { t ->
                t.updateActive { target ->
                    val types = setOfNotNull(target.participant.pokemon.type1Id, target.participant.pokemon.type2Id)
                    if (TYPE_ELECTRIC in types || TYPE_GROUND in types || !target.participant.statusCondition.isNullOrBlank()) {
                        target
                    } else {
                        target.copy(participant = target.participant.copy(isParalyzed = true, statusCondition = "まひ"))
                    }
                }
            }
            "どくどく" -> state.updateTeam(defenderSide) { t ->
                t.updateActive { target ->
                    val types = setOfNotNull(target.participant.pokemon.type1Id, target.participant.pokemon.type2Id)
                    if (TYPE_POISON in types || TYPE_STEEL in types || !target.participant.statusCondition.isNullOrBlank()) {
                        target
                    } else {
                        target.copy(participant = target.participant.copy(statusCondition = "もうどく"))
                    }
                }
            }

            "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし", "こうごうせい" -> {
                state.updateTeam(attackerSide) { t ->
                    t.updateActive { self -> self.heal((self.maxHp / 2).coerceAtLeast(1)) }
                }
            }

            else -> state
        }
    }

    /**
     * ターン終了時の定数ダメージ（砂あらし・やけど・どく）と回復（たべのこし・グラスフィールド）およびターン経過を適用。
     */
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

            // 砂あらし定数ダメージ（岩・地面・鋼・ぼうじん・マジックガードは無効）
            if (next.field.weather == BattleWeather.SANDSTORM &&
                !ignoresIndirect &&
                ability != "ぼうじん" &&
                TYPE_ROCK !in types && TYPE_GROUND !in types && TYPE_STEEL !in types
            ) {
                updated = updated.takeDamage((updated.maxHp / 16).coerceAtLeast(1))
            }

            // グラスフィールド / たべのこし / くろいヘドロ回復
            if (!updated.isFainted && next.field.terrain == BattleTerrain.GRASSY && updated.isGrounded) {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }
            if (!updated.isFainted && item.contains("たべのこし")) {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            } else if (!updated.isFainted && item.contains("くろいヘドロ") && TYPE_POISON in types) {
                updated = updated.heal((updated.maxHp / 16).coerceAtLeast(1))
            }

            // やけど・どくの定数ダメージ
            if (!updated.isFainted && !ignoresIndirect) {
                when {
                    updated.participant.effectivelyBurned -> {
                        updated = updated.takeDamage((updated.maxHp / 16).coerceAtLeast(1))
                    }
                    updated.participant.statusCondition == "どく" || updated.participant.statusCondition == "もうどく" -> {
                        updated = updated.takeDamage((updated.maxHp / 8).coerceAtLeast(1))
                    }
                }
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

    private companion object {
        const val TYPE_NORMAL = 400000
        const val TYPE_FIRE = 400001
        const val TYPE_WATER = 400002
        const val TYPE_ELECTRIC = 400003
        const val TYPE_GRASS = 400004
        const val TYPE_ICE = 400005
        const val TYPE_POISON = 400007
        const val TYPE_GROUND = 400008
        const val TYPE_FLYING = 400009
        const val TYPE_PSYCHIC = 400010
        const val TYPE_ROCK = 400012
        const val TYPE_DRAGON = 400014
        const val TYPE_STEEL = 400016
        const val TYPE_FAIRY = 400017
    }
}