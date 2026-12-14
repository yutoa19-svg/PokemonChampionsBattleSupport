package com.example.pokemonchampionsbattlesupport.domain.model

enum class StatType {
    HP, ATTACK, DEFENSE, SP_ATTACK, SP_DEFENSE, SPEED
}

data class StatSet(
    val hp: Int,
    val attack: Int,
    val defense: Int,
    val spAttack: Int,
    val spDefense: Int,
    val speed: Int
) {
    val total: Int
        get() = hp + attack + defense + spAttack + spDefense + speed

    fun clampedPoints(): StatSet = StatSet(
        hp = hp.coerceIn(0, MAX_STAT_POINTS),
        attack = attack.coerceIn(0, MAX_STAT_POINTS),
        defense = defense.coerceIn(0, MAX_STAT_POINTS),
        spAttack = spAttack.coerceIn(0, MAX_STAT_POINTS),
        spDefense = spDefense.coerceIn(0, MAX_STAT_POINTS),
        speed = speed.coerceIn(0, MAX_STAT_POINTS),
    )

    companion object {
        const val FIXED_IV = 31
        const val MAX_STAT_POINTS = 32
        const val MAX_TOTAL_STAT_POINTS = 66

        // 個体値は31固定
        val MAX_IV = StatSet(FIXED_IV, FIXED_IV, FIXED_IV, FIXED_IV, FIXED_IV, FIXED_IV)

        // 無振り能力ポイント（すべて0）
        val ZERO_EV = StatSet(0, 0, 0, 0, 0, 0)
        val ZERO_POINTS = ZERO_EV

        /**
         * 旧努力値（0..252）または既に0..32の能力ポイント値を能力ポイント（0..32）へ正規化する。
         */
        fun normalizePoints(raw: StatSet): StatSet {
            val values = listOf(raw.hp, raw.attack, raw.defense, raw.spAttack, raw.spDefense, raw.speed)
            val isLegacyEvScale = values.any { it > MAX_STAT_POINTS }
            if (!isLegacyEvScale) {
                return raw.clampedPoints()
            }
            fun convert(ev: Int): Int {
                if (ev <= 0) return 0
                return ((ev + 4) / 8).coerceIn(0, MAX_STAT_POINTS)
            }
            return StatSet(
                hp = convert(raw.hp),
                attack = convert(raw.attack),
                defense = convert(raw.defense),
                spAttack = convert(raw.spAttack),
                spDefense = convert(raw.spDefense),
                speed = convert(raw.speed),
            )
        }
    }
}