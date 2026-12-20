package com.example.pokemonchampionsbattlesupport.ui.common

import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity

data class MegaStoneOption(
    val item: ItemEntity,
    val megaPokemon: PokemonEntity,
    val variant: String,
)

object MegaStoneHelper {
    const val FALLBACK_MEGA_STONE_NAME = "フシギバナイト"
    const val UNIFIED_MEGA_STONE_LABEL = "メガストーン"

    private val MEGA_STONE_SUFFIX_REGEX = Regex("^(.+?)ナイト([XYZ])?$")

    private val NON_MEGA_PREFIX_SPECIES = setOf("メガニウム", "メガヤンマ")

    fun extractBaseSpeciesName(rawName: String): String {
        val stripped = rawName.trim()
            .replace('（', '(')
            .replace('）', ')')
            .substringBefore('(')
            .trim()
        if (stripped.startsWith("メガ") && stripped !in NON_MEGA_PREFIX_SPECIES) {
            return stripped
                .removePrefix("メガ")
                .replace(Regex("[XYZＸＹＺ]$"), "")
                .trim()
        }
        return stripped
    }

    private fun extractFormInner(rawName: String): String? {
        val normalized = rawName.trim()
            .replace('（', '(')
            .replace('）', ')')
        val match = Regex("^(.+?)\\((.+?)\\)$").matchEntire(normalized) ?: return null
        return match.groupValues[2].trim()
    }

    fun isMegaFormName(rawName: String): Boolean {
        val form = extractFormInner(rawName)
        if (form != null && form.startsWith("メガ")) return true
        val stripped = rawName.trim()
            .replace('（', '(')
            .replace('）', ')')
            .substringBefore('(')
            .trim()
        return stripped.startsWith("メガ") && stripped !in NON_MEGA_PREFIX_SPECIES
    }

    fun isMegaFormPokemon(pokemon: PokemonEntity): Boolean = isMegaFormName(pokemon.pokemonName)

    fun isRegionalFormName(rawName: String): Boolean {
        val form = extractFormInner(rawName) ?: return false
        return form.startsWith("アローラ") ||
                form.startsWith("ガラル") ||
                form.startsWith("ヒスイ") ||
                form.startsWith("パルデア")
    }

    fun extractMegaVariantFromPokemonName(rawName: String): String {
        val form = extractFormInner(rawName)
        val suffix = if (form != null && form.startsWith("メガ")) {
            form.removePrefix("メガシンカ").removePrefix("メガ").trim()
        } else if (isMegaFormName(rawName)) {
            rawName.trim()
                .replace('（', '(')
                .replace('）', ')')
                .substringBefore('(')
                .trim()
                .removePrefix("メガ")
                .trim()
        } else {
            return ""
        }
        return when {
            suffix.endsWith("X") -> "X"
            suffix.endsWith("Y") -> "Y"
            suffix.endsWith("Z") -> "Z"
            else -> ""
        }
    }

    fun isMegaStoneName(itemName: String?): Boolean {
        if (itemName.isNullOrBlank()) return false
        val trimmed = itemName.trim()
        if (trimmed == UNIFIED_MEGA_STONE_LABEL) return true
        return MEGA_STONE_SUFFIX_REGEX.matches(trimmed)
    }

    fun isMegaStoneItem(item: ItemEntity): Boolean {
        return isMegaStoneName(item.itemName)
    }

    fun findFallbackMegaStone(items: List<ItemEntity>): ItemEntity? {
        return items.firstOrNull { it.itemName == FALLBACK_MEGA_STONE_NAME }
            ?: items.firstOrNull { isMegaStoneItem(it) }
    }

    /**
     * 指定ポケモンに対応するメガストーンとメガシンカ姿の組み合わせ一覧を返す。
     * リザードン（X/Y）やガブリアス（通常/Z）のように複数メガシンカがある場合は複数件返る。
     */
    fun findMegaStoneOptionsForPokemon(
        basePokemon: PokemonEntity?,
        items: List<ItemEntity>,
        pokemonList: List<PokemonEntity>,
    ): List<MegaStoneOption> {
        if (basePokemon == null) return emptyList()
        if (isMegaFormPokemon(basePokemon) || isRegionalFormName(basePokemon.pokemonName)) {
            return emptyList()
        }

        val species = extractBaseSpeciesName(basePokemon.pokemonName)
        val megaForms = pokemonList.filter { p ->
            isMegaFormPokemon(p) && extractBaseSpeciesName(p.pokemonName) == species
        }
        if (megaForms.isEmpty()) return emptyList()

        val matchedStones = items.mapNotNull { item ->
            val match = MEGA_STONE_SUFFIX_REGEX.matchEntire(item.itemName.trim()) ?: return@mapNotNull null
            val stem = match.groupValues[1]
            val variant = match.groupValues[2]
            if (!matchesSpeciesStem(species, stem)) return@mapNotNull null
            Triple(item, variant, stem)
        }

        return matchedStones.mapNotNull { (item, variant, _) ->
            val megaEntity = megaForms.firstOrNull {
                extractMegaVariantFromPokemonName(it.pokemonName) == variant
            } ?: if (variant.isEmpty() && megaForms.size == 1) {
                megaForms.first()
            } else {
                null
            }
            megaEntity?.let { MegaStoneOption(item = item, megaPokemon = it, variant = variant) }
        }.sortedBy { it.variant }
    }

    /**
     * 対応するメガストーンを持っている時のみ、対応するメガシンカ姿の PokemonEntity を返す。
     * 非対応ポケモンがフシギバナイト等を持っている場合は null を返す。
     */
    fun resolveMegaFormEntity(
        basePokemon: PokemonEntity?,
        itemName: String?,
        pokemonList: List<PokemonEntity>,
    ): PokemonEntity? {
        if (basePokemon == null || itemName.isNullOrBlank()) return null
        if (isRegionalFormName(basePokemon.pokemonName)) return null

        val species = extractBaseSpeciesName(basePokemon.pokemonName)
        val megaForms = pokemonList.filter { p ->
            isMegaFormPokemon(p) && extractBaseSpeciesName(p.pokemonName) == species
        }
        if (megaForms.isEmpty()) return null

        val trimmedItem = itemName.trim()
        if (trimmedItem == UNIFIED_MEGA_STONE_LABEL) {
            return megaForms.firstOrNull { extractMegaVariantFromPokemonName(it.pokemonName).isEmpty() }
                ?: megaForms.firstOrNull()
        }

        val match = MEGA_STONE_SUFFIX_REGEX.matchEntire(trimmedItem) ?: return null
        val stem = match.groupValues[1]
        val variant = match.groupValues[2]
        if (!matchesSpeciesStem(species, stem)) return null

        return megaForms.firstOrNull {
            extractMegaVariantFromPokemonName(it.pokemonName) == variant
        } ?: if (variant.isEmpty() && megaForms.size == 1) {
            megaForms.first()
        } else {
            null
        }
    }

    /**
     * もしメガシンカ姿のエンティティが渡された場合、対戦開始前用の通常姿エンティティへ戻す。
     */
    fun findBaseFormEntity(
        pokemon: PokemonEntity,
        pokemonList: List<PokemonEntity>,
    ): PokemonEntity {
        if (!isMegaFormPokemon(pokemon)) return pokemon
        val species = extractBaseSpeciesName(pokemon.pokemonName)
        return pokemonList.firstOrNull { p ->
            !isMegaFormPokemon(p) &&
                    !isRegionalFormName(p.pokemonName) &&
                    extractBaseSpeciesName(p.pokemonName) == species
        } ?: pokemon
    }

    private fun matchesSpeciesStem(species: String, stem: String): Boolean {
        if (species == stem) return true
        if (stem.length >= 2 && species.startsWith(stem) && species.length - stem.length == 1) {
            return true
        }
        return false
    }
}