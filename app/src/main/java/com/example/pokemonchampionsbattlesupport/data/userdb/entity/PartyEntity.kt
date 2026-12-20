package com.example.pokemonchampionsbattlesupport.data.userdb.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "parties")
data class PartyEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "party_id")
    val partyId: Long = 0L,
    @ColumnInfo(name = "party_name")
    val partyName: String,
    @ColumnInfo(name = "slot1_user_pokemon_id")
    val slot1UserPokemonId: Long? = null,
    @ColumnInfo(name = "slot2_user_pokemon_id")
    val slot2UserPokemonId: Long? = null,
    @ColumnInfo(name = "slot3_user_pokemon_id")
    val slot3UserPokemonId: Long? = null,
    @ColumnInfo(name = "slot4_user_pokemon_id")
    val slot4UserPokemonId: Long? = null,
    @ColumnInfo(name = "slot5_user_pokemon_id")
    val slot5UserPokemonId: Long? = null,
    @ColumnInfo(name = "slot6_user_pokemon_id")
    val slot6UserPokemonId: Long? = null,
    val memo: String = "",
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun slotIds(): List<Long?> = listOf(
        slot1UserPokemonId,
        slot2UserPokemonId,
        slot3UserPokemonId,
        slot4UserPokemonId,
        slot5UserPokemonId,
        slot6UserPokemonId,
    )
}