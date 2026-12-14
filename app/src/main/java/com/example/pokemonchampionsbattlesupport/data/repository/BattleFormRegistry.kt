package com.example.pokemonchampionsbattlesupport.data.repository

import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity

enum class BattleFormTrigger {
    LOG_TEXT,      // 行動ログ（「ブレードフォルムに」「はらぺこもように」等）
    WEATHER,       // 天候変化・天候終了（ポワルン等）
    MANUAL_TOGGLE, // オーバーレイからの手動切替
}

data class BattleFormSpec(
    val basePokemonName: String,
    val formKey: String,
    val formDisplayName: String,
    val isDefaultForm: Boolean = false,
    val resetOnSwitchOut: Boolean = true,
    val trigger: BattleFormTrigger,
    val logKeywords: List<String> = emptyList(),
    val type1Name: String? = null,
    val type2Name: String? = null,
    val keepOriginalType2: Boolean = true,
    val moveTypeOverrides: Map<String, String> = emptyMap(),
    val baseHp: Int? = null,
    val baseAtk: Int? = null,
    val baseDef: Int? = null,
    val baseSpa: Int? = null,
    val baseSpd: Int? = null,
    val baseSpe: Int? = null,
) {
    /**
     * 元の PokemonEntity にフォルムチェンジ後の種族値・タイプを適用したコピーを返す。
     * typeIdByName には DB のタイプ名 -> typeId マップを渡す。
     */
    fun applyTo(
        base: PokemonEntity,
        typeIdByName: Map<String, Int> = emptyMap(),
    ): PokemonEntity {
        val resolvedType1 = type1Name?.let { typeIdByName[it] } ?: base.type1Id
        val resolvedType2 = when {
            type2Name != null -> typeIdByName[type2Name]
            keepOriginalType2 -> base.type2Id
            else -> null
        }
        return base.copy(
            type1Id = resolvedType1,
            type2Id = resolvedType2,
            baseHp = baseHp ?: base.baseHp,
            baseAtk = baseAtk ?: base.baseAtk,
            baseDef = baseDef ?: base.baseDef,
            baseSpa = baseSpa ?: base.baseSpa,
            baseSpd = baseSpd ?: base.baseSpd,
            baseSpe = baseSpe ?: base.baseSpe,
        )
    }

    /**
     * モルペコの「オーラぐるま」など、フォルムによってタイプが変わる技の上書きタイプ名を返す。
     */
    fun resolveMoveTypeName(moveName: String): String? {
        val normalized = moveName.trim().replace(" ", "").replace(" ", "")
        return moveTypeOverrides[normalized]
    }

    /**
     * 技タイプの上書きがある場合に DB の typeId を返す（対象外なら null）。
     */
    fun resolveMoveTypeId(
        moveName: String,
        typeIdByName: Map<String, Int>,
    ): Int? {
        val overrideTypeName = resolveMoveTypeName(moveName) ?: return null
        return typeIdByName[overrideTypeName]
    }
}

object BattleFormRegistry {

    private val specs: List<BattleFormSpec> = listOf(
        // --- ギルガルド ---
        BattleFormSpec(
            basePokemonName = "ギルガルド",
            formKey = "aegislash_shield",
            formDisplayName = "シールドフォルム",
            isDefaultForm = true,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.LOG_TEXT,
            logKeywords = listOf("シールドフォルム", "キングシールド"),
            baseAtk = 50,
            baseDef = 140,
            baseSpa = 50,
            baseSpd = 140,
        ),
        BattleFormSpec(
            basePokemonName = "ギルガルド",
            formKey = "aegislash_blade",
            formDisplayName = "ブレードフォルム",
            isDefaultForm = false,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.LOG_TEXT,
            logKeywords = listOf("ブレードフォルム"),
            baseAtk = 140,
            baseDef = 50,
            baseSpa = 140,
            baseSpd = 50,
        ),

        // --- モルペコ ---
        BattleFormSpec(
            basePokemonName = "モルペコ",
            formKey = "morpeko_full",
            formDisplayName = "まんぷくもよう",
            isDefaultForm = true,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.LOG_TEXT,
            logKeywords = listOf("まんぷくもよう"),
            moveTypeOverrides = mapOf("オーラぐるま" to "でんき"),
        ),
        BattleFormSpec(
            basePokemonName = "モルペコ",
            formKey = "morpeko_hangry",
            formDisplayName = "はらぺこもよう",
            isDefaultForm = false,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.LOG_TEXT,
            logKeywords = listOf("はらぺこもよう"),
            moveTypeOverrides = mapOf("オーラぐるま" to "あく"),
        ),

        // --- ポワルン ---
        BattleFormSpec(
            basePokemonName = "ポワルン",
            formKey = "castform_normal",
            formDisplayName = "通常のすがた",
            isDefaultForm = true,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.WEATHER,
            logKeywords = listOf(
                "もとのすがた",
                "日差しがもとにもどった",
                "ひざしがもとにもどった",
                "雨がやんだ",
                "あめがやんだ",
                "雪がやんだ",
                "ゆきがやんだ",
                "あられがやんだ",
            ),
            type1Name = "ノーマル",
            keepOriginalType2 = false,
        ),
        BattleFormSpec(
            basePokemonName = "ポワルン",
            formKey = "castform_sunny",
            formDisplayName = "たいようのすがた",
            isDefaultForm = false,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.WEATHER,
            logKeywords = listOf("たいようのすがた", "日差しが強く", "ひざしがつよく"),
            type1Name = "ほのお",
            keepOriginalType2 = false,
        ),
        BattleFormSpec(
            basePokemonName = "ポワルン",
            formKey = "castform_rainy",
            formDisplayName = "あまみずのすがた",
            isDefaultForm = false,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.WEATHER,
            logKeywords = listOf("あまみずのすがた", "雨が降り", "あめがふり"),
            type1Name = "みず",
            keepOriginalType2 = false,
        ),
        BattleFormSpec(
            basePokemonName = "ポワルン",
            formKey = "castform_snowy",
            formDisplayName = "ゆきぐものすがた",
            isDefaultForm = false,
            resetOnSwitchOut = true,
            trigger = BattleFormTrigger.WEATHER,
            logKeywords = listOf("ゆきぐものすがた", "雪が降り", "ゆきがふり", "あられが降り", "あられがふり"),
            type1Name = "こおり",
            keepOriginalType2 = false,
        ),
    )

    private val specByKey: Map<String, BattleFormSpec> = specs.associateBy { it.formKey }

    fun formsFor(pokemonName: String): List<BattleFormSpec> {
        val base = normalizeBaseName(pokemonName)
        return specs.filter { it.basePokemonName == base }
    }

    fun findByKey(formKey: String?): BattleFormSpec? {
        if (formKey.isNullOrBlank()) return null
        return specByKey[formKey]
    }

    fun defaultFormFor(pokemonName: String): BattleFormSpec? {
        val candidates = formsFor(pokemonName)
        return candidates.firstOrNull { it.isDefaultForm } ?: candidates.firstOrNull()
    }

    /**
     * ポケモン交代時に呼び出し、リセット対象のフォルムであれば初期フォルムを返す。
     */
    fun onSwitchOut(pokemonName: String, currentFormKey: String?): BattleFormSpec? {
        val current = findByKey(currentFormKey) ?: return defaultFormFor(pokemonName)
        return if (current.resetOnSwitchOut) {
            defaultFormFor(pokemonName)
        } else {
            current
        }
    }

    /**
     * 行動ログ文字列から該当ポケモンのフォルム変化を検出する（空白ゆれを吸収）。
     */
    fun detectFromLog(pokemonName: String, logText: String): BattleFormSpec? {
        val candidates = formsFor(pokemonName)
        if (candidates.isEmpty() || logText.isBlank()) return null
        val normalizedLog = normalizeLogText(logText)
        return candidates.firstOrNull { spec ->
            spec.logKeywords.any { kw -> normalizedLog.contains(normalizeLogText(kw)) }
        }
    }

    /**
     * 現在のフォルムキーから次のフォルムへ切り替える（手動トグル用）。
     */
    fun nextForm(pokemonName: String, currentFormKey: String?): BattleFormSpec? {
        val candidates = formsFor(pokemonName)
        if (candidates.isEmpty()) return null
        val idx = candidates.indexOfFirst { it.formKey == currentFormKey }
        return candidates[(idx + 1) % candidates.size]
    }

    private fun normalizeBaseName(raw: String): String {
        return raw.trim()
            .substringBefore("(")
            .substringBefore("（")
            .trim()
    }

    private fun normalizeLogText(raw: String): String {
        return raw.trim()
            .replace(" ", "")
            .replace(" ", "")
    }
}