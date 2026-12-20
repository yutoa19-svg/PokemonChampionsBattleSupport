package com.example.pokemonchampionsbattlesupport.domain.estimator

import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleFieldState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleTerrain
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleWeather
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ダメージ逆算時に適用する環境・壁・持ち物・特性・状態異常の補正セット。
 */
data class DamageEstimationModifiers(
    val effectiveMoveTypeId: Int,
    val attackStatMultiplier: Double = 1.0,
    val defenseStatMultiplier: Double = 1.0,
    val otherMultiplier: Double = 1.0,
    val isBurnedPhysical: Boolean = false,
    val isImmune: Boolean = false,
)

class StatEstimator(
    private val typeChart: TypeChartLookup,
) {
    /**
     * 盤面状態（天候・フィールド・壁・持ち物・特性・状態異常）から、
     * TurnResolver と整合するダメージ逆算用の補正値を算出する。
     */
    fun computeModifiers(
        attacker: BattlePokemonState,
        defender: BattlePokemonState,
        move: MoveEntity,
        field: BattleFieldState,
        defenderTeam: TeamState? = null,
        isCritical: Boolean = false,
        includeAttackerItem: Boolean = true,
        includeDefenderItem: Boolean = true,
    ): DamageEstimationModifiers {
        val basePower = move.power ?: 0
        val categoryNorm = move.category.trim().lowercase()
        if (basePower <= 0 || categoryNorm == "変化" || categoryNorm == "status") {
            return DamageEstimationModifiers(effectiveMoveTypeId = move.typeId)
        }

        val isPhysical = categoryNorm == "物理" || categoryNorm == "physical"
        val atkAbility = attacker.participant.abilityName.orEmpty()
        val defAbility = defender.participant.abilityName.orEmpty()
        val atkItem = if (includeAttackerItem) attacker.participant.itemName.orEmpty() else ""
        val defItem = if (includeDefenderItem) defender.participant.itemName.orEmpty() else ""

        var effectiveMoveTypeId = move.typeId
        var otherMult = 1.0
        var atkStatMult = 1.0
        var defStatMult = 1.0

        // スキン系特性
        if (move.typeId == TYPE_NORMAL) {
            when (atkAbility) {
                "スカイスキン" -> {
                    effectiveMoveTypeId = TYPE_FLYING
                    otherMult *= 1.2
                }
                "フェアリースキン" -> {
                    effectiveMoveTypeId = TYPE_FAIRY
                    otherMult *= 1.2
                }
                "フリーズスキン" -> {
                    effectiveMoveTypeId = TYPE_ICE
                    otherMult *= 1.2
                }
                "エレキスキン" -> {
                    effectiveMoveTypeId = TYPE_ELECTRIC
                    otherMult *= 1.2
                }
            }
        }

        // はたきおとす（メガストーン以外の持ち物ありで1.5倍）
        if (move.moveName == "はたきおとす" && defItem.isNotBlank() && !defItem.contains("ナイト")) {
            otherMult *= 1.5
        }

        // 特性・ふうせんによる無効判定
        val ignoresDefAbility = atkAbility == "かたやぶり" || atkAbility == "テラボルテージ" || atkAbility == "ターボブレイズ"
        val isImmuneByBalloon = effectiveMoveTypeId == TYPE_GROUND && defItem == "ふうせん"
        if (isImmuneByBalloon || !ignoresDefAbility) {
            val isImmune = when {
                isImmuneByBalloon -> true
                ignoresDefAbility -> false
                effectiveMoveTypeId == TYPE_GROUND && (defAbility == "ふゆう" || defAbility == "どしょく" || defItem == "ふうせん") -> true
                effectiveMoveTypeId == TYPE_FIRE && defAbility == "もらいび" -> true
                effectiveMoveTypeId == TYPE_WATER && (defAbility == "ちょすい" || defAbility == "よびみず" || defAbility == "かんそうはだ") -> true
                effectiveMoveTypeId == TYPE_ELECTRIC && (defAbility == "ちくでん" || defAbility == "ひらいしん" || defAbility == "でんきエンジン") -> true
                effectiveMoveTypeId == TYPE_GRASS && defAbility == "そうしょく" -> true
                else -> false
            }
            if (isImmune) {
                return DamageEstimationModifiers(
                    effectiveMoveTypeId = effectiveMoveTypeId,
                    isImmune = true,
                )
            }
        }

        val effectiveness = typeChart.getMultiplier(
            moveTypeId = effectiveMoveTypeId,
            defenderType1Id = defender.participant.pokemon.type1Id,
            defenderType2Id = defender.participant.pokemon.type2Id,
        )

        val defTypes = setOfNotNull(
            defender.participant.pokemon.type1Id,
            defender.participant.pokemon.type2Id,
        )

        // 天候によるB/D補正
        if (!isPhysical && field.weather == BattleWeather.SANDSTORM && TYPE_ROCK in defTypes) {
            defStatMult *= 1.5
        }
        if (isPhysical && field.weather == BattleWeather.SNOW && TYPE_ICE in defTypes) {
            defStatMult *= 1.5
        }

        // 防御側アイテム補正
        if (!isPhysical && defItem.contains("チョッキ")) {
            defStatMult *= 1.5
        }
        if (defItem.contains("きせき")) {
            defStatMult *= 1.5
        }

        // 攻撃側ステータス倍率特性
        if (isPhysical && (atkAbility == "ちからもち" || atkAbility == "ヨガパワー")) {
            atkStatMult *= 2.0
        }

        val isStab = (effectiveMoveTypeId == attacker.participant.pokemon.type1Id) ||
                (attacker.participant.pokemon.type2Id != null && effectiveMoveTypeId == attacker.participant.pokemon.type2Id)
        if (isStab && atkAbility == "てきおうりょく") {
            otherMult *= (4.0 / 3.0)
        }

        // 天候による炎・水威力補正
        when (field.weather) {
            BattleWeather.SUN -> when (effectiveMoveTypeId) {
                TYPE_FIRE -> otherMult *= 1.5
                TYPE_WATER -> otherMult *= 0.5
            }
            BattleWeather.RAIN -> when (effectiveMoveTypeId) {
                TYPE_WATER -> otherMult *= 1.5
                TYPE_FIRE -> otherMult *= 0.5
            }
            else -> Unit
        }

        // フィールド補正
        when (field.terrain) {
            BattleTerrain.ELECTRIC -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_ELECTRIC) otherMult *= 1.3
            BattleTerrain.GRASSY -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_GRASS) otherMult *= 1.3
            BattleTerrain.PSYCHIC -> if (attacker.isGrounded && effectiveMoveTypeId == TYPE_PSYCHIC) otherMult *= 1.3
            BattleTerrain.MISTY -> if (defender.isGrounded && effectiveMoveTypeId == TYPE_DRAGON) otherMult *= 0.5
            BattleTerrain.NONE -> Unit
        }

        // 壁補正（急所・すりぬけ時は無効）
        if (!isCritical && atkAbility != "すりぬけ" && defenderTeam != null) {
            if (isPhysical && defenderTeam.hasPhysicalScreen) {
                otherMult *= 0.5
            } else if (!isPhysical && defenderTeam.hasSpecialScreen) {
                otherMult *= 0.5
            }
        }

        // 攻撃側アイテム補正
        if (atkItem.isNotBlank()) {
            when {
                isPhysical && atkItem.contains("こだわり") && atkItem.contains("ハチマキ") -> otherMult *= 1.5
                !isPhysical && atkItem.contains("こだわり") && atkItem.contains("メガネ") -> otherMult *= 1.5
                atkItem.contains("いのちのたま") -> otherMult *= 1.3
                atkItem.contains("たつじん") && effectiveness > 1.0 -> otherMult *= 1.2
                isPhysical && atkItem.contains("ちからのハチマキ") -> otherMult *= 1.1
                !isPhysical && atkItem.contains("ものしりメガネ") -> otherMult *= 1.1
                else -> {
                    val boostedType = TYPE_BOOST_ITEMS[atkItem]
                    if (boostedType != null && boostedType == effectiveMoveTypeId) {
                        otherMult *= 1.2
                    }
                }
            }
        }

        // 攻撃側特性の倍率補正
        when (atkAbility) {
            "テクニシャン" -> if (basePower <= 60) otherMult *= 1.5
            "かたいツメ" -> if (move.isContact) otherMult *= 1.3
            "ちからずく" -> otherMult *= 1.3
            "おやこあい" -> otherMult *= 1.25
            "こんじょう" -> if (isPhysical && (attacker.participant.effectivelyBurned || !attacker.participant.statusCondition.isNullOrBlank())) {
                otherMult *= 1.5
            }
            "もうか" -> if (effectiveMoveTypeId == TYPE_FIRE && attacker.hpRatio <= 1.0 / 3.0) otherMult *= 1.5
            "げきりゅう" -> if (effectiveMoveTypeId == TYPE_WATER && attacker.hpRatio <= 1.0 / 3.0) otherMult *= 1.5
            "しんりょく" -> if (effectiveMoveTypeId == TYPE_GRASS && attacker.hpRatio <= 1.0 / 3.0) otherMult *= 1.5
        }

        // 防御側特性の軽減補正
        if (!ignoresDefAbility) {
            when (defAbility) {
                "マルチスケイル", "ファントムガード" -> if (defender.currentHp == defender.maxHp) otherMult *= 0.5
                "あついしぼう" -> if (effectiveMoveTypeId == TYPE_FIRE || effectiveMoveTypeId == TYPE_ICE) otherMult *= 0.5
                "ハードロック", "フィルター" -> if (effectiveness > 1.0) otherMult *= 0.75
                "こおりのりんぷん" -> if (!isPhysical) otherMult *= 0.5
                "もふもふ" -> {
                    if (isPhysical) otherMult *= 0.5
                    if (effectiveMoveTypeId == TYPE_FIRE) otherMult *= 2.0
                }
                "かんそうはだ" -> if (effectiveMoveTypeId == TYPE_FIRE) otherMult *= 1.25
            }
        }

        val isBurnedPhysical = isPhysical && attacker.participant.effectivelyBurned && atkAbility != "こんじょう"

        return DamageEstimationModifiers(
            effectiveMoveTypeId = effectiveMoveTypeId,
            attackStatMultiplier = atkStatMult,
            defenseStatMultiplier = defStatMult,
            otherMultiplier = otherMult,
            isBurnedPhysical = isBurnedPhysical,
            isImmune = false,
        )
    }

    /**
     * 1ターン中に発生した既知の定数ダメージ（砂あらし・やけど・どく・やどりぎ・いのちのたま・ゴツメ等）と
     * 定数回復（たべのこし・くろいヘドロ・グラスフィールド）の合算値（正＝ダメージ、負＝回復）を算出する。
     */
    fun estimateKnownConstantNetDamage(
        target: BattlePokemonState,
        field: BattleFieldState,
        toxicCounter: Int = 0,
        isSeeded: Boolean = false,
        usedAttackMove: Boolean = false,
        hitRockyHelmet: Boolean = false,
    ): Int {
        val maxHp = target.maxHp
        val types = setOfNotNull(target.participant.pokemon.type1Id, target.participant.pokemon.type2Id)
        val ability = target.participant.abilityName.orEmpty()
        val item = target.participant.itemName.orEmpty()
        val ignoresIndirect = ability == "マジックガード"

        var netDamage = 0

        // いのちのたま反動（1/10）
        if (usedAttackMove && item.contains("いのちのたま") && !ignoresIndirect && ability != "ちからずく") {
            netDamage += (maxHp / 10).coerceAtLeast(1)
        }

        // ゴツゴツメット接触反撃（1/6）
        if (hitRockyHelmet && !ignoresIndirect) {
            netDamage += (maxHp / 6).coerceAtLeast(1)
        }

        // 砂あらし定数ダメージ（1/16）
        if (field.weather == BattleWeather.SANDSTORM &&
            !ignoresIndirect &&
            ability != "ぼうじん" &&
            !item.contains("ゴーグル") &&
            TYPE_ROCK !in types && TYPE_GROUND !in types && TYPE_STEEL !in types
        ) {
            netDamage += (maxHp / 16).coerceAtLeast(1)
        }

        // グラスフィールド回復（1/16）
        if (field.terrain == BattleTerrain.GRASSY && target.isGrounded) {
            netDamage -= (maxHp / 16).coerceAtLeast(1)
        }

        // たべのこし / くろいヘドロ（1/16回復 or 毒以外1/8ダメージ）
        if (item.contains("たべのこし")) {
            netDamage -= (maxHp / 16).coerceAtLeast(1)
        } else if (item.contains("くろいヘドロ")) {
            if (TYPE_POISON in types) {
                netDamage -= (maxHp / 16).coerceAtLeast(1)
            } else if (!ignoresIndirect) {
                netDamage += (maxHp / 8).coerceAtLeast(1)
            }
        }

        // 状態異常ダメージ
        if (!ignoresIndirect) {
            when {
                target.participant.effectivelyBurned -> {
                    netDamage += (maxHp / 16).coerceAtLeast(1)
                }
                target.participant.statusCondition == "もうどく" -> {
                    val stage = toxicCounter.coerceAtLeast(1)
                    netDamage += ((maxHp * stage) / 16).coerceAtLeast(1)
                }
                target.participant.statusCondition == "どく" -> {
                    netDamage += (maxHp / 8).coerceAtLeast(1)
                }
            }
        }

        // やどりぎのタネ（1/8）
        if (isSeeded && !ignoresIndirect) {
            netDamage += (maxHp / 8).coerceAtLeast(1)
        }

        return netDamage
    }

    /**
     * 相手から受けた実ダメージが「持ち物なし・特化(252+)」の最大乱数を上回るか検証し、
     * こだわりハチマキ／こだわりメガネ／いのちのたま等の火力アイテムを推定する。
     */
    fun inferOffensiveItemFromDamage(
        belief: PokemonStatBelief,
        opponentMove: MoveEntity,
        playerDefender: BattleParticipant,
        observedDamage: Int,
        opponentAttackRank: Int = 0,
        isCritical: Boolean = false,
        modifiersWithoutAttackerItem: DamageEstimationModifiers,
    ): String? {
        val power = opponentMove.power ?: 0
        val category = opponentMove.category.trim().lowercase()
        if (power <= 0 || observedDamage <= 0 || modifiersWithoutAttackerItem.isImmune || category == "変化" || category == "status") {
            return null
        }

        val isPhysical = category == "物理" || category == "physical"
        val base = belief.toBaseStatSet()
        val atkType = if (isPhysical) StatType.ATTACK else StatType.SP_ATTACK
        val maxEvSet = if (isPhysical) StatSet(0, 252, 0, 0, 0, 0) else StatSet(0, 0, 0, 252, 0, 0)
        val maxStats = StatCalculator.calculateActualStats(
            base = base,
            iv = StatSet.MAX_IV,
            ev = maxEvSet,
            nature = NatureModifier(up = atkType, down = null),
            level = belief.level,
        )
        val rawAtk = if (isPhysical) maxStats.attack else maxStats.spAttack
        val rawDef = if (isPhysical) playerDefender.actualStats.defense else playerDefender.actualStats.spDefense
        val defRank = if (isPhysical) playerDefender.defenseRank else playerDefender.spDefenseRank
        val effAtk = max(1, (rawAtk * modifiersWithoutAttackerItem.attackStatMultiplier).roundToInt())
        val effDef = max(1, (rawDef * modifiersWithoutAttackerItem.defenseStatMultiplier).roundToInt())

        val isStab = (modifiersWithoutAttackerItem.effectiveMoveTypeId == belief.pokemon.type1Id) ||
                (belief.pokemon.type2Id != null && modifiersWithoutAttackerItem.effectiveMoveTypeId == belief.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = modifiersWithoutAttackerItem.effectiveMoveTypeId,
            defenderType1Id = playerDefender.pokemon.type1Id,
            defenderType2Id = playerDefender.pokemon.type2Id,
        )

        val unboostedMax = DamageCalculator.calculate(
            level = belief.level,
            power = power,
            attackStat = effAtk,
            defenseStat = effDef,
            targetMaxHp = playerDefender.actualStats.hp,
            attackRank = opponentAttackRank,
            defenseRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = modifiersWithoutAttackerItem.isBurnedPhysical,
            otherMultiplier = modifiersWithoutAttackerItem.otherMultiplier,
        ).maxDamage

        // 持ち物なし最大乱数以下なら火力アイテムは断定しない（微小誤差+1を許容）
        if (observedDamage <= unboostedMax + 1) return null

        val lifeOrbMax = DamageCalculator.calculate(
            level = belief.level,
            power = power,
            attackStat = effAtk,
            defenseStat = effDef,
            targetMaxHp = playerDefender.actualStats.hp,
            attackRank = opponentAttackRank,
            defenseRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = modifiersWithoutAttackerItem.isBurnedPhysical,
            otherMultiplier = modifiersWithoutAttackerItem.otherMultiplier * 1.3,
        ).maxDamage

        // 1.3倍(いのちのたま)を超えていればこだわり系が濃厚
        if (observedDamage > lifeOrbMax + 1) {
            return if (isPhysical) "こだわりハチマキ" else "こだわりメガネ"
        }

        // 1.2倍(タイプ強化系)を超えていればいのちのたま or こだわり系
        val typeBoostMax = DamageCalculator.calculate(
            level = belief.level,
            power = power,
            attackStat = effAtk,
            defenseStat = effDef,
            targetMaxHp = playerDefender.actualStats.hp,
            attackRank = opponentAttackRank,
            defenseRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = modifiersWithoutAttackerItem.isBurnedPhysical,
            otherMultiplier = modifiersWithoutAttackerItem.otherMultiplier * 1.2,
        ).maxDamage

        return if (observedDamage > typeBoostMax + 1) {
            if (isPhysical) "こだわりハチマキ" else "こだわりメガネ"
        } else {
            null
        }
    }

    /**
     * 相手が最低火力(無振り・下降補正・IV31)と仮定した場合の攻撃ダメージ最小乱数を返す。
     */
    fun computeMinOpponentDamage(
        belief: PokemonStatBelief,
        opponentMove: MoveEntity,
        playerDefender: BattleParticipant,
        opponentAttackRank: Int = 0,
        isCritical: Boolean = false,
        modifiersWithoutAttackerItem: DamageEstimationModifiers,
        itemMultiplier: Double = 1.0,
    ): Int {
        val power = opponentMove.power ?: 0
        val category = opponentMove.category.trim().lowercase()
        if (power <= 0 || modifiersWithoutAttackerItem.isImmune || category == "変化" || category == "status") {
            return 0
        }
        val isPhysical = category == "物理" || category == "physical"
        val atkType = if (isPhysical) StatType.ATTACK else StatType.SP_ATTACK
        val minStats = StatCalculator.calculateActualStats(
            base = belief.toBaseStatSet(),
            iv = StatSet.MAX_IV,
            ev = StatSet(0, 0, 0, 0, 0, 0),
            nature = NatureModifier(up = null, down = atkType),
            level = belief.level,
        )
        val rawAtk = if (isPhysical) minStats.attack else minStats.spAttack
        val rawDef = if (isPhysical) playerDefender.actualStats.defense else playerDefender.actualStats.spDefense
        val defRank = if (isPhysical) playerDefender.defenseRank else playerDefender.spDefenseRank
        val effAtk = max(1, (rawAtk * modifiersWithoutAttackerItem.attackStatMultiplier).roundToInt())
        val effDef = max(1, (rawDef * modifiersWithoutAttackerItem.defenseStatMultiplier).roundToInt())

        val isStab = (modifiersWithoutAttackerItem.effectiveMoveTypeId == belief.pokemon.type1Id) ||
            (belief.pokemon.type2Id != null && modifiersWithoutAttackerItem.effectiveMoveTypeId == belief.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = modifiersWithoutAttackerItem.effectiveMoveTypeId,
            defenderType1Id = playerDefender.pokemon.type1Id,
            defenderType2Id = playerDefender.pokemon.type2Id,
        )

        return DamageCalculator.calculate(
            level = belief.level,
            power = power,
            attackStat = effAtk,
            defenseStat = effDef,
            targetMaxHp = playerDefender.actualStats.hp,
            attackRank = opponentAttackRank,
            defenseRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = modifiersWithoutAttackerItem.isBurnedPhysical,
            otherMultiplier = modifiersWithoutAttackerItem.otherMultiplier * itemMultiplier,
        ).minDamage
    }

    /**
     * 相手から受けた実ダメージが「こだわりハチマキ/メガネ・無振り下降補正」の最小乱数を下回る場合、
     * 該当するこだわり火力アイテム名を返して候補から除外する。
     */
    fun inferExcludedChoiceOffensiveItemFromDamage(
        belief: PokemonStatBelief,
        opponentMove: MoveEntity,
        playerDefender: BattleParticipant,
        observedDamage: Int,
        opponentAttackRank: Int = 0,
        isCritical: Boolean = false,
        modifiersWithoutAttackerItem: DamageEstimationModifiers,
    ): String? {
        val power = opponentMove.power ?: 0
        val category = opponentMove.category.trim().lowercase()
        if (power <= 0 || observedDamage <= 0 || modifiersWithoutAttackerItem.isImmune || isCritical || category == "変化" || category == "status") {
            return null
        }
        val choiceMin = computeMinOpponentDamage(
            belief = belief,
            opponentMove = opponentMove,
            playerDefender = playerDefender,
            opponentAttackRank = opponentAttackRank,
            isCritical = false,
            modifiersWithoutAttackerItem = modifiersWithoutAttackerItem,
            itemMultiplier = 1.5,
        )
        return if (choiceMin > 0 && observedDamage < choiceMin - 2) {
            val isPhysical = category == "物理" || category == "physical"
            if (isPhysical) "こだわりハチマキ" else "こだわりメガネ"
        } else {
            null
        }
    }

    /**
     * 相手が最大耐久(H252 B/D252+、半減きのみ/チョッキの可能性込み)と仮定した場合の、
     * こちらの攻撃技が与える最小乱数ダメージ(%)を返す（いのちのたま誤除外防止用）。
     */
    fun computeMaxBulkMinDamagePercent(
        belief: PokemonStatBelief,
        playerAttacker: BattleParticipant,
        playerMove: MoveEntity,
        opponentDefenseRank: Int = 0,
        isCritical: Boolean = false,
        modifiersWithoutDefenderItem: DamageEstimationModifiers,
        assumePossibleAssaultVest: Boolean = false,
        assumePossibleResistBerry: Boolean = false,
    ): Double {
        val power = playerMove.power ?: 0
        val category = playerMove.category.trim().lowercase()
        if (power <= 0 || modifiersWithoutDefenderItem.isImmune || category == "変化" || category == "status") {
            return 0.0
        }
        val isPhysical = category == "物理" || category == "physical"
        val defType = if (isPhysical) StatType.DEFENSE else StatType.SP_DEFENSE
        val maxBulkEv = if (isPhysical) StatSet(252, 0, 252, 0, 0, 0) else StatSet(252, 0, 0, 0, 252, 0)
        val maxBulkStats = StatCalculator.calculateActualStats(
            base = belief.toBaseStatSet(),
            iv = StatSet.MAX_IV,
            ev = maxBulkEv,
            nature = NatureModifier(up = defType, down = null),
            level = belief.level,
        )
        val maxHp = maxBulkStats.hp.coerceAtLeast(1)
        val rawAtk = if (isPhysical) playerAttacker.actualStats.attack else playerAttacker.actualStats.spAttack
        val atkRank = if (isPhysical) playerAttacker.attackRank else playerAttacker.spAttackRank
        val rawDef = if (isPhysical) maxBulkStats.defense else maxBulkStats.spDefense
        val vestMult = if (!isPhysical && assumePossibleAssaultVest) 1.5 else 1.0
        val effAtk = max(1, (rawAtk * modifiersWithoutDefenderItem.attackStatMultiplier).roundToInt())
        val effDef = max(1, (rawDef * modifiersWithoutDefenderItem.defenseStatMultiplier * vestMult).roundToInt())

        val isStab = (modifiersWithoutDefenderItem.effectiveMoveTypeId == playerAttacker.pokemon.type1Id) ||
            (playerAttacker.pokemon.type2Id != null && modifiersWithoutDefenderItem.effectiveMoveTypeId == playerAttacker.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = modifiersWithoutDefenderItem.effectiveMoveTypeId,
            defenderType1Id = belief.pokemon.type1Id,
            defenderType2Id = belief.pokemon.type2Id,
        )
        val berryMult = if (assumePossibleResistBerry && effectiveness > 1.0) 0.5 else 1.0

        val minDmg = DamageCalculator.calculate(
            level = playerAttacker.level,
            power = power,
            attackStat = effAtk,
            defenseStat = effDef,
            targetMaxHp = maxHp,
            attackRank = atkRank,
            defenseRank = opponentDefenseRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = modifiersWithoutDefenderItem.isBurnedPhysical,
            otherMultiplier = modifiersWithoutDefenderItem.otherMultiplier * berryMult,
        ).minDamage
        return (minDmg * 100.0) / maxHp
    }

    /**
     * 相手への特殊ダメージが「持ち物なし・H252 D252+」の最小乱数すら下回る場合、
     * とつげきチョッキ等の耐久アイテムを推定する。
     */
    fun inferDefensiveItemFromDamagePercent(
        belief: PokemonStatBelief,
        playerAttacker: BattleParticipant,
        playerMove: MoveEntity,
        observedPercent: Double,
        opponentDefenseRank: Int = 0,
        isCritical: Boolean = false,
        modifiersWithoutDefenderItem: DamageEstimationModifiers,
    ): String? {
        val power = playerMove.power ?: 0
        val category = playerMove.category.trim().lowercase()
        val isPhysical = category == "物理" || category == "physical"
        if (power <= 0 || isPhysical || observedPercent <= 0.0 || observedPercent >= 1.0 || modifiersWithoutDefenderItem.isImmune) {
            return null
        }

        val rawAtk = playerAttacker.actualStats.spAttack
        val effAtk = max(1, (rawAtk * modifiersWithoutDefenderItem.attackStatMultiplier).roundToInt())
        val isStab = (modifiersWithoutDefenderItem.effectiveMoveTypeId == playerAttacker.pokemon.type1Id) ||
                (playerAttacker.pokemon.type2Id != null && modifiersWithoutDefenderItem.effectiveMoveTypeId == playerAttacker.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = modifiersWithoutDefenderItem.effectiveMoveTypeId,
            defenderType1Id = belief.pokemon.type1Id,
            defenderType2Id = belief.pokemon.type2Id,
        )

        val maxBulkStats = StatCalculator.calculateActualStats(
            base = belief.toBaseStatSet(),
            iv = StatSet.MAX_IV,
            ev = StatSet(hp = 252, attack = 0, defense = 0, spAttack = 0, spDefense = 252, speed = 0),
            nature = NatureModifier(up = StatType.SP_DEFENSE, down = null),
            level = belief.level,
        )
        val unboostedDef = max(1, (maxBulkStats.spDefense * modifiersWithoutDefenderItem.defenseStatMultiplier).roundToInt())
        val unboostedMinPct = DamageCalculator.calculate(
            level = playerAttacker.level,
            power = power,
            attackStat = effAtk,
            defenseStat = unboostedDef,
            targetMaxHp = maxBulkStats.hp,
            attackRank = playerAttacker.spAttackRank,
            defenseRank = opponentDefenseRank,
            isCritical = isCritical,
            isStab = isStab,
            typeEffectiveness = effectiveness,
            isBurnedPhysical = false,
            otherMultiplier = modifiersWithoutDefenderItem.otherMultiplier,
        ).minPercentage

        val targetPct = observedPercent * 100.0
        // HPバーOCR誤差(2%)を差し引いてもH252D252+の最小乱数より明確に小さければチョッキ濃厚
        if (targetPct + 2.5 < unboostedMinPct) {
            val vestDef = max(1, (unboostedDef * 1.5).roundToInt())
            val vestMinPct = DamageCalculator.calculate(
                level = playerAttacker.level,
                power = power,
                attackStat = effAtk,
                defenseStat = vestDef,
                targetMaxHp = maxBulkStats.hp,
                attackRank = playerAttacker.spAttackRank,
                defenseRank = opponentDefenseRank,
                isCritical = isCritical,
                isStab = isStab,
                typeEffectiveness = effectiveness,
                isBurnedPhysical = false,
                otherMultiplier = modifiersWithoutDefenderItem.otherMultiplier,
            ).minPercentage
            if (vestMinPct <= targetPct + 2.5) {
                return "とつげきチョッキ"
            }
        }
        return null
    }

    /**
     * 同じ優先度の行動順から、相手の素早さ実数値の上限・下限を絞り込む。
     */
    fun updateFromTurnOrder(
        belief: PokemonStatBelief,
        playerEffectiveSpeed: Int,
        opponentSpeedRank: Int = 0,
        opponentMovedFirst: Boolean,
    ): PokemonStatBelief {
        val rankMult = DamageCalculator.getRankMultiplier(opponentSpeedRank).coerceAtLeast(0.01)

        return if (opponentMovedFirst) {
            val inferredMinRaw = ceil(playerEffectiveSpeed / rankMult).toInt()
            val nextMin = max(belief.minSpeedStat, inferredMinRaw).coerceAtMost(belief.maxSpeedStat)
            belief.copy(
                minSpeedStat = nextMin,
                notes = belief.notes + "先制観測: 相手S >= $nextMin（自S=$playerEffectiveSpeed）",
            )
        } else {
            val inferredMaxRaw = floor(playerEffectiveSpeed / rankMult).toInt()
            val nextMax = min(belief.maxSpeedStat, inferredMaxRaw).coerceAtLeast(belief.minSpeedStat)
            belief.copy(
                maxSpeedStat = nextMax,
                notes = belief.notes + "後攻観測: 相手S <= $nextMax（自S=$playerEffectiveSpeed）",
            )
        }
    }

    /**
     * 相手から受けた実ダメージから、相手のAまたはCの最小努力値を逆算し、
     * 残り努力値（510 - 使用EV）から素早さに割けるEV上限とS実数値上限を更新する。
     */
    fun updateFromDamageTaken(
        belief: PokemonStatBelief,
        opponentMove: MoveEntity,
        playerDefender: BattleParticipant,
        observedDamage: Int,
        opponentAttackRank: Int = 0,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
        attackStatMultiplier: Double = 1.0,
        defenseStatMultiplier: Double = 1.0,
        effectiveMoveTypeId: Int = opponentMove.typeId,
        isBurnedPhysical: Boolean = false,
    ): PokemonStatBelief {
        val power = opponentMove.power ?: 0
        val category = opponentMove.category.trim().lowercase()
        if (power <= 0 || observedDamage <= 0 || category == "変化" || category == "status") {
            return belief.copy(revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId)
        }

        val isPhysical = category == "物理" || category == "physical"
        val rawDefStat = if (isPhysical) playerDefender.actualStats.defense else playerDefender.actualStats.spDefense
        val defStat = max(1, (rawDefStat * defenseStatMultiplier).roundToInt())
        val defRank = if (isPhysical) playerDefender.defenseRank else playerDefender.spDefenseRank
        val isStab = (effectiveMoveTypeId == belief.pokemon.type1Id) ||
                (belief.pokemon.type2Id != null && effectiveMoveTypeId == belief.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = effectiveMoveTypeId,
            defenderType1Id = playerDefender.pokemon.type1Id,
            defenderType2Id = playerDefender.pokemon.type2Id,
        )

        val base = belief.toBaseStatSet()
        val atkType = if (isPhysical) StatType.ATTACK else StatType.SP_ATTACK

        val minEvWithBoost = findMinOffenseEv(
            base = base,
            level = belief.level,
            isPhysical = isPhysical,
            nature = NatureModifier(up = atkType, down = null),
            power = power,
            defStat = defStat,
            targetMaxHp = playerDefender.actualStats.hp,
            atkRank = opponentAttackRank,
            defRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            effectiveness = effectiveness,
            attackStatMultiplier = attackStatMultiplier,
            isBurnedPhysical = isBurnedPhysical,
            otherMultiplier = otherMultiplier,
            observedDamage = observedDamage,
        )

        val minEvNeutral = findMinOffenseEv(
            base = base,
            level = belief.level,
            isPhysical = isPhysical,
            nature = NatureModifier(up = null, down = null),
            power = power,
            defStat = defStat,
            targetMaxHp = playerDefender.actualStats.hp,
            atkRank = opponentAttackRank,
            defRank = defRank,
            isCritical = isCritical,
            isStab = isStab,
            effectiveness = effectiveness,
            attackStatMultiplier = attackStatMultiplier,
            isBurnedPhysical = isBurnedPhysical,
            otherMultiplier = otherMultiplier,
            observedDamage = observedDamage,
        )

        val speedNaturePossible = belief.speedNatureStillPossible && (minEvNeutral != null)
        val requiredEv = minEvWithBoost ?: 252

        val updated = if (isPhysical) {
            belief.copy(
                revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId,
                minAttackEv = max(belief.minAttackEv, requiredEv),
                speedNatureStillPossible = speedNaturePossible,
                notes = belief.notes + "被ダメ${observedDamage}(${opponentMove.moveName}): 相手A努力値 >= $requiredEv",
            )
        } else {
            belief.copy(
                revealedMoveIds = belief.revealedMoveIds + opponentMove.moveId,
                minSpAttackEv = max(belief.minSpAttackEv, requiredEv),
                speedNatureStillPossible = speedNaturePossible,
                notes = belief.notes + "被ダメ${observedDamage}(${opponentMove.moveName}): 相手C努力値 >= $requiredEv",
            )
        }

        return recalculateSpeedCap(updated)
    }

    /**
     * 相手に与えたダメージ割合（0.0〜1.0）から、相手の耐久（H+B または H+D）に必要な最小EVを逆算し、
     * 素早さEV上限とS実数値上限を更新する。
     */
    fun updateFromDamageDealtPercent(
        belief: PokemonStatBelief,
        playerAttacker: BattleParticipant,
        playerMove: MoveEntity,
        observedPercent: Double,
        opponentDefenseRank: Int = 0,
        isCritical: Boolean = false,
        otherMultiplier: Double = 1.0,
        attackStatMultiplier: Double = 1.0,
        defenseStatMultiplier: Double = 1.0,
        effectiveMoveTypeId: Int = playerMove.typeId,
        isBurnedPhysical: Boolean? = null,
    ): PokemonStatBelief {
        val power = playerMove.power ?: 0
        val category = playerMove.category.trim().lowercase()
        if (power <= 0 || observedPercent <= 0.0 || observedPercent >= 1.0 || category == "変化" || category == "status") {
            return belief
        }

        val isPhysical = category == "物理" || category == "physical"
        val rawAtkStat = if (isPhysical) playerAttacker.actualStats.attack else playerAttacker.actualStats.spAttack
        val atkStat = max(1, (rawAtkStat * attackStatMultiplier).roundToInt())
        val atkRank = if (isPhysical) playerAttacker.attackRank else playerAttacker.spAttackRank
        val isStab = (effectiveMoveTypeId == playerAttacker.pokemon.type1Id) ||
                (playerAttacker.pokemon.type2Id != null && effectiveMoveTypeId == playerAttacker.pokemon.type2Id)
        val effectiveness = typeChart.getMultiplier(
            moveTypeId = effectiveMoveTypeId,
            defenderType1Id = belief.pokemon.type1Id,
            defenderType2Id = belief.pokemon.type2Id,
        )
        val burnedPhysical = isBurnedPhysical ?: (isPhysical && playerAttacker.effectivelyBurned)

        val base = belief.toBaseStatSet()
        val defType = if (isPhysical) StatType.DEFENSE else StatType.SP_DEFENSE
        val targetPct = observedPercent * 100.0

        var bestTotalBulkEv = Int.MAX_VALUE
        var bestHpEv = 0
        var bestDefEv = 0
        var canSurviveNeutralNature = false

        for (hpEv in 0..252 step 8) {
            for (defEv in 0..252 step 8) {
                val evSet = if (isPhysical) {
                    StatSet(hp = hpEv, attack = 0, defense = defEv, spAttack = 0, spDefense = 0, speed = 0)
                } else {
                    StatSet(hp = hpEv, attack = 0, defense = 0, spAttack = 0, spDefense = defEv, speed = 0)
                }

                val boostedStats = StatCalculator.calculateActualStats(
                    base = base,
                    iv = StatSet.MAX_IV,
                    ev = evSet,
                    nature = NatureModifier(up = defType, down = null),
                    level = belief.level,
                )
                val boostedDefRaw = if (isPhysical) boostedStats.defense else boostedStats.spDefense
                val boostedDef = max(1, (boostedDefRaw * defenseStatMultiplier).roundToInt())
                val resBoosted = DamageCalculator.calculate(
                    level = playerAttacker.level,
                    power = power,
                    attackStat = atkStat,
                    defenseStat = boostedDef,
                    targetMaxHp = boostedStats.hp,
                    attackRank = atkRank,
                    defenseRank = opponentDefenseRank,
                    isCritical = isCritical,
                    isStab = isStab,
                    typeEffectiveness = effectiveness,
                    isBurnedPhysical = burnedPhysical,
                    otherMultiplier = otherMultiplier,
                )

                if (resBoosted.minPercentage <= targetPct + 1.0) {
                    val sumEv = hpEv + defEv
                    if (sumEv < bestTotalBulkEv) {
                        bestTotalBulkEv = sumEv
                        bestHpEv = hpEv
                        bestDefEv = defEv
                    }
                }

                if (!canSurviveNeutralNature) {
                    val neutralStats = StatCalculator.calculateActualStats(
                        base = base,
                        iv = StatSet.MAX_IV,
                        ev = evSet,
                        nature = NatureModifier(up = null, down = null),
                        level = belief.level,
                    )
                    val neutralDefRaw = if (isPhysical) neutralStats.defense else neutralStats.spDefense
                    val neutralDef = max(1, (neutralDefRaw * defenseStatMultiplier).roundToInt())
                    val resNeutral = DamageCalculator.calculate(
                        level = playerAttacker.level,
                        power = power,
                        attackStat = atkStat,
                        defenseStat = neutralDef,
                        targetMaxHp = neutralStats.hp,
                        attackRank = atkRank,
                        defenseRank = opponentDefenseRank,
                        isCritical = isCritical,
                        isStab = isStab,
                        typeEffectiveness = effectiveness,
                        isBurnedPhysical = burnedPhysical,
                        otherMultiplier = otherMultiplier,
                    )
                    if (resNeutral.minPercentage <= targetPct + 1.0) {
                        canSurviveNeutralNature = true
                    }
                }
            }
        }

        if (bestTotalBulkEv == Int.MAX_VALUE) {
            return belief
        }

        val updated = if (isPhysical) {
            belief.copy(
                minHpEv = max(belief.minHpEv, bestHpEv),
                minDefenseEv = max(belief.minDefenseEv, bestDefEv),
                speedNatureStillPossible = belief.speedNatureStillPossible && canSurviveNeutralNature,
                notes = belief.notes + "与ダメ${"%.1f".format(targetPct)}%(${playerMove.moveName}): 耐久EV下限 H$bestHpEv/B$bestDefEv",
            )
        } else {
            belief.copy(
                minHpEv = max(belief.minHpEv, bestHpEv),
                minSpDefenseEv = max(belief.minSpDefenseEv, bestDefEv),
                speedNatureStillPossible = belief.speedNatureStillPossible && canSurviveNeutralNature,
                notes = belief.notes + "与ダメ${"%.1f".format(targetPct)}%(${playerMove.moveName}): 耐久EV下限 H$bestHpEv/D$bestDefEv",
            )
        }

        return recalculateSpeedCap(updated)
    }

    private fun recalculateSpeedCap(belief: PokemonStatBelief): PokemonStatBelief {
        val remainingEv = (510 - belief.minUsedNonSpeedEv).coerceIn(0, 252)
        val maxSpeedEv = (remainingEv / 4) * 4

        val nature = if (belief.speedNatureStillPossible) {
            NatureModifier(up = StatType.SPEED, down = null)
        } else {
            NatureModifier(up = null, down = null)
        }

        val cappedMaxSpeed = StatCalculator.calculateActualStats(
            base = belief.toBaseStatSet(),
            iv = StatSet.MAX_IV,
            ev = StatSet(0, 0, 0, 0, 0, maxSpeedEv),
            nature = nature,
            level = belief.level,
        ).speed

        val nextMax = min(belief.maxSpeedStat, cappedMaxSpeed).coerceAtLeast(belief.minSpeedStat)
        return belief.copy(
            maxPossibleSpeedEv = min(belief.maxPossibleSpeedEv, maxSpeedEv),
            maxSpeedStat = nextMax,
        )
    }

    private fun findMinOffenseEv(
        base: StatSet,
        level: Int,
        isPhysical: Boolean,
        nature: NatureModifier,
        power: Int,
        defStat: Int,
        targetMaxHp: Int,
        atkRank: Int,
        defRank: Int,
        isCritical: Boolean,
        isStab: Boolean,
        effectiveness: Double,
        attackStatMultiplier: Double,
        isBurnedPhysical: Boolean,
        otherMultiplier: Double,
        observedDamage: Int,
    ): Int? {
        for (ev in 0..252 step 4) {
            val evSet = if (isPhysical) {
                StatSet(0, ev, 0, 0, 0, 0)
            } else {
                StatSet(0, 0, 0, ev, 0, 0)
            }
            val stats = StatCalculator.calculateActualStats(
                base = base,
                iv = StatSet.MAX_IV,
                ev = evSet,
                nature = nature,
                level = level,
            )
            val rawAtk = if (isPhysical) stats.attack else stats.spAttack
            val atkStat = max(1, (rawAtk * attackStatMultiplier).roundToInt())
            val dmg = DamageCalculator.calculate(
                level = level,
                power = power,
                attackStat = atkStat,
                defenseStat = defStat,
                targetMaxHp = targetMaxHp,
                attackRank = atkRank,
                defenseRank = defRank,
                isCritical = isCritical,
                isStab = isStab,
                typeEffectiveness = effectiveness,
                isBurnedPhysical = isBurnedPhysical,
                otherMultiplier = otherMultiplier,
            )
            if (dmg.maxDamage >= observedDamage) {
                return ev
            }
        }
        return null
    }

    private fun PokemonStatBelief.toBaseStatSet(): StatSet = StatSet(
        hp = pokemon.baseHp,
        attack = pokemon.baseAtk,
        defense = pokemon.baseDef,
        spAttack = pokemon.baseSpa,
        spDefense = pokemon.baseSpd,
        speed = pokemon.baseSpe,
    )

    private companion object {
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
    }
}