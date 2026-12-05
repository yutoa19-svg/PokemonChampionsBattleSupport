package com.example.pokemonchampionsbattlesupport.data.mapper

import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatType

object MasterDataMapper {

    fun toNatureModifier(entity: NatureEntity?): NatureModifier {
        if (entity == null) return NatureModifier(null, null)
        return NatureModifier(
            up = parseStatType(entity.upStat),
            down = parseStatType(entity.downStat)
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
}