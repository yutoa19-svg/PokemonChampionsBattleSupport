package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.StatusEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.BattleHistoryRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.MegaFormSpec
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorRegistry
import com.example.pokemonchampionsbattlesupport.data.repository.PokemonSlotSnapshot
import com.example.pokemonchampionsbattlesupport.data.repository.TimelinePhaseType
import com.example.pokemonchampionsbattlesupport.data.repository.TimelineSnapshotPayload
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleTimelinePointEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.ai.ActionEvaluation
import com.example.pokemonchampionsbattlesupport.domain.ai.ExpectimaxEngine
import com.example.pokemonchampionsbattlesupport.domain.ai.WeightedBattleState
import com.example.pokemonchampionsbattlesupport.domain.estimator.OpponentMemberObservation
import com.example.pokemonchampionsbattlesupport.domain.estimator.OpponentTeamHypothesisBuilder
import com.example.pokemonchampionsbattlesupport.domain.ai.MatchEvaluator
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicy
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicyProfile
import com.example.pokemonchampionsbattlesupport.domain.ai.TeamSelectionEvaluator
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
import com.example.pokemonchampionsbattlesupport.domain.model.StatType
import com.example.pokemonchampionsbattlesupport.domain.calculator.StatCalculator
import com.example.pokemonchampionsbattlesupport.domain.estimator.PokemonStatBelief
import com.example.pokemonchampionsbattlesupport.domain.estimator.StatEstimator
import com.example.pokemonchampionsbattlesupport.domain.model.BattleParticipant
import com.example.pokemonchampionsbattlesupport.domain.model.NatureModifier
import com.example.pokemonchampionsbattlesupport.domain.model.StatSet
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleAction
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleFieldState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattlePokemonState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleTerrain
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleWeather
import com.example.pokemonchampionsbattlesupport.domain.simulator.MegaEvolutionLookup
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import com.example.pokemonchampionsbattlesupport.overlay.ManualRecoveryAction
import com.example.pokemonchampionsbattlesupport.overlay.OverlayActionRank
import com.example.pokemonchampionsbattlesupport.overlay.OverlayDisambiguationCandidate
import com.example.pokemonchampionsbattlesupport.overlay.OverlayDisplayMode
import com.example.pokemonchampionsbattlesupport.overlay.OverlayManualFieldState
import com.example.pokemonchampionsbattlesupport.overlay.OverlayOpponentIntel
import com.example.pokemonchampionsbattlesupport.overlay.OverlayStateHolder
import com.example.pokemonchampionsbattlesupport.ui.common.MegaStoneHelper
import com.example.pokemonchampionsbattlesupport.ui.common.formatPokemonDisplayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

class LiveBattleSessionManager(context: Context) {
    private val appContext = context.applicationContext
    private val masterDb = AppDatabase.getInstance(appContext)
    private val userDb = UserDatabase.getInstance(appContext)
    private val settingsRepo = AppSettingsRepository.getInstance(appContext)
    private val historyRepo = BattleHistoryRepository(userDb.battleHistoryDao())
    private val megaFormRegistry = MegaFormRegistry(appContext)
    private val metaPriorRegistry = MetaPriorRegistry(appContext)

    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var deepSearchJob: Job? = null
    private var selectionJob: Job? = null
    private var lastComputedSignature: String = ""
    private var lastSelectionSignature: String = ""
    private var lastUserCacheRefreshMs: Long = 0L

    private var pokemonCatalog: List<PokemonEntity> = emptyList()
    private var pokemonById: Map<Int, PokemonEntity> = emptyMap()
    private var moveCatalog: List<MoveEntity> = emptyList()
    private var moveById: Map<Int, MoveEntity> = emptyMap()
    private var moveByName: Map<String, MoveEntity> = emptyMap()
    private var natureById: Map<Int, NatureEntity> = emptyMap()
    private var abilityById: Map<Int, AbilityEntity> = emptyMap()
    private var itemById: Map<Int, ItemEntity> = emptyMap()
    private var statusById: Map<Int, StatusEntity> = emptyMap()
    private var userPokemonCatalog: List<UserPokemonEntity> = emptyList()
    private var userPokemonById: Map<Long, UserPokemonEntity> = emptyMap()
    private var partyById: Map<Long, PartyEntity> = emptyMap()
    private var cachedTypeChart: Map<Pair<Int, Int>, Double> = emptyMap()
    private var learnsetByPokemonId: Map<Int, Set<Int>> = emptyMap()
    private var pendingPlayerPivotSwitch: Boolean = false
    private var isCatalogLoaded = false

    private var selectionOpponentIds: List<Int> = emptyList()
    private val selectionOpponentSlotVotes: Array<MutableMap<Int, Double>> = Array(6) { mutableMapOf() }
    private var confirmedPlayerSelectionIds: List<Int> = emptyList()
    private var opponentRatingTier: String = "beginner"
    private var detectedPlayerSelectionSlotIds: List<Int?> = emptyList()
    private var hasAutoMatchedPartyInSession: Boolean = false
    private var hasWaitingConfirmedSelection: Boolean = false
    private var isPlayerSelectionManuallyLocked: Boolean = false
    private var lastLobbySignature: String = ""

    private var playerName: String = "自分"
    private var opponentName: String = "相手"
    private var playerRate: Double = 1500.0
    private var opponentRate: Double = 1500.0
    private var policyProfile: OpponentPolicyProfile = OpponentPolicyProfile.STANDARD
    private var rateProfileLabel: String = "${OpponentPolicyProfile.STANDARD.displayLabel} (${OpponentPolicyProfile.STANDARD.tierKey})"

    private var turnNumber: Int = 0
    private var hasSeenCommandScreen: Boolean = false
    private var awaitingNewTurnCommand: Boolean = false
    private var matchAlreadySaved: Boolean = false

    private var playerActiveKey: String? = null
    private var opponentActiveKey: String? = null
    private var playerLastActionText: String = ""
    private var opponentLastActionText: String = ""
    private var playerSwitchFromId: Int? = null
    private var opponentSwitchFromId: Int? = null
    private var fieldSummary: String = "なし"

    private var currentWeather: BattleWeather = BattleWeather.NONE
    private var weatherTurnsRemaining: Int = 0
    private var currentTerrain: BattleTerrain = BattleTerrain.NONE
    private var terrainTurnsRemaining: Int = 0
    private var trickRoomTurnsRemaining: Int = 0
    private var playerHasStealthRock: Boolean = false
    private var opponentHasStealthRock: Boolean = false
    private var playerReflectTurns: Int = 0
    private var playerLightScreenTurns: Int = 0
    private var playerAuroraVeilTurns: Int = 0
    private var playerTailwindTurns: Int = 0
    private var opponentReflectTurns: Int = 0
    private var opponentLightScreenTurns: Int = 0
    private var opponentAuroraVeilTurns: Int = 0
    private var opponentTailwindTurns: Int = 0

    private data class BatonPassPayload(
        val attackRank: Int,
        val defenseRank: Int,
        val spAttackRank: Int,
        val spDefenseRank: Int,
        val speedRank: Int,
        val hasSubstitute: Boolean,
    )

    private var playerPendingBatonPass: BatonPassPayload? = null
    private var opponentPendingBatonPass: BatonPassPayload? = null

    private data class TurnMoveRecord(
        val isPlayer: Boolean,
        val slotKey: String,
        val move: MoveEntity?,
    )

    private var turnStartPlayerKey: String? = null
    private var turnStartPlayerHpExact: Int? = null
    private var turnStartOpponentKey: String? = null
    private var turnStartOpponentHpPercent: Int? = null
    private var turnHadSwitchOrHeal: Boolean = false
    private var turnHadCriticalHit: Boolean = false
    private var turnOrderUpdatedThisTurn: Boolean = false
    private var turnPlayerHitRockyHelmet: Boolean = false
    private var turnOpponentHitRockyHelmet: Boolean = false
    private val turnMoveRecords = mutableListOf<TurnMoveRecord>()

    private val playerRevealedOrder = mutableListOf<String>()
    private val opponentRevealedOrder = mutableListOf<String>()
    private val playerSlots = linkedMapOf<String, MutableTrackedSlot>()
    private val opponentSlots = linkedMapOf<String, MutableTrackedSlot>()
    private val currentTurnLogs = mutableListOf<String>()
    private val timelinePoints = mutableListOf<BattleTimelinePointEntity>()

    private var lastLogSignature: String = ""
    private var lastLogTimestampMs: Long = 0L
    private var pendingDisambiguationRawName: String? = null
    private var pendingMegaDisambiguation: Pair<Boolean, String>? = null
    private var playerHudMegaVotes: Pair<Int, Int>? = null
    private var opponentHudMegaVotes: Pair<Int, Int>? = null
    private var opponentAliveBallsVote: Pair<Int, Int>? = null
    private var lastOpponentDepartedWithoutSwitchKey: String? = null
    private var opponentSwitchedOutThisTurn: Boolean = false
    private val promptedRawNames = mutableSetOf<String>()

    private data class MutableTrackedSlot(
        val slotKey: String,
        var pokemonId: Int?,
        var displayName: String,
        var hpPercent: Int = 100,
        var hpText: String = "100%",
        var currentHpExact: Int? = null,
        var maxHpExact: Int? = null,
        val revealedMoves: LinkedHashSet<String> = linkedSetOf(),
        val usedMovesSinceSwitchIn: LinkedHashSet<String> = linkedSetOf(),
        var revealedItem: String? = null,
        var suspectedItem: String? = null,
        var itemConsumed: Boolean = false,
        var choiceLockedMoveName: String? = null,
        var hasUsedStatusMove: Boolean = false,
        val ruledOutItems: MutableSet<String> = mutableSetOf(),
        var hpBeforeSwitchOut: Int = 100,
        var pendingHazardCheckOnEntry: Boolean = false,
        var revealedAbility: String? = null,
        var attackRank: Int = 0,
        var defenseRank: Int = 0,
        var spAttackRank: Int = 0,
        var spDefenseRank: Int = 0,
        var speedRank: Int = 0,
        var statusCondition: String? = null,
        var toxicCounter: Int = 0,
        var sleepTurns: Int = 0,
        var tauntTurns: Int = 0,
        var encoreTurns: Int = 0,
        var encoreMoveName: String? = null,
        var hasSubstitute: Boolean = false,
        var isSeeded: Boolean = false,
        var turnsOnField: Int = 0,
        var protectConsecutiveCount: Int = 0,
        var usedProtectThisTurn: Boolean = false,
        var lastMoveName: String? = null,
        var isMegaEvolved: Boolean = false,
        var megaPokemonId: Int? = null,
        var megaDisplayName: String? = null,
        var megaForm: MegaFormSpec? = null,
        // ギルガルド用：false=シールドフォルム / true=ブレードフォルム
        var isAegislashBladeForm: Boolean = false,
        var statBelief: PokemonStatBelief? = null,
    ) {
        fun resetRanks() {
            attackRank = 0; defenseRank = 0; spAttackRank = 0; spDefenseRank = 0; speedRank = 0
        }

        fun resetVolatileOnSwitchOut() {
            tauntTurns = 0; encoreTurns = 0; encoreMoveName = null
            hasSubstitute = false; isSeeded = false; turnsOnField = 0
            protectConsecutiveCount = 0; usedProtectThisTurn = false
            lastMoveName = null; usedMovesSinceSwitchIn.clear(); choiceLockedMoveName = null
            isAegislashBladeForm = false
            if (statusCondition == "もうどく") toxicCounter = 1
        }

        fun advanceTurnVolatile() {
            turnsOnField += 1
            if (tauntTurns > 0) tauntTurns -= 1
            if (encoreTurns > 0) {
                encoreTurns -= 1
                if (encoreTurns <= 0) encoreMoveName = null
            }
            if (!usedProtectThisTurn) protectConsecutiveCount = 0
            usedProtectThisTurn = false
            if (statusCondition == "もうどく") toxicCounter = (toxicCounter + 1).coerceAtLeast(1) else toxicCounter = 0
            if (statusCondition == "ねむり") sleepTurns += 1 else sleepTurns = 0
        }

        fun formatRankSummary(): String? {
            val parts = buildList {
                if (attackRank != 0) add("A${formatSigned(attackRank)}")
                if (defenseRank != 0) add("B${formatSigned(defenseRank)}")
                if (spAttackRank != 0) add("C${formatSigned(spAttackRank)}")
                if (spDefenseRank != 0) add("D${formatSigned(spDefenseRank)}")
                if (speedRank != 0) add("S${formatSigned(speedRank)}")
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        fun formatStatusAndVolatileSummary(): String? {
            val parts = buildList {
                when (statusCondition) {
                    "もうどく" -> add("猛毒${toxicCounter.coerceAtLeast(1)}T")
                    "ねむり" -> add(if (sleepTurns > 0) "眠${sleepTurns}T" else "ねむり")
                    null -> Unit
                    else -> add(statusCondition!!)
                }
                if (tauntTurns > 0) add("挑発${tauntTurns}T")
                if (encoreTurns > 0) add("アンコ${encoreTurns}T")
                if (!choiceLockedMoveName.isNullOrBlank()) add("拘束:${choiceLockedMoveName}")
                if (hasSubstitute) add("みがわり")
                if (isSeeded) add("やどりぎ")
                if (protectConsecutiveCount > 0) add("守連${protectConsecutiveCount}")
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString("・")
        }

        private fun formatSigned(v: Int): String = if (v > 0) "+$v" else "$v"

        fun toSnapshot(): PokemonSlotSnapshot = PokemonSlotSnapshot(
            pokemonId = if (isMegaEvolved) (megaPokemonId ?: pokemonId) else pokemonId,
            displayName = if (isMegaEvolved) {
                megaDisplayName ?: "メガ$displayName${megaForm?.variant.orEmpty()}"
            } else {
                displayName
            },
            hpPercent = hpPercent,
            hpText = hpText,
            revealedMoves = revealedMoves.toList(),
            revealedItem = when {
                revealedItem != null && itemConsumed -> "${revealedItem}(消費済)"
                revealedItem != null -> revealedItem
                suspectedItem != null -> "${suspectedItem}(推定)"
                else -> null
            },
            revealedAbility = revealedAbility,
            rankSummary = formatRankSummary(),
            statusCondition = formatStatusAndVolatileSummary(),
        )
    }

    val knownOpponentName: String?
        get() = opponentName.takeIf { it != "相手" && it.isNotBlank() }

    val shouldReadPlayerSelectionTeam: Boolean
        get() = detectedPlayerSelectionSlotIds.count { it != null } < 5

    suspend fun ensureCatalogLoaded() {
        if (!isCatalogLoaded) {
            withContext(Dispatchers.IO) {
                megaFormRegistry.ensureLoaded()
                metaPriorRegistry.ensureLoaded()
                metaPriorRegistry.syncWithPersonalHistory()
                pokemonCatalog = masterDb.pokemonDao().observeAll().first()
                pokemonById = pokemonCatalog.associateBy { it.pokemonId }
                moveCatalog = masterDb.moveDao().observeAll().first()
                moveById = moveCatalog.associateBy { it.moveId }
                moveByName = moveCatalog.associateBy { it.moveName }
                natureById = masterDb.natureDao().observeAll().first().associateBy { it.natureId }
                abilityById = masterDb.abilityDao().observeAll().first().associateBy { it.abilityId }
                itemById = masterDb.itemDao().observeAll().first().associateBy { it.itemId }
                statusById = masterDb.statusDao().getAllStatuses().associateBy { it.statusId }

                val typeIds = buildSet {
                    pokemonCatalog.forEach { add(it.type1Id); it.type2Id?.let(::add) }
                    megaFormRegistry.allForms().forEach { it.type1Id?.let(::add); it.type2Id?.let(::add) }
                    moveCatalog.forEach { add(it.typeId) }
                }
                val dao = masterDb.typeChartDao()
                val chart = HashMap<Pair<Int, Int>, Double>(typeIds.size * typeIds.size)
                for (atk in typeIds) {
                    for (def in typeIds) {
                        chart[atk to def] = dao.getMultiplier(atk, def) ?: 1.0
                    }
                }
                cachedTypeChart = chart
                val learnsetMap = HashMap<Int, MutableSet<Int>>(512)
                runCatching {
                    masterDb.openHelper.readableDatabase
                        .query("SELECT pokemon_id, move_id FROM pokemon_moves")
                        .use { cursor ->
                            while (cursor.moveToNext()) {
                                val pid = cursor.getInt(0)
                                val mid = cursor.getInt(1)
                                learnsetMap.getOrPut(pid) { HashSet() }.add(mid)
                            }
                        }
                }
                learnsetByPokemonId = learnsetMap
                isCatalogLoaded = true
            }
            refreshUserPartyCache(force = true)
        }
    }

    private suspend fun refreshUserPartyCache(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastUserCacheRefreshMs < USER_CACHE_REFRESH_INTERVAL_MS) return
        lastUserCacheRefreshMs = now
        withContext(Dispatchers.IO) {
            val users = userDb.userPokemonDao().observeAll().first()
            val parties = userDb.partyDao().observeAll().first()
            userPokemonCatalog = users
            userPokemonById = users.associateBy { it.userPokemonId }
            partyById = parties.associateBy { it.partyId }
        }
    }

    fun resetSession() {
        deepSearchJob?.cancel(); deepSearchJob = null
        selectionJob?.cancel(); selectionJob = null
        lastComputedSignature = ""; lastSelectionSignature = ""; lastUserCacheRefreshMs = 0L
        selectionOpponentIds = emptyList(); selectionOpponentSlotVotes.forEach { it.clear() }; confirmedPlayerSelectionIds = emptyList(); hasWaitingConfirmedSelection = false; isPlayerSelectionManuallyLocked = false
        opponentRatingTier = "beginner"; detectedPlayerSelectionSlotIds = emptyList()
        hasAutoMatchedPartyInSession = false; lastLobbySignature = ""
        playerName = "自分"; opponentName = "相手"; playerRate = 1500.0; opponentRate = 1500.0
        policyProfile = OpponentPolicyProfile.STANDARD
        rateProfileLabel = "${OpponentPolicyProfile.STANDARD.displayLabel} (${OpponentPolicyProfile.STANDARD.tierKey})"
        turnNumber = 0; hasSeenCommandScreen = false; awaitingNewTurnCommand = false; matchAlreadySaved = false; pendingPlayerPivotSwitch = false
        playerActiveKey = null; opponentActiveKey = null; playerLastActionText = ""; opponentLastActionText = ""
        playerSwitchFromId = null; opponentSwitchFromId = null; fieldSummary = "なし"
        currentWeather = BattleWeather.NONE; weatherTurnsRemaining = 0
        currentTerrain = BattleTerrain.NONE; terrainTurnsRemaining = 0
        trickRoomTurnsRemaining = 0
        playerHasStealthRock = false; opponentHasStealthRock = false
        playerReflectTurns = 0; playerLightScreenTurns = 0; playerAuroraVeilTurns = 0; playerTailwindTurns = 0
        opponentReflectTurns = 0; opponentLightScreenTurns = 0; opponentAuroraVeilTurns = 0; opponentTailwindTurns = 0
        playerPendingBatonPass = null; opponentPendingBatonPass = null
        clearTurnObservationBuffer()
        playerRevealedOrder.clear(); opponentRevealedOrder.clear()
        playerSlots.clear(); opponentSlots.clear()
        currentTurnLogs.clear(); timelinePoints.clear()
        lastLogSignature = ""; lastLogTimestampMs = 0L
        pendingDisambiguationRawName = null; pendingMegaDisambiguation = null; promptedRawNames.clear(); playerHudMegaVotes = null; opponentHudMegaVotes = null; opponentAliveBallsVote = null; lastOpponentDepartedWithoutSwitchKey = null; opponentSwitchedOutThisTurn = false
        OverlayStateHolder.clearBattleEvaluationData()
    }

    private fun clearTurnObservationBuffer() {
        turnStartPlayerKey = null; turnStartPlayerHpExact = null
        turnStartOpponentKey = null; turnStartOpponentHpPercent = null
        turnHadSwitchOrHeal = false; turnHadCriticalHit = false; turnOrderUpdatedThisTurn = false
        turnPlayerHitRockyHelmet = false; turnOpponentHitRockyHelmet = false
        turnMoveRecords.clear()
    }

    private fun isZoroarkPokemonId(pokemonId: Int?): Boolean {
        if (pokemonId == null) return false
        return pokemonId == 100571 || pokemonId == 110571 || canonicalSpeciesKey(pokemonId) == "name:ゾロアーク"
    }

    private fun findOpponentZoroarkEntityInPreview(): PokemonEntity? {
        for (pid in selectionOpponentIds) {
            if (isZoroarkPokemonId(pid)) {
                pokemonById[pid]?.let { return it }
            }
        }
        return null
    }

    private fun isMoveImpossibleForSpeciesButZoroarkCanLearn(
        speciesId: Int?,
        moveId: Int,
        zoroarkId: Int,
    ): Boolean {
        if (speciesId == null || isZoroarkPokemonId(speciesId)) return false
        val speciesMoves = learnsetByPokemonId[speciesId]
        val zoroMoves = learnsetByPokemonId[zoroarkId]
        if (speciesMoves.isNullOrEmpty() || zoroMoves.isNullOrEmpty()) return false
        return moveId !in speciesMoves && moveId in zoroMoves
    }

    /**
     * イリュージョン解除／習得不可技検知時に、偽装スロットへ溜まった技・持ち物・ランク・先発順を
     * 正体のゾロアーク枠へ移管し、偽装されていた本物ポケモン枠を汚染ゼロでリセットする。
     */
    private fun handleOpponentIllusionBroken(
        disguisedKey: String? = opponentActiveKey,
        preferredZoroarkId: Int? = null,
        reason: String = "イリュージョン解除",
    ): MutableTrackedSlot? {
        val zEntity = preferredZoroarkId?.let { pokemonById[it] }
            ?: findOpponentZoroarkEntityInPreview()
            ?: pokemonById[110571]
            ?: pokemonById[100571]
            ?: return null

        val dSlot = disguisedKey?.let { opponentSlots[it] }
        if (dSlot != null && isZoroarkPokemonId(dSlot.pokemonId)) {
            dSlot.revealedAbility = "イリュージョン"
            return dSlot
        }

        val existingZoro = opponentSlots.values.firstOrNull { isZoroarkPokemonId(it.pokemonId) }
        val zSlot = existingZoro ?: MutableTrackedSlot(
            slotKey = zEntity.pokemonName,
            pokemonId = zEntity.pokemonId,
            displayName = zEntity.pokemonName,
            statBelief = PokemonStatBelief.initial(zEntity),
        )
        zSlot.pokemonId = zEntity.pokemonId
        zSlot.displayName = zEntity.pokemonName
        zSlot.revealedAbility = "イリュージョン"

        if (dSlot != null && dSlot !== zSlot) {
            val fakeDisplay = formatPokemonDisplayName(dSlot.displayName)
            zSlot.revealedMoves.addAll(dSlot.revealedMoves)
            zSlot.usedMovesSinceSwitchIn.addAll(dSlot.usedMovesSinceSwitchIn)
            if (zSlot.lastMoveName.isNullOrBlank()) zSlot.lastMoveName = dSlot.lastMoveName
            if (zSlot.choiceLockedMoveName.isNullOrBlank()) zSlot.choiceLockedMoveName = dSlot.choiceLockedMoveName
            zSlot.hasUsedStatusMove = zSlot.hasUsedStatusMove || dSlot.hasUsedStatusMove
            if (zSlot.revealedItem == null && dSlot.revealedItem != null) {
                zSlot.revealedItem = dSlot.revealedItem
                zSlot.itemConsumed = dSlot.itemConsumed
            }
            if (zSlot.suspectedItem == null && dSlot.suspectedItem != null) {
                zSlot.suspectedItem = dSlot.suspectedItem
            }
            zSlot.hpPercent = dSlot.hpPercent
            zSlot.hpText = dSlot.hpText
            zSlot.attackRank = dSlot.attackRank
            zSlot.defenseRank = dSlot.defenseRank
            zSlot.spAttackRank = dSlot.spAttackRank
            zSlot.spDefenseRank = dSlot.spDefenseRank
            zSlot.speedRank = dSlot.speedRank
            zSlot.statusCondition = dSlot.statusCondition
            zSlot.sleepTurns = dSlot.sleepTurns
            zSlot.toxicCounter = dSlot.toxicCounter
            zSlot.tauntTurns = dSlot.tauntTurns
            zSlot.encoreTurns = dSlot.encoreTurns
            zSlot.encoreMoveName = dSlot.encoreMoveName
            zSlot.hasSubstitute = dSlot.hasSubstitute
            zSlot.isSeeded = dSlot.isSeeded
            zSlot.turnsOnField = dSlot.turnsOnField

            // 偽装されていたスロットを削除し、本物が後から出ても汚染されないようにする
            val oldKey = dSlot.slotKey
            opponentSlots.remove(oldKey)
            opponentSlots[zSlot.slotKey] = zSlot

            val oldOrderIdx = opponentRevealedOrder.indexOf(oldKey)
            opponentRevealedOrder.remove(zSlot.slotKey)
            if (oldOrderIdx >= 0) {
                val safeIdx = oldOrderIdx.coerceAtMost(opponentRevealedOrder.size)
                opponentRevealedOrder.remove(oldKey)
                opponentRevealedOrder.add(safeIdx.coerceAtMost(opponentRevealedOrder.size), zSlot.slotKey)
            } else if (zSlot.slotKey !in opponentRevealedOrder) {
                opponentRevealedOrder.add(zSlot.slotKey)
            }

            opponentActiveKey = zSlot.slotKey
            if (turnStartOpponentKey == oldKey) turnStartOpponentKey = zSlot.slotKey
            OverlayStateHolder.setStatusNote(
                "イリュージョン看破($reason): $fakeDisplay → ${formatPokemonDisplayName(zEntity.pokemonName)}",
            )
        } else {
            opponentSlots[zSlot.slotKey] = zSlot
            if (zSlot.slotKey !in opponentRevealedOrder) opponentRevealedOrder.add(zSlot.slotKey)
            opponentActiveKey = zSlot.slotKey
        }
        lastComputedSignature = ""
        return zSlot
    }

    private fun canonicalSpeciesKey(pokemonId: Int): String {
        val entity = pokemonById[pokemonId] ?: return "id:$pokemonId"
        val base = MegaStoneHelper.findBaseFormEntity(entity, pokemonCatalog)
        val rawName = formatPokemonDisplayName(base.pokemonName)
        val baseName = rawName.substringBefore("(").substringBefore("（").substringBefore(" ").trim()
        return if (baseName.isNotEmpty()) "name:$baseName" else "id:${base.pokemonId}"
    }

    private fun allowedPlayerBaseIds(): Set<Int> {
        val partyBaseIds = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
            .mapNotNull { ue ->
                pokemonById[ue.pokemonId]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId }
            }
            .toSet()
        if (confirmedPlayerSelectionIds.size == 3) {
            val confirmedBaseIds = confirmedPlayerSelectionIds.map { id ->
                pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
            }.toSet()
            return if (partyBaseIds.isNotEmpty()) partyBaseIds.intersect(confirmedBaseIds).ifEmpty { confirmedBaseIds } else confirmedBaseIds
        }
        return partyBaseIds
    }

    private fun syncConfirmedSelectionToOverlay(ids: List<Int>, note: String? = null) {
        val uniqueBySpecies = mutableListOf<Int>()
        val seenKeys = mutableSetOf<String>()
        for (id in ids) {
            val key = canonicalSpeciesKey(id)
            if (key in seenKeys) continue
            seenKeys.add(key)
            uniqueBySpecies.add(id)
            if (uniqueBySpecies.size == 3) break
        }
        confirmedPlayerSelectionIds = uniqueBySpecies
        val names = uniqueBySpecies.mapNotNull { pokemonById[it]?.let { p -> formatPokemonDisplayName(p.pokemonName) } }
        OverlayStateHolder.updateConfirmedMySelection(names)
        if (note != null && names.isNotEmpty()) {
            OverlayStateHolder.setStatusNote(note)
        }
        lastComputedSignature = ""
    }

    fun updateSelectionOpponentIds(pokemonIds: List<Int>) {
        val cleaned = pokemonIds.distinct().take(6)
        if (cleaned == selectionOpponentIds) return
        selectionOpponentIds = cleaned
        refreshSelectionPlans(forceRecompute = true)
    }

    fun onSelectedPartyChanged() {
        aiScope.launch {
            refreshUserPartyCache(force = true)
            when (OverlayStateHolder.state.value.mode) {
                OverlayDisplayMode.SELECTION -> refreshSelectionPlans(forceRecompute = true)
                OverlayDisplayMode.IN_BATTLE -> {
                    lastComputedSignature = ""
                    refreshOverlayRecommendations(forceRecompute = true)
                }
                else -> Unit
            }
        }
    }

    fun onSelectionModeEntered() {
        aiScope.launch {
            ensureCatalogLoaded()
            metaPriorRegistry.syncWithPersonalHistory()
            refreshUserPartyCache(force = true)
            OverlayStateHolder.setStatusNote("選出プランを計算中...")
            refreshSelectionPlans(forceRecompute = true)
        }
    }

    fun applyDisambiguationResult(candidate: OverlayDisambiguationCandidate) {
        val megaTarget = pendingMegaDisambiguation
        if (megaTarget != null) {
            pendingMegaDisambiguation = null
            val (isPlayer, slotKey) = megaTarget
            val slot = (if (isPlayer) playerSlots else opponentSlots)[slotKey]
            val megaEntity = candidate.pokemonId?.let { pokemonById[it] }
            if (slot != null && megaEntity != null) {
                applyMegaEntityToSlot(slot, isPlayer, megaEntity, slot.revealedItem)
                lastComputedSignature = ""
                refreshOverlayRecommendations(forceRecompute = true)
            }
            return
        }

        val rawName = pendingDisambiguationRawName ?: return
        pendingDisambiguationRawName = null
        val slot = opponentSlots[rawName]
        if (slot != null) {
            val resolvedEntity = candidate.pokemonId?.let { pokemonById[it] }
            val baseEntity = resolvedEntity?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
            slot.pokemonId = baseEntity?.pokemonId ?: candidate.pokemonId
            slot.displayName = baseEntity?.pokemonName ?: candidate.displayName
            if (baseEntity != null) {
                if (slot.isMegaEvolved && slot.megaPokemonId == null) {
                    val megaEntity = MegaStoneHelper.resolveMegaFormEntity(baseEntity, slot.revealedItem, pokemonCatalog)
                    if (megaEntity != null) {
                        slot.megaPokemonId = megaEntity.pokemonId
                        slot.megaDisplayName = formatPokemonDisplayName(megaEntity.pokemonName)
                        slot.statBelief = PokemonStatBelief.initial(megaEntity)
                    } else {
                        slot.statBelief = PokemonStatBelief.initial(baseEntity)
                    }
                } else {
                    slot.statBelief = PokemonStatBelief.initial(baseEntity)
                }
            }
        }
        lastComputedSignature = ""
        refreshOverlayRecommendations(forceRecompute = true)
    }

    fun applyManualRecovery(action: ManualRecoveryAction) {
        when (action) {
            ManualRecoveryAction.CycleWeather -> {
                val next = when (currentWeather) {
                    BattleWeather.NONE -> BattleWeather.SUN
                    BattleWeather.SUN -> BattleWeather.RAIN
                    BattleWeather.RAIN -> BattleWeather.SANDSTORM
                    BattleWeather.SANDSTORM -> BattleWeather.SNOW
                    BattleWeather.SNOW -> BattleWeather.NONE
                }
                setWeather(next, if (next == BattleWeather.NONE) 0 else 5)
            }
            ManualRecoveryAction.CycleTerrain -> {
                val next = when (currentTerrain) {
                    BattleTerrain.NONE -> BattleTerrain.ELECTRIC
                    BattleTerrain.ELECTRIC -> BattleTerrain.GRASSY
                    BattleTerrain.GRASSY -> BattleTerrain.PSYCHIC
                    BattleTerrain.PSYCHIC -> BattleTerrain.MISTY
                    BattleTerrain.MISTY -> BattleTerrain.NONE
                }
                setTerrain(next, if (next == BattleTerrain.NONE) 0 else 5)
            }
            ManualRecoveryAction.ToggleTrickRoom -> trickRoomTurnsRemaining = if (trickRoomTurnsRemaining > 0) 0 else 5
            ManualRecoveryAction.TogglePlayerStealthRock -> playerHasStealthRock = !playerHasStealthRock
            ManualRecoveryAction.ToggleOpponentStealthRock -> opponentHasStealthRock = !opponentHasStealthRock
            ManualRecoveryAction.TogglePlayerReflect -> playerReflectTurns = if (playerReflectTurns > 0) 0 else 5
            ManualRecoveryAction.TogglePlayerLightScreen -> playerLightScreenTurns = if (playerLightScreenTurns > 0) 0 else 5
            ManualRecoveryAction.ToggleOpponentReflect -> opponentReflectTurns = if (opponentReflectTurns > 0) 0 else 5
            ManualRecoveryAction.ToggleOpponentLightScreen -> opponentLightScreenTurns = if (opponentLightScreenTurns > 0) 0 else 5
            ManualRecoveryAction.TogglePlayerTailwind -> playerTailwindTurns = if (playerTailwindTurns > 0) 0 else 4
            ManualRecoveryAction.ToggleOpponentTailwind -> opponentTailwindTurns = if (opponentTailwindTurns > 0) 0 else 4
            ManualRecoveryAction.CyclePlayerStatus -> playerActiveKey?.let { playerSlots[it] }?.let { cycleSlotStatusCondition(it, true) }
            ManualRecoveryAction.CycleOpponentStatus -> opponentActiveKey?.let { opponentSlots[it] }?.let { cycleSlotStatusCondition(it, false) }
            ManualRecoveryAction.TogglePlayerMega -> playerActiveKey?.let { playerSlots[it] }?.let { toggleSlotMegaState(it, true) }
            ManualRecoveryAction.ToggleOpponentMega -> opponentActiveKey?.let { opponentSlots[it] }?.let { toggleSlotMegaState(it, false) }
            is ManualRecoveryAction.AdjustOpponentHpPercent -> {
                opponentActiveKey?.let { opponentSlots[it] }?.let { oSlot ->
                    val nextPct = (oSlot.hpPercent + action.delta).coerceIn(0, 100)
                    oSlot.hpPercent = nextPct; oSlot.hpText = "${nextPct}%"
                    OverlayStateHolder.setStatusNote("手動補正: ${oSlot.displayName} HP ${nextPct}%")
                }
            }
            is ManualRecoveryAction.SetOpponentHpPercent -> {
                opponentActiveKey?.let { opponentSlots[it] }?.let { oSlot ->
                    val nextPct = action.percent.coerceIn(0, 100)
                    oSlot.hpPercent = nextPct; oSlot.hpText = "${nextPct}%"
                    OverlayStateHolder.setStatusNote("手動補正: ${oSlot.displayName} HP ${nextPct}%")
                }
            }
            is ManualRecoveryAction.AdjustStatRank -> {
                val slot = if (action.isPlayer) playerActiveKey?.let { playerSlots[it] } else opponentActiveKey?.let { opponentSlots[it] }
                if (slot != null) {
                    when (action.statKey) {
                        "A" -> slot.attackRank = (slot.attackRank + action.delta).coerceIn(-6, 6)
                        "B" -> slot.defenseRank = (slot.defenseRank + action.delta).coerceIn(-6, 6)
                        "C" -> slot.spAttackRank = (slot.spAttackRank + action.delta).coerceIn(-6, 6)
                        "D" -> slot.spDefenseRank = (slot.spDefenseRank + action.delta).coerceIn(-6, 6)
                        "S" -> slot.speedRank = (slot.speedRank + action.delta).coerceIn(-6, 6)
                    }
                    val side = if (action.isPlayer) "自分" else "相手"
                    OverlayStateHolder.setStatusNote("手動補正: $side ${slot.displayName} ランク(${slot.formatRankSummary() ?: "なし"})")
                }
            }
            is ManualRecoveryAction.MarkActiveFainted -> {
                val slot = if (action.isPlayer) playerActiveKey?.let { playerSlots[it] } else opponentActiveKey?.let { opponentSlots[it] }
                if (slot != null) {
                    markSlotFainted(slot, action.isPlayer)
                    val side = if (action.isPlayer) "自分" else "相手"
                    OverlayStateHolder.setStatusNote("手動補正: $side の ${slot.displayName} をひんしに設定")
                }
            }
            is ManualRecoveryAction.SetOpponentItem -> {
                opponentActiveKey?.let { opponentSlots[it] }?.let { oSlot ->
                    oSlot.revealedItem = action.itemName; oSlot.suspectedItem = null; oSlot.itemConsumed = false
                    oSlot.choiceLockedMoveName = if (isChoiceItemName(action.itemName) && oSlot.usedMovesSinceSwitchIn.size == 1) oSlot.lastMoveName else null
                }
            }
            ManualRecoveryAction.MarkOpponentItemConsumed -> {
                opponentActiveKey?.let { opponentSlots[it] }?.let { oSlot ->
                    oSlot.itemConsumed = true; oSlot.suspectedItem = null; oSlot.choiceLockedMoveName = null
                }
            }
            ManualRecoveryAction.ResetPlayerRanks -> {
                playerActiveKey?.let { playerSlots[it] }?.resetRanks()
                OverlayStateHolder.setStatusNote("手動補正: 自分の能力ランクを初期化しました")
            }
            ManualRecoveryAction.ResetOpponentRanks -> {
                opponentActiveKey?.let { opponentSlots[it] }?.resetRanks()
                OverlayStateHolder.setStatusNote("手動補正: 相手の能力ランクを初期化しました")
            }
            ManualRecoveryAction.ForceRecompute -> OverlayStateHolder.setStatusNote("盤面を強制再計算しました")
                    is ManualRecoveryAction.TogglePlayerSelectionMember -> {
                val baseId = pokemonById[action.pokemonId]?.let {
                    MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId
                } ?: action.pokemonId
                val updated = confirmedPlayerSelectionIds.toMutableList()
                if (baseId in updated) {
                    updated.remove(baseId)
                } else {
                    if (updated.size >= 3) {
                        val activeBaseId = playerActiveKey?.let { playerSlots[it]?.pokemonId }?.let { id ->
                            pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
                        }
                        val dropIdx = updated.indexOfFirst { it != activeBaseId }.takeIf { it >= 0 } ?: 0
                        updated.removeAt(dropIdx)
                    }
                    updated.add(baseId)
                }
                confirmedPlayerSelectionIds = updated
                isPlayerSelectionManuallyLocked = updated.isNotEmpty()
                val names = updated.mapNotNull { pokemonById[it]?.let { p -> formatPokemonDisplayName(p.pokemonName) } }
                OverlayStateHolder.updateConfirmedMySelection(names)
                OverlayStateHolder.setStatusNote(
                    if (names.isEmpty()) "手動補正: 選出ロック解除" else "手動補正: 選出=${names.joinToString("/")}",
                )
                lastComputedSignature = ""
            }
            ManualRecoveryAction.ClearPlayerSelection -> {
                confirmedPlayerSelectionIds = emptyList()
                isPlayerSelectionManuallyLocked = false
                hasWaitingConfirmedSelection = false
                OverlayStateHolder.updateConfirmedMySelection(emptyList())
                OverlayStateHolder.setStatusNote("手動補正: 選出ロック解除")
                lastComputedSignature = ""
            }
}

        rebuildFieldSummary()
        lastComputedSignature = ""
        refreshOverlayRecommendations(forceRecompute = true)
    }

    private fun cycleSlotStatusCondition(slot: MutableTrackedSlot, isPlayer: Boolean) {
        val next = when (slot.statusCondition) {
            null -> "やけど"; "やけど" -> "まひ"; "まひ" -> "どく"; "どく" -> "もうどく"
            "もうどく" -> "ねむり"; "ねむり" -> "こおり"; else -> null
        }
        slot.statusCondition = next
        slot.toxicCounter = if (next == "もうどく") 1 else 0
        slot.sleepTurns = 0
        val side = if (isPlayer) "自分" else "相手"
        OverlayStateHolder.setStatusNote("手動補正: $side ${slot.displayName} 状態異常=${next ?: "なし"}")
    }

    private fun handleHudMegaVote(isPlayer: Boolean, slot: MutableTrackedSlot, detectedMegaId: Int?) {
        if (slot.isMegaEvolved || detectedMegaId == null || findAlreadyMegaEvolvedSlot(isPlayer) != null) {
            if (isPlayer) playerHudMegaVotes = null else opponentHudMegaVotes = null
            return
        }
        val prev = if (isPlayer) playerHudMegaVotes else opponentHudMegaVotes
        val nextCount = if (prev?.first == detectedMegaId) prev.second + 1 else 1
        if (isPlayer) playerHudMegaVotes = detectedMegaId to nextCount else opponentHudMegaVotes = detectedMegaId to nextCount
        if (nextCount >= 2) {
            val megaEntity = pokemonById[detectedMegaId] ?: return
            applyMegaEntityToSlot(slot, isPlayer, megaEntity, slot.revealedItem)
            lastComputedSignature = ""
            if (isPlayer) playerHudMegaVotes = null else opponentHudMegaVotes = null
        }
    }

    private fun findAlreadyMegaEvolvedSlot(isPlayer: Boolean, excludeSlotKey: String? = null): MutableTrackedSlot? {
        val map = if (isPlayer) playerSlots else opponentSlots
        return map.values.firstOrNull { it.isMegaEvolved && it.slotKey != excludeSlotKey }
    }

    private fun findMegaCandidateEntities(basePokemon: PokemonEntity): List<PokemonEntity> {
        val species = MegaStoneHelper.extractBaseSpeciesName(basePokemon.pokemonName)
        if (MegaStoneHelper.isRegionalFormName(basePokemon.pokemonName)) return emptyList()
        return pokemonCatalog
            .filter { MegaStoneHelper.isMegaFormPokemon(it) && MegaStoneHelper.extractBaseSpeciesName(it.pokemonName) == species }
            .sortedBy { MegaStoneHelper.extractMegaVariantFromPokemonName(it.pokemonName) }
    }

    private fun applyMegaEntityToSlot(
        slot: MutableTrackedSlot,
        isPlayer: Boolean,
        megaEntity: PokemonEntity,
        stoneName: String?,
    ) {
        val side = if (isPlayer) "自分" else "相手"
        slot.isMegaEvolved = true
        slot.megaPokemonId = megaEntity.pokemonId
        slot.megaDisplayName = formatPokemonDisplayName(megaEntity.pokemonName)
        slot.megaForm = null
        slot.suspectedItem = null
        slot.itemConsumed = false
        slot.choiceLockedMoveName = null
        if (!stoneName.isNullOrBlank()) {
            slot.revealedItem = stoneName
        } else if (slot.revealedItem.isNullOrBlank()) {
            slot.revealedItem = MegaStoneHelper.UNIFIED_MEGA_STONE_LABEL
        }
        megaEntity.ability1Id?.let { abId ->
            abilityById[abId]?.abilityName?.let { slot.revealedAbility = it }
        }
        if (!isPlayer) {
            slot.statBelief = slot.statBelief?.withMegaForm(megaEntity) ?: PokemonStatBelief.initial(megaEntity)
        }
        OverlayStateHolder.setStatusNote("$side: ${slot.megaDisplayName} へメガシンカ")
    }

    private fun openMegaFormDisambiguation(
        isPlayer: Boolean,
        slot: MutableTrackedSlot,
        candidates: List<PokemonEntity>,
    ) {
        val side = if (isPlayer) "自分" else "相手"
        pendingMegaDisambiguation = isPlayer to slot.slotKey
        OverlayStateHolder.openDisambiguation(
            title = "$side: ${slot.displayName} のメガシンカ先を選択",
            candidates = candidates.map { mega ->
                val formatted = formatPokemonDisplayName(mega.pokemonName)
                val abilityName = mega.ability1Id?.let { abilityById[it]?.abilityName }
                OverlayDisambiguationCandidate(
                    pokemonId = mega.pokemonId,
                    displayName = formatted,
                    detail = abilityName?.let { "特性: $it" } ?: "メガシンカ姿",
                )
            },
        )
    }

    private fun activateSlotMegaEvolution(
        slot: MutableTrackedSlot,
        isPlayer: Boolean,
        stoneNameHint: String? = null,
    ): Boolean {
        val side = if (isPlayer) "自分" else "相手"
        val alreadyMega = findAlreadyMegaEvolvedSlot(isPlayer, excludeSlotKey = slot.slotKey)
        if (alreadyMega != null) {
            val alreadyName = alreadyMega.megaDisplayName ?: alreadyMega.displayName
            OverlayStateHolder.setStatusNote("$side はすでに $alreadyName がメガシンカ済みです（1試合1回まで）")
            return false
        }

        val rawBase = slot.pokemonId?.let { pokemonById[it] }
        val baseEntity = rawBase?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
        val effectiveStone = stoneNameHint
            ?: slot.revealedItem
            ?: if (isPlayer) findUserPokemonByName(slot.displayName, slot.pokemonId)?.itemId?.let { itemById[it]?.itemName } else null

        if (baseEntity != null) {
            val species = MegaStoneHelper.extractBaseSpeciesName(baseEntity.pokemonName)

            // 仕様: ライチュウのメガシンカは100%メガシンカYとして処理
            if (species == "ライチュウ") {
                val raichuY = findMegaCandidateEntities(baseEntity).firstOrNull {
                    MegaStoneHelper.extractMegaVariantFromPokemonName(it.pokemonName) == "Y"
                }
                if (raichuY != null) {
                    applyMegaEntityToSlot(slot, isPlayer, raichuY, effectiveStone ?: "ライチュナイトY")
                    return true
                }
            }

            val resolvedByStone = if (
                !effectiveStone.isNullOrBlank() &&
                effectiveStone != MegaStoneHelper.UNIFIED_MEGA_STONE_LABEL
            ) {
                MegaStoneHelper.resolveMegaFormEntity(baseEntity, effectiveStone, pokemonCatalog)
            } else {
                null
            }
            if (resolvedByStone != null) {
                applyMegaEntityToSlot(slot, isPlayer, resolvedByStone, effectiveStone)
                return true
            }

            val megaCandidates = findMegaCandidateEntities(baseEntity)
            if (megaCandidates.size >= 2) {
                openMegaFormDisambiguation(isPlayer, slot, megaCandidates)
                return true
            }
            if (megaCandidates.size == 1) {
                applyMegaEntityToSlot(slot, isPlayer, megaCandidates.first(), effectiveStone)
                return true
            }
        }

        slot.isMegaEvolved = true
        slot.suspectedItem = null
        slot.itemConsumed = false
        slot.choiceLockedMoveName = null
        if (!effectiveStone.isNullOrBlank()) {
            slot.revealedItem = effectiveStone
        } else if (slot.revealedItem.isNullOrBlank()) {
            slot.revealedItem = MegaStoneHelper.UNIFIED_MEGA_STONE_LABEL
        }
        val resolvedMega = megaFormRegistry.findMegaForm(slot.pokemonId, slot.displayName, effectiveStone)
        slot.megaForm = resolvedMega
        if (resolvedMega != null) {
            slot.megaDisplayName = "メガ${slot.displayName}${resolvedMega.variant}"
            resolvedMega.ability1Id?.let { abId -> abilityById[abId]?.abilityName?.let { slot.revealedAbility = it } }
            if (!isPlayer && baseEntity != null) {
                val megaEntity = resolvedMega.applyTo(baseEntity)
                slot.statBelief = slot.statBelief?.withMegaForm(megaEntity) ?: PokemonStatBelief.initial(megaEntity)
            }
            OverlayStateHolder.setStatusNote("$side: ${slot.megaDisplayName} へメガシンカ")
        } else {
            OverlayStateHolder.setStatusNote("$side: ${slot.displayName} メガON（姿違い未登録のため元姿で継続）")
        }
        return true
    }

    private fun toggleSlotMegaState(slot: MutableTrackedSlot, isPlayer: Boolean) {
        val side = if (isPlayer) "自分" else "相手"
        if (!slot.isMegaEvolved) {
            activateSlotMegaEvolution(slot = slot, isPlayer = isPlayer, stoneNameHint = null)
        } else {
            slot.isMegaEvolved = false
            slot.megaPokemonId = null
            slot.megaDisplayName = null
            slot.megaForm = null
            if (slot.revealedItem == MegaStoneHelper.UNIFIED_MEGA_STONE_LABEL) slot.revealedItem = null
            if (!isPlayer) {
                val baseEntity = slot.pokemonId?.let { pokemonById[it] }
                    ?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
                if (baseEntity != null) slot.statBelief = PokemonStatBelief.initial(baseEntity)
            }
            OverlayStateHolder.setStatusNote("手動補正: $side ${slot.displayName} メガ解除")
        }
    }

    /**
     * 姿違い判定ルール（技使用時）：
     * - イダイトウ：物理技ならオス、特殊技ならメス
     * - ギルガルド：キングシールドでシールド、攻撃技でブレード
     */
    private fun applySpeciesFormRulesOnMove(
        slot: MutableTrackedSlot,
        isPlayer: Boolean,
        moveEntity: MoveEntity?,
        moveName: String,
    ) {
        val species = MegaStoneHelper.extractBaseSpeciesName(slot.displayName)
        if (species == "イダイトウ" && moveEntity != null && (moveEntity.power ?: 0) > 0) {
            val isPhysical = moveEntity.category.contains("物理")
            val isSpecial = moveEntity.category.contains("特殊")
            if (isPhysical || isSpecial) {
                val targetForm = pokemonCatalog.firstOrNull { p ->
                    MegaStoneHelper.extractBaseSpeciesName(p.pokemonName) == "イダイトウ" &&
                            if (isPhysical) {
                                p.pokemonName.contains("オス") || p.pokemonName.contains("♂")
                            } else {
                                p.pokemonName.contains("メス") || p.pokemonName.contains("♀")
                            }
                }
                if (targetForm != null && slot.pokemonId != targetForm.pokemonId) {
                    slot.pokemonId = targetForm.pokemonId
                    slot.displayName = targetForm.pokemonName
                    if (!isPlayer) slot.statBelief = PokemonStatBelief.initial(targetForm)
                }
            }
        } else if (species == "ギルガルド") {
            if (moveName == "キングシールド") {
                slot.isAegislashBladeForm = false
            } else if (moveEntity != null && (moveEntity.power ?: 0) > 0 && !moveEntity.category.contains("変化")) {
                slot.isAegislashBladeForm = true
            }
        }
    }

    /**
     * 姿違い判定ルール（特性発動時）：
     * - リザードン：メガシンカ後に「ひでり」確認でメガリザードンYへ確定
     * - ギルガルド：「バトルスイッチ」発動でシールド⇔ブレードを交互切替
     * - ゲッコウガ：「へんげんじざい」なら通常、「きずなへんげ」ならきずなへんげ（メガ後は判定除外）
     */
    private fun applySpeciesFormRulesOnAbility(
        slot: MutableTrackedSlot,
        isPlayer: Boolean,
        abilityName: String,
    ) {
        val species = MegaStoneHelper.extractBaseSpeciesName(slot.displayName)
        when (species) {
            "リザードン" -> {
                if (slot.isMegaEvolved && abilityName.contains("ひでり")) {
                    val base = slot.pokemonId?.let { pokemonById[it] }
                        ?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
                    val charizardY = base?.let {
                        findMegaCandidateEntities(it).firstOrNull { m ->
                            MegaStoneHelper.extractMegaVariantFromPokemonName(m.pokemonName) == "Y"
                        }
                    }
                    if (charizardY != null && slot.megaPokemonId != charizardY.pokemonId) {
                        applyMegaEntityToSlot(slot, isPlayer, charizardY, "リザードナイトY")
                    }
                }
            }
            "ギルガルド" -> {
                if (abilityName.contains("バトルスイッチ")) {
                    slot.isAegislashBladeForm = !slot.isAegislashBladeForm
                }
            }
            "ゲッコウガ" -> {
                if (!slot.isMegaEvolved) {
                    if (abilityName.contains("へんげんじざい")) {
                        slot.revealedAbility = "へんげんじざい"
                    } else if (abilityName.contains("きずなへんげ")) {
                        slot.revealedAbility = "きずなへんげ"
                    }
                }
            }
        }
    }

    private fun markSlotFainted(slot: MutableTrackedSlot, isPlayer: Boolean) {
        slot.hpPercent = 0
        if (isPlayer) {
            slot.currentHpExact = 0
            slot.hpText = slot.maxHpExact?.let { "0/$it" } ?: "0%"
        } else {
            slot.hpText = "0%"
        }
        slot.statusCondition = null
        slot.toxicCounter = 0
        slot.sleepTurns = 0
        slot.resetRanks()
        slot.resetVolatileOnSwitchOut()
    }

    suspend fun onFrameAnalyzed(result: FrameAnalysisResult) {
        // データ取得時間帯は対戦解析を行わない
        if (settingsRepo.settings.value.isInDataCollectionWindow()) {
            OverlayStateHolder.setStatusNote("データ取得時間帯のため対戦解析を停止中")
            return
        }

        ensureCatalogLoaded()
        OverlayStateHolder.updateOcrSummary(result.debugSummary)

        when (result.scene) {
            DetectedScene.RANKED_LOBBY -> {
                result.events.filterIsInstance<BattleOcrEvent.LobbyRateDetected>().firstOrNull()?.let { ev ->
                    val sig = "${ev.rankLabel.orEmpty()}|${ev.playerRate?.let { String.format("%.1f", it) }.orEmpty()}"
                    if (sig != lastLobbySignature) {
                        lastLobbySignature = sig
                        ev.playerRate?.let { playerRate = it }
                        val rateText = ev.playerRate?.let { String.format("%.1f", it) } ?: "レートなし"
                        val rankText = ev.rankLabel ?: "ランクバトル"
                        OverlayStateHolder.setStatusNote("ロビー取得: $rankText (自分: $rateText)")
                    }
                }
            }

            DetectedScene.TEAM_SELECTION -> {
                refreshUserPartyCache()
                result.events.filterIsInstance<BattleOcrEvent.OpponentSelectionIconsDetected>().firstOrNull()?.let { ev ->
                    ev.opponentName?.let { opponentName = it }
                    val resolvedIds = if (ev.slotMatches.size == selectionOpponentSlotVotes.size) {
                        ev.slotMatches.forEachIndexed { slotIdx, pair ->
                            if (pair != null) {
                                val (pid, dist) = pair
                                val w = 1.0 / (dist.toDouble().coerceAtLeast(5.0) + 10.0)
                                val votes = selectionOpponentSlotVotes[slotIdx]
                                votes[pid] = (votes[pid] ?: 0.0) + w
                            }
                        }
                        val rankedSlots = selectionOpponentSlotVotes.mapIndexedNotNull { slotIdx, votes ->
                            val best = votes.maxByOrNull { it.value } ?: return@mapIndexedNotNull null
                            Triple(slotIdx, best.key, best.value)
                        }.sortedByDescending { it.third }
                        val assigned = arrayOfNulls<Int>(selectionOpponentSlotVotes.size)
                        val usedSpeciesKeys = mutableSetOf<String>()
                        for ((slotIdx, _, _) in rankedSlots) {
                            val cand = selectionOpponentSlotVotes[slotIdx].entries
                                .sortedByDescending { it.value }
                                .firstOrNull { canonicalSpeciesKey(it.key) !in usedSpeciesKeys }
                                ?.key
                            if (cand != null) {
                                assigned[slotIdx] = cand
                                usedSpeciesKeys.add(canonicalSpeciesKey(cand))
                            }
                        }
                        assigned.filterNotNull()
                    } else {
                        if (ev.pokemonIds.size >= selectionOpponentIds.size) ev.pokemonIds else selectionOpponentIds
                    }
                    if (resolvedIds.isNotEmpty() && resolvedIds != selectionOpponentIds) {
                        updateSelectionOpponentIds(resolvedIds)
                        val names = resolvedIds.mapNotNull { pokemonById[it]?.let { p -> formatPokemonDisplayName(p.pokemonName) } }
                        if (names.isNotEmpty()) {
                            OverlayStateHolder.setStatusNote("相手検知(${names.size}体): ${names.joinToString("/")}")
                        }
                    }
                }

                result.events.filterIsInstance<BattleOcrEvent.PlayerSelectionTeamDetected>().firstOrNull()?.let { ev ->
                    handlePlayerSelectionTeamDetected(ev.slotNames)
                }

                result.events.filterIsInstance<BattleOcrEvent.PlayerSelectionConfirmed>().firstOrNull()?.let { ev ->
                    if (isPlayerSelectionManuallyLocked) return@let
                    if (hasWaitingConfirmedSelection && !ev.isWaitingLocked && confirmedPlayerSelectionIds.size == 3) return@let
                    val partyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                    val resolvedIds = resolveConfirmedSelectionIds(ev.selectedSlotIndices, ev.selectedSlotNames, partyEntities)
                    val dedupResolved = mutableListOf<Int>()
                    val seenResolvedKeys = mutableSetOf<String>()
                    for (rid in resolvedIds) {
                        val sk = canonicalSpeciesKey(rid)
                        if (sk in seenResolvedKeys) continue
                        seenResolvedKeys.add(sk)
                        dedupResolved.add(rid)
                        if (dedupResolved.size == 3) break
                    }
                    if (dedupResolved.size == 3) {
                        if (ev.isWaitingLocked) hasWaitingConfirmedSelection = true
                        val modeTag = if (ev.isWaitingLocked) "待機中確定" else "選出確定"
                        val labels = dedupResolved.mapNotNull { pokemonById[it]?.let { p -> formatPokemonDisplayName(p.pokemonName) } }
                        syncConfirmedSelectionToOverlay(dedupResolved, "$modeTag: ${labels.joinToString(" / ")}")
                    }
                }

                if (timelinePoints.none { it.phaseType == TimelinePhaseType.TEAM_PREVIEW.name }) {
                    recordPoint(TimelinePhaseType.TEAM_PREVIEW, 0, 0.50, listOf("選出画面を検知しました"))
                }

                val currentMode = OverlayStateHolder.state.value.mode
                if (currentMode != OverlayDisplayMode.DISAMBIGUATION &&
                    currentMode != OverlayDisplayMode.DISCONNECT_CONFIRM &&
                    currentMode != OverlayDisplayMode.SELECTION
                ) {
                    OverlayStateHolder.setMode(OverlayDisplayMode.SELECTION)
                }
                refreshSelectionPlans()
            }

            DetectedScene.VS_SCREEN -> {
                selectionJob?.cancel()
                result.events.filterIsInstance<BattleOcrEvent.RateDetected>().forEach { ev ->
                    ev.playerName?.let { playerName = it }
                    ev.opponentName?.let { opponentName = it }
                    ev.playerRate?.let { playerRate = it }
                    ev.opponentRate?.let { opponentRate = it }

                    policyProfile = resolvePolicyProfile(ev.opponentRate)
                    opponentRatingTier = policyProfile.tierKey
                    rateProfileLabel = "${policyProfile.displayLabel} (${policyProfile.tierKey})"

                    OverlayStateHolder.updateOpponentRatingTier(opponentRatingTier)
                    OverlayStateHolder.updateRateLabel(rateProfileLabel)
                    val oppRateText = ev.opponentRate?.let { String.format("%.1f", it) } ?: "レートなし"
                    OverlayStateHolder.setStatusNote("レート帯判定: ${policyProfile.displayLabel} (相手: $oppRateText)")
                }
                if (timelinePoints.none { it.phaseType == TimelinePhaseType.SELECTION_DECIDED.name }) {
                    recordPoint(
                        TimelinePhaseType.SELECTION_DECIDED,
                        0,
                        0.50,
                        listOf("VS画面レート取得: 帯=${policyProfile.displayLabel} / 相手=${String.format("%.1f", opponentRate)}"),
                    )
                }
            }

            DetectedScene.BATTLE_COMMAND -> {
                pendingPlayerPivotSwitch = false
                OverlayStateHolder.setBattleLogHidden(false)
                selectionJob?.cancel()
                refreshUserPartyCache()
                handleCommandScreenEvents(result.events)
            }

            DetectedScene.BATTLE_ANIMATION -> {
                deepSearchJob?.cancel()
                OverlayStateHolder.setDeepSearching(false)
                OverlayStateHolder.setBattleLogHidden(false)
                handleBattleAnimationEvents(result.events)
                val logEndEvent = result.events.filterIsInstance<BattleOcrEvent.MatchEnded>().firstOrNull()
                if (logEndEvent != null && !matchAlreadySaved) {
                    finalizeAndSaveMatch(logEndEvent.isPlayerWin)
                }
            }

            DetectedScene.BATTLE_RESULT -> {
                deepSearchJob?.cancel()
                OverlayStateHolder.setDeepSearching(false)
                OverlayStateHolder.setBattleLogHidden(false)
                val endEvent = result.events.filterIsInstance<BattleOcrEvent.MatchEnded>().firstOrNull()
                if (endEvent != null && !matchAlreadySaved) finalizeAndSaveMatch(endEvent.isPlayerWin)
            }

            DetectedScene.DISCONNECT_ERROR -> {
                deepSearchJob?.cancel()
                OverlayStateHolder.setDeepSearching(false)
                OverlayStateHolder.setBattleLogHidden(false)
                OverlayStateHolder.openDisconnectConfirm()
            }

            DetectedScene.UNKNOWN -> Unit
        
            DetectedScene.PLAYER_SWITCH_SCREEN -> {
                refreshUserPartyCache()
                result.events.filterIsInstance<BattleOcrEvent.SwitchScreenDetected>().firstOrNull()?.let { ev ->
                    val partyUserEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                    val partyBaseEntities = partyUserEntities.mapNotNull { ue ->
                        pokemonById[ue.pokemonId]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
                    }.distinctBy { it.pokemonId }
                    val fallbackCatalog = pokemonCatalog.filterNot { MegaStoneHelper.isMegaFormPokemon(it) }

                    val detectedIds = mutableListOf<Int>()
                    val seenSpecies = mutableSetOf<String>()
                    var faintedSlot0Key: String? = null
                    var slot0Key: String? = null

                    for (slotInfo in ev.slots) {
                        val rawName = slotInfo.pokemonName?.trim().orEmpty()
                        if (rawName.isBlank()) continue
                        val cleaned = cleanOcrPokemonName(rawName)
                        if (cleaned.length < 2) continue

                        val matched = if (partyBaseEntities.isNotEmpty()) {
                            resolvePokemonFuzzy(cleaned, partyBaseEntities)
                        } else {
                            resolvePokemonFuzzy(cleaned, fallbackCatalog)
                        } ?: continue

                        val baseId = matched.pokemonId
                        val sk = canonicalSpeciesKey(baseId)
                        if (sk !in seenSpecies) {
                            seenSpecies.add(sk)
                            detectedIds.add(baseId)
                        }

                        val slot = playerSlots.values.firstOrNull { s ->
                            val sBaseId = s.pokemonId?.let { id ->
                                pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
                            }
                            sBaseId == baseId || (s.pokemonId != null && canonicalSpeciesKey(s.pokemonId!!) == sk)
                        } ?: getOrCreateSlot(isPlayer = true, rawName = matched.pokemonName)

                        if (slotInfo.slotIndex == 0) slot0Key = slot.slotKey

                        val curHp = slotInfo.currentHp
                        val maxHp = slotInfo.maxHp
                        if (curHp != null && maxHp != null && maxHp > 0) {
                            val clampedHp = curHp.coerceIn(0, maxHp)
                            val pct = ((clampedHp * 100.0) / maxHp).toInt().coerceIn(0, 100)
                            slot.currentHpExact = clampedHp
                            slot.maxHpExact = maxHp
                            slot.hpPercent = pct
                            slot.hpText = "$clampedHp/$maxHp"
                            if (clampedHp <= 0 && slotInfo.slotIndex == 0) {
                                faintedSlot0Key = slot.slotKey
                            }
                        }
                    }

                    if (faintedSlot0Key != null) {
                        playerActiveKey = faintedSlot0Key
                    } else if (playerActiveKey == null && slot0Key != null) {
                        playerActiveKey = slot0Key
                    }

                    if (detectedIds.size == 3 && !isPlayerSelectionManuallyLocked) {
                        if (detectedIds.toSet() != confirmedPlayerSelectionIds.toSet()) {
                            val labels = detectedIds.mapNotNull { pokemonById[it]?.let { p -> formatPokemonDisplayName(p.pokemonName) } }
                            syncConfirmedSelectionToOverlay(detectedIds, "選出同期(交代画面): ${labels.joinToString(" / ")}")
                        }
                    }

                    val activeIsFainted = faintedSlot0Key != null ||
                        (playerActiveKey?.let { playerSlots[it]?.hpPercent == 0 } == true)
                    val isFreeSwitch = activeIsFainted || pendingPlayerPivotSwitch

                    if (OverlayStateHolder.state.value.mode != OverlayDisplayMode.IN_BATTLE && opponentActiveKey != null) {
                        OverlayStateHolder.setMode(OverlayDisplayMode.IN_BATTLE)
                    }
                    refreshOverlayRecommendations(
                        forceRecompute = false,
                        switchScreenMode = true,
                        isFreeSwitchIn = isFreeSwitch,
                        isDeadSwap = activeIsFainted,
                    )
                }
            }
}
    }

    private fun refreshSelectionPlans(forceRecompute: Boolean = false) {
        if (!isCatalogLoaded) return
        val selectedPartyId = OverlayStateHolder.state.value.selectedPartyId
        val playerRoster = buildSelectedPlayerRoster(selectedPartyId)
        if (playerRoster.isEmpty()) return

        val rosterSig = playerRoster.joinToString(",") {
            "${it.participant.pokemon.pokemonId}:${it.participant.itemName.orEmpty()}:${it.moves.size}"
        }
        val signature = "${selectedPartyId ?: -1}|$rosterSig|${selectionOpponentIds.joinToString(",")}"
        if (!forceRecompute && signature == lastSelectionSignature) return
        lastSelectionSignature = signature

        val opponentEntities = selectionOpponentIds.mapNotNull { pid -> pokemonById[pid] }
        val opponentRoster = opponentEntities.map { buildBattlePokemonFromMaster(it) }
        val opponentPriors = opponentEntities.map { entity ->
            metaPriorRegistry.find(entity.pokemonId, entity.pokemonName)
        }

        selectionJob?.cancel()
        val expectedSig = signature
        selectionJob = aiScope.launch {
            val evaluator = TeamSelectionEvaluator(createTurnResolver())
            val plans = evaluator.evaluateSelectionPlans(
                playerRoster = playerRoster,
                opponentRoster = opponentRoster,
                opponentPriors = opponentPriors,
                timeoutMs = TeamSelectionEvaluator.DEFAULT_TIMEOUT_MS,
            )
            if (isActive && expectedSig == lastSelectionSignature && plans.isNotEmpty()) {
                OverlayStateHolder.updateSelectionPlans(plans)
                OverlayStateHolder.setStatusNote("選出プランを更新しました（${plans.size}件）")
            }
        }
    }

    private fun getSelectedPartyUserEntities(selectedPartyId: Long?): List<UserPokemonEntity> {
        val party = selectedPartyId?.let { partyById[it] }
        return if (party != null) {
            party.slotIds().mapNotNull { id -> id?.let { userPokemonById[it] } }
        } else {
            userPokemonCatalog.take(6)
        }
    }

    private fun buildSelectedPlayerRoster(selectedPartyId: Long?): List<BattlePokemonState> {
        return getSelectedPartyUserEntities(selectedPartyId)
            .mapNotNull { buildBattlePokemonFromUserEntity(it, isRevealedInMatch = true) }
    }

    private fun buildBattlePokemonFromUserEntity(
        userEntity: UserPokemonEntity,
        isRevealedInMatch: Boolean = true,
    ): BattlePokemonState? {
        val rawPokemon = pokemonById[userEntity.pokemonId] ?: return null
        val pokemon = MegaStoneHelper.findBaseFormEntity(rawPokemon, pokemonCatalog)
        val itemName = userEntity.itemId?.let { itemById[it]?.itemName }
        val abilityName = (userEntity.abilityId ?: pokemon.ability1Id)?.let { abilityById[it]?.abilityName }

        val participant = BattleParticipant(
            pokemon = pokemon,
            level = userEntity.level,
            iv = StatSet.MAX_IV,
            ev = StatSet.normalizePoints(userEntity.toEvStatSet()),
            nature = MasterDataMapper.toNatureModifier(natureById[userEntity.natureId]),
            itemName = itemName,
            abilityName = abilityName,
        )
        val registeredMoves = userEntity.moveIds().mapNotNull { it?.let(moveById::get) }
        val moves = if (registeredMoves.isNotEmpty()) registeredMoves else pickDefaultMovesForPokemon(pokemon)
        return BattlePokemonState(
            displayName = pokemon.pokemonName,
            participant = participant,
            currentHp = participant.actualStats.hp.coerceAtLeast(1),
            moves = moves,
            isRevealedInMatch = isRevealedInMatch,
        )
    }

    private fun buildBattlePokemonFromMaster(
        rawPokemon: PokemonEntity,
        isRevealedInMatch: Boolean = true,
        presenceProbability: Double = 1.0,
    ): BattlePokemonState {
        val pokemon = MegaStoneHelper.findBaseFormEntity(rawPokemon, pokemonCatalog)
        val prior = metaPriorRegistry.find(pokemon.pokemonId, pokemon.pokemonName)
        val belief = PokemonStatBelief.initial(pokemon)
        val (ev, nature) = belief.toEstimatedEvAndNature(prior?.spreads?.firstOrNull())

        val itemName = prior?.topItems?.firstOrNull()
        val abilityName = prior?.topAbilities?.firstOrNull()
            ?: pokemon.ability1Id?.let { abilityById[it]?.abilityName }

        val participant = BattleParticipant(
            pokemon = pokemon,
            level = 50,
            iv = StatSet.MAX_IV,
            ev = ev,
            nature = nature,
            itemName = itemName,
            abilityName = abilityName,
        )
        val priorMoves = prior?.topMoves?.mapNotNull { moveByName[it] }.orEmpty()
        val moves = if (priorMoves.isNotEmpty()) {
            (priorMoves + pickDefaultMovesForPokemon(pokemon)).distinctBy { it.moveId }.take(4)
        } else {
            pickDefaultMovesForPokemon(pokemon)
        }
        return BattlePokemonState(
            displayName = pokemon.pokemonName,
            participant = participant,
            currentHp = participant.actualStats.hp.coerceAtLeast(1),
            moves = moves,
            isRevealedInMatch = isRevealedInMatch,
            presenceProbability = presenceProbability,
        )
    }

    private fun handleCommandScreenEvents(events: List<BattleOcrEvent>) {
        events.forEach { ev ->
            when (ev) {
                is BattleOcrEvent.PlayerHudUpdated -> {
                    val name = ev.pokemonName
                    if (!name.isNullOrBlank()) {
                        val slot = getOrCreateSlot(isPlayer = true, rawName = name)
                        if (playerActiveKey != null && playerActiveKey != slot.slotKey) {
                            onActivePokemonChangedByHud(isPlayer = true, prevKey = playerActiveKey!!, newSlot = slot)
                        }
                        playerActiveKey = slot.slotKey
                        if (ev.currentHp != null && ev.maxHp != null && ev.maxHp > 0) {
                            slot.currentHpExact = ev.currentHp
                            slot.maxHpExact = ev.maxHp
                            slot.hpPercent = ((ev.currentHp * 100.0) / ev.maxHp).toInt().coerceIn(0, 100)
                            slot.hpText = "${ev.currentHp}/${ev.maxHp}"
                        }
                        handleHudMegaVote(isPlayer = true, slot = slot, detectedMegaId = ev.detectedMegaPokemonId)
                    }
                }
                is BattleOcrEvent.OpponentHudUpdated -> {
                    val name = ev.pokemonName
                    if (!name.isNullOrBlank()) {
                        val slot = getOrCreateSlot(isPlayer = false, rawName = name)
                        if (opponentActiveKey != null && opponentActiveKey != slot.slotKey) {
                            val prevOppKey = opponentActiveKey!!
                            val prevOppSlot = opponentSlots[prevOppKey]
                            lastOpponentDepartedWithoutSwitchKey = if (!opponentSwitchedOutThisTurn && prevOppSlot != null && prevOppSlot.hpPercent > 0) {
                                prevOppKey
                            } else {
                                null
                            }
                            onActivePokemonChangedByHud(isPlayer = false, prevKey = prevOppKey, newSlot = slot)
                        }
                        opponentActiveKey = slot.slotKey
                        if (ev.hpPercent != null) {
                            slot.hpPercent = ev.hpPercent.coerceIn(0, 100)
                            slot.hpText = "${slot.hpPercent}%"
                        }
                        checkOpponentDisambiguationIfNeeded(slot.slotKey, slot)
                        handleHudMegaVote(isPlayer = false, slot = slot, detectedMegaId = ev.detectedMegaPokemonId)
                    }
                    // 残数ボールが連続3フレームで減少していれば、たおれたログ抜けを補完（0読み誤爆防止のため1..2のみ）
                    val balls = ev.aliveBallsCount
                    if (balls != null && balls in 1..2) {
                        val prevVote = opponentAliveBallsVote
                        val nextCount = if (prevVote?.first == balls) prevVote.second + 1 else 1
                        opponentAliveBallsVote = balls to nextCount
                        val knownFainted = opponentSlots.values.count { it.hpPercent <= 0 }
                        val trackedAlive = (3 - knownFainted).coerceIn(0, 3)
                        if (nextCount >= 3 && balls < trackedAlive) {
                            val depSlot = lastOpponentDepartedWithoutSwitchKey?.let { opponentSlots[it] }
                            if (depSlot != null && depSlot.slotKey != opponentActiveKey && depSlot.hpPercent > 0) {
                                markSlotFainted(depSlot, isPlayer = false)
                                appendTurnLog("相手: ${depSlot.displayName}はたおれた(残数ボール補正)")
                                lastOpponentDepartedWithoutSwitchKey = null
                                lastComputedSignature = ""
                            }
                        }
                    } else if (balls == 3) {
                        opponentAliveBallsVote = 3 to 1
                    }
                }
                else -> Unit
            }
        }

        if (!hasSeenCommandScreen) {
            hasSeenCommandScreen = true
            turnNumber = 1
            val pDisp = playerActiveKey?.let { playerSlots[it]?.displayName } ?: "?"
            val oDisp = opponentActiveKey?.let { opponentSlots[it]?.displayName } ?: "?"
            recordPoint(TimelinePhaseType.TURN_ZERO, 0, estimateCurrentWinRate(), listOf("初手対面: $pDisp vs $oDisp"))
            snapshotTurnStartHps()
        } else if (awaitingNewTurnCommand) {
            applyTurnEndDamageEstimation()
            val finishedTurn = turnNumber.coerceAtLeast(1)
            val logsSnapshot = currentTurnLogs.toList().ifEmpty { listOf("ターン${finishedTurn}終了") }
            recordPoint(TimelinePhaseType.TURN_END, finishedTurn, estimateCurrentWinRate(), logsSnapshot)
            currentTurnLogs.clear()
            playerSwitchFromId = null; opponentSwitchFromId = null
            playerLastActionText = ""; opponentLastActionText = ""; opponentSwitchedOutThisTurn = false
            turnNumber = finishedTurn + 1
            awaitingNewTurnCommand = false
            advanceTrackedFieldTurns()
            snapshotTurnStartHps()
        } else {
            if (turnStartPlayerHpExact == null) {
                turnStartPlayerKey = playerActiveKey
                turnStartPlayerHpExact = playerActiveKey?.let { playerSlots[it]?.currentHpExact }
            }
            if (turnStartOpponentHpPercent == null) {
                turnStartOpponentKey = opponentActiveKey
                turnStartOpponentHpPercent = opponentActiveKey?.let { opponentSlots[it]?.hpPercent }
            }
        }

        val currentMode = OverlayStateHolder.state.value.mode
        if (currentMode != OverlayDisplayMode.DISAMBIGUATION && currentMode != OverlayDisplayMode.DISCONNECT_CONFIRM) {
            OverlayStateHolder.setMode(OverlayDisplayMode.IN_BATTLE)
        }
        refreshOverlayRecommendations()
    }

    private fun onActivePokemonChangedByHud(isPlayer: Boolean, prevKey: String, newSlot: MutableTrackedSlot) {
        val prevSlot = if (isPlayer) playerSlots[prevKey] else opponentSlots[prevKey]
        prevSlot?.resetRanks()
        prevSlot?.resetVolatileOnSwitchOut()
        newSlot.turnsOnField = 0
        if (!isPlayer) opponentActiveKey?.let { opponentSlots[it] }?.let { it.hpBeforeSwitchOut = it.hpPercent }
        newSlot.pendingHazardCheckOnEntry = !isPlayer && opponentHasStealthRock
        newSlot.usedMovesSinceSwitchIn.clear()
        newSlot.choiceLockedMoveName = null
        newSlot.isAegislashBladeForm = false
        applyPendingBatonPassIfAny(isPlayer, newSlot)
    }

    private fun handleBattleAnimationEvents(events: List<BattleOcrEvent>) {
        if (!hasSeenCommandScreen) {
            hasSeenCommandScreen = true
            turnNumber = 1
        }
        var addedAnyLog = false

        events.forEach { ev ->
            val signature = ev.toString()
            val now = System.currentTimeMillis()
            if (signature == lastLogSignature && now - lastLogTimestampMs < 2200L) return@forEach
            lastLogSignature = signature
            lastLogTimestampMs = now

            when (ev) {
                is BattleOcrEvent.MoveUsed -> {
                    var slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    val moveEntity = moveByName[ev.moveName] ?: findMoveByFuzzyName(ev.moveName, moveCatalog)
                    val canonicalUsedMove = moveEntity?.moveName ?: ev.moveName
                    if (!ev.isPlayer && moveEntity != null) {
                        val zoroPreview = findOpponentZoroarkEntityInPreview()
                        if (zoroPreview != null &&
                            isMoveImpossibleForSpeciesButZoroarkCanLearn(slot.pokemonId, moveEntity.moveId, zoroPreview.pokemonId)
                        ) {
                            handleOpponentIllusionBroken(
                                disguisedKey = slot.slotKey,
                                preferredZoroarkId = zoroPreview.pokemonId,
                                reason = "習得不可技「$canonicalUsedMove」",
                            )?.let { slot = it }
                        }
                    }
                    slot.revealedMoves.add(canonicalUsedMove)
                    slot.usedMovesSinceSwitchIn.add(canonicalUsedMove)
                    slot.lastMoveName = canonicalUsedMove

                    applySpeciesFormRulesOnMove(slot, ev.isPlayer, moveEntity, ev.moveName)

                    val isStatusMove = moveEntity != null &&
                            ((moveEntity.power ?: 0) <= 0 || moveEntity.category.contains("変化"))
                    if (isStatusMove) {
                        slot.hasUsedStatusMove = true; slot.ruledOutItems.add("とつげきチョッキ")
                        if (slot.suspectedItem.orEmpty().contains("チョッキ")) slot.suspectedItem = null
                    }

                    if (slot.usedMovesSinceSwitchIn.size >= 2) {
                        slot.choiceLockedMoveName = null
                        if (isChoiceItemName(slot.suspectedItem)) slot.suspectedItem = null
                        slot.ruledOutItems.addAll(listOf("こだわりハチマキ", "こだわりメガネ", "こだわりスカーフ"))
                    } else if (!slot.itemConsumed && isChoiceItemName(resolveTrackedItemName(slot, ev.isPlayer))) {
                        val canonical = resolveCanonicalMoveName(ev.moveName, slot, ev.isPlayer)
                        slot.choiceLockedMoveName = canonical
                        slot.lastMoveName = canonical
                        if (canonical != ev.moveName) {
                            slot.revealedMoves.remove(ev.moveName)
                            slot.revealedMoves.add(canonical)
                        }
                    }

                    if (ev.isPlayer) {
                        playerActiveKey = slot.slotKey
                        playerLastActionText = ev.moveName
                    } else {
                        opponentActiveKey = slot.slotKey
                        opponentLastActionText = ev.moveName
                        checkOpponentDisambiguationIfNeeded(slot.slotKey, slot)
                        if (moveEntity != null) {
                            slot.statBelief = ensureOpponentBelief(slot)?.let { b ->
                                b.copy(revealedMoveIds = b.revealedMoveIds + moveEntity.moveId)
                            }
                        }
                    }

                    turnMoveRecords.add(TurnMoveRecord(ev.isPlayer, slot.slotKey, moveEntity))
                    tryUpdateSpeedBeliefFromTurnOrder()
                    applyMoveSideEffectsFromLog(ev.isPlayer, slot, ev.moveName)
                    lastComputedSignature = ""

                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("$side: ${slot.displayName}の${ev.moveName}")
                    addedAnyLog = true
                
                    if (ev.isPlayer && canonicalUsedMove in PIVOT_MOVES) {
                        pendingPlayerPivotSwitch = true
                        lastComputedSignature = ""
                        refreshOverlayRecommendations(forceRecompute = true, switchScreenMode = true, isFreeSwitchIn = true, isDeadSwap = false)
                    }
                }

                is BattleOcrEvent.SwitchedOut -> {
                    turnHadSwitchOrHeal = true
                    val prevSlot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    prevSlot.resetRanks()
                    prevSlot.resetVolatileOnSwitchOut()
                    if (ev.isPlayer) {
                        playerSwitchFromId = prevSlot.pokemonId; playerLastActionText = "交代"
                    } else {
                        opponentSwitchFromId = prevSlot.pokemonId; opponentLastActionText = "交代"; opponentSwitchedOutThisTurn = true; lastOpponentDepartedWithoutSwitchKey = null
                    }
                    lastComputedSignature = ""
                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("$side:${prevSlot.displayName}を引っ込めた")
                    addedAnyLog = true
                }

                is BattleOcrEvent.SentOut -> {
                    turnHadSwitchOrHeal = true
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    slot.turnsOnField = 0
                    slot.protectConsecutiveCount = 0
                    slot.usedProtectThisTurn = false
                    if (!ev.isPlayer) opponentActiveKey?.let { opponentSlots[it] }?.let { it.hpBeforeSwitchOut = it.hpPercent }
                    slot.pendingHazardCheckOnEntry = !ev.isPlayer && opponentHasStealthRock
                    slot.usedMovesSinceSwitchIn.clear()
                    slot.choiceLockedMoveName = null
                    slot.isAegislashBladeForm = false
                    applyPendingBatonPassIfAny(ev.isPlayer, slot)
                    if (ev.isPlayer) {
                        playerActiveKey = slot.slotKey
                    } else {
                        val prevOppKey = opponentActiveKey
                        if (prevOppKey != null && prevOppKey != slot.slotKey) {
                            val prevOppSlot = opponentSlots[prevOppKey]
                            lastOpponentDepartedWithoutSwitchKey = if (!opponentSwitchedOutThisTurn && prevOppSlot != null && prevOppSlot.hpPercent > 0) {
                                prevOppKey
                            } else {
                                null
                            }
                        }
                        opponentActiveKey = slot.slotKey
                        checkOpponentDisambiguationIfNeeded(slot.slotKey, slot)
                    }
                    lastComputedSignature = ""
                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("$side:${slot.displayName}を繰り出した")
                    addedAnyLog = true
                }

                is BattleOcrEvent.MegaEvolved -> {
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    val activated = activateSlotMegaEvolution(slot, ev.isPlayer, ev.megaStoneName)
                    if (activated) {
                        lastComputedSignature = ""
                        val side = if (ev.isPlayer) "自分" else "相手"
                        val formTag = slot.megaDisplayName ?: "メガシンカ"
                        appendTurnLog("【$formTag】$side: ${slot.displayName} (${ev.megaStoneName})")
                        addedAnyLog = true
                    }
                }

                is BattleOcrEvent.AbilityOrItemTriggered -> {
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    if (isLikelyItemName(ev.effectName)) {
                        slot.revealedItem = ev.effectName
                        slot.suspectedItem = null
                        if (isConsumableItemName(ev.effectName)) {
                            slot.itemConsumed = true
                            slot.choiceLockedMoveName = null
                        } else if (isChoiceItemName(ev.effectName) && slot.usedMovesSinceSwitchIn.size == 1) {
                            slot.choiceLockedMoveName = slot.lastMoveName
                        }
                        if (ev.effectName.contains("ゴツゴツ")) {
                            if (ev.isPlayer) turnOpponentHitRockyHelmet = true else turnPlayerHitRockyHelmet = true
                        }
                        if (ev.effectName.contains("のみ")) turnHadSwitchOrHeal = true
                    } else {
                        slot.revealedAbility = ev.effectName
                        if (ev.effectName.contains("ひでり") && !slot.isMegaEvolved && slot.displayName.contains("リザードン")) {
                            val charY = pokemonCatalog.firstOrNull {
                                it.pokemonName.contains("リザードン") && it.pokemonName.contains("Y")
                            }
                            if (charY != null && findAlreadyMegaEvolvedSlot(ev.isPlayer, slot.slotKey) == null) {
                                applyMegaEntityToSlot(slot, ev.isPlayer, charY, slot.revealedItem)
                            }
                        }
                        applySpeciesFormRulesOnAbility(slot, ev.isPlayer, ev.effectName)
                        applyAbilityTriggerSideEffects(ev.isPlayer, ev.effectName)
                    }
                    lastComputedSignature = ""

                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("【発動】$side: ${slot.displayName}の${ev.effectName}")
                    addedAnyLog = true
                }

                is BattleOcrEvent.Fainted -> {
                    val slot = if (ev.pokemonName.isNotBlank()) {
                        getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    } else {
                        if (ev.isPlayer) playerActiveKey?.let { playerSlots[it] } else opponentActiveKey?.let { opponentSlots[it] }
                    }
                    if (slot != null) {
                        markSlotFainted(slot, ev.isPlayer)
                        if (!ev.isPlayer && slot.slotKey == lastOpponentDepartedWithoutSwitchKey) {
                            lastOpponentDepartedWithoutSwitchKey = null
                        }
                        val side = if (ev.isPlayer) "自分" else "相手"
                        if (ev.isPlayer) {
                            playerLastActionText = "ひんし"
                        } else {
                            opponentLastActionText = "ひんし"
                        }
                        appendTurnLog("$side: ${slot.displayName}はたおれた")
                        lastComputedSignature = ""
                        addedAnyLog = true
                    }
                }

                is BattleOcrEvent.GenericBattleLog -> {
                    if (ev.text.contains("急所")) turnHadCriticalHit = true
                    val isConstantTurnEndHeal = ev.text.contains("たべのこし") ||
                            ev.text.contains("くろいヘドロ") ||
                            ev.text.contains("グラスフィールド")
                    if (ev.text.contains("回復") && !isConstantTurnEndHeal) turnHadSwitchOrHeal = true
                    if (applyGenericLogToEngineState(ev.text)) lastComputedSignature = ""
                    appendTurnLog(ev.text)
                    addedAnyLog = true
                }

                else -> Unit
            }
        }

        if (addedAnyLog) syncBattleIntelToOverlay()

        if (addedAnyLog && !awaitingNewTurnCommand) {
            awaitingNewTurnCommand = true
            recordPoint(
                TimelinePhaseType.TURN_ACTION,
                turnNumber.coerceAtLeast(1),
                estimateCurrentWinRate(),
                currentTurnLogs.toList(),
            )
        }
    }

    private fun resolveTrackedItemName(slot: MutableTrackedSlot, isPlayer: Boolean): String? {
        if (slot.itemConsumed) return null
        slot.revealedItem?.let { return it }
        slot.suspectedItem?.let { return it }
        if (isPlayer) {
            val userEntity = findUserPokemonByName(slot.displayName, slot.pokemonId)
            return userEntity?.itemId?.let { itemById[it]?.itemName }
        }
        return null
    }

    private fun applyPendingBatonPassIfAny(isPlayer: Boolean, incoming: MutableTrackedSlot) {
        val payload = if (isPlayer) {
            playerPendingBatonPass.also { playerPendingBatonPass = null }
        } else {
            opponentPendingBatonPass.also { opponentPendingBatonPass = null }
        } ?: return

        incoming.attackRank = payload.attackRank
        incoming.defenseRank = payload.defenseRank
        incoming.spAttackRank = payload.spAttackRank
        incoming.spDefenseRank = payload.spDefenseRank
        incoming.speedRank = payload.speedRank
        incoming.hasSubstitute = payload.hasSubstitute
    }

    private fun snapshotTurnStartHps() {
        turnStartPlayerKey = playerActiveKey
        turnStartPlayerHpExact = playerActiveKey?.let { playerSlots[it]?.currentHpExact }
        turnStartOpponentKey = opponentActiveKey
        turnStartOpponentHpPercent = opponentActiveKey?.let { opponentSlots[it]?.hpPercent }
        turnHadSwitchOrHeal = false; turnHadCriticalHit = false; turnOrderUpdatedThisTurn = false
        turnPlayerHitRockyHelmet = false; turnOpponentHitRockyHelmet = false
        turnMoveRecords.clear()
    }

    private fun resolveSlotActiveEntity(slot: MutableTrackedSlot): PokemonEntity? {
        val base = slot.pokemonId?.let { pokemonById[it] }
            ?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
            ?: return null
        if (slot.isMegaEvolved) {
            slot.megaPokemonId?.let { pokemonById[it] }?.let { return it }
            return slot.megaForm?.applyTo(base) ?: base
        }
        // ギルガルドのブレード／シールド切替
        if (MegaStoneHelper.extractBaseSpeciesName(base.pokemonName) == "ギルガルド") {
            val keyword = if (slot.isAegislashBladeForm) "ブレード" else "シールド"
            pokemonCatalog.firstOrNull {
                MegaStoneHelper.extractBaseSpeciesName(it.pokemonName) == "ギルガルド" &&
                        it.pokemonName.contains(keyword)
            }?.let { return it }
        }
        return base
    }

    private fun ensureOpponentBelief(slot: MutableTrackedSlot): PokemonStatBelief? {
        slot.statBelief?.let { return it }
        val active = resolveSlotActiveEntity(slot) ?: return null
        return PokemonStatBelief.initial(active).also { slot.statBelief = it }
    }

    private fun tryUpdateSpeedBeliefFromTurnOrder() {
        if (turnOrderUpdatedThisTurn || trickRoomTurnsRemaining > 0) return
        val firstPlayer = turnMoveRecords.firstOrNull { it.isPlayer } ?: return
        val firstOpp = turnMoveRecords.firstOrNull { !it.isPlayer } ?: return
        val pMove = firstPlayer.move ?: return
        val oMove = firstOpp.move ?: return
        if (pMove.priority != oMove.priority) return

        val pSlot = playerSlots[firstPlayer.slotKey] ?: return
        val oSlot = opponentSlots[firstOpp.slotKey] ?: return
        val belief = ensureOpponentBelief(oSlot) ?: return

        val pBuilt = buildBattlePokemonFromSlot(pSlot, isPlayer = true) ?: return
        val fieldState = currentFieldState()
        val pTeamTmp = TeamState(team = listOf(pBuilt), tailwindTurns = playerTailwindTurns)
        val playerEffSpeed = pBuilt.computeEffectiveSpeed(fieldState, pTeamTmp)

        val playerIdx = turnMoveRecords.indexOf(firstPlayer)
        val oppIdx = turnMoveRecords.indexOf(firstOpp)
        val opponentMovedFirst = oppIdx < playerIdx
        turnOrderUpdatedThisTurn = true

        val oppAbility = oSlot.revealedAbility.orEmpty()
        var oppExtraMult = 1.0
        if (opponentTailwindTurns > 0) oppExtraMult *= 2.0
        if ((oppAbility == "すいすい" && currentWeather == BattleWeather.RAIN) ||
            (oppAbility == "ようりょくそ" && currentWeather == BattleWeather.SUN) ||
            (oppAbility == "すなかき" && currentWeather == BattleWeather.SANDSTORM) ||
            (oppAbility == "ゆきかき" && currentWeather == BattleWeather.SNOW)
        ) oppExtraMult *= 2.0
        if (oSlot.statusCondition == "まひ" && oppAbility != "はやあし") oppExtraMult *= 0.5
        if (!oSlot.itemConsumed && (oSlot.revealedItem ?: oSlot.suspectedItem).orEmpty().contains("スカーフ")) {
            oppExtraMult *= 1.5
        }

        val rankMult = DamageCalculator.getRankMultiplier(oSlot.speedRank).coerceAtLeast(0.01)
        val inferredRawMin = ceil(playerEffSpeed / (rankMult * oppExtraMult)).toInt()

        // こだわりスカーフの下限割れ否定（同優先度・非トリックルーム下で後攻した場合）
        if (
            !opponentMovedFirst &&
            oSlot.revealedItem == null &&
            !oSlot.itemConsumed &&
            !oSlot.isMegaEvolved &&
            (firstPlayer.move?.priority ?: 0) == (firstOpp.move?.priority ?: 0) && trickRoomTurnsRemaining <= 0
        ) {
            val oBaseMaster = oSlot.pokemonId?.let { pokemonById[it] }
            if (oBaseMaster != null) {
                val oppHadScarfMult = (oSlot.revealedItem ?: oSlot.suspectedItem).orEmpty().contains("スカーフ")
                val baseOppExtraMult = if (oppHadScarfMult) oppExtraMult / 1.5 else oppExtraMult
                val minSpeRaw = StatCalculator.calculateActualStats(
                    base = StatSet(
                        oBaseMaster.baseHp,
                        oBaseMaster.baseAtk,
                        oBaseMaster.baseDef,
                        oBaseMaster.baseSpa,
                        oBaseMaster.baseSpd,
                        oBaseMaster.baseSpe,
                    ),
                    iv = StatSet.MAX_IV,
                    ev = StatSet(0, 0, 0, 0, 0, 0),
                    nature = NatureModifier(up = null, down = StatType.SPEED),
                    level = belief.level,
                ).speed
                val scarfMinEffSpeed = (((minSpeRaw * rankMult).toInt()) * baseOppExtraMult * 1.5).toInt()
                if (scarfMinEffSpeed > playerEffSpeed + 2) {
                    ruleOutOpponentItem(oSlot, "こだわりスカーフ")
                    lastComputedSignature = ""
                }
            }
        }

        if (opponentMovedFirst &&
            inferredRawMin > belief.maxSpeedStat &&
            oSlot.revealedItem == null &&
            !oSlot.itemConsumed &&
            !oSlot.isMegaEvolved &&
            oSlot.usedMovesSinceSwitchIn.size <= 1
        ) {
            if ("こだわりスカーフ" !in oSlot.ruledOutItems) {
                oSlot.suspectedItem = "こだわりスカーフ"
                oSlot.choiceLockedMoveName = oSlot.lastMoveName
            }
            val scarfAdjustedSpeed = (playerEffSpeed / 1.5).roundToInt().coerceAtLeast(1)
            val estimator = StatEstimator(createTypeLookup())
            oSlot.statBelief = estimator.updateFromTurnOrder(belief, scarfAdjustedSpeed, oSlot.speedRank, true)
            OverlayStateHolder.setStatusNote("型推定: ${oSlot.displayName} はスカーフ濃厚（${oSlot.statBelief?.speedRangeText.orEmpty()}）")
            lastComputedSignature = ""
            return
        }

        val adjustedPlayerSpeed = (playerEffSpeed / oppExtraMult).roundToInt().coerceAtLeast(1)
        val estimator = StatEstimator(createTypeLookup())
        val updated = estimator.updateFromTurnOrder(belief, adjustedPlayerSpeed, oSlot.speedRank, opponentMovedFirst)
        oSlot.statBelief = updated
        OverlayStateHolder.setStatusNote("S推定更新: ${oSlot.displayName} ${updated.speedRangeText}")
        lastComputedSignature = ""
    }

    private fun applyTurnEndDamageEstimation() {
        if (turnHadSwitchOrHeal || turnHadCriticalHit) return
        val pKey = turnStartPlayerKey ?: return
        val oKey = turnStartOpponentKey ?: return
        if (pKey != playerActiveKey || oKey != opponentActiveKey) return

        val pSlot = playerSlots[pKey] ?: return
        val oSlot = opponentSlots[oKey] ?: return
        var belief = ensureOpponentBelief(oSlot) ?: return

        val pBuilt = buildBattlePokemonFromSlot(pSlot, isPlayer = true) ?: return
        var oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: return
        val fieldState = currentFieldState()
        val pTeamState = TeamState(listOf(pBuilt), hasStealthRock = playerHasStealthRock, reflectTurns = playerReflectTurns, lightScreenTurns = playerLightScreenTurns, auroraVeilTurns = playerAuroraVeilTurns, tailwindTurns = playerTailwindTurns)
        val oTeamState = TeamState(listOf(oBuilt), hasStealthRock = opponentHasStealthRock, reflectTurns = opponentReflectTurns, lightScreenTurns = opponentLightScreenTurns, auroraVeilTurns = opponentAuroraVeilTurns, tailwindTurns = opponentTailwindTurns)

        val estimator = StatEstimator(createTypeLookup())
        var updatedAny = false

        val oppAttackMove = turnMoveRecords.lastOrNull { !it.isPlayer && (it.move?.power ?: 0) > 0 && !it.move!!.category.contains("変化") }?.move
        val playerAttackMove = turnMoveRecords.lastOrNull { it.isPlayer && (it.move?.power ?: 0) > 0 && !it.move!!.category.contains("変化") }?.move

        val startPHp = turnStartPlayerHpExact
        val endPHp = pSlot.currentHpExact
        val startOPct = turnStartOpponentHpPercent
        val endOPct = oSlot.hpPercent

        val oBuiltNoItemRef = oBuilt.copy(participant = oBuilt.participant.copy(itemName = null))
        if (oSlot.revealedItem == null && !oSlot.itemConsumed && !oSlot.isMegaEvolved) {
            // 1. あつぞこブーツ（設置技がある状態で登場時にHP低下していたら除外）
            if (oSlot.pendingHazardCheckOnEntry) {
                if (playerAttackMove == null && !turnHadSwitchOrHeal && oSlot.hpPercent < oSlot.hpBeforeSwitchOut && oSlot.revealedAbility != "マジックガード") {
                    if (ruleOutOpponentItem(oSlot, "あつぞこブーツ")) updatedAny = true
                }
                oSlot.pendingHazardCheckOnEntry = false
            }

            // 2. ふうせん / ブーストエナジー（1ターン経過しても未発動なら除外；後で発動ログが出たら自動復旧）
            if (turnMoveRecords.isNotEmpty() || (startOPct != null && endOPct < startOPct)) {
                if (ruleOutOpponentItem(oSlot, "ふうせん")) updatedAny = true
            }
            if (turnMoveRecords.isNotEmpty()) {
                if (ruleOutOpponentItem(oSlot, "ブーストエナジー")) updatedAny = true
            }

            // 3. ラムのみ（状態異常がターン終了時も残っており、きんちょうかん下でなければ除外）
            if (
                !oSlot.statusCondition.isNullOrBlank() &&
                oSlot.statusCondition != "ひんし" &&
                pBuilt.participant.abilityName != "きんちょうかん"
            ) {
                if (ruleOutOpponentItem(oSlot, "ラムのみ")) updatedAny = true
            }

            // 4. たべのこし / くろいヘドロ（HP減少・非攻撃被弾・非グラスフィールド接地で未回復なら除外）
            if (
                playerAttackMove == null &&
                startOPct != null &&
                startOPct < 100 &&
                endOPct <= startOPct &&
                !turnHadSwitchOrHeal &&
                !(fieldState.terrain == BattleTerrain.GRASSY && oBuilt.isGrounded)
            ) {
                if (ruleOutOpponentItem(oSlot, "たべのこし")) updatedAny = true
                if (ruleOutOpponentItem(oSlot, "くろいヘドロ")) updatedAny = true
            }

            // 5. オボンのみ（50%以下で未回復・非きんちょうかんなら除外）
            if (
                endOPct in 1..50 &&
                !turnHadSwitchOrHeal &&
                pBuilt.participant.abilityName != "きんちょうかん"
            ) {
                if (ruleOutOpponentItem(oSlot, "オボンのみ")) updatedAny = true
            }

            // 6. ゴツゴツメット（接触技で実ダメージを与えたのに反撃なしなら除外）
            if (
                playerAttackMove != null &&
                playerAttackMove.isContact &&
                !turnPlayerHitRockyHelmet &&
                !oSlot.hasSubstitute &&
                !turnHadSwitchOrHeal &&
                !isDrainMoveName(playerAttackMove.moveName) &&
                startOPct != null &&
                endOPct < startOPct &&
                startPHp != null &&
                endPHp != null
            ) {
                val pAbility = pBuilt.participant.abilityName.orEmpty()
                val pItem = pBuilt.participant.itemName.orEmpty()
                val canTakeHelmet = pAbility != "マジックガード" &&
                    !pItem.contains("ぼうごパッド") &&
                    !(pItem.contains("パンチグローブ") && playerAttackMove.detailTags.orEmpty().contains("パンチ"))
                if (canTakeHelmet) {
                    val expectedHelmetDmg = (pBuilt.maxHp / 6).coerceAtLeast(1)
                    val pConstNoHelmet = estimator.estimateKnownConstantNetDamage(
                        pBuilt, fieldState, pSlot.toxicCounter, pSlot.isSeeded, true, false,
                    )
                    val playerLossNet = (startPHp - endPHp) - pConstNoHelmet
                    if (oppAttackMove == null) {
                        if (playerLossNet < expectedHelmetDmg - 1) {
                            if (ruleOutOpponentItem(oSlot, "ゴツゴツメット")) updatedAny = true
                        }
                    } else if (
                        !turnHadCriticalHit &&
                        !pSlot.hasSubstitute &&
                        !isMultiOrVariablePowerMove(oppAttackMove)
                    ) {
                        val modsOppNoItem = estimator.computeModifiers(
                            oBuiltNoItemRef, pBuilt, oppAttackMove, fieldState, pTeamState, false, false, true,
                        )
                        val minOppDmg = estimator.computeMinOpponentDamage(
                            belief = belief,
                            opponentMove = oppAttackMove,
                            playerDefender = pBuilt.participant,
                            opponentAttackRank = if (oppAttackMove.category.contains("物理")) oSlot.attackRank else oSlot.spAttackRank,
                            isCritical = false,
                            modifiersWithoutAttackerItem = modsOppNoItem,
                            itemMultiplier = 1.0,
                        )
                        if (playerLossNet < minOppDmg + expectedHelmetDmg - 2) {
                            if (ruleOutOpponentItem(oSlot, "ゴツゴツメット")) updatedAny = true
                        }
                    }
                }
            }

            // 7. いのちのたま（ドレイン/回復/GF接地/みがわり/ちからずく・マジックガードを除外し、命中＋反撃込みで精密判定）
            if (
                oppAttackMove != null &&
                !isDrainMoveName(oppAttackMove.moveName) &&
                !turnHadSwitchOrHeal &&
                !(fieldState.terrain == BattleTerrain.GRASSY && oBuilt.isGrounded) &&
                !oSlot.hasSubstitute &&
                !canOpponentIgnoreLifeOrbRecoil(oSlot, oBuilt.participant.pokemon) &&
                startPHp != null &&
                endPHp != null &&
                endPHp < startPHp &&
                startOPct != null &&
                endOPct > 0
            ) {
                val oConstNoOrb = estimator.estimateKnownConstantNetDamage(
                    oBuiltNoItemRef, fieldState, oSlot.toxicCounter, oSlot.isSeeded, false, turnOpponentHitRockyHelmet,
                )
                val oConstPctNoOrb = (oConstNoOrb * 100.0) / oBuilt.maxHp.coerceAtLeast(1)
                val obsDropPct = (startOPct - endOPct).toDouble()
                if (playerAttackMove == null) {
                    if (obsDropPct - oConstPctNoOrb < 6.0) {
                        if (ruleOutOpponentItem(oSlot, "いのちのたま")) updatedAny = true
                    }
                } else if (!turnHadCriticalHit && !isMultiOrVariablePowerMove(playerAttackMove)) {
                    val modsPNoOppDef = estimator.computeModifiers(
                        pBuilt, oBuiltNoItemRef, playerAttackMove, fieldState, oTeamState, false, true, false,
                    )
                    val isPPhys = playerAttackMove.category.contains("物理")
                    val maxBulkMinPct = estimator.computeMaxBulkMinDamagePercent(
                        belief = belief,
                        playerAttacker = pBuilt.participant,
                        playerMove = playerAttackMove,
                        opponentDefenseRank = if (isPPhys) oSlot.defenseRank else oSlot.spDefenseRank,
                        isCritical = false,
                        modifiersWithoutDefenderItem = modsPNoOppDef,
                        assumePossibleAssaultVest = !isPPhys && !oSlot.hasUsedStatusMove && "とつげきチョッキ" !in oSlot.ruledOutItems,
                        assumePossibleResistBerry = !oSlot.itemConsumed,
                    )
                    if (obsDropPct - (oConstPctNoOrb + maxBulkMinPct) < 5.5) {
                        if (ruleOutOpponentItem(oSlot, "いのちのたま")) updatedAny = true
                    }
                }
            }
        }
                if (oSlot.revealedItem == null && !oSlot.itemConsumed && !oSlot.isMegaEvolved) {
            val oBuiltNoItem = oBuilt.copy(participant = oBuilt.participant.copy(itemName = null))
            if (playerAttackMove == null && startOPct != null && startOPct < 100 && endOPct > startOPct &&
                !(fieldState.terrain == BattleTerrain.GRASSY && oBuilt.isGrounded)
            ) {
                val gainPct = endOPct - startOPct
                if (gainPct in 5..8) {
                    val oppTypes = setOfNotNull(oBuilt.participant.pokemon.type1Id, oBuilt.participant.pokemon.type2Id)
                    val prior = metaPriorRegistry.find(oSlot.pokemonId, oBuilt.participant.pokemon.pokemonName)
                    val detectedHealItem = if (TYPE_POISON in oppTypes && prior?.topItems?.any { it.contains("ヘドロ") } == true) "くろいヘドロ" else "たべのこし"
                    oSlot.suspectedItem = detectedHealItem
                    updatedAny = true
                    OverlayStateHolder.setStatusNote("持ち物推定: ${oSlot.displayName} は $detectedHealItem（HP+${gainPct}%）")
                }
            }
            if (oSlot.revealedItem == null && playerAttackMove == null && oppAttackMove != null &&
                oppAttackMove.moveName !in RECOIL_MOVES && startOPct != null && startOPct > endOPct &&
                oBuilt.participant.abilityName != "マジックガード" && oBuilt.participant.abilityName != "ちからずく"
            ) {
                val baseOppConst = estimator.estimateKnownConstantNetDamage(oBuiltNoItem, fieldState, oSlot.toxicCounter, oSlot.isSeeded, false, turnOpponentHitRockyHelmet)
                val baseConstPct = (baseOppConst * 100.0 / oBuilt.maxHp).roundToInt()
                val extraDropPct = (startOPct - endOPct) - baseConstPct
                if (extraDropPct in 9..11) {
                    oSlot.revealedItem = "いのちのたま"; oSlot.suspectedItem = null; oSlot.choiceLockedMoveName = null
                    updatedAny = true
                    OverlayStateHolder.setStatusNote("持ち物特定: ${oSlot.displayName} は いのちのたま（反動-${extraDropPct}%）")
                }
            }
            if (oSlot.revealedItem == null && oppAttackMove == null && playerAttackMove != null &&
                playerAttackMove.category.contains("物理") && playerAttackMove.moveName !in RECOIL_MOVES &&
                startPHp != null && endPHp != null && startPHp > endPHp && pBuilt.participant.abilityName != "マジックガード"
            ) {
                val basePConst = estimator.estimateKnownConstantNetDamage(pBuilt, fieldState, pSlot.toxicCounter, pSlot.isSeeded, true, false)
                val residualPlayerDmg = (startPHp - endPHp) - basePConst
                val expectedHelmetDmg = (pBuilt.maxHp / 6).coerceAtLeast(1)
                if (abs(residualPlayerDmg - expectedHelmetDmg) <= 1) {
                    oSlot.revealedItem = "ゴツゴツメット"; oSlot.suspectedItem = null; oSlot.choiceLockedMoveName = null
                    turnPlayerHitRockyHelmet = true
                    updatedAny = true
                    OverlayStateHolder.setStatusNote("持ち物特定: ${oSlot.displayName} は ゴツゴツメット（反撃-${residualPlayerDmg}）")
                }
            }
        }

        oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: oBuilt

        if (oppAttackMove != null && startPHp != null && endPHp != null && startPHp > endPHp) {
            val pConstNet = estimator.estimateKnownConstantNetDamage(pBuilt, fieldState, pSlot.toxicCounter, pSlot.isSeeded, playerAttackMove != null, turnPlayerHitRockyHelmet)
            val pureDamageTaken = (startPHp - endPHp) - pConstNet
            if (pureDamageTaken > 0) {
                if (resolveTrackedItemName(pSlot, true) == "ふうせん") {
                    pSlot.itemConsumed = true
                    lastComputedSignature = ""
                }
                val isPhysical = oppAttackMove.category.contains("物理")
                val oppAtkRank = if (isPhysical) oSlot.attackRank else oSlot.spAttackRank

                if (oSlot.revealedItem == null && !oSlot.itemConsumed && !oSlot.isMegaEvolved && oSlot.usedMovesSinceSwitchIn.size == 1 && oSlot.hpPercent >= 99) {
            val anotherOppUsedSash = opponentSlots.values.any {
                it !== oSlot && it.revealedItem?.contains("タスキ") == true
            }
            if (anotherOppUsedSash) {
                val prior = metaPriorRegistry.find(oSlot.pokemonId, oBuilt.participant.pokemon.pokemonName)
                val choiceCandidate = prior?.topItems?.firstOrNull { isChoiceItemName(it) }
                    ?: if (oppAttackMove != null && oppAttackMove.category.contains("物理")) "こだわりハチマキ" else "こだわりメガネ"
                val hasSashOrOrbInTop = prior?.topItems?.take(3)?.any {
                    it.contains("タスキ") || it.contains("いのちのたま") || isChoiceItemName(it)
                } == true
                if (hasSashOrOrbInTop && oSlot.suspectedItem == null && choiceCandidate !in oSlot.ruledOutItems) {
                    oSlot.suspectedItem = choiceCandidate
                    oSlot.choiceLockedMoveName = oSlot.lastMoveName
                    oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: oBuilt
                    updatedAny = true
                    OverlayStateHolder.setStatusNote("消去法推定: ${oSlot.displayName} は $choiceCandidate 濃厚（拘束:${oSlot.lastMoveName}）")
                }
            }
        }
                if (oSlot.revealedItem == null && !oSlot.itemConsumed && !oSlot.isMegaEvolved && oSlot.usedMovesSinceSwitchIn.size <= 1) {
                    val modsWithoutOppItem = estimator.computeModifiers(oBuilt, pBuilt, oppAttackMove, fieldState, pTeamState, false, false, true)
                    val inferredOffItem = estimator.inferOffensiveItemFromDamage(belief, oppAttackMove, pBuilt.participant, pureDamageTaken, oppAtkRank, false, modsWithoutOppItem)
                    if (!turnHadCriticalHit && !pSlot.hasSubstitute && !turnHadSwitchOrHeal && !isMultiOrVariablePowerMove(oppAttackMove)) {
                    val excludedChoice = estimator.inferExcludedChoiceOffensiveItemFromDamage(
                        belief = belief,
                        opponentMove = oppAttackMove,
                        playerDefender = pBuilt.participant,
                        observedDamage = pureDamageTaken,
                        opponentAttackRank = oppAtkRank,
                        isCritical = false,
                        modifiersWithoutAttackerItem = modsWithoutOppItem,
                    )
                    if (excludedChoice != null && ruleOutOpponentItem(oSlot, excludedChoice)) {
                        oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: oBuilt
                        updatedAny = true
                    }
                }
                if (inferredOffItem != null && inferredOffItem !in oSlot.ruledOutItems && oSlot.suspectedItem != inferredOffItem) {
                        oSlot.suspectedItem = inferredOffItem
                        if (isChoiceItemName(inferredOffItem)) oSlot.choiceLockedMoveName = oppAttackMove.moveName
                        oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: oBuilt
                        updatedAny = true
                        OverlayStateHolder.setStatusNote("火力推定: ${oSlot.displayName} は $inferredOffItem 濃厚")
                    }
                }

                val hasKnownOrSuspectedOppItem = !oSlot.itemConsumed && (!oSlot.revealedItem.isNullOrBlank() || !oSlot.suspectedItem.isNullOrBlank())
                val mods = estimator.computeModifiers(oBuilt, pBuilt, oppAttackMove, fieldState, pTeamState, false, hasKnownOrSuspectedOppItem, true)
                if (!mods.isImmune) {
                    val nextBelief = estimator.updateFromDamageTaken(belief, oppAttackMove, pBuilt.participant, pureDamageTaken, oppAtkRank, false, mods.otherMultiplier, mods.attackStatMultiplier, mods.defenseStatMultiplier, mods.effectiveMoveTypeId, mods.isBurnedPhysical)
                    if (nextBelief != belief) { belief = nextBelief; updatedAny = true }
                }
            }
        }

        if (playerAttackMove != null && startOPct != null && startOPct > endOPct && endOPct > 0) {
            val oConstNet = estimator.estimateKnownConstantNetDamage(oBuilt, fieldState, oSlot.toxicCounter, oSlot.isSeeded, oppAttackMove != null, turnOpponentHitRockyHelmet)
            val oConstPct = (oConstNet * 100.0) / oBuilt.maxHp.coerceAtLeast(1)
            val pureDropPct = (startOPct - endOPct) - oConstPct
            if (pureDropPct > 1.0 && pureDropPct < 99.0) {
                if (resolveTrackedItemName(oSlot, false) == "ふうせん") {
                    oSlot.itemConsumed = true
                    lastComputedSignature = ""
                }
                val dropFraction = pureDropPct / 100.0
                val isPhysical = playerAttackMove.category.contains("物理")
                val oppDefRank = if (isPhysical) oSlot.defenseRank else oSlot.spDefenseRank

                if (!isPhysical && !oSlot.hasUsedStatusMove && oSlot.revealedItem == null && !oSlot.itemConsumed && !oSlot.isMegaEvolved) {
                    val modsWithoutOppDefItem = estimator.computeModifiers(pBuilt, oBuilt, playerAttackMove, fieldState, oTeamState, false, true, false)
                    val inferredDefItem = estimator.inferDefensiveItemFromDamagePercent(belief, pBuilt.participant, playerAttackMove, dropFraction, oppDefRank, false, modsWithoutOppDefItem)
                    if (inferredDefItem != null && inferredDefItem !in oSlot.ruledOutItems && oSlot.suspectedItem != inferredDefItem) {
                        oSlot.suspectedItem = inferredDefItem; oSlot.choiceLockedMoveName = null
                        oBuilt = buildBattlePokemonFromSlot(oSlot, isPlayer = false) ?: oBuilt
                        updatedAny = true
                        OverlayStateHolder.setStatusNote("耐久推定: ${oSlot.displayName} は $inferredDefItem 濃厚")
                    }
                }

                val hasKnownOrSuspectedOppItem = !oSlot.itemConsumed && (!oSlot.revealedItem.isNullOrBlank() || !oSlot.suspectedItem.isNullOrBlank())
                val mods = estimator.computeModifiers(pBuilt, oBuilt, playerAttackMove, fieldState, oTeamState, false, true, hasKnownOrSuspectedOppItem)
                if (!mods.isImmune) {
                    val nextBelief = estimator.updateFromDamageDealtPercent(belief, pBuilt.participant, playerAttackMove, dropFraction, oppDefRank, false, mods.otherMultiplier, mods.attackStatMultiplier, mods.defenseStatMultiplier, mods.effectiveMoveTypeId, mods.isBurnedPhysical)
                    if (nextBelief != belief) { belief = nextBelief; updatedAny = true }
                }
            }
        }

        if (updatedAny) {
            oSlot.statBelief = belief
            lastComputedSignature = ""
            OverlayStateHolder.setStatusNote("配分推定更新: ${oSlot.displayName} ${belief.speedRangeText}")
        }
    }

    private fun isLikelyItemName(effectName: String): Boolean = ITEM_KEYWORDS.any { effectName.contains(it) }
    private fun isConsumableItemName(effectName: String): Boolean = CONSUMABLE_ITEM_KEYWORDS.any { effectName.contains(it) }
    private fun ruleOutOpponentItem(slot: MutableTrackedSlot, itemName: String): Boolean {
        if (slot.revealedItem == itemName) return false
        val added = slot.ruledOutItems.add(itemName)
        if (slot.suspectedItem == itemName) {
            slot.suspectedItem = null
            if (isChoiceItemName(itemName)) slot.choiceLockedMoveName = null
            lastComputedSignature = ""
            return true
        }
        if (added) lastComputedSignature = ""
        return added
    }

    private fun isDrainMoveName(moveName: String?): Boolean {
        val nm = moveName.orEmpty()
        return DRAIN_MOVE_KEYWORDS.any { nm.contains(it) }
    }

    private fun isMultiOrVariablePowerMove(move: MoveEntity): Boolean {
        val tags = move.detailTags.orEmpty()
        if (tags.contains("連続") || tags.contains("回数") || tags.contains("固定") || tags.contains("威力変動")) return true
        return move.moveName in VARIABLE_OR_MULTI_HIT_MOVES
    }

    private fun canOpponentIgnoreLifeOrbRecoil(slot: MutableTrackedSlot, pokemon: PokemonEntity): Boolean {
        val rev = slot.revealedAbility
        if (!rev.isNullOrBlank()) {
            return rev == "ちからずく" || rev == "マジックガード"
        }
        return pokemon.ability1Id?.let { abilityById[it]?.abilityName } in setOf("ちからずく", "マジックガード") || pokemon.ability2Id?.let { abilityById[it]?.abilityName } in setOf("ちからずく", "マジックガード")
    }

    private fun isChoiceItemName(itemName: String?): Boolean = !itemName.isNullOrBlank() && itemName.contains("こだわり")

    private fun applyMoveSideEffectsFromLog(isPlayer: Boolean, actorSlot: MutableTrackedSlot, moveName: String) {
        val targetSlot = if (isPlayer) opponentActiveKey?.let { opponentSlots[it] } else playerActiveKey?.let { playerSlots[it] }

        if (moveName in PROTECT_MOVES) {
            actorSlot.protectConsecutiveCount += 1; actorSlot.usedProtectThisTurn = true
        } else {
            actorSlot.protectConsecutiveCount = 0
        }

        if (moveName in PIVOT_MOVES) {
            turnHadSwitchOrHeal = true
            if (moveName == "バトンタッチ") {
                val payload = BatonPassPayload(actorSlot.attackRank, actorSlot.defenseRank, actorSlot.spAttackRank, actorSlot.spDefenseRank, actorSlot.speedRank, actorSlot.hasSubstitute)
                if (isPlayer) playerPendingBatonPass = payload else opponentPendingBatonPass = payload
            } else if (moveName == "すてゼリフ" && targetSlot != null) {
                targetSlot.attackRank = (targetSlot.attackRank - 1).coerceIn(-6, 6)
                targetSlot.spAttackRank = (targetSlot.spAttackRank - 1).coerceIn(-6, 6)
            }
        }

        when (moveName) {
            "ステルスロック" -> if (isPlayer) opponentHasStealthRock = true else playerHasStealthRock = true
            "リフレクター" -> if (isPlayer) playerReflectTurns = 5 else opponentReflectTurns = 5
            "ひかりのかべ" -> if (isPlayer) playerLightScreenTurns = 5 else opponentLightScreenTurns = 5
            "オーロラベール" -> if (isPlayer) playerAuroraVeilTurns = 5 else opponentAuroraVeilTurns = 5
            "おいかぜ" -> if (isPlayer) playerTailwindTurns = 4 else opponentTailwindTurns = 4
            "トリックルーム" -> trickRoomTurnsRemaining = if (trickRoomTurnsRemaining > 0) 0 else 5
            "にほんばれ" -> setWeather(BattleWeather.SUN, 5)
            "あまごい" -> setWeather(BattleWeather.RAIN, 5)
            "すなあらし" -> setWeather(BattleWeather.SANDSTORM, 5)
            "ゆきげしき" -> setWeather(BattleWeather.SNOW, 5)
            "エレキフィールド" -> setTerrain(BattleTerrain.ELECTRIC, 5)
            "グラスフィールド" -> setTerrain(BattleTerrain.GRASSY, 5)
            "サイコフィールド" -> setTerrain(BattleTerrain.PSYCHIC, 5)
            "ミストフィールド" -> setTerrain(BattleTerrain.MISTY, 5)
            "ちょうはつ" -> targetSlot?.tauntTurns = 3
            "アンコール" -> if (targetSlot != null && targetSlot.encoreTurns <= 0 && !targetSlot.lastMoveName.isNullOrBlank()) { targetSlot.encoreTurns = 3; targetSlot.encoreMoveName = targetSlot.lastMoveName }
            "みがわり" -> { actorSlot.hasSubstitute = true; turnHadSwitchOrHeal = true }
            "やどりぎのタネ" -> targetSlot?.isSeeded = true
            "はたきおとす" -> if (targetSlot != null && !targetSlot.isMegaEvolved) {
                targetSlot.itemConsumed = true; targetSlot.suspectedItem = null; targetSlot.choiceLockedMoveName = null
            }
            "トリック", "すりかえ" -> {
                actorSlot.choiceLockedMoveName = null; targetSlot?.choiceLockedMoveName = null
                if (!isPlayer) actorSlot.suspectedItem = null else targetSlot?.suspectedItem = null
            }
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし", "こうごうせい", "ねむる" -> turnHadSwitchOrHeal = true
            "きりばらい" -> {
                playerHasStealthRock = false; opponentHasStealthRock = false
                if (isPlayer) { opponentReflectTurns = 0; opponentLightScreenTurns = 0; opponentAuroraVeilTurns = 0 }
                else { playerReflectTurns = 0; playerLightScreenTurns = 0; playerAuroraVeilTurns = 0 }
            }
            "こうそくスピン" -> if (isPlayer) playerHasStealthRock = false else opponentHasStealthRock = false
            "かわらわり", "サイコファング" -> {
                if (isPlayer) { opponentReflectTurns = 0; opponentLightScreenTurns = 0; opponentAuroraVeilTurns = 0 }
                else { playerReflectTurns = 0; playerLightScreenTurns = 0; playerAuroraVeilTurns = 0 }
            }
        }
        rebuildFieldSummary()
    }

    private fun applyAbilityTriggerSideEffects(isPlayer: Boolean, abilityName: String) {
        when {
            abilityName.contains("ひでり") -> setWeather(BattleWeather.SUN, 5)
            abilityName.contains("あめふらし") -> setWeather(BattleWeather.RAIN, 5)
            abilityName.contains("すなおこし") -> setWeather(BattleWeather.SANDSTORM, 5)
            abilityName.contains("ゆきふらし") -> setWeather(BattleWeather.SNOW, 5)
            abilityName.contains("エレキメイカー") -> setTerrain(BattleTerrain.ELECTRIC, 5)
            abilityName.contains("グラスメイカー") -> setTerrain(BattleTerrain.GRASSY, 5)
            abilityName.contains("サイコメイカー") -> setTerrain(BattleTerrain.PSYCHIC, 5)
            abilityName.contains("ミストメイカー") -> setTerrain(BattleTerrain.MISTY, 5)
            abilityName.contains("いかく") -> {
                val targetSlot = if (isPlayer) opponentActiveKey?.let { opponentSlots[it] } else playerActiveKey?.let { playerSlots[it] }
                val targetAbility = targetSlot?.revealedAbility.orEmpty()
                if (targetSlot != null && targetAbility != "クリアボディ" && targetAbility != "しろいけむり") {
                    targetSlot.attackRank = (targetSlot.attackRank - 1).coerceIn(-6, 6)
                }
            }
        }
        rebuildFieldSummary()
    }

    private fun applyGenericLogToEngineState(text: String): Boolean {
        val noSpace = text
            .replace(Regex("[\\s\\u3000]+"), "")
            .replace("！", "!")
        var changed = false

        // 1. 天候（別種のみ上書き＆残りターンリセット、同種は延長しない）
        when {
            noSpace.contains("砂あらし") && (noSpace.contains("おさまった") || noSpace.contains("止んだ") || noSpace.contains("やんだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("砂あらし") && (noSpace.contains("襲う") || noSpace.contains("おそう")) -> {
                if (currentWeather == BattleWeather.NONE) { setWeather(BattleWeather.SANDSTORM, 5); changed = true }
            }
            noSpace.contains("砂あらし") && (noSpace.contains("吹き") || noSpace.contains("ふき") || noSpace.contains("始")) -> {
                setWeather(BattleWeather.SANDSTORM, 5); changed = true
            }
            noSpace.contains("雨") && (noSpace.contains("上がった") || noSpace.contains("あがった") || noSpace.contains("やんだ") || noSpace.contains("止んだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("雨") && (noSpace.contains("降") || noSpace.contains("ふり")) -> {
                setWeather(BattleWeather.RAIN, 5); changed = true
            }
            noSpace.contains("日差し") && (noSpace.contains("元に戻") || noSpace.contains("戻った") || noSpace.contains("もどった")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("日差し") && (noSpace.contains("強") || noSpace.contains("つよ")) -> {
                setWeather(BattleWeather.SUN, 5); changed = true
            }
            noSpace.contains("雪") && (noSpace.contains("止んだ") || noSpace.contains("やんだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("雪") && (noSpace.contains("降") || noSpace.contains("ふり")) -> {
                setWeather(BattleWeather.SNOW, 5); changed = true
            }
        }

        // 2. フィールド（「足下」「足元」実機文言＋別種のみ上書き＆リセット）
        val terrainEnded = noSpace.contains("消え") || noSpace.contains("きえ")
        when {
            noSpace.contains("エレキフィールド") || (noSpace.contains("電気が") && (noSpace.contains("かけめぐ") || terrainEnded)) -> {
                setTerrain(if (terrainEnded) BattleTerrain.NONE else BattleTerrain.ELECTRIC, 5); changed = true
            }
            noSpace.contains("グラスフィールド") || (noSpace.contains("草が") && (noSpace.contains("おいしげ") || noSpace.contains("生い茂") || terrainEnded)) -> {
                setTerrain(if (terrainEnded) BattleTerrain.NONE else BattleTerrain.GRASSY, 5); changed = true
            }
            noSpace.contains("サイコフィールド") || noSpace.contains("不思議な感じ") || (noSpace.contains("不思議感") && terrainEnded) -> {
                setTerrain(if (terrainEnded) BattleTerrain.NONE else BattleTerrain.PSYCHIC, 5); changed = true
            }
            noSpace.contains("ミストフィールド") || (noSpace.contains("霧が") && (noSpace.contains("立ち込") || terrainEnded)) -> {
                setTerrain(if (terrainEnded) BattleTerrain.NONE else BattleTerrain.MISTY, 5); changed = true
            }
            noSpace.contains("ゆがんだ時空が元に戻った") || noSpace.contains("時空がもとに戻った") -> { trickRoomTurnsRemaining = 0; changed = true }
            noSpace.contains("時空をゆがめた") -> { trickRoomTurnsRemaining = 5; changed = true }
        }

        val mentionsOpponentSide = noSpace.contains("相手") || noSpace.contains("あいて")
        val isEnded = noSpace.contains("なくなった") || noSpace.contains("きえた") || noSpace.contains("消えた") || noSpace.contains("止んだ")
        when {
            noSpace.contains("リフレクター") -> { val t = if (isEnded) 0 else 5; if (mentionsOpponentSide) opponentReflectTurns = t else playerReflectTurns = t; changed = true }
            noSpace.contains("ひかりのかべ") -> { val t = if (isEnded) 0 else 5; if (mentionsOpponentSide) opponentLightScreenTurns = t else playerLightScreenTurns = t; changed = true }
            noSpace.contains("オーロラベール") -> { val t = if (isEnded) 0 else 5; if (mentionsOpponentSide) opponentAuroraVeilTurns = t else playerAuroraVeilTurns = t; changed = true }
            noSpace.contains("おいかぜ") -> { val t = if (isEnded) 0 else 4; if (mentionsOpponentSide) opponentTailwindTurns = t else playerTailwindTurns = t; changed = true }
            noSpace.contains("ステルスロック") || noSpace.contains("とがった岩") -> { val a = !isEnded; if (mentionsOpponentSide) opponentHasStealthRock = a else playerHasStealthRock = a; changed = true }
        }

        // 3. 対象ポケモン（「相手の」あり＝相手、なし＝自分）
        val targetSlot = resolveLogTargetSlot(noSpace)
        if (targetSlot != null) {
            val isStatusCured = noSpace.contains("目を覚ました") ||
                noSpace.contains("目が覚めた") ||
                noSpace.contains("めがさめた") ||
                noSpace.contains("こおりが溶けた") ||
                noSpace.contains("こおりがとけた") ||
                noSpace.contains("溶けた") ||
                noSpace.contains("状態異常が治った") ||
                noSpace.contains("やけどが治った") ||
                noSpace.contains("やけどがなおった") ||
                noSpace.contains("まひが治った") ||
                noSpace.contains("まひがなおった") ||
                noSpace.contains("毒が治った") ||
                noSpace.contains("どくがなおった")
            val isToxicLog = (noSpace.contains("猛毒") || noSpace.contains("もうどく")) && !noSpace.contains("治った")
            val isPoisonLog = (
                noSpace.contains("毒をあび") || noSpace.contains("毒を浴び") || noSpace.contains("毒のダメージ") ||
                    noSpace.contains("どくをあび") || noSpace.contains("どくを浴び") || noSpace.contains("どくのダメージ")
                ) && !noSpace.contains("どくびし") && !noSpace.contains("治った")

            when {
                isStatusCured -> {
                    targetSlot.statusCondition = null
                    targetSlot.sleepTurns = 0
                    targetSlot.toxicCounter = 0
                    changed = true
                }
                (noSpace.contains("やけど") && !noSpace.contains("治った") && !noSpace.contains("なおった")) -> {
                    targetSlot.statusCondition = "やけど"; changed = true
                }
                (noSpace.contains("まひ") || noSpace.contains("しびれて")) && !noSpace.contains("治った") && !noSpace.contains("なおった") -> {
                    targetSlot.statusCondition = "まひ"; changed = true
                }
                isToxicLog -> {
                    targetSlot.statusCondition = "もうどく"
                    if (targetSlot.toxicCounter <= 0) targetSlot.toxicCounter = 1
                    changed = true
                }
                isPoisonLog -> {
                    // ターン終了文は「毒のダメージ」で共通のため、もうどくを通常どくへ降格させない
                    if (targetSlot.statusCondition != "もうどく") {
                        targetSlot.statusCondition = "どく"
                    }
                    changed = true
                }
                noSpace.contains("ねむり") || noSpace.contains("眠って") || noSpace.contains("ぐうぐう") -> {
                    if (targetSlot.statusCondition != "ねむり") targetSlot.sleepTurns = 0
                    targetSlot.statusCondition = "ねむり"
                    changed = true
                }
                noSpace.contains("こおり") || noSpace.contains("凍り") || noSpace.contains("凍って") -> {
                    targetSlot.statusCondition = "こおり"; changed = true
                }
            }

            val isEncoreFailed = noSpace.contains("決まらなかった") || noSpace.contains("きまらなかった") ||
                noSpace.contains("失敗") || noSpace.contains("しっぱい") ||
                noSpace.contains("効果がなかった") || noSpace.contains("こうかがなかった")
            when {
                (noSpace.contains("ちょうはつ") || noSpace.contains("挑発")) && (noSpace.contains("とけた") || noSpace.contains("解けた")) -> { targetSlot.tauntTurns = 0; changed = true }
                (noSpace.contains("ちょうはつ") || noSpace.contains("挑発")) && noSpace.contains("出せなく") -> { targetSlot.tauntTurns = 3; changed = true }
                noSpace.contains("アンコール") && (noSpace.contains("とけた") || noSpace.contains("終わった")) -> { targetSlot.encoreTurns = 0; targetSlot.encoreMoveName = null; changed = true }
                noSpace.contains("アンコール") && (noSpace.contains("受けた") || noSpace.contains("うけた")) && !isEncoreFailed -> {
                    if (targetSlot.encoreTurns <= 0 && !targetSlot.lastMoveName.isNullOrBlank()) {
                        targetSlot.encoreTurns = 3; targetSlot.encoreMoveName = targetSlot.lastMoveName; changed = true
                    }
                }
                (noSpace.contains("みがわり") || noSpace.contains("身代わり")) && (noSpace.contains("消え") || noSpace.contains("壊れ")) -> { targetSlot.hasSubstitute = false; changed = true }
                noSpace.contains("みがわり") || noSpace.contains("身代わり") -> { targetSlot.hasSubstitute = true; changed = true }
                noSpace.contains("たねを植え") || noSpace.contains("やどりぎ") -> { targetSlot.isSeeded = true; changed = true }
            }

            when {
                noSpace.contains("イリュージョン") && (noSpace.contains("解け") || noSpace.contains("とけ") || noSpace.contains("破れ") || noSpace.contains("やぶれ")) -> {
                    if (noSpace.contains("相手") || findOpponentZoroarkEntityInPreview() != null) {
                        handleOpponentIllusionBroken(opponentActiveKey, reason = "解除ログ")
                        changed = true
                    }
                }
                noSpace.contains("いのちのたま") || noSpace.contains("命が少し削られた") || noSpace.contains("いのちが少しけずられた") -> { targetSlot.revealedItem = "いのちのたま"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = false; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("たべのこし") -> { targetSlot.revealedItem = "たべのこし"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = false; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("くろいヘドロ") -> { targetSlot.revealedItem = "くろいヘドロ"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = false; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("ゴツゴツメット") -> {
                    val pSlot = playerActiveKey?.let { playerSlots[it] }
                    val oSlot = opponentActiveKey?.let { opponentSlots[it] }
                    val holder = if (targetSlot === pSlot) { turnPlayerHitRockyHelmet = true; oSlot } else { turnOpponentHitRockyHelmet = true; pSlot }
                    holder?.let { it.revealedItem = "ゴツゴツメット"; it.suspectedItem = null; it.itemConsumed = false; it.choiceLockedMoveName = null }
                    changed = true
                }
                noSpace.contains("オボンのみ") -> { targetSlot.revealedItem = "オボンのみ"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; turnHadSwitchOrHeal = true; changed = true }
                noSpace.contains("ラムのみ") -> { targetSlot.revealedItem = "ラムのみ"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("タスキ") && (noSpace.contains("持ちこたえた") || noSpace.contains("もちこたえた")) -> { targetSlot.revealedItem = "きあいのタスキ"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("ふうせん") && (noSpace.contains("割れた") || noSpace.contains("われた")) -> { targetSlot.revealedItem = "ふうせん"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("ふうせん") && (noSpace.contains("浮いて") || noSpace.contains("ういて")) -> { targetSlot.revealedItem = "ふうせん"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = false; changed = true }
                noSpace.contains("とがった岩") || noSpace.contains("とがったいわ") || noSpace.contains("まきびしのダメージ") -> { if (targetSlot === (opponentActiveKey?.let { opponentSlots[it] })) { if (ruleOutOpponentItem(targetSlot, "あつぞこブーツ")) changed = true } }
                noSpace.contains("ブーストエナジー") -> { targetSlot.revealedItem = "ブーストエナジー"; targetSlot.suspectedItem = null; targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("はたきおと") || noSpace.contains("落とした") -> if (!targetSlot.isMegaEvolved) { targetSlot.itemConsumed = true; targetSlot.suspectedItem = null; targetSlot.choiceLockedMoveName = null; changed = true }
                noSpace.contains("のみ") && (noSpace.contains("食べた") || noSpace.contains("たべた") || noSpace.contains("回復")) -> { targetSlot.itemConsumed = true; targetSlot.choiceLockedMoveName = null; turnHadSwitchOrHeal = true; changed = true }
            }

            // 能力ランク変化（長い表現を先に判定し、1段階変化への誤分類を防ぐ）
            val isUp = (noSpace.contains("上がった") || noSpace.contains("あがった")) &&
                !noSpace.contains("もう上がらない") && !noSpace.contains("もうあがらない")
            val isDown = (noSpace.contains("下がった") || noSpace.contains("さがった")) &&
                !noSpace.contains("もう下がらない") && !noSpace.contains("もうさがらない")
            if (isUp || isDown) {
                val delta = if (isUp) {
                    when {
                        noSpace.contains("ぐぐーんと") || noSpace.contains("ぐぐんと") -> 3
                        noSpace.contains("ぐーんと") || noSpace.contains("ぐんと") -> 2
                        else -> 1
                    }
                } else {
                    when {
                        noSpace.contains("がくーんと") || noSpace.contains("がくんと") -> -3
                        noSpace.contains("がくっと") || noSpace.contains("がくつと") || noSpace.contains("ガクッと") -> -2
                        else -> -1
                    }
                }
                when {
                    noSpace.contains("特攻") || noSpace.contains("とくこう") -> { targetSlot.spAttackRank = (targetSlot.spAttackRank + delta).coerceIn(-6, 6); changed = true }
                    noSpace.contains("特防") || noSpace.contains("とくぼう") -> { targetSlot.spDefenseRank = (targetSlot.spDefenseRank + delta).coerceIn(-6, 6); changed = true }
                    noSpace.contains("攻撃") || noSpace.contains("こうげき") -> { targetSlot.attackRank = (targetSlot.attackRank + delta).coerceIn(-6, 6); changed = true }
                    noSpace.contains("防御") || noSpace.contains("ぼうぎょ") -> { targetSlot.defenseRank = (targetSlot.defenseRank + delta).coerceIn(-6, 6); changed = true }
                    noSpace.contains("素早さ") || noSpace.contains("すばやさ") || noSpace.contains("素早") -> { targetSlot.speedRank = (targetSlot.speedRank + delta).coerceIn(-6, 6); changed = true }
                }
            } else if (noSpace.contains("能力変化がもとに戻った") || noSpace.contains("能力が元に戻った")) {
                playerActiveKey?.let { playerSlots[it]?.resetRanks() }
                opponentActiveKey?.let { opponentSlots[it]?.resetRanks() }
                changed = true
            }
        }

        if (changed) rebuildFieldSummary()
        return changed
    }

    private fun resolveLogTargetSlot(noSpaceLog: String): MutableTrackedSlot? {
        val pSlot = playerActiveKey?.let { playerSlots[it] }
        val oSlot = opponentActiveKey?.let { opponentSlots[it] }
        return if (noSpaceLog.contains("相手の") || noSpaceLog.contains("あいての")) oSlot else pSlot
    }

    private fun setWeather(weather: BattleWeather, turns: Int) {
        if (weather == BattleWeather.NONE) {
            currentWeather = BattleWeather.NONE
            weatherTurnsRemaining = 0
        } else if (currentWeather != weather || weatherTurnsRemaining <= 0) {
            // 別の天候で上書き・残りターン数をリセット（同種は延長しない）
            currentWeather = weather
            weatherTurnsRemaining = turns
        }
    }

    private fun setTerrain(terrain: BattleTerrain, turns: Int) {
        if (terrain == BattleTerrain.NONE) {
            currentTerrain = BattleTerrain.NONE
            terrainTurnsRemaining = 0
        } else if (currentTerrain != terrain || terrainTurnsRemaining <= 0) {
            // 別のフィールドで上書き・残りターン数をリセット（同種は延長しない）
            currentTerrain = terrain
            terrainTurnsRemaining = turns
        }
    }

    private fun currentFieldState(): BattleFieldState = BattleFieldState(
        weather = currentWeather, weatherTurns = weatherTurnsRemaining,
        terrain = currentTerrain, terrainTurns = terrainTurnsRemaining,
        trickRoomTurns = trickRoomTurnsRemaining,
    )

    private fun advanceTrackedFieldTurns() {
        if (weatherTurnsRemaining > 0) { weatherTurnsRemaining -= 1; if (weatherTurnsRemaining <= 0) currentWeather = BattleWeather.NONE }
        if (terrainTurnsRemaining > 0) { terrainTurnsRemaining -= 1; if (terrainTurnsRemaining <= 0) currentTerrain = BattleTerrain.NONE }
        if (trickRoomTurnsRemaining > 0) trickRoomTurnsRemaining -= 1
        if (playerReflectTurns > 0) playerReflectTurns -= 1
        if (playerLightScreenTurns > 0) playerLightScreenTurns -= 1
        if (playerAuroraVeilTurns > 0) playerAuroraVeilTurns -= 1
        if (playerTailwindTurns > 0) playerTailwindTurns -= 1
        if (opponentReflectTurns > 0) opponentReflectTurns -= 1
        if (opponentLightScreenTurns > 0) opponentLightScreenTurns -= 1
        if (opponentAuroraVeilTurns > 0) opponentAuroraVeilTurns -= 1
        if (opponentTailwindTurns > 0) opponentTailwindTurns -= 1
        playerActiveKey?.let { playerSlots[it]?.advanceTurnVolatile() }
        opponentActiveKey?.let { opponentSlots[it]?.advanceTurnVolatile() }
        playerPendingBatonPass = null; opponentPendingBatonPass = null
        rebuildFieldSummary()
    }

    private fun rebuildFieldSummary() {
        val tags = buildList {
            if (currentWeather != BattleWeather.NONE) add("${currentWeather.label}(${weatherTurnsRemaining}T)")
            if (currentTerrain != BattleTerrain.NONE) add(currentTerrain.label)
            if (trickRoomTurnsRemaining > 0) add("トリル(${trickRoomTurnsRemaining}T)")
            if (playerHasStealthRock) add("自ステロ")
            if (opponentHasStealthRock) add("相ステロ")
            if (playerReflectTurns > 0 || playerAuroraVeilTurns > 0) add("自物理壁")
            if (playerLightScreenTurns > 0 || playerAuroraVeilTurns > 0) add("自特殊壁")
            if (opponentReflectTurns > 0 || opponentAuroraVeilTurns > 0) add("相物理壁")
            if (opponentLightScreenTurns > 0 || opponentAuroraVeilTurns > 0) add("相特殊壁")
            if (playerTailwindTurns > 0) add("自おいかぜ")
            if (opponentTailwindTurns > 0) add("相おいかぜ")
        }
        fieldSummary = if (tags.isEmpty()) "なし" else tags.joinToString(" / ")
    }

    private fun buildCurrentFieldBadges(): List<String> = buildList {
        if (currentWeather != BattleWeather.NONE) add("${currentWeather.label}${weatherTurnsRemaining}T")
        if (currentTerrain != BattleTerrain.NONE) add("${currentTerrain.label}${terrainTurnsRemaining}T")
        if (trickRoomTurnsRemaining > 0) add("トリル${trickRoomTurnsRemaining}T")
        if (playerHasStealthRock) add("自ステロ")
        if (opponentHasStealthRock) add("相ステロ")
        if (playerReflectTurns > 0) add("自物理壁${playerReflectTurns}T")
        if (playerLightScreenTurns > 0) add("自特殊壁${playerLightScreenTurns}T")
        if (playerAuroraVeilTurns > 0) add("自ベール${playerAuroraVeilTurns}T")
        if (opponentReflectTurns > 0) add("相物理壁${opponentReflectTurns}T")
        if (opponentLightScreenTurns > 0) add("相特殊壁${opponentLightScreenTurns}T")
        if (opponentAuroraVeilTurns > 0) add("相ベール${opponentAuroraVeilTurns}T")
        if (playerTailwindTurns > 0) add("自おいかぜ${playerTailwindTurns}T")
        if (opponentTailwindTurns > 0) add("相おいかぜ${opponentTailwindTurns}T")
        playerActiveKey?.let { playerSlots[it] }?.let { pSlot ->
            if (pSlot.tauntTurns > 0) add("自挑発${pSlot.tauntTurns}T")
            if (findOpponentZoroarkEntityInPreview() != null && opponentSlots.values.none { isZoroarkPokemonId(it.pokemonId) }) {
                add("⚠イリュージョン警戒")
            }
            if (pSlot.encoreTurns > 0) add("自アンコ${pSlot.encoreTurns}T")
            if (!pSlot.choiceLockedMoveName.isNullOrBlank()) add("自拘束:${pSlot.choiceLockedMoveName}")
            if (pSlot.hasSubstitute) add("自みがわり")
            if (pSlot.isSeeded) add("自やどりぎ")
        }
    }

    private fun buildManualFieldState(): OverlayManualFieldState {
        val pSlot = playerActiveKey?.let { playerSlots[it] }
        val oSlot = opponentActiveKey?.let { opponentSlots[it] }
        return OverlayManualFieldState(
            weatherLabel = if (currentWeather == BattleWeather.NONE) "なし" else currentWeather.label,
            terrainLabel = if (currentTerrain == BattleTerrain.NONE) "なし" else currentTerrain.label,
            trickRoomActive = trickRoomTurnsRemaining > 0,
            playerStealthRock = playerHasStealthRock, opponentStealthRock = opponentHasStealthRock,
            playerReflect = playerReflectTurns > 0 || playerAuroraVeilTurns > 0,
            playerLightScreen = playerLightScreenTurns > 0 || playerAuroraVeilTurns > 0,
            opponentReflect = opponentReflectTurns > 0 || opponentAuroraVeilTurns > 0,
            opponentLightScreen = opponentLightScreenTurns > 0 || opponentAuroraVeilTurns > 0,
            playerTailwind = playerTailwindTurns > 0, opponentTailwind = opponentTailwindTurns > 0,
            playerStatusLabel = pSlot?.statusCondition ?: "なし", opponentStatusLabel = oSlot?.statusCondition ?: "なし",
            playerMegaActive = pSlot?.isMegaEvolved == true, opponentMegaActive = oSlot?.isMegaEvolved == true,
            opponentHpPercent = oSlot?.hpPercent ?: 100,
            playerFaintedCount = playerSlots.values.count { it.hpPercent <= 0 },
            opponentFaintedCount = opponentSlots.values.count { it.hpPercent <= 0 },
            playerRankSummary = pSlot?.formatRankSummary() ?: "なし",
            opponentRankSummary = oSlot?.formatRankSummary() ?: "なし",
        )
    }

    private fun formatMetaRate(rate: Double?): String? {
        if (rate == null || rate.isNaN()) return null
        val pct = if (rate <= 1.0) rate * 100.0 else rate
        return "${pct.roundToInt()}%"
    }

    private fun syncBattleIntelToOverlay() {
        val badges = buildCurrentFieldBadges()
        val manualState = buildManualFieldState()
        val oSlot = opponentActiveKey?.let { opponentSlots[it] }
        if (oSlot == null) {
            OverlayStateHolder.updateBattleIntel(null, badges, manualState)
            return
        }

        val baseName = oSlot.pokemonId?.let { pokemonById[it]?.pokemonName } ?: oSlot.displayName
        val prior = metaPriorRegistry.find(oSlot.pokemonId, baseName)
        val belief = ensureOpponentBelief(oSlot)
        val species = MegaStoneHelper.extractBaseSpeciesName(baseName)

        val displayName = if (oSlot.isMegaEvolved) {
            oSlot.megaDisplayName ?: "メガ${oSlot.displayName}${oSlot.megaForm?.variant.orEmpty()}"
        } else {
            oSlot.displayName
        }

        val itemText = when {
            oSlot.itemConsumed && !oSlot.revealedItem.isNullOrBlank() -> "${oSlot.revealedItem}(消費済)"
            oSlot.itemConsumed -> "消費/喪失済"
            !oSlot.revealedItem.isNullOrBlank() -> "${oSlot.revealedItem}(確定)"
            !oSlot.suspectedItem.isNullOrBlank() -> "${oSlot.suspectedItem}(推定)"
            prior != null && prior.topItems.isNotEmpty() -> {
                prior.topItems.take(2).joinToString(" / ") { item ->
                    val pct = formatMetaRate(prior.itemRates[item])
                    if (pct != null) "$item $pct" else item
                }
            }
            else -> "不明"
        }

        val abilityText = when {
            !oSlot.revealedAbility.isNullOrBlank() -> "${oSlot.revealedAbility}(確定)"
            species == "ゲッコウガ" && !oSlot.isMegaEvolved -> "へんげんじざい 50% / きずなへんげ 50%"
            prior != null && prior.topAbilities.isNotEmpty() -> {
                val topAb = prior.topAbilities.first()
                val pct = formatMetaRate(prior.abilityRates[topAb])
                if (pct != null) "$topAb $pct" else topAb
            }
            else -> "不明"
        }

        val revealed = oSlot.revealedMoves.toList()
        val likelyMoves = prior?.topMoves?.filterNot { it in oSlot.revealedMoves }?.take(4)?.map { move ->
            val pct = formatMetaRate(prior.moveRates[move])
            if (pct != null) "$move($pct)" else move
        }.orEmpty()

        val revealedOpponentIds = opponentSlots.values.mapNotNull { it.pokemonId }.toSet()
        val missingOppCount = (3 - opponentRevealedOrder.size).coerceAtLeast(0)
        val predictedBacklineLabels = predictOpponentBackline(revealedOpponentIds, missingOppCount).map { (entity, prob) ->
            "${entity.pokemonName}(${(prob * 100).roundToInt()}%)"
        }

        val intel = OverlayOpponentIntel(
            pokemonName = displayName, usageRank = prior?.rank, speedRangeText = belief?.speedRangeText.orEmpty(),
            itemText = itemText, abilityText = abilityText, revealedMoves = revealed, likelyMoves = likelyMoves,
            rankSummary = oSlot.formatRankSummary(), statusCondition = oSlot.formatStatusAndVolatileSummary(),
            predictedBackline = predictedBacklineLabels,
        )
        OverlayStateHolder.updateBattleIntel(intel, badges, manualState)
    }

    private suspend fun finalizeAndSaveMatch(isPlayerWin: Boolean) {
        matchAlreadySaved = true
        deepSearchJob?.cancel(); selectionJob?.cancel()
        val finalTurn = turnNumber.coerceAtLeast(1)
        appendTurnLog(if (isPlayerWin) "試合終了: WIN" else "試合終了: LOSE")
        recordPoint(TimelinePhaseType.TURN_END, finalTurn, if (isPlayerWin) 1.0 else 0.0, currentTurnLogs.toList())

        val playerSelIds = confirmedPlayerSelectionIds.ifEmpty {
            playerRevealedOrder.take(3).mapNotNull { playerSlots[it]?.pokemonId }
        }
        val oppSelIds = opponentRevealedOrder.take(3).map { opponentSlots[it]?.pokemonId }

        val match = BattleMatchEntity(
            playedAtEpochMs = System.currentTimeMillis(),
            playerName = playerName, opponentName = opponentName,
            playerRate = playerRate, opponentRate = opponentRate,
            isWin = isPlayerWin, totalTurns = finalTurn,
            playerPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(
                run {
                    val partySixIds = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                        .map { it.pokemonId }
                    val mergedRaw = (partySixIds + playerSelIds).distinct()
                    val uniqueSix = mutableListOf<Int>()
                    val seenSpecies = mutableSetOf<String>()
                    for (id in mergedRaw) {
                        val sk = canonicalSpeciesKey(id)
                        if (sk in seenSpecies) continue
                        seenSpecies.add(sk)
                        uniqueSix.add(id)
                        if (uniqueSix.size == 6) break
                    }
                    uniqueSix
                }
            ),
            opponentPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(
                run {
                    val mergedRaw = (selectionOpponentIds + oppSelIds.filterNotNull()).distinct()
                    val uniqueSix = mutableListOf<Int>()
                    val seenSpecies = mutableSetOf<String>()
                    for (id in mergedRaw) {
                        val sk = canonicalSpeciesKey(id)
                        if (sk in seenSpecies) continue
                        seenSpecies.add(sk)
                        uniqueSix.add(id)
                        if (uniqueSix.size == 6) break
                    }
                    uniqueSix
                }
            ),
            playerSelected1Id = playerSelIds.getOrNull(0), playerSelected2Id = playerSelIds.getOrNull(1), playerSelected3Id = playerSelIds.getOrNull(2),
            opponentSelected1Id = oppSelIds.getOrNull(0), opponentSelected2Id = oppSelIds.getOrNull(1), opponentSelected3Id = oppSelIds.getOrNull(2),
        )

        withContext(Dispatchers.IO) {
            historyRepo.saveCompletedMatch(match, timelinePoints.toList())
            metaPriorRegistry.syncWithPersonalHistory()
        }

        resetSession()
        OverlayStateHolder.setMode(OverlayDisplayMode.PRE_BATTLE)
        OverlayStateHolder.setStatusNote("${if (isPlayerWin) "WIN" else "LOSE"} を検知し、履歴モードへ自動保存しました（${finalTurn}T）")
    }

    /**
     * 姿違い統一ルール（イエッサン＝オス統一、シャリタツ・ルガルガン＝代表1体統一）を適用して1体に解決する。
     */
    private fun resolveUnifiedFormMatch(matched: List<PokemonEntity>): PokemonEntity? {
        if (matched.isEmpty()) return null
        if (matched.size == 1) return matched.first()
        val speciesSet = matched.map { MegaStoneHelper.extractBaseSpeciesName(it.pokemonName) }.toSet()
        if (speciesSet.size != 1) return null
        return when (speciesSet.first()) {
            "イエッサン" -> matched.firstOrNull { it.pokemonName.contains("オス") || it.pokemonName.contains("♂") } ?: matched.first()
            "シャリタツ", "ルガルガン" -> matched.first()
            "ギルガルド" -> matched.firstOrNull { it.pokemonName.contains("シールド") } ?: matched.first()
            "ゲッコウガ" -> matched.firstOrNull { !it.pokemonName.contains("サトシ") } ?: matched.first()
            else -> null
        }
    }

    private fun cleanOcrPokemonName(raw: String): String {
        val noiseChars = "ー-―—ｰ_・･.,。、|/\\!！?？「」()（）[]♂♀★☆●○▲△"
        val isNoise: (Char) -> Boolean = { ch -> ch.isWhitespace() || ch in noiseChars }
        var s = raw.trim(isNoise)
        // 先頭・末尾の孤立数字や記号を除去（例: 「1ラティオス」「ーハガネール」）
        s = s.replace(Regex("^[0-9０-９]+"), "").replace(Regex("[0-9０-９]+$"), "")
        return s.trim(isNoise)
    }

    private fun resolvePokemonFuzzy(cleanedName: String, pool: List<PokemonEntity>): PokemonEntity? {
        if (cleanedName.isBlank() || pool.isEmpty()) return null
        val normTarget = normalizeMoveKana(cleanedName)
        if (normTarget.isEmpty()) return null

        // 1. 表示名・原名・清音化名の完全一致
        val exact = pool.filter { p ->
            val disp = formatPokemonDisplayName(p.pokemonName)
            val baseDisp = disp.substringBefore("(").substringBefore("（").trim()
            p.pokemonName == cleanedName || disp == cleanedName || baseDisp == cleanedName ||
                normalizeMoveKana(baseDisp) == normTarget
        }
        if (exact.size == 1) return exact.first()
        if (exact.size >= 2) resolveUnifiedFormMatch(exact)?.let { return it }

        // 2. 包含一致（例: 「ーハガネール」->「ハガネール」、「グソクムシ」->「グソクムシャ」）
        if (normTarget.length >= 3) {
            val contained = pool.filter { p ->
                val baseDisp = formatPokemonDisplayName(p.pokemonName).substringBefore("(").substringBefore("（").trim()
                val normBase = normalizeMoveKana(baseDisp)
                normBase.length >= 3 && (normTarget.contains(normBase) || normBase.contains(normTarget))
            }
            if (contained.size == 1) return contained.first()
            if (contained.size >= 2) resolveUnifiedFormMatch(contained)?.let { return it }
        }

        // 3. 編集距離によるファジー一致（一意最良のみ採用）
        val maxDist = when {
            normTarget.length >= 5 -> 2
            normTarget.length >= 3 -> 1
            else -> 0
        }
        if (maxDist == 0) return null

        val scored = pool.map { p ->
            val baseDisp = formatPokemonDisplayName(p.pokemonName).substringBefore("(").substringBefore("（").trim()
            p to simpleEditDistance(normTarget, normalizeMoveKana(baseDisp))
        }.filter { it.second <= maxDist }.sortedBy { it.second }

        if (scored.isEmpty()) return null
        val bestDist = scored.first().second
        val bestGroup = scored.filter { it.second == bestDist }.map { it.first }
        if (bestGroup.size == 1) return bestGroup.first()
        return resolveUnifiedFormMatch(bestGroup)
    }

    private fun narrowCandidatesByOpponentPreview(candidates: List<PokemonEntity>): List<PokemonEntity> {
        if (selectionOpponentIds.isEmpty() || candidates.isEmpty()) return candidates
        val previewBaseIds = selectionOpponentIds.map { id ->
            pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
        }.toSet()
        val previewSpecies = selectionOpponentIds.map { canonicalSpeciesKey(it) }.toSet()

        val byId = candidates.filter { p ->
            val bId = MegaStoneHelper.findBaseFormEntity(p, pokemonCatalog).pokemonId
            p.pokemonId in previewBaseIds || bId in previewBaseIds
        }
        if (byId.isNotEmpty()) return byId

        val bySpecies = candidates.filter { p -> canonicalSpeciesKey(p.pokemonId) in previewSpecies }
        return if (bySpecies.isNotEmpty()) bySpecies else candidates
    }

    private fun resolveOpponentByPreviewOrFuzzy(rawName: String): PokemonEntity? {
        val cleaned = cleanOcrPokemonName(rawName)
        if (cleaned.length < 2) return null

        val previewEntities = selectionOpponentIds.mapNotNull { pokemonById[it] }
        if (previewEntities.isNotEmpty()) {
            val revealedIds = opponentSlots.values.mapNotNull { it.pokemonId }.toSet()
            val unrevealedPreview = previewEntities.filter { it.pokemonId !in revealedIds }
            resolvePokemonFuzzy(cleaned, unrevealedPreview)?.let { return it }
            resolvePokemonFuzzy(cleaned, previewEntities)?.let { return it }
        }

        val nonMegaCatalog = pokemonCatalog.filterNot { MegaStoneHelper.isMegaFormPokemon(it) }
        return resolvePokemonFuzzy(cleaned, nonMegaCatalog)
    }

    private fun getOrCreateSlot(isPlayer: Boolean, rawName: String): MutableTrackedSlot {
        val map = if (isPlayer) playerSlots else opponentSlots
        val order = if (isPlayer) playerRevealedOrder else opponentRevealedOrder
        val cleanedName = cleanOcrPokemonName(rawName).ifBlank { rawName }
        map[rawName]?.let { return it }
        map[cleanedName]?.let { return it }

        val rawMatched = matchCatalogByName(cleanedName, isPlayer = isPlayer)
        val matched = if (!isPlayer && rawMatched.size >= 2) {
            narrowCandidatesByOpponentPreview(rawMatched)
        } else {
            rawMatched
        }
        var unified = resolveUnifiedFormMatch(matched)

        if (unified == null && isPlayer) {
            val partyBaseEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                .mapNotNull { ue -> pokemonById[ue.pokemonId]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) } }
                .distinctBy { it.pokemonId }
            unified = resolvePokemonFuzzy(cleanedName, partyBaseEntities)
        } else if (unified == null && !isPlayer && matched.isEmpty()) {
            unified = resolveOpponentByPreviewOrFuzzy(cleanedName)
        }

        val userMatched = if (isPlayer) findUserPokemonByName(cleanedName, unified?.pokemonId) else null
        val rawResolvedId = userMatched?.pokemonId ?: unified?.pokemonId
        val baseEntity = rawResolvedId?.let { pokemonById[it] }
            ?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
        val resolvedId = baseEntity?.pokemonId ?: rawResolvedId
        val resolvedName = baseEntity?.pokemonName ?: cleanedName

        if (resolvedId != null) {
            val targetSpeciesKey = canonicalSpeciesKey(resolvedId)
            map.values.firstOrNull { existing ->
                existing.pokemonId == resolvedId ||
                    (existing.pokemonId != null && canonicalSpeciesKey(existing.pokemonId!!) == targetSpeciesKey)
            }?.let { return it }
        }

        val slotKey = if (resolvedId != null) resolvedName else cleanedName
        val initialBelief = if (!isPlayer && baseEntity != null) PokemonStatBelief.initial(baseEntity) else null
        val slot = MutableTrackedSlot(slotKey = slotKey, pokemonId = resolvedId, displayName = resolvedName, statBelief = initialBelief)
        map[slotKey] = slot
        if (slotKey !in order) order.add(slotKey)
        return slot
    }

    private fun findUserPokemonByName(rawName: String, pokemonId: Int?): UserPokemonEntity? {
        val selectedPartyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
        for (pool in listOf(selectedPartyEntities, userPokemonCatalog)) {
            if (pool.isEmpty()) continue
            if (pokemonId != null) pool.firstOrNull { it.pokemonId == pokemonId }?.let { return it }
            pool.firstOrNull { u -> u.nickname.isNotBlank() && (u.nickname == rawName || rawName.contains(u.nickname)) }?.let { return it }
        }
        return null
    }

    private fun checkOpponentDisambiguationIfNeeded(rawName: String, slot: MutableTrackedSlot) {
        if (slot.pokemonId != null || rawName in promptedRawNames) return
        val cleanedName = cleanOcrPokemonName(rawName).ifBlank { rawName }
        val rawMatched = matchCatalogByName(cleanedName, isPlayer = false)
        val matched = if (rawMatched.size >= 2) narrowCandidatesByOpponentPreview(rawMatched) else rawMatched
        val selectionIdSet = selectionOpponentIds.toSet()

        // 相手6体リストまたはファジー一致で1体に確定できる場合はポップアップを出さず自動確定
        val autoResolved = resolveUnifiedFormMatch(matched)
            ?: if (matched.isEmpty()) resolveOpponentByPreviewOrFuzzy(cleanedName) else null
        if (autoResolved != null) {
            val baseEntity = MegaStoneHelper.findBaseFormEntity(autoResolved, pokemonCatalog)
            slot.pokemonId = baseEntity.pokemonId
            slot.displayName = baseEntity.pokemonName
            slot.statBelief = PokemonStatBelief.initial(baseEntity)
            lastComputedSignature = ""
            return
        }

        if (matched.size >= 2) {
            promptedRawNames.add(rawName)
            pendingDisambiguationRawName = slot.slotKey
            val prioritized = matched.sortedByDescending { it.pokemonId in selectionIdSet }
            OverlayStateHolder.openDisambiguation(
                title = "「$cleanedName」のフォルムを選択",
                candidates = prioritized.take(6).map { p ->
                    OverlayDisambiguationCandidate(
                        pokemonId = p.pokemonId,
                        displayName = p.pokemonName,
                        detail = if (p.pokemonId in selectionIdSet) "相手6体に存在（図鑑ID: ${p.pokemonId}）" else "図鑑ID: ${p.pokemonId}",
                    )
                },
            )
        } else if (matched.isEmpty() && cleanedName.length >= 2) {
            promptedRawNames.add(rawName)
            pendingDisambiguationRawName = slot.slotKey
            val resolvedOpponentIds = opponentSlots.values.mapNotNull { it.pokemonId }.toSet()
            val previewEntities = selectionOpponentIds.mapNotNull { pokemonById[it] }
            val unresolvedPreview = previewEntities.filter { it.pokemonId !in resolvedOpponentIds }
            val nnSource = when {
                unresolvedPreview.isNotEmpty() -> unresolvedPreview
                previewEntities.isNotEmpty() -> previewEntities
                else -> pokemonCatalog.filterNot { MegaStoneHelper.isMegaFormPokemon(it) }.take(6)
            }
            val isFromPreview = previewEntities.isNotEmpty()
            val baseCatalog = pokemonCatalog.filterNot { MegaStoneHelper.isMegaFormPokemon(it) }
            val skelClean = toKatakanaSkeleton(normalizeForCatalogMatch(cleanedName)).replace("ー", "")
            val dbFuzzy = if (skelClean.length >= 3) {
                baseCatalog
                    .map { it to levenshteinDistance(skelClean, toKatakanaSkeleton(normalizeForCatalogMatch(it.pokemonName)).replace("ー", "")) }
                    .filter { it.second <= 2 }
                    .sortedBy { it.second }
                    .map { it.first }
                    .take(3)
            } else {
                emptyList()
            }
            val mergedCandidates = (dbFuzzy + nnSource).distinctBy { it.pokemonId }.take(8)
            val previewIdSet = previewEntities.map { it.pokemonId }.toSet()
            val candidates = mergedCandidates.map { p ->
                val inPreview = p.pokemonId in previewIdSet
                OverlayDisambiguationCandidate(
                    pokemonId = p.pokemonId,
                    displayName = formatPokemonDisplayName(p.pokemonName),
                    detail = if (inPreview) "相手6体から選択（NN: $cleanedName）" else "OCR近似候補（NN: $cleanedName）",
                )
            }
            if (candidates.isNotEmpty()) {
                OverlayStateHolder.openDisambiguation("「$cleanedName」の正体を選択（NN補正）", candidates)
            }
        }
    }

    private fun matchCatalogByName(rawName: String, isPlayer: Boolean = false): List<PokemonEntity> {
        if (pokemonCatalog.isEmpty() || rawName.isBlank()) return emptyList()
        val normQuery = normalizeForCatalogMatch(rawName)
        if (normQuery.length < 2) return emptyList()

        val baseCatalog = pokemonCatalog.filterNot { MegaStoneHelper.isMegaFormPokemon(it) }
        val exact = baseCatalog.filter { normalizeForCatalogMatch(it.pokemonName) == normQuery }
        if (exact.isNotEmpty()) return exact

        val skelQuery = toKatakanaSkeleton(normQuery)
        val skeletonExact = baseCatalog.filter { toKatakanaSkeleton(normalizeForCatalogMatch(it.pokemonName)) == skelQuery }
        if (skeletonExact.isNotEmpty()) return skeletonExact

        // 長音欠落（例: 「カイリユ」->「カイリュー」）を DB 正規名へ優先一致させる
        val noLongQuery = skelQuery.replace("ー", "")
        if (noLongQuery.length >= 3) {
            val noLongExact = baseCatalog.filter {
                toKatakanaSkeleton(normalizeForCatalogMatch(it.pokemonName)).replace("ー", "") == noLongQuery
            }
            if (noLongExact.isNotEmpty()) return noLongExact
        }

        val priorityPool: List<PokemonEntity> = if (isPlayer) {
            getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                .mapNotNull { pokemonById[it.pokemonId] }
                .map { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
                .distinctBy { it.pokemonId }
        } else {
            selectionOpponentIds.mapNotNull { pokemonById[it] }
                .map { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
                .distinctBy { it.pokemonId }
        }

        if (priorityPool.isNotEmpty()) {
            val maxDistPriority = if (skelQuery.length >= 5) 2 else 1
            val bestPriority = findClosestByEditDistance(skelQuery, priorityPool, maxDistPriority)
            if (bestPriority.isNotEmpty()) return bestPriority
        }

        val contains = baseCatalog.filter {
            val normCand = normalizeForCatalogMatch(it.pokemonName)
            val noLongCand = toKatakanaSkeleton(normCand).replace("ー", "")
            normCand.contains(normQuery) ||
                normQuery.contains(normCand) ||
                (noLongQuery.length >= 3 && (noLongCand.contains(noLongQuery) || noLongQuery.contains(noLongCand)))
        }
        if (contains.isNotEmpty()) return contains

        if (skelQuery.length >= 4) {
            val bestCatalog = findClosestByEditDistance(skelQuery, baseCatalog, maxDist = 1)
            if (bestCatalog.isNotEmpty()) return bestCatalog
        }
        return emptyList()
    }

    private fun findClosestByEditDistance(skelQuery: String, pool: List<PokemonEntity>, maxDist: Int): List<PokemonEntity> {
        var bestDist = Int.MAX_VALUE
        val bestList = mutableListOf<PokemonEntity>()
        for (entity in pool) {
            val skelCand = toKatakanaSkeleton(normalizeForCatalogMatch(entity.pokemonName))
            if (abs(skelCand.length - skelQuery.length) > maxDist) continue
            val d = levenshteinDistance(skelQuery, skelCand)
            if (d <= maxDist) {
                if (d < bestDist) { bestDist = d; bestList.clear(); bestList.add(entity) }
                else if (d == bestDist) bestList.add(entity)
            }
        }
        return bestList
    }

    private fun normalizeForCatalogMatch(raw: String): String {
        val stripped = raw.replace("(通常)", "").replace("（通常）", "")
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            when (ch) {
                ' ', ' ', '・', '．', '.' -> continue
                '一', '―', '‐', '－', '-' -> sb.append('ー')
                in 'ぁ'..'ゖ' -> sb.append((ch.code + 0x60).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun toKatakanaSkeleton(s: String): String {
        val map = mapOf(
            'ガ' to 'カ', 'ギ' to 'キ', 'グ' to 'ク', 'ゲ' to 'ケ', 'ゴ' to 'コ',
            'ザ' to 'サ', 'ジ' to 'シ', 'ズ' to 'ス', 'ゼ' to 'セ', 'ゾ' to 'ソ',
            'ダ' to 'タ', 'ヂ' to 'チ', 'ヅ' to 'ツ', 'デ' to 'テ', 'ド' to 'ト',
            'バ' to 'ハ', 'ビ' to 'ヒ', 'ブ' to 'フ', 'ベ' to 'ヘ', 'ボ' to 'ホ',
            'パ' to 'ハ', 'ピ' to 'ヒ', 'プ' to 'フ', 'ペ' to 'ヘ', 'ポ' to 'ホ',
            'ヴ' to 'ウ', 'ァ' to 'ア', 'ィ' to 'イ', 'ゥ' to 'ウ', 'ェ' to 'エ', 'ォ' to 'オ',
            'ャ' to 'ヤ', 'ュ' to 'ユ', 'ョ' to 'ヨ', 'ッ' to 'ツ',
        )
        return buildString(s.length) { for (ch in s) append(map[ch] ?: ch) }
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    private fun appendTurnLog(line: String) {
        if (line.isBlank() || currentTurnLogs.lastOrNull() == line) return
        currentTurnLogs.add("${currentTurnLogs.size + 1}.$line")
    }

    private fun recordPoint(phaseType: TimelinePhaseType, turn: Int, winRate: Double, logs: List<String>) {
        val playerTeamSnapshots = playerRevealedOrder.take(3).mapNotNull { playerSlots[it]?.toSnapshot() }
        val oppTeamSnapshots = opponentRevealedOrder.take(3).mapNotNull { opponentSlots[it]?.toSnapshot() }
        val payload = TimelineSnapshotPayload(logs, playerTeamSnapshots, oppTeamSnapshots, fieldSummary)
        timelinePoints.add(
            BattleTimelinePointEntity(
                matchId = 0L, sequenceIndex = timelinePoints.size, phaseType = phaseType.name, turnNumber = turn,
                winRate = winRate.coerceIn(0.0, 1.0),
                playerActivePokemonId = playerActiveKey?.let { playerSlots[it]?.let { s -> if (s.isMegaEvolved) s.megaPokemonId ?: s.pokemonId else s.pokemonId } },
                opponentActivePokemonId = opponentActiveKey?.let { opponentSlots[it]?.let { s -> if (s.isMegaEvolved) s.megaPokemonId ?: s.pokemonId else s.pokemonId } },
                playerActionText = playerLastActionText, opponentActionText = opponentLastActionText,
                playerSwitchFromId = playerSwitchFromId, opponentSwitchFromId = opponentSwitchFromId,
                fieldSummary = fieldSummary, snapshotJson = payload.toJsonString(),
            ),
        )
    }

    private fun estimateCurrentWinRate(): Double {
        val pHpSum = (0 until 3).sumOf { idx -> playerRevealedOrder.getOrNull(idx)?.let { playerSlots[it]?.hpPercent } ?: 100 }
        val oHpSum = (0 until 3).sumOf { idx -> opponentRevealedOrder.getOrNull(idx)?.let { opponentSlots[it]?.hpPercent } ?: 100 }
        return (0.50 + ((pHpSum - oHpSum) / 300.0) * 0.45).coerceIn(0.05, 0.95)
    }

    private fun refreshOverlayRecommendations(
        forceRecompute: Boolean = false,
        switchScreenMode: Boolean = false,
        isFreeSwitchIn: Boolean = false,
        isDeadSwap: Boolean = false,
    ) {
        syncBattleIntelToOverlay()
        val state = buildCurrentBattleState()
        if (state == null) {
            deepSearchJob?.cancel()
            OverlayStateHolder.setDeepSearching(false)
            updateFallbackRecommendations()
            return
        }
        val signature = buildStateSignature(state) + "|SW:$switchScreenMode:$isFreeSwitchIn:$isDeadSwap"
        if (!forceRecompute && signature == lastComputedSignature) return
        lastComputedSignature = signature

        val lookup = createTypeLookup()
        val resolver = createTurnResolver(lookup)
        val policy = OpponentPolicy(resolver, lookup, policyProfile)
        val evaluator = MatchEvaluator(resolver)
        val engine = ExpectimaxEngine(resolver, policy, evaluator)

        // パーティ全体の持ち物排他・役割バランスを考慮した上位3仮説（世界線）を生成
        val hypotheses = buildOpponentHypotheses(state)

        deepSearchJob?.cancel()
        val expectedSig = signature
        OverlayStateHolder.setDeepSearching(true)

        deepSearchJob = aiScope.launch {
            var completedAny = false
            val onDepth: (Int, List<ActionEvaluation>) -> Unit = { completedDepth, evals ->
                    if (isActive && expectedSig == lastComputedSignature && evals.isNotEmpty()) {
                        completedAny = true
                        val stillSearching = completedDepth < DEEP_SEARCH_MAX_DEPTH
                        val hypTag = if (hypotheses.size > 1) " / ${hypotheses.size}仮説" else ""
                        OverlayStateHolder.updateActionRankings(
                            rankings = formatOverlayRankings(state, resolver, evals),
                            rateLabel = "$rateProfileLabel [深度$completedDepth$hypTag]",
                            searchDepth = completedDepth,
                            isDeepSearching = stillSearching,
                        )
                    }
                }
            val effectiveSwitchOnly = switchScreenMode || state.player.active.isFainted
            if (effectiveSwitchOnly) {
                engine.evaluateSwitchCandidatesAcrossHypotheses(
                    hypotheses = hypotheses,
                    isFreeSwitchIn = isFreeSwitchIn || state.player.active.isFainted,
                    depth = DEEP_SEARCH_MAX_DEPTH,
                    timeLimitMs = DEEP_SEARCH_TIMEOUT_MS,
                    shouldCancel = { !isActive || expectedSig != lastComputedSignature },
                    onDepthCompleted = onDepth,
                )
            } else {
                engine.evaluatePlayerActionsAcrossHypotheses(
                    hypotheses = hypotheses,
                    depth = DEEP_SEARCH_MAX_DEPTH,
                    timeLimitMs = DEEP_SEARCH_TIMEOUT_MS,
                    shouldCancel = { !isActive || expectedSig != lastComputedSignature },
                    onDepthCompleted = onDepth,
                )
            }
            if (isActive && expectedSig == lastComputedSignature) {
                OverlayStateHolder.setDeepSearching(false)
                if (!completedAny) {
                    updateFallbackRecommendations()
                }
            }
        }
    }

    private fun buildOpponentHypotheses(baseState: BattleState): List<WeightedBattleState> {
        val oppTeam = baseState.opponent.team
        if (oppTeam.isEmpty()) {
            return listOf(WeightedBattleState(state = baseState, probability = 1.0))
        }

        val slotByTeamIdx = oppTeam.map { mon ->
            val targetKey = canonicalSpeciesKey(mon.participant.pokemon.pokemonId)
            opponentSlots.values.firstOrNull { s ->
                val sid = s.pokemonId ?: return@firstOrNull false
                canonicalSpeciesKey(sid) == targetKey
            }
        }

        val otherOppMegaEvolved = opponentSlots.values.any { it.isMegaEvolved }
        val leadSlotKey = opponentRevealedOrder.firstOrNull()

        val observations = oppTeam.mapIndexed { idx, mon ->
            val pk = mon.participant.pokemon
            val basePk = MegaStoneHelper.findBaseFormEntity(pk, pokemonCatalog)
            val slot = slotByTeamIdx[idx]
            val prior = metaPriorRegistry.find(pk.pokemonId, pk.pokemonName)
                ?: metaPriorRegistry.find(basePk.pokemonId, basePk.pokemonName)
            val spStat = null
            val rawItem = mon.participant.itemName?.trim()?.takeIf { it.isNotEmpty() }
            val confirmedItem = slot?.revealedItem?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (mon.isRevealedInMatch && rawItem != null && mon.hasMegaEvolved) rawItem else null
            val isLeadSlot = (slot != null && leadSlotKey != null && slot.slotKey == leadSlotKey) ||
                (leadSlotKey == null && idx == baseState.opponent.activeIndex)
            OpponentMemberObservation(
                slotIndex = idx,
                pokemon = pk,
                metaPrior = prior,
                confirmedItemName = confirmedItem,
                currentEstimatedItemName = rawItem,
                selfPlayStat = spStat,
                revealedMoveNames = slot?.revealedMoves?.toSet().orEmpty(),
                isLead = isLeadSlot,
                excludedItems = slot?.let { s ->
                    s.revealedItem?.let { s.ruledOutItems.remove(it) }
                    s.ruledOutItems.toSet()
                }.orEmpty(),
                excludeMegaStones = otherOppMegaEvolved && slot?.isMegaEvolved != true,
            )
        }

        val teamHypotheses = OpponentTeamHypothesisBuilder.buildTopHypotheses(
            members = observations,
            maxHypotheses = 3,
            maxCandidatesPerMember = 3,
        )
        if (teamHypotheses.isEmpty()) {
            return listOf(WeightedBattleState(state = baseState, probability = 1.0))
        }

        return teamHypotheses.map { hyp ->
            val adjustedMembers = oppTeam.mapIndexed { idx, mon ->
                val memberHyp = hyp.membersBySlot[idx] ?: return@mapIndexed mon
                val slot = slotByTeamIdx[idx]
                val effectiveHypItem = if (slot?.itemConsumed == true) null else memberHyp.itemName

                // 1. 配分(spreadHint)を statBelief の制約と矛盾しない範囲で participant へ反映
                var nextParticipant = if (effectiveHypItem == mon.participant.itemName) {
                    mon.participant
                } else {
                    mon.participant.copy(itemName = effectiveHypItem)
                }
                val spreadHint = memberHyp.spreadHint
                if (spreadHint != null) {
                    val belief = slot?.statBelief ?: PokemonStatBelief.initial(mon.participant.pokemon)
                    val (estEv, estNature) = belief.toEstimatedEvAndNature(spreadHint)
                    nextParticipant = nextParticipant.copy(
                        ev = estEv,
                        nature = estNature,
                    )
                }

                // 最大HPが変わった場合も現在HP割合（およびひんし状態）を維持
                val newMaxHp = nextParticipant.actualStats.hp.coerceAtLeast(1)
                val nextCurrentHp = when {
                    mon.currentHp <= 0 -> 0
                    slot != null -> ((newMaxHp * slot.hpPercent) / 100.0).roundToInt().coerceIn(1, newMaxHp)
                    else -> {
                        val prevMaxHp = mon.maxHp.coerceAtLeast(1)
                        ((mon.currentHp.toDouble() / prevMaxHp) * newMaxHp).roundToInt().coerceIn(1, newMaxHp)
                    }
                }

                // 2. 仮説の技構成(moveNames)を観測済み技とマージして反映
                val hypMoveEntities = memberHyp.moveNames.mapNotNull { moveByName[it] }
                val mergedRawMoves = if (hypMoveEntities.isNotEmpty()) {
                    val revealedEntities = slot?.revealedMoves?.mapNotNull { moveByName[it] }.orEmpty()
                    (revealedEntities + hypMoveEntities + mon.moves).distinctBy { it.moveId }.take(4)
                } else {
                    mon.moves
                }

                // 3. 持ち物・状態変化（チョッキ/ちょうはつ/アンコール/こだわり拘束）との整合を反映
                var nextMoves = if (slot != null) {
                    filterMovesByVolatileState(slot, mergedRawMoves, effectiveHypItem)
                } else if (effectiveHypItem.orEmpty().contains("チョッキ")) {
                    mergedRawMoves.filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }.ifEmpty { mergedRawMoves }
                } else {
                    mergedRawMoves
                }

                var nextLockedMoveId = mon.lockedMoveId
                if (
                    slot != null &&
                    !slot.itemConsumed &&
                    isChoiceItemName(effectiveHypItem) &&
                    slot.usedMovesSinceSwitchIn.size == 1 &&
                    !slot.lastMoveName.isNullOrBlank()
                ) {
                    val locked = findMoveByFuzzyName(slot.lastMoveName!!, nextMoves)
                        ?: findMoveByFuzzyName(slot.lastMoveName!!, mergedRawMoves)
                    if (locked != null) {
                        nextMoves = listOf(locked)
                        nextLockedMoveId = locked.moveId
                    }
                } else if (!isChoiceItemName(effectiveHypItem)) {
                    nextLockedMoveId = null
                }

                mon.copy(
                    participant = nextParticipant,
                    currentHp = nextCurrentHp,
                    moves = nextMoves,
                    lockedMoveId = nextLockedMoveId,
                )
            }
            val adjustedState = baseState.copy(
                opponent = baseState.opponent.copy(team = adjustedMembers),
            )
            WeightedBattleState(
                state = adjustedState,
                probability = hyp.probability,
                label = hyp.summaryLabel,
            )
        }
    }

    private fun buildCurrentBattleState(): BattleState? {
        if (!isCatalogLoaded || pokemonById.isEmpty()) return null
        val pActiveKey = playerActiveKey ?: return null
        val oActiveKey = opponentActiveKey ?: return null
        val pKeys = playerRevealedOrder.ifEmpty { listOf(pActiveKey) }
        val oKeys = opponentRevealedOrder.ifEmpty { listOf(oActiveKey) }

        val pTeam = mutableListOf<BattlePokemonState>()
        var pActiveIdx = 0
        val allowedKeys = allowedPlayerBaseIds()
        val filteredPKeys = if (allowedKeys.isNotEmpty()) {
            pKeys.filter { k ->
                val pid = playerSlots[k]?.pokemonId
                val baseId = pid?.let { id ->
                    pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
                }
                baseId != null && baseId in allowedKeys
            }.ifEmpty { listOf(pActiveKey) }
        } else pKeys

        for (key in filteredPKeys) {
            val slot = playerSlots[key] ?: continue
            val built = buildBattlePokemonFromSlot(slot, isPlayer = true) ?: continue
            val bKey = canonicalSpeciesKey(built.participant.pokemon.pokemonId)
            if (pTeam.any { canonicalSpeciesKey(it.participant.pokemon.pokemonId) == bKey }) continue
            if (key == pActiveKey) pActiveIdx = pTeam.size
            pTeam.add(built)
            if (pTeam.size >= 3) break
        }
        if (pTeam.isEmpty()) {
            playerSlots[pActiveKey]?.let { buildBattlePokemonFromSlot(it, isPlayer = true) }?.let {
                pTeam.add(it); pActiveIdx = 0
            }
        }

        if (pTeam.size < 3) {
            val existingBaseIds = pTeam.map { MegaStoneHelper.findBaseFormEntity(it.participant.pokemon, pokemonCatalog).pokemonId }.toMutableSet()
            val selectedPartyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
            val candidateEntities = if (confirmedPlayerSelectionIds.size == 3) {
                val allowed = confirmedPlayerSelectionIds.toSet()
                selectedPartyEntities.filter { it.pokemonId in allowed }
            } else selectedPartyEntities
            for (userEntity in candidateEntities) {
                if (pTeam.size >= 3) break
                if (userEntity.pokemonId in existingBaseIds) continue
                val benchPokemon = buildBattlePokemonFromUserEntity(userEntity, isRevealedInMatch = false) ?: continue
                pTeam.add(benchPokemon); existingBaseIds.add(userEntity.pokemonId)
            }
        }

        val oTeam = mutableListOf<BattlePokemonState>()
        var oActiveIdx = 0
        var oActiveFound = false
        for (key in oKeys) {
            val slot = opponentSlots[key] ?: continue
            val built = buildBattlePokemonFromSlot(slot, isPlayer = false) ?: continue
            if (key == oActiveKey) {
                oActiveIdx = oTeam.size
                oActiveFound = true
            }
            oTeam.add(built)
        }
        if (oActiveKey != null && !oActiveFound) {
            OverlayStateHolder.setStatusNote("相手の正体が未確定のため評価待機中（補正から選択してください）")
            return null
        }

        if (oTeam.size < 3 && selectionOpponentIds.isNotEmpty()) {
            val revealedOppIds = oTeam.map { MegaStoneHelper.findBaseFormEntity(it.participant.pokemon, pokemonCatalog).pokemonId }.toSet()
            for ((entity, probability) in predictOpponentBackline(revealedOppIds, 3 - oTeam.size)) {
                oTeam.add(buildBattlePokemonFromMaster(entity, isRevealedInMatch = false, presenceProbability = probability))
            }
        }

        if (pTeam.isEmpty() || oTeam.isEmpty()) return null

        applyImposterOnActivePair(pTeam, pActiveIdx, oTeam, oActiveIdx)

        return BattleState(
            player = TeamState(
                pTeam,
                pActiveIdx,
                hasStealthRock = playerHasStealthRock,
                reflectTurns = playerReflectTurns,
                lightScreenTurns = playerLightScreenTurns,
                auroraVeilTurns = playerAuroraVeilTurns,
                tailwindTurns = playerTailwindTurns,
                hasUsedMegaEvolution = playerSlots.values.any { it.isMegaEvolved },
            ),
            opponent = TeamState(
                oTeam,
                oActiveIdx,
                previewPokemonIds = selectionOpponentIds,
                hasStealthRock = opponentHasStealthRock,
                reflectTurns = opponentReflectTurns,
                lightScreenTurns = opponentLightScreenTurns,
                auroraVeilTurns = opponentAuroraVeilTurns,
                tailwindTurns = opponentTailwindTurns,
                hasUsedMegaEvolution = opponentSlots.values.any { it.isMegaEvolved },
            ),
            turn = turnNumber.coerceAtLeast(1),
            field = currentFieldState(),
        )
    }

    private fun applyImposterOnActivePair(
        pTeam: MutableList<BattlePokemonState>,
        pActiveIdx: Int,
        oTeam: MutableList<BattlePokemonState>,
        oActiveIdx: Int,
    ) {
        val pMon = pTeam.getOrNull(pActiveIdx) ?: return
        val oMon = oTeam.getOrNull(oActiveIdx) ?: return
        val newP = transformByImposterIfNeeded(pMon, oMon)
        val newO = transformByImposterIfNeeded(oMon, pMon)
        if (newP !== pMon) pTeam[pActiveIdx] = newP
        if (newO !== oMon) oTeam[oActiveIdx] = newO
    }

    private fun transformByImposterIfNeeded(
        self: BattlePokemonState,
        target: BattlePokemonState,
    ): BattlePokemonState {
        val isImposter = self.participant.abilityName == "かわりもの" ||
            (self.participant.pokemon.pokemonId == 100132 && self.participant.abilityName != "じゅうなん")
        if (!isImposter || self.isFainted || target.isFainted || target.substituteHp > 0) return self
        if (target.participant.pokemon.pokemonId == 100132) return self
        val tp = target.participant.pokemon
        val copiedPokemon = self.participant.pokemon.copy(
            type1Id = tp.type1Id,
            type2Id = tp.type2Id,
            baseAtk = tp.baseAtk,
            baseDef = tp.baseDef,
            baseSpa = tp.baseSpa,
            baseSpd = tp.baseSpd,
            baseSpe = tp.baseSpe,
        )
        val copiedEv = target.participant.ev.copy(hp = self.participant.ev.hp)
        return self.copy(
            participant = self.participant.copy(
                pokemon = copiedPokemon,
                ev = copiedEv,
                nature = target.participant.nature,
                abilityName = target.participant.abilityName ?: self.participant.abilityName,
                attackRank = target.participant.attackRank,
                defenseRank = target.participant.defenseRank,
                spAttackRank = target.participant.spAttackRank,
                spDefenseRank = target.participant.spDefenseRank,
                speedRank = target.participant.speedRank,
            ),
            moves = if (target.moves.isNotEmpty()) target.moves else self.moves,
        )
    }

    private fun predictOpponentBackline(revealedOpponentIds: Set<Int>, missingSlots: Int): List<Pair<PokemonEntity, Double>> {
        if (missingSlots <= 0 || selectionOpponentIds.isEmpty()) return emptyList()
        val candidates = selectionOpponentIds.filterNot { it in revealedOpponentIds }.mapNotNull { pokemonById[it] }
        if (candidates.isEmpty()) return emptyList()

        val playerPoolIds = confirmedPlayerSelectionIds.ifEmpty {
            getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId).map { it.pokemonId }
        }
        val playerEntities = playerPoolIds.mapNotNull { pokemonById[it] }
        val revealedOppEntities = revealedOpponentIds.mapNotNull { pokemonById[it] }
        val revealedOppPriors = revealedOppEntities.mapNotNull { metaPriorRegistry.find(it.pokemonId, it.pokemonName) }
        val trendWeight = settingsRepo.settings.value.metaBlendPreset.trendBonusWeight
        val typeLookup = createTypeLookup()

        val scored = candidates.map { cand ->
            var score = 1.0
            val candPrior = metaPriorRegistry.find(cand.pokemonId, cand.pokemonName)
            score += when (candPrior?.rank) {
                null -> 0.10; in 1..10 -> 0.85; in 11..30 -> 0.60; in 31..60 -> 0.35; else -> 0.15
            }
            if (candPrior != null && candPrior.trendScore > 0.0) {
                score += (candPrior.trendScore * trendWeight * 4.0).coerceAtMost(0.60)
            }
            var synergyBonus = 0.0
            for (rPrior in revealedOppPriors) {
                val directRate = rPrior.teammateRates[cand.pokemonName]
                if (directRate != null) {
                    val norm = if (directRate > 1.0) directRate / 100.0 else directRate
                    synergyBonus += (norm * 1.4).coerceAtMost(0.8)
                } else if (cand.pokemonName in rPrior.topTeammates) synergyBonus += 0.35
            }
            score += synergyBonus
            if (playerEntities.isNotEmpty()) {
                val avgEdge = playerEntities.map { pEnt ->
                    val atk1 = typeLookup.getMultiplier(cand.type1Id, pEnt.type1Id, pEnt.type2Id)
                    val atk2 = cand.type2Id?.let { typeLookup.getMultiplier(it, pEnt.type1Id, pEnt.type2Id) } ?: 0.0
                    val def1 = typeLookup.getMultiplier(pEnt.type1Id, cand.type1Id, cand.type2Id)
                    val def2 = pEnt.type2Id?.let { typeLookup.getMultiplier(it, cand.type1Id, cand.type2Id) } ?: 0.0
                    (maxOf(atk1, atk2) - maxOf(def1, def2)) * 0.35
                }.average()
                score += avgEdge.coerceIn(-0.4, 0.9)
            }
            if (revealedOppEntities.isNotEmpty() && playerEntities.isNotEmpty()) {
                val activeThreatTypes = playerEntities.flatMap { listOfNotNull(it.type1Id, it.type2Id) }.distinct()
                var coverCount = 0
                for (threatType in activeThreatTypes) {
                    val hurtsRevealed = revealedOppEntities.any { typeLookup.getMultiplier(threatType, it.type1Id, it.type2Id) >= 2.0 }
                    val resistedByCand = typeLookup.getMultiplier(threatType, cand.type1Id, cand.type2Id) <= 0.5
                    if (hurtsRevealed && resistedByCand) coverCount += 1
                }
                score += (coverCount * 0.20).coerceAtMost(0.6)
            }
            cand to score.coerceAtLeast(0.1)
        }.sortedByDescending { it.second }

        val totalScore = scored.sumOf { it.second }.coerceAtLeast(1e-6)
        return scored.take(missingSlots).map { (entity, s) -> entity to ((s / totalScore) * missingSlots.toDouble()).coerceIn(0.28, 0.92) }
    }

    private fun buildBattlePokemonFromSlot(slot: MutableTrackedSlot, isPlayer: Boolean): BattlePokemonState? {
        val pid = slot.pokemonId ?: return null
        val rawBase = pokemonById[pid] ?: return null
        val basePokemon = MegaStoneHelper.findBaseFormEntity(rawBase, pokemonCatalog)

        val dbMegaEntity = if (slot.isMegaEvolved) {
            slot.megaPokemonId?.let { pokemonById[it] }
                ?: MegaStoneHelper.resolveMegaFormEntity(basePokemon, slot.revealedItem, pokemonCatalog)?.also {
                    slot.megaPokemonId = it.pokemonId
                    slot.megaDisplayName = formatPokemonDisplayName(it.pokemonName)
                }
        } else null
        val activeMegaForm = if (slot.isMegaEvolved && dbMegaEntity == null) {
            slot.megaForm ?: megaFormRegistry.findMegaForm(basePokemon.pokemonId, basePokemon.pokemonName, slot.revealedItem).also { slot.megaForm = it }
        } else null

        val nonMegaEntity = if (!slot.isMegaEvolved) resolveSlotActiveEntity(slot) ?: basePokemon else basePokemon
        val pokemon = dbMegaEntity ?: activeMegaForm?.applyTo(basePokemon) ?: nonMegaEntity
        val userEntity = if (isPlayer) findUserPokemonByName(slot.displayName, basePokemon.pokemonId) else null

        val isBurned = slot.statusCondition == "やけど"
        val isParalyzed = slot.statusCondition == "まひ"
        val megaAbilityName = when {
            dbMegaEntity != null -> dbMegaEntity.ability1Id?.let { abilityById[it]?.abilityName }
            activeMegaForm != null -> activeMegaForm.ability1Id?.let { abilityById[it]?.abilityName }
            else -> null
        }

        val participant = if (userEntity != null) {
            val resolvedItem = if (slot.itemConsumed) null else slot.revealedItem ?: userEntity.itemId?.let { itemById[it]?.itemName }
            val resolvedAbility = megaAbilityName ?: slot.revealedAbility ?: (userEntity.abilityId ?: pokemon.ability1Id)?.let { abilityById[it]?.abilityName }
            BattleParticipant(
                pokemon = pokemon, level = userEntity.level, iv = StatSet.MAX_IV,
                ev = StatSet.normalizePoints(userEntity.toEvStatSet()),
                nature = MasterDataMapper.toNatureModifier(natureById[userEntity.natureId]),
                attackRank = slot.attackRank, defenseRank = slot.defenseRank,
                spAttackRank = slot.spAttackRank, spDefenseRank = slot.spDefenseRank, speedRank = slot.speedRank,
                isBurned = isBurned, isParalyzed = isParalyzed, statusCondition = slot.statusCondition,
                itemName = resolvedItem, abilityName = resolvedAbility,
            )
        } else {
            val prior = metaPriorRegistry.find(basePokemon.pokemonId, basePokemon.pokemonName)
            val belief = if (!isPlayer) {
                val b = ensureOpponentBelief(slot)
                if (b != null && b.pokemon.baseSpe != pokemon.baseSpe) b.withMegaForm(pokemon).also { slot.statBelief = it } else b
            } else PokemonStatBelief.initial(pokemon)
            val (ev, nature) = belief?.toEstimatedEvAndNature(prior?.spreads?.firstOrNull())
                ?: (StatSet(2, 32, 0, 0, 0, 32) to NatureModifier(null, null))
            val resolvedItem = if (slot.itemConsumed) null else slot.revealedItem ?: slot.suspectedItem ?: prior?.topItems?.firstOrNull()
            val resolvedAbility = megaAbilityName ?: slot.revealedAbility ?: prior?.topAbilities?.firstOrNull() ?: pokemon.ability1Id?.let { abilityById[it]?.abilityName }
            BattleParticipant(
                pokemon = pokemon, level = 50, iv = StatSet.MAX_IV, ev = ev, nature = nature,
                attackRank = slot.attackRank, defenseRank = slot.defenseRank,
                spAttackRank = slot.spAttackRank, spDefenseRank = slot.spDefenseRank, speedRank = slot.speedRank,
                isBurned = isBurned, isParalyzed = isParalyzed, statusCondition = slot.statusCondition,
                itemName = resolvedItem, abilityName = resolvedAbility,
            )
        }

        val maxHp = participant.actualStats.hp.coerceAtLeast(1)
        val currentHp = when {
            isPlayer && slot.currentHpExact != null -> slot.currentHpExact!!.coerceIn(0, maxHp)
            else -> ((maxHp * slot.hpPercent) / 100.0).roundToInt().coerceIn(0, maxHp)
        }

        val revealedMoveEntities = slot.revealedMoves.mapNotNull { moveByName[it] }
        val registeredMoves = userEntity?.moveIds()?.mapNotNull { it?.let(moveById::get) }.orEmpty()
        val priorMoves = if (!isPlayer) metaPriorRegistry.find(basePokemon.pokemonId, basePokemon.pokemonName)?.topMoves?.mapNotNull { moveByName[it] }.orEmpty() else emptyList()

        val rawMoves = when {
            registeredMoves.isNotEmpty() -> if (revealedMoveEntities.isEmpty()) registeredMoves else (revealedMoveEntities + registeredMoves).distinctBy { it.moveId }.take(4)
            revealedMoveEntities.size >= 4 -> revealedMoveEntities.take(4)
            else -> (revealedMoveEntities + priorMoves + pickDefaultMovesForPokemon(pokemon)).distinctBy { it.moveId }.take(4)
        }
        val activeItemForLock = if (slot.itemConsumed) null else participant.itemName
        val resolvedEncoreMove = if (slot.encoreTurns > 0 && !slot.encoreMoveName.isNullOrBlank()) {
            findMoveByFuzzyName(slot.encoreMoveName!!, rawMoves)
        } else null
        val resolvedChoiceMove = if (!slot.choiceLockedMoveName.isNullOrBlank() && isChoiceItemName(activeItemForLock)) {
            findMoveByFuzzyName(slot.choiceLockedMoveName!!, rawMoves)
        } else null
        val resolvedEncoreMoveId = resolvedEncoreMove?.moveId
        val resolvedLockedMoveId = resolvedChoiceMove?.moveId

        val effectiveMoves = filterMovesByVolatileState(slot, rawMoves, participant.itemName)
        val battleDisplayName = if (slot.isMegaEvolved) {
            slot.megaDisplayName ?: dbMegaEntity?.pokemonName?.let(::formatPokemonDisplayName)
            ?: activeMegaForm?.let { "メガ${slot.displayName}${it.variant}" } ?: slot.displayName
        } else slot.displayName

        return BattlePokemonState(
            displayName = battleDisplayName,
            participant = participant,
            currentHp = currentHp,
            moves = effectiveMoves,
            revealedMoveIds = revealedMoveEntities.map { it.moveId }.toSet(),
            isRevealedInMatch = true,
            presenceProbability = 1.0,
            hasMegaEvolved = slot.isMegaEvolved,
            lockedMoveId = resolvedLockedMoveId,
            encoreTurns = slot.encoreTurns,
            encoreMoveId = resolvedEncoreMoveId,
            tauntTurns = slot.tauntTurns,
            substituteHp = if (slot.hasSubstitute) (participant.actualStats.hp / 4).coerceAtLeast(1) else 0,
        )
    }

    private fun normalizeMoveKana(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            if (ch.isWhitespace() || ch == '・' || ch == '!' || ch == '！' || ch == 'ー' || ch == '-') continue
            val mapped = when (ch) {
                'ガ' -> 'カ'; 'ギ' -> 'キ'; 'グ' -> 'ク'; 'ゲ' -> 'ケ'; 'ゴ' -> 'コ'
                'ザ' -> 'サ'; 'ジ' -> 'シ'; 'ズ' -> 'ス'; 'ゼ' -> 'セ'; 'ゾ' -> 'ソ'
                'ダ' -> 'タ'; 'ヂ' -> 'チ'; 'ヅ' -> 'ツ'; 'デ' -> 'テ'; 'ド' -> 'ト'
                'バ', 'パ' -> 'ハ'; 'ビ', 'ピ' -> 'ヒ'; 'ブ', 'プ' -> 'フ'; 'ベ', 'ペ' -> 'ヘ'; 'ボ', 'ポ' -> 'ホ'
                'ヴ' -> 'ウ'
                'が' -> 'か'; 'ぎ' -> 'き'; 'ぐ' -> 'く'; 'げ' -> 'け'; 'ご' -> 'こ'
                'ざ' -> 'さ'; 'じ' -> 'し'; 'ず' -> 'す'; 'ぜ' -> 'せ'; 'ぞ' -> 'そ'
                'だ' -> 'た'; 'ぢ' -> 'ち'; 'づ' -> 'つ'; 'で' -> 'て'; 'ど' -> 'と'
                'ば', 'ぱ' -> 'は'; 'び', 'ぴ' -> 'ひ'; 'ぶ', 'ぷ' -> 'ふ'; 'べ', 'ぺ' -> 'へ'; 'ぼ', 'ぽ' -> 'ほ'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun simpleEditDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun findMoveByFuzzyName(rawName: String, candidates: List<MoveEntity>): MoveEntity? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty() || candidates.isEmpty()) return null
        candidates.firstOrNull { it.moveName == trimmed }?.let { return it }
        val normTarget = normalizeMoveKana(trimmed)
        if (normTarget.isEmpty()) return null
        candidates.firstOrNull { normalizeMoveKana(it.moveName) == normTarget }?.let { return it }
        val maxDist = if (normTarget.length >= 6) 2 else if (normTarget.length >= 4) 1 else 0
        if (maxDist == 0) return null
        return candidates
            .map { it to simpleEditDistance(normTarget, normalizeMoveKana(it.moveName)) }
            .filter { it.second <= maxDist }
            .minByOrNull { it.second }
            ?.first
    }

    private fun resolveCanonicalMoveName(rawName: String, slot: MutableTrackedSlot, isPlayer: Boolean): String {
        if (isPlayer) {
            val slotBaseId = slot.pokemonId?.let { id ->
                pokemonById[id]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: id
            }
            val partyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
            val ue = partyEntities.firstOrNull { candidate ->
                val cBaseId = pokemonById[candidate.pokemonId]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog).pokemonId } ?: candidate.pokemonId
                (slotBaseId != null && cBaseId == slotBaseId) ||
                    formatPokemonDisplayName(pokemonById[candidate.pokemonId]?.pokemonName.orEmpty()) == slot.displayName
            }
            val regMoves = ue?.moveIds()?.mapNotNull { it?.let(moveById::get) }.orEmpty()
            findMoveByFuzzyName(rawName, regMoves)?.let { return it.moveName }
        }
        findMoveByFuzzyName(rawName, moveCatalog)?.let { return it.moveName }
        return rawName
    }

    private fun filterMovesByVolatileState(slot: MutableTrackedSlot, moves: List<MoveEntity>, resolvedItemName: String?): List<MoveEntity> {
        var filtered = moves
        val activeItem = if (slot.itemConsumed) null else resolvedItemName
        if (slot.encoreTurns > 0 && !slot.encoreMoveName.isNullOrBlank()) {
            val locked = findMoveByFuzzyName(slot.encoreMoveName!!, filtered)
            if (locked != null) return listOf(locked)
        }
        if (!slot.choiceLockedMoveName.isNullOrBlank() && isChoiceItemName(activeItem)) {
            val locked = findMoveByFuzzyName(slot.choiceLockedMoveName!!, filtered)
            if (locked != null) return listOf(locked)
        }
        if (slot.tauntTurns > 0 || activeItem.orEmpty().contains("チョッキ")) {
            val attacksOnly = filtered.filter { (it.power ?: 0) > 0 && !it.category.contains("変化") }
            if (attacksOnly.isNotEmpty()) filtered = attacksOnly
        }
        if (slot.turnsOnField > 0) {
            val withoutFirstTurnOnly = filtered.filterNot { it.moveName == "ねこだまし" || it.moveName == "であいがしら" }
            if (withoutFirstTurnOnly.isNotEmpty()) filtered = withoutFirstTurnOnly
        }
        return filtered
    }

    private fun pickDefaultMovesForPokemon(pokemon: PokemonEntity): List<MoveEntity> {
        val preferredCategory = if (pokemon.baseAtk >= pokemon.baseSpa) "物理" else "特殊"
        val stabTypes = setOfNotNull(pokemon.type1Id, pokemon.type2Id)
        val stabMoves = moveCatalog.filter { it.typeId in stabTypes && (it.power ?: 0) in 60..120 && it.category.contains(preferredCategory) }.sortedByDescending { it.power ?: 0 }.take(2)
        val coverageMoves = moveCatalog.filter { it.typeId !in stabTypes && (it.power ?: 0) in 75..100 && it.category.contains(preferredCategory) }.sortedByDescending { it.power ?: 0 }.take(2)
        val combined = (stabMoves + coverageMoves).distinctBy { it.moveId }
        return if (combined.isNotEmpty()) combined else moveCatalog.filter { (it.power ?: 0) > 0 }.take(4)
    }

    private fun formatOverlayRankings(state: BattleState, resolver: TurnResolver, evaluations: List<ActionEvaluation>): List<OverlayActionRank> {
        val pActive = state.player.active
        val oActive = state.opponent.active
        val oSpeed = oActive.computeEffectiveSpeed(state.field, state.opponent)
        val trickRoom = state.field.trickRoomTurns > 0
        val megaLookup = createMegaLookup()

        return evaluations.take(3).mapIndexed { index, eval ->
            val scoreText = String.format("%.1f%%", (eval.expectedWinRate * 100.0).coerceIn(0.0, 100.0))
            val reason = when (val act = eval.action) {
                is BattleAction.UseMove -> {
                    val effectivePlayer = if (act.shouldMegaEvolve && !state.player.hasUsedMegaEvolution && !pActive.hasMegaEvolved) {
                        megaLookup.evolve(pActive)?.copy(hasMegaEvolved = true) ?: pActive
                    } else {
                        pActive
                    }
                    val topOppAction = eval.branches.maxByOrNull { it.opponentAction.probability }?.opponentAction?.action
                    val pPrio = resolver.effectivePriority(effectivePlayer, act.move)
                    val oPrio = (topOppAction as? BattleAction.UseMove)?.let { resolver.effectivePriority(oActive, it.move) } ?: 0
                    val pSpeed = effectivePlayer.computeEffectiveSpeed(state.field, state.player)
                    val speedTag = when {
                        pPrio > oPrio -> "先制"
                        pPrio < oPrio -> "後攻"
                        pSpeed == oSpeed -> "同速"
                        (if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed) -> "先制"
                        else -> "後攻"
                    }
                    val dmg = resolver.calculateDamage(
                        attacker = effectivePlayer,
                        defender = oActive,
                        move = act.move,
                        field = state.field,
                        defenderTeam = state.opponent,
                    )
                    val minPct = ((dmg.rolls.minOrNull() ?: 0) * 100.0 / oActive.maxHp).roundToInt()
                    val maxPct = ((dmg.rolls.maxOrNull() ?: 0) * 100.0 / oActive.maxHp).roundToInt()
                    if (maxPct > 0) {
                        val pivotTag = if (act.move.moveName in PIVOT_MOVES) "・交代" else ""
                        "$speedTag$pivotTag / 目安 $minPct〜$maxPct%"
                    } else {
                        val topOpp = topOppAction?.label ?: "変化技"
                        "$speedTag / 想定: $topOpp"
                    }
                }
                is BattleAction.SwitchTo -> {
                    val topOpp = eval.branches.maxByOrNull { it.opponentAction.probability }?.opponentAction?.action?.label ?: "相手行動"
                    "受け出し / 相手想定: $topOpp"
                }
            }
            OverlayActionRank(index + 1, eval.action.label, scoreText, reason)
        }
    }

    private fun buildStateSignature(state: BattleState): String {
        val pPart = state.player.team.joinToString(",") { formatPokemonSig(it) }
        val oPart = state.opponent.team.joinToString(",") { formatPokemonSig(it) }
        val f = state.field
        val fieldSig = "${f.weather.name}:${f.weatherTurns}|${f.terrain.name}:${f.terrainTurns}|TR${f.trickRoomTurns}|" +
                "P:${state.player.hasStealthRock}:${state.player.reflectTurns}:${state.player.lightScreenTurns}:${state.player.auroraVeilTurns}:${state.player.tailwindTurns}|" +
                "O:${state.opponent.hasStealthRock}:${state.opponent.reflectTurns}:${state.opponent.lightScreenTurns}:${state.opponent.auroraVeilTurns}:${state.opponent.tailwindTurns}"
        return "${state.turn}|${state.player.activeIndex}|${state.opponent.activeIndex}|$pPart|$oPart|$fieldSig|${policyProfile.tierKey}"
    }

    private fun formatPokemonSig(p: BattlePokemonState): String {
        val part = p.participant
        val pk = part.pokemon
        val ev = part.ev
        val probInt = (p.presenceProbability * 100).roundToInt()
        val movesSig = p.moves.joinToString("/") { it.moveId.toString() }
        return "${pk.pokemonId}:${pk.type1Id}:${pk.type2Id}:${pk.baseAtk}:${pk.baseSpa}:${pk.baseSpe}:" +
                "${ev.hp}/${ev.attack}/${ev.defense}/${ev.spAttack}/${ev.spDefense}/${ev.speed}:" +
                "${part.nature.up?.name.orEmpty()}:${p.currentHp}:${p.revealedMoveIds.size}:$movesSig:" +
                "${part.attackRank}/${part.defenseRank}/${part.spAttackRank}/${part.spDefenseRank}/${part.speedRank}:" +
                "${part.statusCondition.orEmpty()}:${part.itemName.orEmpty()}:${part.abilityName.orEmpty()}:" +
                "${p.isRevealedInMatch}:$probInt"
    }

    private fun createTurnResolver(lookup: TypeChartLookup = createTypeLookup()): TurnResolver {
        return TurnResolver(
            typeChart = lookup,
            statusCatalog = statusById,
            megaEvolutionLookup = createMegaLookup(),
        )
    }

    private fun createMegaLookup(): MegaEvolutionLookup {
        return MegaEvolutionLookup { pokemon ->
            val spec = megaFormRegistry.findMegaForm(
                basePokemonId = pokemon.participant.pokemon.pokemonId,
                pokemonName = pokemon.displayName,
                megaStoneName = pokemon.participant.itemName,
            ) ?: return@MegaEvolutionLookup null

            val megaEntity = spec.applyTo(pokemon.participant.pokemon)
            val megaAbilityName = spec.ability1Id?.let { abilityById[it]?.abilityName }
                ?: pokemon.participant.abilityName
            pokemon.copy(
                displayName = spec.formName,
                participant = pokemon.participant.copy(
                    pokemon = megaEntity,
                    abilityName = megaAbilityName,
                ),
            )
        }
    }

    private fun createTypeLookup(): TypeChartLookup {
        val chart = cachedTypeChart
        return TypeChartLookup { moveTypeId, defType1Id, defType2Id ->
            val m1 = chart[moveTypeId to defType1Id] ?: 1.0
            val m2 = if (defType2Id != null && defType2Id != defType1Id) chart[moveTypeId to defType2Id] ?: 1.0 else 1.0
            m1 * m2
        }
    }

    private fun updateFallbackRecommendations() {
        val pHp = playerActiveKey?.let { playerSlots[it]?.hpPercent } ?: 100
        val oHp = opponentActiveKey?.let { opponentSlots[it]?.hpPercent } ?: 100
        val winPct = (estimateCurrentWinRate() * 100).toInt()
        OverlayStateHolder.updateActionRankings(
            listOf(
                OverlayActionRank(1, "対面データ待機中", "勝率 ${winPct}%", "自分HP ${pHp}% / 相手HP ${oHp}%"),
                OverlayActionRank(2, "コマンド画面を認識中", "-", "ポケモン名を取得すると実計算を開始"),
            ),
            rateProfileLabel,
        )
    }

    private fun handlePlayerSelectionTeamDetected(slotNames: List<String?>) {
        val merged = MutableList<Int?>(6) { idx -> detectedPlayerSelectionSlotIds.getOrNull(idx) }
        var changed = false
        slotNames.take(6).forEachIndexed { idx, rawName ->
            if (merged[idx] != null || rawName.isNullOrBlank()) return@forEachIndexed
            val matchedCatalog = matchCatalogByName(rawName, isPlayer = true)
            val unified = resolveUnifiedFormMatch(matchedCatalog)
            val userMatched = findUserPokemonByName(rawName, unified?.pokemonId)
            val resolvedId = userMatched?.pokemonId ?: unified?.pokemonId
            if (resolvedId != null) { merged[idx] = resolvedId; changed = true }
        }
        if (!changed) return
        detectedPlayerSelectionSlotIds = merged.toList()

        val detectedIdSet = merged.filterNotNull().toSet()
        if (!hasAutoMatchedPartyInSession &&
            detectedIdSet.size >= 3 &&
            partyById.isNotEmpty()
        ) {
            val bestParty = partyById.values.map { party ->
                val partyIds = party.slotIds().mapNotNull { uid -> uid?.let { userPokemonById[it]?.pokemonId } }.toSet()
                party to detectedIdSet.count { it in partyIds }
            }.maxByOrNull { it.second }
            val currentPartyId = OverlayStateHolder.state.value.selectedPartyId
            if (bestParty != null && bestParty.second >= 3) {
                hasAutoMatchedPartyInSession = true
                if (bestParty.first.partyId != currentPartyId) {
                    OverlayStateHolder.selectParty(bestParty.first.partyId, bestParty.first.partyName)
                    OverlayStateHolder.setStatusNote("自分パーティ自動一致: ${bestParty.first.partyName}（${bestParty.second}体一致）")
                    refreshSelectionPlans(forceRecompute = true)
                }
            }
        }
    }

    private fun resolveConfirmedSelectionIds(
        selectedSlotIndices: List<Int>,
        selectedSlotNames: List<String?> = emptyList(),
        partyEntities: List<UserPokemonEntity>,
    ): List<Int> {
        val partyBaseEntities = partyEntities.mapNotNull { ue ->
            pokemonById[ue.pokemonId]?.let { MegaStoneHelper.findBaseFormEntity(it, pokemonCatalog) }
        }.distinctBy { it.pokemonId }

        return selectedSlotIndices.mapIndexedNotNull { orderPos, slotIdx ->
            val rawName = selectedSlotNames.getOrNull(orderPos)?.trim().orEmpty()
            val byName = if (rawName.isNotBlank() && partyBaseEntities.isNotEmpty()) {
                resolvePokemonFuzzy(cleanOcrPokemonName(rawName), partyBaseEntities)?.pokemonId
            } else null
            byName
                ?: detectedPlayerSelectionSlotIds.getOrNull(slotIdx)
                ?: partyEntities.getOrNull(slotIdx)?.pokemonId
        }
    }

    private fun resolvePolicyProfile(rate: Double?): OpponentPolicyProfile = OpponentPolicyProfile.fromRating(rate)

    private companion object {
        const val DEEP_SEARCH_TIMEOUT_MS = 40_000L
        const val DEEP_SEARCH_MAX_DEPTH = 5
        const val USER_CACHE_REFRESH_INTERVAL_MS = 2_000L
        const val TYPE_POISON = 400007

        val ITEM_KEYWORDS = listOf(
            "のみ", "たべのこし", "くろいヘドロ", "ゴツゴツ", "タスキ",
            "メガネ", "ハチマキ", "スカーフ", "ナイト", "いのちのたま",
            "チョッキ", "きせき", "ブーツ", "たつじん", "ふうせん",
            "ブーストエナジー", "ハーブ", "レンズ", "おふだ", "ジュエル",
        )
        private val DRAIN_MOVE_KEYWORDS = listOf(
            "ドレイン", "きゅうけつ", "ウッドホーン", "パラボラチャージ",
            "シャカシャカほう", "すいとる", "ゆめくい", "デスウイング", "むねんのつるぎ"
        )
        private val VARIABLE_OR_MULTI_HIT_MOVES = setOf(
            "はたきおとす", "アクロバット", "たたりめ", "しおふき", "ふんか", "きしかいせい", "じたばた",
            "くさむすび", "けたぐり", "ヘビーボンバー", "ヒートスタンプ", "ジャイロボール", "エレキボール",
            "ウェザーボール", "アシストパワー", "つけあがる", "ふんどのこぶし", "おはかまいり",
            "トリプルアクセル", "すいりゅうれんだ", "タネマシンガン", "つららばり", "ロックブラスト",
            "ミサイルばり", "スケイルショット", "ダブルウイング", "ドラゴンアロー", "ネズミざん",
            "ナイトヘッド", "ちきゅうなげ", "いかりのまえば", "カタストロフィ", "カウンター", "ミラーコート", "メタルバースト"
        )
        val CONSUMABLE_ITEM_KEYWORDS = listOf("のみ", "タスキ", "ブーストエナジー", "ハーブ", "ジュエル")
        val PIVOT_MOVES = setOf("とんぼがえり", "ボルトチェンジ", "クイックターン", "すてゼリフ", "バトンタッチ", "さむいギャグ")
        val PROTECT_MOVES = setOf("まもる", "みきり", "ニードルガード", "キングシールド", "トーチカ", "ブロッキング", "スレッドトラップ")
        val RECOIL_MOVES = setOf(
            "フレアドライブ", "ブレイブバード", "すてみタックル", "ウッドハンマー",
            "ワイルドボルト", "ウェーブタックル", "もろはのずつき", "とっしん",
            "じごくぐるま", "ボルテッカー", "アフロブレイク", "てっていこうせん",
            "いのちがけ", "だいばくはつ", "じばく",
        )
    }
}