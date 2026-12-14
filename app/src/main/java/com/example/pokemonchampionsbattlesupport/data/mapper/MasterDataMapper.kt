package com.example.pokemonchampionsbattlesupport.data.mapper

import com.example.pokemonchampionsbattlesupport.data.db.dao.MegaEvolutionJoinRow
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormSpec
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatType

enum class StatusTarget {
    POKEMON,
    FIELD,
    TERRAIN,
}

enum class StatusManagementType {
    UI_MANUAL,
    MOVE_AUTO,
    MERGE_CANDIDATE,
    MOVE_HISTORY,
    SYSTEM_AUTO,
}

object MasterDataMapper {

    fun toNatureModifier(entity: NatureEntity?): NatureModifier {
        if (entity == null) return NatureModifier(null, null)
        return NatureModifier(
            up = parseStatType(entity.upStat),
            down = parseStatType(entity.downStat),
        )
    }

    fun parseStatType(raw: String?): StatType? {
        return when (raw?.trim()?.lowercase()) {
            "hp", "h" -> StatType.HP
            "atk", "attack", "a", "攻撃", "こうげき" -> StatType.ATTACK
            "def", "defense", "b", "防御", "ぼうぎょ" -> StatType.DEFENSE
            "spa", "sp_atk", "spattack", "special-attack", "c", "特攻", "とくこう" -> StatType.SP_ATTACK
            "spd", "sp_def", "spdefense", "special-defense", "d", "特防", "とくぼう" -> StatType.SP_DEFENSE
            "spe", "speed", "s", "素早さ", "すばやさ" -> StatType.SPEED
            else -> null
        }
    }

    fun parseStatusTarget(raw: String?): StatusTarget {
        return when (raw?.trim()) {
            "場" -> StatusTarget.FIELD
            "フィールド" -> StatusTarget.TERRAIN
            else -> StatusTarget.POKEMON
        }
    }

    fun parseStatusManagementType(raw: String?): StatusManagementType {
        return when (raw?.trim()) {
            "UI手動設定" -> StatusManagementType.UI_MANUAL
            "技連動・自動処理" -> StatusManagementType.MOVE_AUTO
            "統合候補(溜め不在)" -> StatusManagementType.MERGE_CANDIDATE
            "技制約(履歴管理)" -> StatusManagementType.MOVE_HISTORY
            "システム自動判定" -> StatusManagementType.SYSTEM_AUTO
            else -> StatusManagementType.MOVE_AUTO
        }
    }

    /**
     * "#A040A0" 形式のカラーコードを Compose の Color(Long) で使える ARGB 値に変換する。
     */
    fun parseColorArgb(colorHex: String?, fallbackArgb: Long = 0xFF6C7A89L): Long {
        val cleaned = colorHex?.trim()?.removePrefix("#") ?: return fallbackArgb
        return when (cleaned.length) {
            6 -> cleaned.toLongOrNull(16)?.let { 0xFF000000L or it } ?: fallbackArgb
            8 -> cleaned.toLongOrNull(16) ?: fallbackArgb
            else -> fallbackArgb
        }
    }

    fun toMegaFormSpec(row: MegaEvolutionJoinRow): MegaFormSpec {
        val baseDisplayName = row.basePokemonName
            .substringBefore('(')
            .substringBefore('（')
            .trim()
        return MegaFormSpec(
            formPokemonId = row.megaPokemonId,
            baseDexNo = row.basePokemonId % 10000,
            pokemonName = baseDisplayName,
            formName = row.megaPokemonName,
            variant = extractMegaVariant(row.itemName, row.megaPokemonName),
            implemented = row.implemented,
            type1Id = row.type1Id,
            type2Id = row.type2Id,
            ability1Id = row.ability1Id,
            baseHp = row.baseHp,
            baseAtk = row.baseAtk,
            baseDef = row.baseDef,
            baseSpa = row.baseSpa,
            baseSpd = row.baseSpd,
            baseSpe = row.baseSpe,
            basePokemonId = row.basePokemonId,
            megaStoneItemId = row.itemId,
            megaStoneName = row.itemName,
            weightKg = row.weightKg,
        )
    }

    fun extractMegaVariant(megaStoneName: String?, megaPokemonName: String? = null): String {
        val target = listOfNotNull(megaStoneName, megaPokemonName)
            .firstOrNull { it.isNotBlank() }
            ?: return ""
        val normalized = target
            .trim()
            .uppercase()
            .replace('Ｘ', 'X')
            .replace('Ｙ', 'Y')
            .replace('Ｚ', 'Z')
            .replace(" ", "")
            .replace("\u3000", "")

        return when {
            normalized.endsWith("X") || normalized.contains("ナイトX") -> "X"
            normalized.endsWith("Y") || normalized.contains("ナイトY") -> "Y"
            normalized.endsWith("Z") || normalized.contains("ナイトZ") -> "Z"
            else -> ""
        }
    }
}