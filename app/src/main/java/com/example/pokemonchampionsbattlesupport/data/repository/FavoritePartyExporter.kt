package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object FavoritePartyExporter {
    const val MAX_FAVORITE_PARTIES = 5
    const val EXPORT_FILE_NAME = "favorite_parties.json"

    suspend fun export(context: Context): File? = withContext(Dispatchers.IO) {
        runCatching {
            val appCtx = context.applicationContext
            val userDb = UserDatabase.getInstance(appCtx)
            val masterDb = AppDatabase.getInstance(appCtx)

            val favorites = userDb.partyDao().getFavorites().take(MAX_FAVORITE_PARTIES)
            val userPokemonMap = userDb.userPokemonDao().observeAll().first().associateBy { it.userPokemonId }
            val pokemonMap = masterDb.pokemonDao().observeAll().first().associateBy { it.pokemonId }
            val natureMap = masterDb.natureDao().observeAll().first().associateBy { it.natureId }
            val abilityMap = masterDb.abilityDao().observeAll().first().associateBy { it.abilityId }
            val itemMap = masterDb.itemDao().observeAll().first().associateBy { it.itemId }
            val moveMap = masterDb.moveDao().observeAll().first().associateBy { it.moveId }

            val partiesArr = JSONArray()
            for (party in favorites) {
                val membersArr = JSONArray()
                for (uid in party.slotIds()) {
                    val up = uid?.let { userPokemonMap[it] } ?: continue
                    val pm = pokemonMap[up.pokemonId]
                    val nat = natureMap[up.natureId]
                    val ab = up.abilityId?.let { abilityMap[it] }
                    val item = up.itemId?.let { itemMap[it] }
                    val pts = StatSet.normalizePoints(up.toEvStatSet())

                    val movesArr = JSONArray()
                    for (mid in up.moveIds()) {
                        val mv = mid?.let { moveMap[it] } ?: continue
                        movesArr.put(
                            JSONObject().apply {
                                put("move_id", mv.moveId)
                                put("move_name", mv.moveName)
                            },
                        )
                    }

                    membersArr.put(
                        JSONObject().apply {
                            put("user_pokemon_id", up.userPokemonId)
                            put("pokemon_id", up.pokemonId)
                            put("pokemon_name", pm?.pokemonName ?: "")
                            put("level", up.level)
                            put("nature_id", up.natureId)
                            put("nature_name", nat?.natureName ?: "まじめ")
                            put("ability_id", up.abilityId ?: JSONObject.NULL)
                            put("ability_name", ab?.abilityName ?: "")
                            put("item_id", up.itemId ?: JSONObject.NULL)
                            put("item_name", item?.itemName ?: "")
                            put("ev_hp", pts.hp)
                            put("ev_atk", pts.attack)
                            put("ev_def", pts.defense)
                            put("ev_spa", pts.spAttack)
                            put("ev_spd", pts.spDefense)
                            put("ev_spe", pts.speed)
                            put("moves", movesArr)
                        },
                    )
                }

                partiesArr.put(
                    JSONObject().apply {
                        put("party_id", party.partyId)
                        put("party_name", party.partyName)
                        put("member_count", membersArr.length())
                        put("members", membersArr)
                    },
                )
            }

            val root = JSONObject().apply {
                put("version", 1)
                put("updated_at", System.currentTimeMillis())
                put("max_favorites", MAX_FAVORITE_PARTIES)
                put("parties", partiesArr)
            }
            val payload = root.toString(2)

            val extDir = appCtx.getExternalFilesDir(null)
            val extFile = extDir?.let { File(it, EXPORT_FILE_NAME) }
            extFile?.writeText(payload, Charsets.UTF_8)

            val internalFile = File(appCtx.filesDir, EXPORT_FILE_NAME)
            internalFile.writeText(payload, Charsets.UTF_8)

            extFile ?: internalFile
        }.getOrNull()
    }
}
