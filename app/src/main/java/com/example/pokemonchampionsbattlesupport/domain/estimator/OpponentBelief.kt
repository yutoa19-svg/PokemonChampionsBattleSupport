package com.example.pokemonchampionsbattlesupport.domain.estimator

import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.model.StatType

/**
 * 使用率データ（meta_priors.json 等）から初期仮定（事前分布）を読み込むための型ヒント。
 */
data class UsageSpreadHint(
    val label: String,
    val usageRate: Double,
    val ev: StatSet,
    val nature: NatureModifier,
)

data class PokemonStatBelief(
    val pokemon: PokemonEntity,
    val level: Int = 50,
    val revealedMoveIds: Set<Int> = emptySet(),
    val minHpEv: Int = 0,
    val minAttackEv: Int = 0,
    val minDefenseEv: Int = 0,
    val minSpAttackEv: Int = 0,
    val minSpDefenseEv: Int = 0,
    val minSpeedStat: Int,
    val maxSpeedStat: Int,
    val maxPossibleSpeedEv: Int = 252,
    val speedNatureStillPossible: Boolean = true,
    val notes: List<String> = emptyList(),
) {
    /**
     * 推定された耐久・火力の最小EV合計から逆算した、残り努力値の余裕。
     */
    val minUsedNonSpeedEv: Int
        get() = (minHpEv + minAttackEv + minDefenseEv + minSpAttackEv + minSpDefenseEv).coerceAtMost(510)

    val speedRangeText: String
        get() = if (minSpeedStat == maxSpeedStat) {
            "S実数値: $minSpeedStat 確定"
        } else {
            "S実数値: $minSpeedStat 〜 $maxSpeedStat（S努力値上限: $maxPossibleSpeedEv）"
        }

    /**
     * 現在の制約（努力値下限・S実数値上下限・S補正可否）と任意の使用率ヒントから、
     * 計算エンジンに渡す最も妥当な努力値・性格を組み立てる。
     */
    fun toEstimatedEvAndNature(
        preferredHint: UsageSpreadHint? = null,
    ): Pair<StatSet, NatureModifier> {
        val base = toBaseStatSet()
        val isPhysical = when {
            minAttackEv > minSpAttackEv -> true
            minSpAttackEv > minAttackEv -> false
            else -> pokemon.baseAtk >= pokemon.baseSpa
        }
        val isBulky = (minHpEv + minDefenseEv + minSpDefenseEv) >= 160 &&
                maxOf(minAttackEv, minSpAttackEv) <= 84

        var hpEv: Int
        var atkEv: Int
        var defEv: Int
        var spaEv: Int
        var spdEv: Int
        var speEv: Int
        var nature: NatureModifier

        if (preferredHint != null) {
            hpEv = maxOf(preferredHint.ev.hp, minHpEv)
            atkEv = maxOf(preferredHint.ev.attack, minAttackEv)
            defEv = maxOf(preferredHint.ev.defense, minDefenseEv)
            spaEv = maxOf(preferredHint.ev.spAttack, minSpAttackEv)
            spdEv = maxOf(preferredHint.ev.spDefense, minSpDefenseEv)
            speEv = preferredHint.ev.speed.coerceAtMost(maxPossibleSpeedEv)
            nature = preferredHint.nature
            if (nature.up == StatType.SPEED && !speedNatureStillPossible) {
                nature = defaultNonSpeedNature(isPhysical, isBulky)
            }
        } else {
            hpEv = minHpEv
            atkEv = minAttackEv
            defEv = minDefenseEv
            spaEv = minSpAttackEv
            spdEv = minSpDefenseEv
            speEv = 0

            // まだ配分ヒントが無い場合の役割ベース初期配分
            if (isBulky) {
                hpEv = maxOf(hpEv, 252)
                if (minDefenseEv >= minSpDefenseEv) {
                    defEv = maxOf(defEv, 252)
                } else {
                    spdEv = maxOf(spdEv, 252)
                }
                nature = defaultNonSpeedNature(isPhysical, isBulky = true)
            } else {
                if (isPhysical) {
                    atkEv = maxOf(atkEv, 252)
                } else {
                    spaEv = maxOf(spaEv, 252)
                }
                speEv = if (pokemon.baseSpe >= 70) maxPossibleSpeedEv else minOf(maxPossibleSpeedEv, 4)
                nature = if (speedNatureStillPossible && pokemon.baseSpe >= 85 && speEv >= 180) {
                    NatureModifier(
                        up = StatType.SPEED,
                        down = if (isPhysical) StatType.SP_ATTACK else StatType.ATTACK,
                    )
                } else {
                    defaultNonSpeedNature(isPhysical, isBulky = false)
                }
            }
        }

        // 合計努力値が510を超えないよう、観測下限を守りつつ余剰を削る
        fun trimTo510(protectSpeed: Boolean) {
            var excess = (hpEv + atkEv + defEv + spaEv + spdEv + speEv) - 510
            if (excess <= 0) return

            fun reduce(current: Int, floorMin: Int): Int {
                if (excess <= 0) return current
                val removable = (current - floorMin).coerceAtLeast(0)
                val cut = minOf(removable, excess)
                excess -= cut
                return current - cut
            }

            if (isPhysical) {
                spaEv = reduce(spaEv, minSpAttackEv)
            } else {
                atkEv = reduce(atkEv, minAttackEv)
            }
            if (!protectSpeed) {
                speEv = reduce(speEv, 0)
            }
            spdEv = reduce(spdEv, minSpDefenseEv)
            defEv = reduce(defEv, minDefenseEv)
            hpEv = reduce(hpEv, minHpEv)
            if (isPhysical) {
                atkEv = reduce(atkEv, minAttackEv)
            } else {
                spaEv = reduce(spaEv, minSpAttackEv)
            }
            if (protectSpeed) {
                speEv = reduce(speEv, 0)
            }
        }

        trimTo510(protectSpeed = false)

        // 観測された S 実数値の範囲 [minSpeedStat, maxSpeedStat] に収まるよう S 努力値・性格を調整
        fun calcSpeed(evVal: Int, nat: NatureModifier): Int = StatCalculator.calculateActualStats(
            base = base,
            iv = StatSet.MAX_IV,
            ev = StatSet(0, 0, 0, 0, 0, evVal.coerceIn(0, 252)),
            nature = nat,
            level = level,
        ).speed

        var curSpeed = calcSpeed(speEv, nature)

        if (curSpeed > maxSpeedStat) {
            if (nature.up == StatType.SPEED && calcSpeed(0, nature) > maxSpeedStat) {
                nature = defaultNonSpeedNature(isPhysical, isBulky)
            }
            val bestEv = (maxPossibleSpeedEv downTo 0 step 4).firstOrNull { evVal ->
                calcSpeed(evVal, nature) <= maxSpeedStat
            } ?: 0
            speEv = bestEv
            if (calcSpeed(speEv, nature) > maxSpeedStat && nature.up == StatType.SPEED) {
                nature = defaultNonSpeedNature(isPhysical, isBulky)
                speEv = (maxPossibleSpeedEv downTo 0 step 4).firstOrNull { evVal ->
                    calcSpeed(evVal, nature) <= maxSpeedStat
                } ?: 0
            }
            // S から浮いた努力値を HP へ再配分
            val spare = (510 - (hpEv + atkEv + defEv + spaEv + spdEv + speEv)).coerceAtLeast(0)
            hpEv = (hpEv + spare).coerceAtMost(252)
        } else if (curSpeed < minSpeedStat) {
            var fittedEv = (0..maxPossibleSpeedEv step 4).firstOrNull { evVal ->
                calcSpeed(evVal, nature) >= minSpeedStat
            }
            if (fittedEv == null && speedNatureStillPossible && nature.up != StatType.SPEED) {
                val speedNat = NatureModifier(
                    up = StatType.SPEED,
                    down = if (isPhysical) StatType.SP_ATTACK else StatType.ATTACK,
                )
                fittedEv = (0..maxPossibleSpeedEv step 4).firstOrNull { evVal ->
                    calcSpeed(evVal, speedNat) >= minSpeedStat
                }
                if (fittedEv != null) {
                    nature = speedNat
                }
            }
            speEv = (fittedEv ?: maxPossibleSpeedEv).coerceIn(0, maxPossibleSpeedEv)
            trimTo510(protectSpeed = true)
        }

        // 余り努力値が 4 以上あれば HP に補填
        val finalRemaining = (510 - (hpEv + atkEv + defEv + spaEv + spdEv + speEv)).coerceAtLeast(0)
        if (finalRemaining >= 4 && hpEv < 252) {
            hpEv = (hpEv + finalRemaining).coerceAtMost(252)
        }

        val finalEv = StatSet(
            hp = hpEv.coerceIn(0, 252),
            attack = atkEv.coerceIn(0, 252),
            defense = defEv.coerceIn(0, 252),
            spAttack = spaEv.coerceIn(0, 252),
            spDefense = spdEv.coerceIn(0, 252),
            speed = speEv.coerceIn(0, 252),
        )
        return finalEv to nature
    }

    /**
     * メガシンカ後の種族値に合わせて素早さ上下限を再計算し、これまでの判明技・EV下限を引き継ぐ。
     */
    fun withMegaForm(megaPokemon: PokemonEntity): PokemonStatBelief {
        val fresh = initial(megaPokemon, level)
        val remainingEv = (510 - minUsedNonSpeedEv).coerceIn(0, 252)
        val cappedEv = minOf(maxPossibleSpeedEv, (remainingEv / 4) * 4)
        val capNature = if (speedNatureStillPossible) {
            NatureModifier(up = StatType.SPEED, down = null)
        } else {
            NatureModifier(up = null, down = null)
        }
        val cappedMax = StatCalculator.calculateActualStats(
            base = StatSet(
                hp = megaPokemon.baseHp,
                attack = megaPokemon.baseAtk,
                defense = megaPokemon.baseDef,
                spAttack = megaPokemon.baseSpa,
                spDefense = megaPokemon.baseSpd,
                speed = megaPokemon.baseSpe,
            ),
            iv = StatSet.MAX_IV,
            ev = StatSet(0, 0, 0, 0, 0, cappedEv),
            nature = capNature,
            level = level,
        ).speed

        return copy(
            pokemon = megaPokemon,
            minSpeedStat = fresh.minSpeedStat,
            maxSpeedStat = minOf(fresh.maxSpeedStat, cappedMax).coerceAtLeast(fresh.minSpeedStat),
            maxPossibleSpeedEv = cappedEv,
            notes = notes + "メガシンカにより種族値・S範囲を再計算",
        )
    }

    private fun defaultNonSpeedNature(isPhysical: Boolean, isBulky: Boolean): NatureModifier {
        return when {
            isBulky && minDefenseEv >= minSpDefenseEv -> NatureModifier(
                up = StatType.DEFENSE,
                down = if (isPhysical) StatType.SP_ATTACK else StatType.ATTACK,
            )
            isBulky -> NatureModifier(
                up = StatType.SP_DEFENSE,
                down = if (isPhysical) StatType.SP_ATTACK else StatType.ATTACK,
            )
            isPhysical -> NatureModifier(up = StatType.ATTACK, down = StatType.SP_ATTACK)
            else -> NatureModifier(up = StatType.SP_ATTACK, down = StatType.ATTACK)
        }
    }

    private fun toBaseStatSet(): StatSet = StatSet(
        hp = pokemon.baseHp,
        attack = pokemon.baseAtk,
        defense = pokemon.baseDef,
        spAttack = pokemon.baseSpa,
        spDefense = pokemon.baseSpd,
        speed = pokemon.baseSpe,
    )

    companion object {
        fun initial(
            pokemon: PokemonEntity,
            level: Int = 50,
        ): PokemonStatBelief {
            val base = StatSet(
                hp = pokemon.baseHp,
                attack = pokemon.baseAtk,
                defense = pokemon.baseDef,
                spAttack = pokemon.baseSpa,
                spDefense = pokemon.baseSpd,
                speed = pokemon.baseSpe,
            )
            // 最遅（個体値0・無振り・下降補正）〜最速（個体値31・252振り・上昇補正）
            val minSpeed = StatCalculator.calculateActualStats(
                base = base,
                iv = StatSet(0, 0, 0, 0, 0, 0),
                ev = StatSet.ZERO_EV,
                nature = NatureModifier(up = null, down = StatType.SPEED),
                level = level,
            ).speed

            val maxSpeed = StatCalculator.calculateActualStats(
                base = base,
                iv = StatSet.MAX_IV,
                ev = StatSet(0, 0, 0, 0, 0, 252),
                nature = NatureModifier(up = StatType.SPEED, down = null),
                level = level,
            ).speed

            return PokemonStatBelief(
                pokemon = pokemon,
                level = level,
                minSpeedStat = minSpeed,
                maxSpeedStat = maxSpeed,
                maxPossibleSpeedEv = 252,
            )
        }
    }
}