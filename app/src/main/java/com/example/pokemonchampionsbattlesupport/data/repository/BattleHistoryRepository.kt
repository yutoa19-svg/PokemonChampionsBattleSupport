package com.example.pokemonchampionsbattlesupport.data.repository

import com.example.pokemonchampionsbattlesupport.data.userdb.dao.BattleHistoryDao
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

enum class TimelinePhaseType(val label: String) {
    TEAM_PREVIEW("見せ合い"),
    SELECTION_DECIDED("選出決定"),
    TURN_ZERO("0ターン目"),
    TURN_ACTION("行動選択"),
    TURN_END("ターン終了");

    companion object {
        fun fromCode(code: String): TimelinePhaseType {
            return entries.firstOrNull { it.name == code } ?: TURN_END
        }
    }
}

data class PokemonSlotSnapshot(
    val pokemonId: Int?,
    val displayName: String,
    val hpPercent: Int,
    val hpText: String = "${hpPercent}%",
    val revealedMoves: List<String> = emptyList(),
    val revealedItem: String? = null,
    val revealedAbility: String? = null,
    val estimatedSpread: String? = null,
    val speedRangeText: String? = null,
    val statusCondition: String? = null,
    val rankSummary: String? = null,
    val volatileEffects: List<String> = emptyList(),
)

data class TimelineSnapshotPayload(
    val logs: List<String> = emptyList(),
    val playerTeam: List<PokemonSlotSnapshot> = emptyList(),
    val opponentTeam: List<PokemonSlotSnapshot> = emptyList(),
    val activeFieldDetail: String = "",
) {
    fun toJsonString(): String {
        val root = JSONObject()
        root.put("logs", JSONArray(logs))
        root.put("activeFieldDetail", activeFieldDetail)
        root.put("playerTeam", encodeTeam(playerTeam))
        root.put("opponentTeam", encodeTeam(opponentTeam))
        return root.toString()
    }

    private fun encodeTeam(team: List<PokemonSlotSnapshot>): JSONArray {
        val arr = JSONArray()
        for (slot in team) {
            val obj = JSONObject()
            if (slot.pokemonId != null) obj.put("pokemonId", slot.pokemonId)
            obj.put("displayName", slot.displayName)
            obj.put("hpPercent", slot.hpPercent)
            obj.put("hpText", slot.hpText)
            obj.put("revealedMoves", JSONArray(slot.revealedMoves))
            slot.revealedItem?.let { obj.put("revealedItem", it) }
            slot.revealedAbility?.let { obj.put("revealedAbility", it) }
            slot.estimatedSpread?.let { obj.put("estimatedSpread", it) }
            slot.speedRangeText?.let { obj.put("speedRangeText", it) }
            slot.statusCondition?.let { obj.put("statusCondition", it) }
            slot.rankSummary?.let { obj.put("rankSummary", it) }
            obj.put("volatileEffects", JSONArray(slot.volatileEffects))
            arr.put(obj)
        }
        return arr
    }

    companion object {
        fun fromJsonString(json: String): TimelineSnapshotPayload {
            if (json.isBlank()) return TimelineSnapshotPayload()
            return runCatching {
                val root = JSONObject(json)
                TimelineSnapshotPayload(
                    logs = decodeStringList(root.optJSONArray("logs")),
                    playerTeam = decodeTeam(root.optJSONArray("playerTeam")),
                    opponentTeam = decodeTeam(root.optJSONArray("opponentTeam")),
                    activeFieldDetail = root.optString("activeFieldDetail", ""),
                )
            }.getOrDefault(TimelineSnapshotPayload())
        }

        private fun decodeTeam(arr: JSONArray?): List<PokemonSlotSnapshot> {
            if (arr == null) return emptyList()
            val result = mutableListOf<PokemonSlotSnapshot>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                result.add(
                    PokemonSlotSnapshot(
                        pokemonId = if (obj.has("pokemonId") && !obj.isNull("pokemonId")) obj.optInt("pokemonId") else null,
                        displayName = obj.optString("displayName", "？"),
                        hpPercent = obj.optInt("hpPercent", 100),
                        hpText = obj.optString("hpText", "${obj.optInt("hpPercent", 100)}%"),
                        revealedMoves = decodeStringList(obj.optJSONArray("revealedMoves")),
                        revealedItem = obj.optString("revealedItem").takeIf { it.isNotBlank() },
                        revealedAbility = obj.optString("revealedAbility").takeIf { it.isNotBlank() },
                        estimatedSpread = obj.optString("estimatedSpread").takeIf { it.isNotBlank() },
                        speedRangeText = obj.optString("speedRangeText").takeIf { it.isNotBlank() },
                        statusCondition = obj.optString("statusCondition").takeIf { it.isNotBlank() },
                        rankSummary = obj.optString("rankSummary").takeIf { it.isNotBlank() },
                        volatileEffects = decodeStringList(obj.optJSONArray("volatileEffects")),
                    ),
                )
            }
            return result
        }

        private fun decodeStringList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) list.add(v)
            }
            return list
        }
    }
}

data class BattleTimelinePoint(
    val pointId: Long,
    val matchId: Long,
    val sequenceIndex: Int,
    val phaseType: TimelinePhaseType,
    val turnNumber: Int,
    val winRate: Double,
    val playerActivePokemonId: Int?,
    val opponentActivePokemonId: Int?,
    val playerActionText: String,
    val opponentActionText: String,
    val playerSwitchFromId: Int?,
    val opponentSwitchFromId: Int?,
    val fieldSummary: String,
    val payload: TimelineSnapshotPayload,
) {
    val axisLabel: String
        get() = when (phaseType) {
            TimelinePhaseType.TEAM_PREVIEW -> "見せ合い"
            TimelinePhaseType.SELECTION_DECIDED -> "選出"
            TimelinePhaseType.TURN_ZERO -> "T0"
            TimelinePhaseType.TURN_ACTION -> "T${turnNumber}選択"
            TimelinePhaseType.TURN_END -> "T${turnNumber}終了"
        }
}

class BattleHistoryRepository(
    private val battleHistoryDao: BattleHistoryDao,
) {
    fun observeAllMatches(): Flow<List<BattleMatchEntity>> = battleHistoryDao.observeAllMatches()

    fun observeTimeline(matchId: Long): Flow<List<BattleTimelinePoint>> {
        return battleHistoryDao.observeTimelineForMatch(matchId).map { list ->
            list.map { it.toModel() }
        }
    }

    suspend fun saveCompletedMatch(
        match: BattleMatchEntity,
        points: List<BattleTimelinePointEntity>,
    ): Long {
        return battleHistoryDao.insertMatchWithTimeline(match, points)
    }

    suspend fun deleteMatch(matchId: Long) {
        battleHistoryDao.deleteMatchById(matchId)
    }

    private fun BattleTimelinePointEntity.toModel(): BattleTimelinePoint {
        return BattleTimelinePoint(
            pointId = pointId,
            matchId = matchId,
            sequenceIndex = sequenceIndex,
            phaseType = TimelinePhaseType.fromCode(phaseType),
            turnNumber = turnNumber,
            winRate = winRate.coerceIn(0.0, 1.0),
            playerActivePokemonId = playerActivePokemonId,
            opponentActivePokemonId = opponentActivePokemonId,
            playerActionText = playerActionText,
            opponentActionText = opponentActionText,
            playerSwitchFromId = playerSwitchFromId,
            opponentSwitchFromId = opponentSwitchFromId,
            fieldSummary = fieldSummary,
            payload = TimelineSnapshotPayload.fromJsonString(snapshotJson),
        )
    }
}