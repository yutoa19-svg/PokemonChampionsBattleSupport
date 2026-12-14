package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class MegaFormSpec(
    val formPokemonId: Int,
    val baseDexNo: Int,
    val pokemonName: String,
    val formName: String,
    val variant: String, // "", "X", "Y", "Z"
    val implemented: Boolean,
    val type1Id: Int?,
    val type2Id: Int?, // 単タイプ化（メガガブリアスZ等）を表現するため null をそのまま上書きする
    val ability1Id: Int?,
    val baseHp: Int?,
    val baseAtk: Int?,
    val baseDef: Int?,
    val baseSpa: Int?,
    val baseSpd: Int?,
    val baseSpe: Int?,
    val basePokemonId: Int? = null,
    val megaStoneItemId: Int? = null,
    val megaStoneName: String? = null,
    val weightKg: Double? = null,
) {
    /**
     * 元の PokemonEntity にメガシンカ後のタイプ・特性・種族値を適用したコピーを返す。
     * pokemonId・pokemonName は元の値を維持し、DB参照や履歴保存との整合性を保つ。
     */
    fun applyTo(base: PokemonEntity): PokemonEntity = base.copy(
        type1Id = type1Id ?: base.type1Id,
        type2Id = type2Id,
        ability1Id = ability1Id ?: base.ability1Id,
        ability2Id = null,
        ability3Id = null,
        baseHp = baseHp ?: base.baseHp,
        baseAtk = baseAtk ?: base.baseAtk,
        baseDef = baseDef ?: base.baseDef,
        baseSpa = baseSpa ?: base.baseSpa,
        baseSpd = baseSpd ?: base.baseSpd,
        baseSpe = baseSpe ?: base.baseSpe,
    )
}

/**
 * pokemon_master.db の mega_evolutions テーブルを優先して読み込み（未取得時は assets/mega_forms.json へフォールバック）、
 * 対戦中のメガシンカ検知イベントや持ち物IDから該当するメガシンカ形態を解決するレジストリ。
 */
class MegaFormRegistry(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var isLoaded = false
    private var loadedFromDatabase = false
    private var forms: List<MegaFormSpec> = emptyList()
    private var formsByBasePokemonId: Map<Int, List<MegaFormSpec>> = emptyMap()
    private var formsByItemId: Map<Int, List<MegaFormSpec>> = emptyMap()
    private var formsByName: Map<String, List<MegaFormSpec>> = emptyMap()
    private var formsByDexNo: Map<Int, List<MegaFormSpec>> = emptyMap()

    suspend fun preload() {
        if (isLoaded) return
        val dbForms = withContext(Dispatchers.IO) { loadFromDatabaseSuspend() }
        synchronized(this) {
            if (isLoaded) return
            if (dbForms.isNotEmpty()) {
                applyLoadedForms(dbForms, fromDatabase = true)
            } else {
                applyLoadedForms(loadFromAssets(), fromDatabase = false)
            }
        }
    }

    fun ensureLoaded() {
        if (isLoaded) return
        synchronized(this) {
            if (isLoaded) return
            val dbForms = runBlocking(Dispatchers.IO) { loadFromDatabaseSuspend() }
            if (dbForms.isNotEmpty()) {
                applyLoadedForms(dbForms, fromDatabase = true)
            } else {
                applyLoadedForms(loadFromAssets(), fromDatabase = false)
            }
        }
    }

    private fun applyLoadedForms(loaded: List<MegaFormSpec>, fromDatabase: Boolean) {
        forms = loaded
        loadedFromDatabase = fromDatabase
        formsByBasePokemonId = loaded
            .filter { it.basePokemonId != null }
            .groupBy { it.basePokemonId!! }
        formsByItemId = loaded
            .filter { it.megaStoneItemId != null }
            .groupBy { it.megaStoneItemId!! }
        formsByName = loaded.groupBy { normalizeName(it.pokemonName) }
        formsByDexNo = loaded.groupBy { it.baseDexNo }
        isLoaded = true
    }

    fun allForms(): List<MegaFormSpec> {
        ensureLoaded()
        return forms
    }

    /**
     * 持ち物ID（メガストーンID）と元のポケモンIDからメガシンカ形態を厳密に特定する。
     */
    fun findMegaFormByItemId(
        basePokemonId: Int,
        itemId: Int,
    ): MegaFormSpec? {
        ensureLoaded()
        return formsByItemId[itemId]
            ?.firstOrNull { it.basePokemonId == basePokemonId }
    }

    /**
     * ポケモンID・ポケモン名・メガストーン名からメガシンカ形態を特定する。
     * 未登録の場合は null を返し、元の姿のまま安全に計算を続行できるようにする。
     */
    fun findMegaForm(
        basePokemonId: Int?,
        pokemonName: String,
        megaStoneName: String?,
    ): MegaFormSpec? {
        ensureLoaded()
        if (forms.isEmpty()) return null

        val candidates: List<MegaFormSpec> = when {
            basePokemonId != null && loadedFromDatabase -> {
                // DBロード時は base_pokemon_id で厳密一致（リージョンフォーム誤爆を防止）
                formsByBasePokemonId[basePokemonId]
                    ?: forms.firstOrNull { it.formPokemonId == basePokemonId }?.let { listOf(it) }
                    ?: return null
            }
            else -> {
                val normalizedName = normalizeName(pokemonName)
                formsByName[normalizedName]
                    ?: basePokemonId?.let { formsByDexNo[it % 10000] }
                    ?: return null
            }
        }

        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        // 1. メガストーン名の完全一致を最優先
        if (!megaStoneName.isNullOrBlank()) {
            val normalizedStone = megaStoneName.trim().replace(" ", "").replace("\u3000", "")
            candidates.firstOrNull {
                it.megaStoneName?.replace(" ", "")?.replace("\u3000", "") == normalizedStone
            }?.let { return it }
        }

        // 2. 分岐文字の完全一致（"" / "X" / "Y" / "Z"）
        val requestedVariant = extractVariant(megaStoneName)
        candidates.firstOrNull { it.variant.equals(requestedVariant, ignoreCase = true) }
            ?.let { return it }

        // 3. ストーン名に分岐文字が無い場合は通常メガ（variant == ""）を優先
        if (requestedVariant.isEmpty()) {
            return candidates.firstOrNull { it.variant.isEmpty() } ?: candidates.first()
        }

        return candidates.first()
    }

    private suspend fun loadFromDatabaseSuspend(): List<MegaFormSpec> {
        return try {
            AppDatabase.getInstance(appContext)
                .megaEvolutionDao()
                .getAllWithDetails()
                .map { MasterDataMapper.toMegaFormSpec(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadFromAssets(): List<MegaFormSpec> {
        val rawJson = try {
            appContext.assets.open(ASSET_FILE_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            return emptyList()
        }

        return try {
            val array = JSONArray(rawJson)
            val result = ArrayList<MegaFormSpec>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val formId = obj.optIntOrNull("formPokemonId") ?: continue
                val name = obj.optString("pokemonName", "").trim()
                if (name.isEmpty()) continue
                result.add(
                    MegaFormSpec(
                        formPokemonId = formId,
                        baseDexNo = obj.optIntOrNull("baseDexNo") ?: (formId % 10000),
                        pokemonName = name,
                        formName = obj.optString("formName", "メガシンカ").trim(),
                        variant = obj.optString("variant", "").trim().uppercase(),
                        implemented = obj.optBoolean("implemented", true),
                        type1Id = obj.optIntOrNull("type1Id"),
                        type2Id = obj.optIntOrNull("type2Id"),
                        ability1Id = obj.optIntOrNull("ability1Id"),
                        baseHp = obj.optIntOrNull("baseHp"),
                        baseAtk = obj.optIntOrNull("baseAtk"),
                        baseDef = obj.optIntOrNull("baseDef"),
                        baseSpa = obj.optIntOrNull("baseSpa"),
                        baseSpd = obj.optIntOrNull("baseSpd"),
                        baseSpe = obj.optIntOrNull("baseSpe"),
                    ),
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalizeName(raw: String): String {
        val withoutParens = raw.substringBefore('(').substringBefore('（')
        val trimmed = withoutParens.trim().replace(" ", "").replace("\u3000", "")
        return when {
            trimmed == "メガニウム" -> "メガニウム"
            trimmed.startsWith("メガ") && trimmed.length > 2 -> trimmed.removePrefix("メガ")
            else -> trimmed
        }
    }

    private fun extractVariant(megaStoneName: String?): String {
        return MasterDataMapper.extractMegaVariant(megaStoneName)
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return try {
            getInt(key)
        } catch (_: Exception) {
            optString(key).trim().toIntOrNull()
        }
    }

    private companion object {
        const val ASSET_FILE_NAME = "mega_forms.json"
    }
}