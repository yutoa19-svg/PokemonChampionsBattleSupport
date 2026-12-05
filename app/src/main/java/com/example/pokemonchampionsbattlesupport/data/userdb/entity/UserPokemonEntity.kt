package com.example.pokemonchampionsbattlesupport.data.userdb.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet

@Entity(tableName = "user_pokemon")
data class UserPokemonEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "user_pokemon_id")
    val userPokemonId: Long = 0L,
    @ColumnInfo(name = "pokemon_id")
    val pokemonId: Int,
    val nickname: String = "",
    val level: Int = 50,
    @ColumnInfo(name = "nature_id")
    val natureId: Int,
    @ColumnInfo(name = "ability_id")
    val abilityId: Int? = null,
    @ColumnInfo(name = "item_id")
    val itemId: Int? = null,
    @ColumnInfo(name = "iv_hp")
    val ivHp: Int = 31,
    @ColumnInfo(name = "iv_atk")
    val ivAtk: Int = 31,
    @ColumnInfo(name = "iv_def")
    val ivDef: Int = 31,
    @ColumnInfo(name = "iv_spa")
    val ivSpa: Int = 31,
    @ColumnInfo(name = "iv_spd")
    val ivSpd: Int = 31,
    @ColumnInfo(name = "iv_spe")
    val ivSpe: Int = 31,
    @ColumnInfo(name = "ev_hp")
    val evHp: Int = 0,
    @ColumnInfo(name = "ev_atk")
    val evAtk: Int = 0,
    @ColumnInfo(name = "ev_def")
    val evDef: Int = 0,
    @ColumnInfo(name = "ev_spa")
    val evSpa: Int = 0,
    @ColumnInfo(name = "ev_spd")
    val evSpd: Int = 0,
    @ColumnInfo(name = "ev_spe")
    val evSpe: Int = 0,
    @ColumnInfo(name = "move1_id")
    val move1Id: Int? = null,
    @ColumnInfo(name = "move2_id")
    val move2Id: Int? = null,
    @ColumnInfo(name = "move3_id")
    val move3Id: Int? = null,
    @ColumnInfo(name = "move4_id")
    val move4Id: Int? = null,
    val memo: String = "",
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun toIvStatSet(): StatSet = StatSet(
        hp = ivHp,
        attack = ivAtk,
        defense = ivDef,
        spAttack = ivSpa,
        spDefense = ivSpd,
        speed = ivSpe,
    )

    fun toEvStatSet(): StatSet = StatSet(
        hp = evHp,
        attack = evAtk,
        defense = evDef,
        spAttack = evSpa,
        spDefense = evSpd,
        speed = evSpe,
    )

    fun moveIds(): List<Int?> = listOf(move1Id, move2Id, move3Id, move4Id)
}