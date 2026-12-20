package com.example.pokemonchampionsbattlesupport.data.repository

import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.userdb.dao.PartyDao
import com.example.pokemonchampionsbattlesupport.data.userdb.dao.UserPokemonDao
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import kotlinx.coroutines.flow.Flow

class UserDataRepository(
    private val userPokemonDao: UserPokemonDao,
    private val partyDao: PartyDao,
) {
    fun observeUserPokemon(): Flow<List<UserPokemonEntity>> = userPokemonDao.observeAll()

    fun observeParties(): Flow<List<PartyEntity>> = partyDao.observeAll()

    suspend fun getUserPokemonById(id: Long): UserPokemonEntity? = userPokemonDao.getById(id)

    suspend fun saveUserPokemon(entity: UserPokemonEntity): Long {
        return userPokemonDao.upsert(
            entity.copy(updatedAt = System.currentTimeMillis()),
        )
    }

    suspend fun deleteUserPokemon(id: Long) {
        partyDao.clearPokemonReferences(id)
        userPokemonDao.deleteById(id)
    }

    suspend fun getPartyById(partyId: Long): PartyEntity? = partyDao.getById(partyId)

    suspend fun saveParty(entity: PartyEntity): Long {
        return partyDao.upsert(
            entity.copy(updatedAt = System.currentTimeMillis()),
        )
    }

    suspend fun deleteParty(partyId: Long) {
        partyDao.deleteById(partyId)
    }

    suspend fun countFavoriteParties(): Int = partyDao.countFavorites()

    suspend fun setPartyFavorite(partyId: Long, isFavorite: Boolean) {
        partyDao.setFavorite(partyId, isFavorite)
    }

    suspend fun getFavoriteParties(): List<PartyEntity> = partyDao.getFavorites()

    /**
     * 保存済みの育成個体とマスターデータから、計算エンジン用の BattleParticipant を組み立てる
     */
    fun toBattleParticipant(
        userPokemon: UserPokemonEntity,
        pokemon: PokemonEntity,
        nature: NatureEntity?,
    ): BattleParticipant {
        return BattleParticipant(
            pokemon = pokemon,
            level = userPokemon.level,
            iv = StatSet.MAX_IV,
            ev = StatSet.normalizePoints(userPokemon.toEvStatSet()),
            nature = MasterDataMapper.toNatureModifier(nature),
        )
    }
}