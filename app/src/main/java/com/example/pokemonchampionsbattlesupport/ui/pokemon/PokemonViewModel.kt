package com.example.pokemonchampionsbattlesupport.ui.pokemon

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.MoveSummary
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import com.example.pokemonchampionsbattlesupport.ui.common.pokemonTypeNameById
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

data class PokemonFormEntry(
    val pokemonId: Int,
    val rawName: String,
    val displayName: String,
    val formTabLabel: String,
    val type1Id: Int,
    val type2Id: Int?,
    val type1Name: String,
    val type2Name: String?,
    val abilities: List<String>,
    val baseHp: Int,
    val baseAtk: Int,
    val baseDef: Int,
    val baseSpa: Int,
    val baseSpd: Int,
    val baseSpe: Int,
)

data class PokemonListItemUi(
    val primaryPokemonId: Int,
    val speciesName: String,
    val displayName: String,
    val type1Id: Int,
    val type2Id: Int?,
    val type1Name: String,
    val type2Name: String?,
    val abilities: List<String>,
    val forms: List<PokemonFormEntry>,
)

data class PokemonDetailState(
    val speciesName: String,
    val forms: List<PokemonFormEntry>,
    val selectedFormIndex: Int,
    val moves: List<MoveSummary>,
) {
    val activeForm: PokemonFormEntry
        get() = forms.getOrElse(selectedFormIndex) { forms.first() }
}

data class PokemonListState(
    val loading: Boolean = true,
    val items: List<PokemonListItemUi> = emptyList(),
)

private data class SelectedGroupTarget(
    val primaryPokemonId: Int,
    val initialFormPokemonId: Int,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PokemonViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getInstance(application)

    private val groupedSpeciesFlow: Flow<List<PokemonListItemUi>> = combine(
        database.pokemonDao().observeAll(),
        database.abilityDao().observeAll(),
    ) { allEntities, allAbilities ->
        val abilityNameById = allAbilities.associate { it.abilityId to it.abilityName }

        val formEntries = allEntities.map { entity ->
            val abilityNames = listOfNotNull(entity.ability1Id, entity.ability2Id, entity.ability3Id)
                .distinct()
                .mapNotNull { abilityNameById[it] }
            PokemonFormEntry(
                pokemonId = entity.pokemonId,
                rawName = entity.pokemonName,
                displayName = formatPokemonDisplayName(entity.pokemonName),
                formTabLabel = extractFormTabLabel(entity.pokemonName),
                type1Id = entity.type1Id,
                type2Id = entity.type2Id,
                type1Name = pokemonTypeNameById(entity.type1Id),
                type2Name = entity.type2Id?.let(::pokemonTypeNameById),
                abilities = abilityNames,
                baseHp = entity.baseHp,
                baseAtk = entity.baseAtk,
                baseDef = entity.baseDef,
                baseSpa = entity.baseSpa,
                baseSpd = entity.baseSpd,
                baseSpe = entity.baseSpe,
            )
        }

        // ベースポケモン名（括弧前・メガ接頭辞除去後）ごとに姿違い・メガシンカを1箇所にまとめる
        val grouped = LinkedHashMap<String, MutableList<PokemonFormEntry>>()
        for (entry in formEntries) {
            val species = extractBaseSpeciesName(entry.rawName)
            grouped.getOrPut(species) { mutableListOf() }.add(entry)
        }

        grouped.map { (speciesName, rawForms) ->
            val sortedForms = rawForms.sortedWith(
                compareBy<PokemonFormEntry> { formSortPriority(it.formTabLabel) }
                    .thenBy { it.pokemonId },
            )
            val representative = sortedForms.first()
            PokemonListItemUi(
                primaryPokemonId = representative.pokemonId,
                speciesName = speciesName,
                displayName = speciesName,
                type1Id = representative.type1Id,
                type2Id = representative.type2Id,
                type1Name = representative.type1Name,
                type2Name = representative.type2Name,
                abilities = representative.abilities,
                forms = sortedForms,
            )
        }
    }

    val listState: StateFlow<PokemonListState> = groupedSpeciesFlow
        .flatMapLatest { items -> flowOf(PokemonListState(loading = false, items = items)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = PokemonListState(),
        )

    private val _selectedTarget = MutableStateFlow<SelectedGroupTarget?>(null)
    private val _selectedFormIndex = MutableStateFlow(0)

    val selectedId: StateFlow<Int?> = _selectedTarget
        .flatMapLatest { flowOf(it?.primaryPokemonId) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null,
        )

    val detailState: StateFlow<PokemonDetailState?> = combine(
        _selectedTarget,
        groupedSpeciesFlow,
        _selectedFormIndex,
    ) { target, groups, formIdx ->
        if (target == null) return@combine null
        val group = groups.find { it.primaryPokemonId == target.primaryPokemonId }
            ?: return@combine null
        val safeIdx = formIdx.coerceIn(0, group.forms.lastIndex)
        Triple(group, safeIdx, group.forms[safeIdx].pokemonId)
    }.flatMapLatest { resolved ->
        if (resolved == null) {
            flowOf(null)
        } else {
            val (group, safeIdx, activePokemonId) = resolved
            database.moveDao().observeForPokemon(activePokemonId).flatMapLatest { moves ->
                flowOf(
                    PokemonDetailState(
                        speciesName = group.speciesName,
                        forms = group.forms,
                        selectedFormIndex = safeIdx,
                        moves = moves,
                    ),
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = null,
    )

    fun select(primaryPokemonId: Int, initialFormPokemonId: Int = primaryPokemonId) {
        val group = listState.value.items.find { it.primaryPokemonId == primaryPokemonId }
        val initialIndex = group?.forms?.indexOfFirst { it.pokemonId == initialFormPokemonId }
            ?.takeIf { it >= 0 } ?: 0
        _selectedFormIndex.value = initialIndex
        _selectedTarget.value = SelectedGroupTarget(
            primaryPokemonId = primaryPokemonId,
            initialFormPokemonId = initialFormPokemonId,
        )
    }

    fun selectFormTab(index: Int) {
        _selectedFormIndex.value = index.coerceAtLeast(0)
    }

    fun clearSelection() {
        _selectedTarget.value = null
        _selectedFormIndex.value = 0
    }

    companion object {
        // 名前自体が「メガ」で始まる通常ポケモン（メガシンカではない）
        private val NON_MEGA_SPECIES = setOf("メガニウム", "メガヤンマ")

        private val MEGA_PREFIX_REGEX = Regex("^メガ(.+?)(?:[\\s ]*([XYZＸＹＺ]))?$")

        private fun normalizeHalfWidthSuffix(suffix: String): String = when (suffix.trim()) {
            "Ｘ", "X", "x" -> "X"
            "Ｙ", "Y", "y" -> "Y"
            "Ｚ", "Z", "z" -> "Z"
            else -> suffix.trim()
        }

        fun extractBaseSpeciesName(rawName: String): String {
            val normalized = rawName.trim()
                .replace('（', '(')
                .replace('）', ')')
            val beforeParen = normalized.substringBefore('(').trim()

            if (beforeParen.startsWith("メガ") && beforeParen !in NON_MEGA_SPECIES) {
                val match = MEGA_PREFIX_REGEX.matchEntire(beforeParen)
                if (match != null) {
                    val base = match.groupValues[1].trim()
                    if (base.isNotEmpty()) return base
                }
            }
            return beforeParen
        }

        fun extractFormTabLabel(rawName: String): String {
            val normalized = rawName.trim()
                .replace('（', '(')
                .replace('）', ')')
            val beforeParen = normalized.substringBefore('(').trim()
            val parenMatch = Regex("^(.+?)\\((.+?)\\)$").matchEntire(normalized)
            val parenForm = parenMatch?.groupValues?.get(2)?.trim().orEmpty()

            // 先頭が「メガ」で始まる形式（例: メガメタグロス, メガリザードンX, メガライチュウ(X)）
            if (beforeParen.startsWith("メガ") && beforeParen !in NON_MEGA_SPECIES) {
                val megaMatch = MEGA_PREFIX_REGEX.matchEntire(beforeParen)
                val suffixFromName = megaMatch?.groupValues?.get(2)?.let(::normalizeHalfWidthSuffix).orEmpty()
                val suffixFromParen = normalizeHalfWidthSuffix(parenForm)
                val suffix = suffixFromName.ifEmpty {
                    if (suffixFromParen in listOf("X", "Y", "Z")) suffixFromParen else ""
                }
                return when {
                    suffix.isNotEmpty() -> "メガシンカ$suffix"
                    parenForm.isNotEmpty() && parenForm != "通常" -> "メガ($parenForm)"
                    else -> "メガシンカ"
                }
            }

            if (parenForm.isEmpty() || parenForm == "通常" || parenForm == "通常のすがた") return "通常"

            if (parenForm.startsWith("メガ")) {
                val suffix = normalizeHalfWidthSuffix(
                    parenForm.removePrefix("メガシンカ").removePrefix("メガ"),
                )
                return if (suffix.isEmpty()) "メガシンカ" else "メガシンカ$suffix"
            }
            if (parenForm.startsWith("アローラ")) return "アローラ"
            if (parenForm.startsWith("ガラル")) return "ガラル"
            if (parenForm.startsWith("ヒスイ")) return "ヒスイ"
            if (parenForm.startsWith("パルデア")) return "パルデア"
            return parenForm.removeSuffix("のすがた").removeSuffix("フォルム").trim().ifEmpty { "通常" }
        }

        private fun formSortPriority(tabLabel: String): Int = when {
            tabLabel == "通常" -> 0
            tabLabel in listOf("アローラ", "ガラル", "ヒスイ", "パルデア") -> 1
            tabLabel.startsWith("メガ") -> 3
            else -> 2
        }
    }
}