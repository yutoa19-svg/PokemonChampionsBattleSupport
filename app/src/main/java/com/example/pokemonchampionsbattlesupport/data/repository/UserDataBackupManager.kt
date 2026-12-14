package com.example.pokemonchampionsbattlesupport.data.repository

import android.content.Context
import android.net.Uri
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class BackupOperationResult(
    val userPokemonCount: Int,
    val partyCount: Int,
    val matchCount: Int,
    val skippedDuplicateCount: Int = 0,
)

/**
 * 育成個体・パーティ・対戦履歴（タイムライン含む）を単一JSONファイルへ書き出し／復元するクラス。
 * インポート時は古い userPokemonId を新規採番された ID へ自動リマップし、パーティとの紐付けを維持する。
 */
class UserDataBackupManager(
    private val context: Context,
    private val userDb: UserDatabase = UserDatabase.getInstance(context),
) {
    suspend fun exportToUri(uri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        val userPokemons = userDb.userPokemonDao().observeAll().first()
        val parties = userDb.partyDao().observeAll().first()
        val matches = userDb.battleHistoryDao().observeAllMatches().first()

        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtEpochMs", System.currentTimeMillis())
            put("userPokemons", encodeUserPokemons(userPokemons))
            put("parties", encodeParties(parties))
            put("matches", encodeMatchesWithTimelines(matches))
        }

        val outputStream = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("保存先ファイルを開けませんでした")
        outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(root.toString(2))
        }

        BackupOperationResult(
            userPokemonCount = userPokemons.size,
            partyCount = parties.size,
            matchCount = matches.size,
        )
    }

    suspend fun importFromUri(uri: Uri): BackupOperationResult = withContext(Dispatchers.IO) {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("バックアップファイルを開けませんでした")
        val jsonText = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (jsonText.isBlank()) {
            throw IllegalArgumentException("ファイルが空です")
        }

        val root = JSONObject(jsonText)
        val userPokemonArray = root.optJSONArray("userPokemons") ?: JSONArray()
        val partyArray = root.optJSONArray("parties") ?: JSONArray()
        val matchArray = root.optJSONArray("matches") ?: JSONArray()

        val existingPokemons = userDb.userPokemonDao().observeAll().first()
        val existingParties = userDb.partyDao().observeAll().first()
        val existingMatches = userDb.battleHistoryDao().observeAllMatches().first()

        var skipped = 0

        // 1. 育成個体の復元（旧 userPokemonId -> 新 userPokemonId マッピングを構築）
        val idRemap = mutableMapOf<Long, Long>()
        var importedPokemonCount = 0
        for (i in 0 until userPokemonArray.length()) {
            val obj = userPokemonArray.optJSONObject(i) ?: continue
            val oldId = obj.optLong("userPokemonId", 0L)
            val entity = decodeUserPokemon(obj)

            val duplicate = existingPokemons.firstOrNull { isSameUserPokemon(it, entity) }
            if (duplicate != null) {
                if (oldId > 0L) idRemap[oldId] = duplicate.userPokemonId
                skipped += 1
                continue
            }

            val newId = userDb.userPokemonDao().upsert(entity.copy(userPokemonId = 0L))
            if (oldId > 0L) idRemap[oldId] = newId
            importedPokemonCount += 1
        }

        // 2. パーティの復元（スロット参照を新しい userPokemonId へ差し替え）
        var importedPartyCount = 0
        for (i in 0 until partyArray.length()) {
            val obj = partyArray.optJSONObject(i) ?: continue
            val decoded = decodeParty(obj, idRemap)

            val duplicate = existingParties.firstOrNull {
                it.partyName == decoded.partyName && it.slotIds() == decoded.slotIds()
            }
            if (duplicate != null) {
                skipped += 1
                continue
            }

            userDb.partyDao().upsert(decoded.copy(partyId = 0L))
            importedPartyCount += 1
        }

        // 3. 対戦履歴 ＋ タイムラインの復元（試合日時と対戦相手が一致するものは重複スキップ）
        val existingMatchKeys = existingMatches.map { "${it.playedAtEpochMs}|${it.opponentName}|${it.totalTurns}" }.toSet()
        var importedMatchCount = 0
        for (i in 0 until matchArray.length()) {
            val obj = matchArray.optJSONObject(i) ?: continue
            val match = decodeMatch(obj)
            val key = "${match.playedAtEpochMs}|${match.opponentName}|${match.totalTurns}"
            if (key in existingMatchKeys) {
                skipped += 1
                continue
            }

            val points = decodeTimelinePoints(obj.optJSONArray("timeline"))
            userDb.battleHistoryDao().insertMatchWithTimeline(
                match = match.copy(matchId = 0L),
                points = points,
            )
            importedMatchCount += 1
        }

        BackupOperationResult(
            userPokemonCount = importedPokemonCount,
            partyCount = importedPartyCount,
            matchCount = importedMatchCount,
            skippedDuplicateCount = skipped,
        )
    }

    private fun encodeUserPokemons(list: List<UserPokemonEntity>): JSONArray {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("userPokemonId", p.userPokemonId)
                    put("pokemonId", p.pokemonId)
                    put("nickname", p.nickname)
                    put("level", p.level)
                    put("natureId", p.natureId)
                    putNullableInt("abilityId", p.abilityId)
                    putNullableInt("itemId", p.itemId)
                    put("ivHp", p.ivHp)
                    put("ivAtk", p.ivAtk)
                    put("ivDef", p.ivDef)
                    put("ivSpa", p.ivSpa)
                    put("ivSpd", p.ivSpd)
                    put("ivSpe", p.ivSpe)
                    put("evHp", p.evHp)
                    put("evAtk", p.evAtk)
                    put("evDef", p.evDef)
                    put("evSpa", p.evSpa)
                    put("evSpd", p.evSpd)
                    put("evSpe", p.evSpe)
                    putNullableInt("move1Id", p.move1Id)
                    putNullableInt("move2Id", p.move2Id)
                    putNullableInt("move3Id", p.move3Id)
                    putNullableInt("move4Id", p.move4Id)
                    put("memo", p.memo)
                    put("updatedAt", p.updatedAt)
                },
            )
        }
        return arr
    }

    private fun decodeUserPokemon(obj: JSONObject): UserPokemonEntity {
        return UserPokemonEntity(
            userPokemonId = obj.optLong("userPokemonId", 0L),
            pokemonId = obj.getInt("pokemonId"),
            nickname = obj.optString("nickname", ""),
            level = obj.optInt("level", 50),
            natureId = obj.optInt("natureId", 1),
            abilityId = obj.optNullableInt("abilityId"),
            itemId = obj.optNullableInt("itemId"),
            ivHp = obj.optInt("ivHp", 31),
            ivAtk = obj.optInt("ivAtk", 31),
            ivDef = obj.optInt("ivDef", 31),
            ivSpa = obj.optInt("ivSpa", 31),
            ivSpd = obj.optInt("ivSpd", 31),
            ivSpe = obj.optInt("ivSpe", 31),
            evHp = obj.optInt("evHp", 0),
            evAtk = obj.optInt("evAtk", 0),
            evDef = obj.optInt("evDef", 0),
            evSpa = obj.optInt("evSpa", 0),
            evSpd = obj.optInt("evSpd", 0),
            evSpe = obj.optInt("evSpe", 0),
            move1Id = obj.optNullableInt("move1Id"),
            move2Id = obj.optNullableInt("move2Id"),
            move3Id = obj.optNullableInt("move3Id"),
            move4Id = obj.optNullableInt("move4Id"),
            memo = obj.optString("memo", ""),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
        )
    }

    private fun isSameUserPokemon(a: UserPokemonEntity, b: UserPokemonEntity): Boolean {
        return a.pokemonId == b.pokemonId &&
                a.nickname == b.nickname &&
                a.level == b.level &&
                a.natureId == b.natureId &&
                a.abilityId == b.abilityId &&
                a.itemId == b.itemId &&
                a.toEvStatSet() == b.toEvStatSet() &&
                a.moveIds() == b.moveIds()
    }

    private fun encodeParties(list: List<PartyEntity>): JSONArray {
        val arr = JSONArray()
        for (party in list) {
            arr.put(
                JSONObject().apply {
                    put("partyId", party.partyId)
                    put("partyName", party.partyName)
                    putNullableLong("slot1UserPokemonId", party.slot1UserPokemonId)
                    putNullableLong("slot2UserPokemonId", party.slot2UserPokemonId)
                    putNullableLong("slot3UserPokemonId", party.slot3UserPokemonId)
                    putNullableLong("slot4UserPokemonId", party.slot4UserPokemonId)
                    putNullableLong("slot5UserPokemonId", party.slot5UserPokemonId)
                    putNullableLong("slot6UserPokemonId", party.slot6UserPokemonId)
                    put("memo", party.memo)
                    put("updatedAt", party.updatedAt)
                },
            )
        }
        return arr
    }

    private fun decodeParty(obj: JSONObject, idRemap: Map<Long, Long>): PartyEntity {
        fun remapSlot(key: String): Long? {
            val oldId = obj.optNullableLong(key) ?: return null
            return idRemap[oldId]
        }
        return PartyEntity(
            partyId = obj.optLong("partyId", 0L),
            partyName = obj.optString("partyName", "復元パーティ"),
            slot1UserPokemonId = remapSlot("slot1UserPokemonId"),
            slot2UserPokemonId = remapSlot("slot2UserPokemonId"),
            slot3UserPokemonId = remapSlot("slot3UserPokemonId"),
            slot4UserPokemonId = remapSlot("slot4UserPokemonId"),
            slot5UserPokemonId = remapSlot("slot5UserPokemonId"),
            slot6UserPokemonId = remapSlot("slot6UserPokemonId"),
            memo = obj.optString("memo", ""),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
        )
    }

    private suspend fun encodeMatchesWithTimelines(matches: List<BattleMatchEntity>): JSONArray {
        val arr = JSONArray()
        for (m in matches) {
            val timeline = userDb.battleHistoryDao().getTimelineForMatch(m.matchId)
            val timelineArr = JSONArray()
            for (pt in timeline) {
                timelineArr.put(
                    JSONObject().apply {
                        put("sequenceIndex", pt.sequenceIndex)
                        put("phaseType", pt.phaseType)
                        put("turnNumber", pt.turnNumber)
                        put("winRate", pt.winRate)
                        putNullableInt("playerActivePokemonId", pt.playerActivePokemonId)
                        putNullableInt("opponentActivePokemonId", pt.opponentActivePokemonId)
                        put("playerActionText", pt.playerActionText)
                        put("opponentActionText", pt.opponentActionText)
                        putNullableInt("playerSwitchFromId", pt.playerSwitchFromId)
                        putNullableInt("opponentSwitchFromId", pt.opponentSwitchFromId)
                        put("fieldSummary", pt.fieldSummary)
                        put("snapshotJson", pt.snapshotJson)
                    },
                )
            }

            arr.put(
                JSONObject().apply {
                    put("playedAtEpochMs", m.playedAtEpochMs)
                    put("playerName", m.playerName)
                    put("opponentName", m.opponentName)
                    put("playerRate", m.playerRate)
                    put("opponentRate", m.opponentRate)
                    put("isWin", m.isWin)
                    put("totalTurns", m.totalTurns)
                    put("playerPreviewIdsCsv", m.playerPreviewIdsCsv)
                    put("opponentPreviewIdsCsv", m.opponentPreviewIdsCsv)
                    putNullableInt("playerSelected1Id", m.playerSelected1Id)
                    putNullableInt("playerSelected2Id", m.playerSelected2Id)
                    putNullableInt("playerSelected3Id", m.playerSelected3Id)
                    putNullableInt("opponentSelected1Id", m.opponentSelected1Id)
                    putNullableInt("opponentSelected2Id", m.opponentSelected2Id)
                    putNullableInt("opponentSelected3Id", m.opponentSelected3Id)
                    put("timeline", timelineArr)
                },
            )
        }
        return arr
    }

    private fun decodeMatch(obj: JSONObject): BattleMatchEntity {
        return BattleMatchEntity(
            matchId = 0L,
            playedAtEpochMs = obj.optLong("playedAtEpochMs", System.currentTimeMillis()),
            playerName = obj.optString("playerName", "自分"),
            opponentName = obj.optString("opponentName", "相手"),
            playerRate = obj.optDouble("playerRate", 1500.0),
            opponentRate = obj.optDouble("opponentRate", 1500.0),
            isWin = obj.optBoolean("isWin", false),
            totalTurns = obj.optInt("totalTurns", 1),
            playerPreviewIdsCsv = obj.optString("playerPreviewIdsCsv", ""),
            opponentPreviewIdsCsv = obj.optString("opponentPreviewIdsCsv", ""),
            playerSelected1Id = obj.optNullableInt("playerSelected1Id"),
            playerSelected2Id = obj.optNullableInt("playerSelected2Id"),
            playerSelected3Id = obj.optNullableInt("playerSelected3Id"),
            opponentSelected1Id = obj.optNullableInt("opponentSelected1Id"),
            opponentSelected2Id = obj.optNullableInt("opponentSelected2Id"),
            opponentSelected3Id = obj.optNullableInt("opponentSelected3Id"),
        )
    }

    private fun decodeTimelinePoints(arr: JSONArray?): List<BattleTimelinePointEntity> {
        if (arr == null) return emptyList()
        val list = mutableListOf<BattleTimelinePointEntity>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(
                BattleTimelinePointEntity(
                    pointId = 0L,
                    matchId = 0L,
                    sequenceIndex = obj.optInt("sequenceIndex", i),
                    phaseType = obj.optString("phaseType", TimelinePhaseType.TURN_END.name),
                    turnNumber = obj.optInt("turnNumber", 0),
                    winRate = obj.optDouble("winRate", 0.5),
                    playerActivePokemonId = obj.optNullableInt("playerActivePokemonId"),
                    opponentActivePokemonId = obj.optNullableInt("opponentActivePokemonId"),
                    playerActionText = obj.optString("playerActionText", ""),
                    opponentActionText = obj.optString("opponentActionText", ""),
                    playerSwitchFromId = obj.optNullableInt("playerSwitchFromId"),
                    opponentSwitchFromId = obj.optNullableInt("opponentSwitchFromId"),
                    fieldSummary = obj.optString("fieldSummary", ""),
                    snapshotJson = obj.optString("snapshotJson", ""),
                ),
            )
        }
        return list
    }

    private fun JSONObject.putNullableInt(key: String, value: Int?) {
        if (value != null) put(key, value) else put(key, JSONObject.NULL)
    }

    private fun JSONObject.putNullableLong(key: String, value: Long?) {
        if (value != null) put(key, value) else put(key, JSONObject.NULL)
    }

    private fun JSONObject.optNullableInt(key: String): Int? {
        return if (has(key) && !isNull(key)) optInt(key) else null
    }

    private fun JSONObject.optNullableLong(key: String): Long? {
        return if (has(key) && !isNull(key)) optLong(key) else null
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}