package com.example.pokemonchampionsbattlesupport.capture

import android.content.Context
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.db.entity.AbilityEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.ItemEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.MoveEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.NatureEntity
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.mapper.MasterDataMapper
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
import com.example.pokemonchampionsbattlesupport.domain.ai.MatchEvaluator
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicy
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicyProfile
import com.example.pokemonchampionsbattlesupport.domain.ai.TeamSelectionEvaluator
import com.example.pokemonchampionsbattlesupport.domain.calculator.DamageCalculator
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
import com.example.pokemonchampionsbattlesupport.domain.simulator.TeamState
import com.example.pokemonchampionsbattlesupport.domain.simulator.TurnResolver
import com.example.pokemonchampionsbattlesupport.domain.simulator.TypeChartLookup
import com.example.pokemonchampionsbattlesupport.overlay.OverlayActionRank
import com.example.pokemonchampionsbattlesupport.overlay.OverlayDisambiguationCandidate
import com.example.pokemonchampionsbattlesupport.overlay.OverlayDisplayMode
import com.example.pokemonchampionsbattlesupport.overlay.OverlayStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * リアルタイム OCR イベントを受け取り、対戦状態の更新・選出評価・メガシンカ動的切替・
 * 相手の型推定（StatEstimator + MetaPriorRegistry）・二段構え AI 評価・履歴自動保存を統括するクラス。
 */
class LiveBattleSessionManager(context: Context) {
    private val appContext = context.applicationContext
    private val masterDb = AppDatabase.getInstance(appContext)
    private val userDb = UserDatabase.getInstance(appContext)
    private val historyRepo = BattleHistoryRepository(userDb.battleHistoryDao())
    private val megaFormRegistry = MegaFormRegistry(appContext)
    private val metaPriorRegistry = MetaPriorRegistry(appContext)

    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var deepSearchJob: Job? = null
    private var selectionJob: Job? = null
    private var lastComputedSignature: String = ""
    private var lastSelectionSignature: String = ""
    private var lastUserCacheRefreshMs: Long = 0L

    // マスター・育成個体・パーティキャッシュ
    private var pokemonCatalog: List<PokemonEntity> = emptyList()
    private var pokemonById: Map<Int, PokemonEntity> = emptyMap()
    private var moveCatalog: List<MoveEntity> = emptyList()
    private var moveById: Map<Int, MoveEntity> = emptyMap()
    private var moveByName: Map<String, MoveEntity> = emptyMap()
    private var natureById: Map<Int, NatureEntity> = emptyMap()
    private var abilityById: Map<Int, AbilityEntity> = emptyMap()
    private var itemById: Map<Int, ItemEntity> = emptyMap()
    private var userPokemonCatalog: List<UserPokemonEntity> = emptyList()
    private var userPokemonById: Map<Long, UserPokemonEntity> = emptyMap()
    private var partyById: Map<Long, PartyEntity> = emptyMap()
    private var cachedTypeChart: Map<Pair<Int, Int>, Double> = emptyMap()
    private var isCatalogLoaded = false

    // 選出画面で特定された相手6体の図鑑ID
    private var selectionOpponentIds: List<Int> = emptyList()

    // 進行中の対戦セッション状態（試合完了までメモリ上のみ保持）
    private var playerName: String = "自分"
    private var opponentName: String = "相手"
    private var playerRate: Double = 1500.0
    private var opponentRate: Double = 1500.0
    private var policyProfile: OpponentPolicyProfile = OpponentPolicyProfile.STANDARD
    private var rateProfileLabel: String = OpponentPolicyProfile.STANDARD.name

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

    // 場の状態・サイド状態の構造化トラッキング（計算エンジン直結）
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

    // StatEstimator 用の1ターン観測バッファ（行動順・HP差分）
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
    private val turnMoveRecords = mutableListOf<TurnMoveRecord>()

    private val playerRevealedOrder = mutableListOf<String>()
    private val opponentRevealedOrder = mutableListOf<String>()
    private val playerSlots = linkedMapOf<String, MutableTrackedSlot>()
    private val opponentSlots = linkedMapOf<String, MutableTrackedSlot>()
    private val currentTurnLogs = mutableListOf<String>()
    private val timelinePoints = mutableListOf<BattleTimelinePointEntity>()

    // 連続フレームによる重複ログ検知を防ぐためのキャッシュ
    private var lastLogSignature: String = ""
    private var lastLogTimestampMs: Long = 0L
    private var pendingDisambiguationRawName: String? = null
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
        var revealedItem: String? = null,
        var suspectedItem: String? = null,
        var revealedAbility: String? = null,
        var attackRank: Int = 0,
        var defenseRank: Int = 0,
        var spAttackRank: Int = 0,
        var spDefenseRank: Int = 0,
        var speedRank: Int = 0,
        var statusCondition: String? = null,
        var isMegaEvolved: Boolean = false,
        var megaForm: MegaFormSpec? = null,
        var statBelief: PokemonStatBelief? = null,
    ) {
        fun resetRanks() {
            attackRank = 0
            defenseRank = 0
            spAttackRank = 0
            spDefenseRank = 0
            speedRank = 0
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

        private fun formatSigned(v: Int): String = if (v > 0) "+$v" else "$v"

        fun toSnapshot(): PokemonSlotSnapshot = PokemonSlotSnapshot(
            pokemonId = pokemonId,
            displayName = if (isMegaEvolved) {
                "メガ$displayName${megaForm?.variant.orEmpty()}"
            } else {
                displayName
            },
            hpPercent = hpPercent,
            hpText = hpText,
            revealedMoves = revealedMoves.toList(),
            revealedItem = revealedItem ?: suspectedItem?.let { "$it(推定)" },
            revealedAbility = revealedAbility,
            rankSummary = formatRankSummary(),
            statusCondition = statusCondition,
        )
    }

    val knownOpponentName: String?
        get() = opponentName.takeIf { it != "相手" && it.isNotBlank() }

    suspend fun ensureCatalogLoaded() {
        if (!isCatalogLoaded) {
            withContext(Dispatchers.IO) {
                megaFormRegistry.ensureLoaded()
                metaPriorRegistry.ensureLoaded()
                pokemonCatalog = masterDb.pokemonDao().observeAll().first()
                pokemonById = pokemonCatalog.associateBy { it.pokemonId }
                moveCatalog = masterDb.moveDao().observeAll().first()
                moveById = moveCatalog.associateBy { it.moveId }
                moveByName = moveCatalog.associateBy { it.moveName }
                natureById = masterDb.natureDao().observeAll().first().associateBy { it.natureId }
                abilityById = masterDb.abilityDao().observeAll().first().associateBy { it.abilityId }
                itemById = masterDb.itemDao().observeAll().first().associateBy { it.itemId }

                val typeIds = buildSet {
                    pokemonCatalog.forEach {
                        add(it.type1Id)
                        it.type2Id?.let(::add)
                    }
                    megaFormRegistry.allForms().forEach {
                        it.type1Id?.let(::add)
                        it.type2Id?.let(::add)
                    }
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
                isCatalogLoaded = true
            }
            refreshUserPartyCache(force = true)
        }
    }

    /**
     * 育成個体・パーティの最新状態をユーザーDBから再読込する（2秒間隔でスロットリング）。
     */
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
        deepSearchJob?.cancel()
        deepSearchJob = null
        selectionJob?.cancel()
        selectionJob = null
        lastComputedSignature = ""
        lastSelectionSignature = ""
        lastUserCacheRefreshMs = 0L
        selectionOpponentIds = emptyList()

        playerName = "自分"
        opponentName = "相手"
        playerRate = 1500.0
        opponentRate = 1500.0
        policyProfile = OpponentPolicyProfile.STANDARD
        rateProfileLabel = OpponentPolicyProfile.STANDARD.name
        turnNumber = 0
        hasSeenCommandScreen = false
        awaitingNewTurnCommand = false
        matchAlreadySaved = false
        playerActiveKey = null
        opponentActiveKey = null
        playerLastActionText = ""
        opponentLastActionText = ""
        playerSwitchFromId = null
        opponentSwitchFromId = null
        fieldSummary = "なし"

        currentWeather = BattleWeather.NONE
        weatherTurnsRemaining = 0
        currentTerrain = BattleTerrain.NONE
        terrainTurnsRemaining = 0
        trickRoomTurnsRemaining = 0
        playerHasStealthRock = false
        opponentHasStealthRock = false
        playerReflectTurns = 0
        playerLightScreenTurns = 0
        playerAuroraVeilTurns = 0
        playerTailwindTurns = 0
        opponentReflectTurns = 0
        opponentLightScreenTurns = 0
        opponentAuroraVeilTurns = 0
        opponentTailwindTurns = 0

        clearTurnObservationBuffer()

        playerRevealedOrder.clear()
        opponentRevealedOrder.clear()
        playerSlots.clear()
        opponentSlots.clear()
        currentTurnLogs.clear()
        timelinePoints.clear()
        lastLogSignature = ""
        lastLogTimestampMs = 0L
        pendingDisambiguationRawName = null
        promptedRawNames.clear()

        OverlayStateHolder.clearBattleEvaluationData()
    }

    private fun clearTurnObservationBuffer() {
        turnStartPlayerKey = null
        turnStartPlayerHpExact = null
        turnStartOpponentKey = null
        turnStartOpponentHpPercent = null
        turnHadSwitchOrHeal = false
        turnHadCriticalHit = false
        turnOrderUpdatedThisTurn = false
        turnMoveRecords.clear()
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
            refreshUserPartyCache(force = true)
            OverlayStateHolder.setStatusNote("選出プランを計算中...")
            refreshSelectionPlans(forceRecompute = true)
        }
    }

    fun applyDisambiguationResult(candidate: OverlayDisambiguationCandidate) {
        val rawName = pendingDisambiguationRawName ?: return
        pendingDisambiguationRawName = null
        val slot = opponentSlots[rawName]
        if (slot != null) {
            slot.pokemonId = candidate.pokemonId
            slot.displayName = candidate.displayName
            val baseEntity = candidate.pokemonId?.let { pokemonById[it] }
            if (baseEntity != null) {
                if (slot.isMegaEvolved && slot.megaForm == null) {
                    slot.megaForm = megaFormRegistry.findMegaForm(
                        basePokemonId = slot.pokemonId,
                        pokemonName = slot.displayName,
                        megaStoneName = slot.revealedItem,
                    )
                }
                val activeEntity = slot.megaForm?.applyTo(baseEntity) ?: baseEntity
                slot.statBelief = PokemonStatBelief.initial(activeEntity)
            }
        }
        lastComputedSignature = ""
        refreshOverlayRecommendations(forceRecompute = true)
    }

    suspend fun onFrameAnalyzed(result: FrameAnalysisResult) {
        ensureCatalogLoaded()
        OverlayStateHolder.updateOcrSummary(result.debugSummary)

        when (result.scene) {
            DetectedScene.TEAM_SELECTION -> {
                refreshUserPartyCache()
                result.events
                    .filterIsInstance<BattleOcrEvent.OpponentSelectionIconsDetected>()
                    .firstOrNull()
                    ?.let { ev ->
                        ev.opponentName?.let { opponentName = it }
                        if (ev.pokemonIds.size >= selectionOpponentIds.size && ev.pokemonIds.isNotEmpty()) {
                            updateSelectionOpponentIds(ev.pokemonIds)
                            val names = ev.pokemonIds.mapNotNull { pokemonById[it]?.pokemonName }
                            if (names.isNotEmpty()) {
                                OverlayStateHolder.setStatusNote("相手検知(${names.size}体): ${names.joinToString("/")}")
                            }
                        }
                    }

                if (timelinePoints.none { it.phaseType == TimelinePhaseType.TEAM_PREVIEW.name }) {
                    recordPoint(
                        phaseType = TimelinePhaseType.TEAM_PREVIEW,
                        turn = 0,
                        winRate = 0.50,
                        logs = listOf("選出画面を検知しました"),
                    )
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
                var rateResolved = false
                result.events.filterIsInstance<BattleOcrEvent.RateDetected>().forEach { ev ->
                    ev.playerName?.let { playerName = it }
                    ev.opponentName?.let { opponentName = it }
                    ev.playerRate?.let { playerRate = it }
                    ev.opponentRate?.let { oppRate ->
                        opponentRate = oppRate
                        policyProfile = resolvePolicyProfile(oppRate)
                        rateProfileLabel = policyProfile.name
                        rateResolved = true
                    }
                    OverlayStateHolder.updateRateLabel(rateProfileLabel)
                    OverlayStateHolder.setStatusNote(
                        "解析レベル決定: $rateProfileLabel (相手R ${String.format("%.1f", opponentRate)})",
                    )
                }
                if (timelinePoints.none { it.phaseType == TimelinePhaseType.SELECTION_DECIDED.name }) {
                    recordPoint(
                        phaseType = TimelinePhaseType.SELECTION_DECIDED,
                        turn = 0,
                        winRate = 0.50,
                        logs = listOf(
                            "VS画面レート取得: 自分 ${String.format("%.1f", playerRate)} / 相手 ${String.format("%.1f", opponentRate)}",
                        ),
                    )
                }

                val currentMode = OverlayStateHolder.state.value.mode
                if (rateResolved &&
                    currentMode != OverlayDisplayMode.DISAMBIGUATION &&
                    currentMode != OverlayDisplayMode.DISCONNECT_CONFIRM &&
                    currentMode != OverlayDisplayMode.IN_BATTLE
                ) {
                    OverlayStateHolder.setMode(OverlayDisplayMode.IN_BATTLE)
                }
            }

            DetectedScene.BATTLE_COMMAND -> {
                selectionJob?.cancel()
                refreshUserPartyCache()
                handleCommandScreenEvents(result.events)
            }

            DetectedScene.BATTLE_ANIMATION -> {
                handleBattleAnimationEvents(result.events)
            }

            DetectedScene.BATTLE_RESULT -> {
                val endEvent = result.events.filterIsInstance<BattleOcrEvent.MatchEnded>().firstOrNull()
                if (endEvent != null && !matchAlreadySaved) {
                    finalizeAndSaveMatch(endEvent.isPlayerWin)
                }
            }

            DetectedScene.DISCONNECT_ERROR -> {
                OverlayStateHolder.openDisconnectConfirm()
            }

            DetectedScene.UNKNOWN -> Unit
        }
    }

    // ---- 選出画面の自動評価（45秒安全弁付き） ----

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

        val opponentRoster = selectionOpponentIds.mapNotNull { pid ->
            pokemonById[pid]?.let { buildBattlePokemonFromMaster(it) }
        }

        selectionJob?.cancel()
        val expectedSig = signature
        selectionJob = aiScope.launch {
            val evaluator = TeamSelectionEvaluator(TurnResolver(createTypeLookup()))
            val plans = evaluator.evaluateSelectionPlans(
                playerRoster = playerRoster,
                opponentRoster = opponentRoster,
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
        val pokemon = pokemonById[userEntity.pokemonId] ?: return null
        val itemName = userEntity.itemId?.let { itemById[it]?.itemName }
        val abilityName = (userEntity.abilityId ?: pokemon.ability1Id)?.let { abilityById[it]?.abilityName }

        val participant = BattleParticipant(
            pokemon = pokemon,
            level = userEntity.level,
            iv = userEntity.toIvStatSet(),
            ev = userEntity.toEvStatSet(),
            nature = MasterDataMapper.toNatureModifier(natureById[userEntity.natureId]),
            itemName = itemName,
            abilityName = abilityName,
        )
        val registeredMoves = userEntity.moveIds().mapNotNull { it?.let(moveById::get) }
        val moves = if (registeredMoves.isNotEmpty()) {
            registeredMoves
        } else {
            pickDefaultMovesForPokemon(pokemon)
        }
        return BattlePokemonState(
            displayName = pokemon.pokemonName,
            participant = participant,
            currentHp = participant.actualStats.hp.coerceAtLeast(1),
            moves = moves,
            isRevealedInMatch = isRevealedInMatch,
        )
    }

    private fun buildBattlePokemonFromMaster(pokemon: PokemonEntity): BattlePokemonState {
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
            isRevealedInMatch = true,
        )
    }

    private fun handleCommandScreenEvents(events: List<BattleOcrEvent>) {
        events.forEach { ev ->
            when (ev) {
                is BattleOcrEvent.PlayerHudUpdated -> {
                    val name = ev.pokemonName
                    if (!name.isNullOrBlank()) {
                        val slot = getOrCreateSlot(isPlayer = true, rawName = name)
                        playerActiveKey = slot.slotKey
                        if (ev.currentHp != null && ev.maxHp != null && ev.maxHp > 0) {
                            slot.currentHpExact = ev.currentHp
                            slot.maxHpExact = ev.maxHp
                            slot.hpPercent = ((ev.currentHp * 100.0) / ev.maxHp).toInt().coerceIn(0, 100)
                            slot.hpText = "${ev.currentHp}/${ev.maxHp}"
                        }
                    }
                }
                is BattleOcrEvent.OpponentHudUpdated -> {
                    val name = ev.pokemonName
                    if (!name.isNullOrBlank()) {
                        val slot = getOrCreateSlot(isPlayer = false, rawName = name)
                        opponentActiveKey = slot.slotKey
                        if (ev.hpPercent != null) {
                            slot.hpPercent = ev.hpPercent.coerceIn(0, 100)
                            slot.hpText = "${slot.hpPercent}%"
                        }
                        checkOpponentDisambiguationIfNeeded(slot.slotKey, slot)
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
            recordPoint(
                phaseType = TimelinePhaseType.TURN_ZERO,
                turn = 0,
                winRate = estimateCurrentWinRate(),
                logs = listOf("初手対面: $pDisp vs $oDisp"),
            )
            snapshotTurnStartHps()
        } else if (awaitingNewTurnCommand) {
            // 直前ターンの HP 差分と使用技から相手の火力・耐久努力値を逆算（StatEstimator連携）
            applyTurnEndDamageEstimation()

            val finishedTurn = turnNumber.coerceAtLeast(1)
            val logsSnapshot = currentTurnLogs.toList().ifEmpty { listOf("ターン${finishedTurn}終了") }
            recordPoint(
                phaseType = TimelinePhaseType.TURN_END,
                turn = finishedTurn,
                winRate = estimateCurrentWinRate(),
                logs = logsSnapshot,
            )
            currentTurnLogs.clear()
            playerSwitchFromId = null
            opponentSwitchFromId = null
            playerLastActionText = ""
            opponentLastActionText = ""
            turnNumber = finishedTurn + 1
            awaitingNewTurnCommand = false

            advanceTrackedFieldTurns()
            snapshotTurnStartHps()
        } else {
            // 同一ターンコマンド待機中に初めてHPが取れた場合も基準値を補完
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
        if (currentMode != OverlayDisplayMode.DISAMBIGUATION &&
            currentMode != OverlayDisplayMode.DISCONNECT_CONFIRM
        ) {
            OverlayStateHolder.setMode(OverlayDisplayMode.IN_BATTLE)
        }
        refreshOverlayRecommendations()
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
            if (signature == lastLogSignature && now - lastLogTimestampMs < 2200L) {
                return@forEach
            }
            lastLogSignature = signature
            lastLogTimestampMs = now

            when (ev) {
                is BattleOcrEvent.MoveUsed -> {
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    slot.revealedMoves.add(ev.moveName)
                    val moveEntity = moveByName[ev.moveName]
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

                    // 同一ターン内の行動順を記録し、同優先度なら即座に素早さ推定を更新
                    turnMoveRecords.add(TurnMoveRecord(ev.isPlayer, slot.slotKey, moveEntity))
                    tryUpdateSpeedBeliefFromTurnOrder()

                    applyMoveSideEffectsFromLog(ev.isPlayer, ev.moveName)
                    lastComputedSignature = ""

                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("$side: ${slot.displayName}の${ev.moveName}")
                    addedAnyLog = true
                }

                is BattleOcrEvent.SwitchedOut -> {
                    turnHadSwitchOrHeal = true
                    val prevSlot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    prevSlot.resetRanks()
                    if (ev.isPlayer) {
                        playerSwitchFromId = prevSlot.pokemonId
                        playerLastActionText = "交代"
                    } else {
                        opponentSwitchFromId = prevSlot.pokemonId
                        opponentLastActionText = "交代"
                    }
                    lastComputedSignature = ""
                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("$side:${prevSlot.displayName}を引っ込めた")
                    addedAnyLog = true
                }

                is BattleOcrEvent.SentOut -> {
                    turnHadSwitchOrHeal = true
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    if (ev.isPlayer) {
                        playerActiveKey = slot.slotKey
                    } else {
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
                    slot.revealedItem = ev.megaStoneName
                    slot.suspectedItem = null
                    slot.isMegaEvolved = true
                    val resolvedMega = megaFormRegistry.findMegaForm(
                        basePokemonId = slot.pokemonId,
                        pokemonName = slot.displayName,
                        megaStoneName = ev.megaStoneName,
                    )
                    if (resolvedMega != null) {
                        slot.megaForm = resolvedMega
                        // メガシンカ後は単一特性になるため特性名も自動確定
                        resolvedMega.ability1Id?.let { abId ->
                            abilityById[abId]?.abilityName?.let { slot.revealedAbility = it }
                        }
                        if (!ev.isPlayer) {
                            val baseEntity = slot.pokemonId?.let { pokemonById[it] }
                            if (baseEntity != null) {
                                val megaEntity = resolvedMega.applyTo(baseEntity)
                                slot.statBelief = slot.statBelief?.withMegaForm(megaEntity)
                                    ?: PokemonStatBelief.initial(megaEntity)
                            }
                        }
                    }
                    lastComputedSignature = ""

                    val side = if (ev.isPlayer) "自分" else "相手"
                    val formTag = resolvedMega?.formName ?: "メガシンカ"
                    appendTurnLog("【$formTag】$side: ${slot.displayName} (${ev.megaStoneName})")
                    OverlayStateHolder.setStatusNote(
                        if (resolvedMega != null) {
                            "$side: メガ${slot.displayName}${resolvedMega.variant} へステータス切替"
                        } else {
                            "$side: ${slot.displayName} メガシンカ検知（未登録のため元姿で継続）"
                        },
                    )
                    addedAnyLog = true
                }

                is BattleOcrEvent.AbilityOrItemTriggered -> {
                    val slot = getOrCreateSlot(ev.isPlayer, ev.pokemonName)
                    if (isLikelyItemName(ev.effectName)) {
                        slot.revealedItem = ev.effectName
                        slot.suspectedItem = null
                        if (ev.effectName.contains("のみ") || ev.effectName.contains("たべのこし")) {
                            turnHadSwitchOrHeal = true
                        }
                    } else {
                        slot.revealedAbility = ev.effectName
                        applyAbilityTriggerSideEffects(ev.isPlayer, ev.effectName)
                    }
                    lastComputedSignature = ""

                    val side = if (ev.isPlayer) "自分" else "相手"
                    appendTurnLog("【発動】$side: ${slot.displayName}の${ev.effectName}")
                    addedAnyLog = true
                }

                is BattleOcrEvent.GenericBattleLog -> {
                    if (ev.text.contains("急所")) turnHadCriticalHit = true
                    if (ev.text.contains("回復")) turnHadSwitchOrHeal = true
                    if (applyGenericLogToEngineState(ev.text)) {
                        lastComputedSignature = ""
                    }
                    appendTurnLog(ev.text)
                    addedAnyLog = true
                }

                else -> Unit
            }
        }

        if (addedAnyLog && !awaitingNewTurnCommand) {
            awaitingNewTurnCommand = true
            recordPoint(
                phaseType = TimelinePhaseType.TURN_ACTION,
                turn = turnNumber.coerceAtLeast(1),
                winRate = estimateCurrentWinRate(),
                logs = currentTurnLogs.toList(),
            )
        }
    }

    // ---- StatEstimator リアルタイム連携（行動順・被ダメ・与ダメ割合） ----

    private fun snapshotTurnStartHps() {
        turnStartPlayerKey = playerActiveKey
        turnStartPlayerHpExact = playerActiveKey?.let { playerSlots[it]?.currentHpExact }
        turnStartOpponentKey = opponentActiveKey
        turnStartOpponentHpPercent = opponentActiveKey?.let { opponentSlots[it]?.hpPercent }
        turnHadSwitchOrHeal = false
        turnHadCriticalHit = false
        turnOrderUpdatedThisTurn = false
        turnMoveRecords.clear()
    }

    private fun ensureOpponentBelief(slot: MutableTrackedSlot): PokemonStatBelief? {
        slot.statBelief?.let { return it }
        val base = slot.pokemonId?.let { pokemonById[it] } ?: return null
        val active = slot.megaForm?.applyTo(base) ?: base
        return PokemonStatBelief.initial(active).also { slot.statBelief = it }
    }

    /**
     * 同一ターン内で自分・相手の両方が技を使ったタイミングで、同優先度なら素早さ範囲を絞り込む。
     */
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

        // 相手側の既知の素早さ倍率（おいかぜ・天候特性・まひ・確定スカーフ）を考慮
        val oppAbility = oSlot.revealedAbility.orEmpty()
        var oppExtraMult = 1.0
        if (opponentTailwindTurns > 0) oppExtraMult *= 2.0
        if ((oppAbility == "すいすい" && currentWeather == BattleWeather.RAIN) ||
            (oppAbility == "ようりょくそ" && currentWeather == BattleWeather.SUN) ||
            (oppAbility == "すなかき" && currentWeather == BattleWeather.SANDSTORM) ||
            (oppAbility == "ゆきかき" && currentWeather == BattleWeather.SNOW)
        ) {
            oppExtraMult *= 2.0
        }
        if (oSlot.statusCondition == "まひ" && oppAbility != "はやあし") oppExtraMult *= 0.5
        if (oSlot.revealedItem.orEmpty().contains("スカーフ")) oppExtraMult *= 1.5

        val rankMult = DamageCalculator.getRankMultiplier(oSlot.speedRank).coerceAtLeast(0.01)
        val inferredRawMin = ceil(playerEffSpeed / (rankMult * oppExtraMult)).toInt()

        // 既知の補正込みでも相手の最速上限を上回る速度で先制された場合は「こだわりスカーフ」を推定
        if (opponentMovedFirst &&
            inferredRawMin > belief.maxSpeedStat &&
            oSlot.revealedItem == null &&
            !oSlot.isMegaEvolved
        ) {
            oSlot.suspectedItem = "こだわりスカーフ"
            val scarfAdjustedSpeed = (playerEffSpeed / 1.5).roundToInt().coerceAtLeast(1)
            val estimator = StatEstimator(createTypeLookup())
            oSlot.statBelief = estimator.updateFromTurnOrder(
                belief = belief,
                playerEffectiveSpeed = scarfAdjustedSpeed,
                opponentSpeedRank = oSlot.speedRank,
                opponentMovedFirst = true,
            )
            OverlayStateHolder.setStatusNote("型推定: ${oSlot.displayName} はスカーフ濃厚（${oSlot.statBelief?.speedRangeText.orEmpty()}）")
            lastComputedSignature = ""
            return
        }

        val adjustedPlayerSpeed = (playerEffSpeed / oppExtraMult).roundToInt().coerceAtLeast(1)
        val estimator = StatEstimator(createTypeLookup())
        val updated = estimator.updateFromTurnOrder(
            belief = belief,
            playerEffectiveSpeed = adjustedPlayerSpeed,
            opponentSpeedRank = oSlot.speedRank,
            opponentMovedFirst = opponentMovedFirst,
        )
        oSlot.statBelief = updated
        OverlayStateHolder.setStatusNote("S推定更新: ${oSlot.displayName} ${updated.speedRangeText}")
        lastComputedSignature = ""
    }

    /**
     * ターン終了後の次コマンド画面で、交代・回復・急所がなかった場合のみ
     * 実測HP差分（被ダメ／与ダメ%）から相手の火力・耐久努力値を逆算する。
     */
    private fun applyTurnEndDamageEstimation() {
        if (turnHadSwitchOrHeal || turnHadCriticalHit) return
        val pKey = turnStartPlayerKey ?: return
        val oKey = turnStartOpponentKey ?: return
        if (pKey != playerActiveKey || oKey != opponentActiveKey) return

        val pSlot = playerSlots[pKey] ?: return
        val oSlot = opponentSlots[oKey] ?: return
        var belief = ensureOpponentBelief(oSlot) ?: return

        val pBuilt = buildBattlePokemonFromSlot(pSlot, isPlayer = true) ?: return
        val estimator = StatEstimator(createTypeLookup())
        var updatedAny = false

        // 1. 相手から受けた実ダメージ → 相手の A/C 努力値下限を逆算
        val oppAttackMove = turnMoveRecords.lastOrNull { !it.isPlayer }?.move
        val startPHp = turnStartPlayerHpExact
        val endPHp = pSlot.currentHpExact
        if (oppAttackMove != null &&
            (oppAttackMove.power ?: 0) > 0 &&
            startPHp != null &&
            endPHp != null &&
            startPHp > endPHp
        ) {
            val observedDamage = startPHp - endPHp
            val isPhysical = oppAttackMove.category.contains("物理")
            val nextBelief = estimator.updateFromDamageTaken(
                belief = belief,
                opponentMove = oppAttackMove,
                playerDefender = pBuilt.participant,
                observedDamage = observedDamage,
                opponentAttackRank = if (isPhysical) oSlot.attackRank else oSlot.spAttackRank,
            )
            if (nextBelief != belief) {
                belief = nextBelief
                updatedAny = true
            }
        }

        // 2. 相手に与えた割合ダメージ → 相手の H+B / H+D 努力値下限を逆算
        val playerAttackMove = turnMoveRecords.lastOrNull { it.isPlayer }?.move
        val startOPct = turnStartOpponentHpPercent
        val endOPct = oSlot.hpPercent
        if (playerAttackMove != null &&
            (playerAttackMove.power ?: 0) > 0 &&
            startOPct != null &&
            startOPct > endOPct &&
            endOPct > 0
        ) {
            val dropFraction = (startOPct - endOPct) / 100.0
            val isPhysical = playerAttackMove.category.contains("物理")
            val nextBelief = estimator.updateFromDamageDealtPercent(
                belief = belief,
                playerAttacker = pBuilt.participant,
                playerMove = playerAttackMove,
                observedPercent = dropFraction,
                opponentDefenseRank = if (isPhysical) oSlot.defenseRank else oSlot.spDefenseRank,
            )
            if (nextBelief != belief) {
                belief = nextBelief
                updatedAny = true
            }
        }

        if (updatedAny) {
            oSlot.statBelief = belief
            lastComputedSignature = ""
            OverlayStateHolder.setStatusNote("配分推定更新: ${oSlot.displayName} ${belief.speedRangeText}")
        }
    }

    // ---- 対戦中ログの構造化状態反映ロジック ----

    private fun isLikelyItemName(effectName: String): Boolean {
        return ITEM_KEYWORDS.any { effectName.contains(it) }
    }

    private fun applyMoveSideEffectsFromLog(isPlayer: Boolean, moveName: String) {
        when (moveName) {
            "ステルスロック" -> {
                if (isPlayer) opponentHasStealthRock = true else playerHasStealthRock = true
            }
            "リフレクター" -> {
                if (isPlayer) playerReflectTurns = 5 else opponentReflectTurns = 5
            }
            "ひかりのかべ" -> {
                if (isPlayer) playerLightScreenTurns = 5 else opponentLightScreenTurns = 5
            }
            "オーロラベール" -> {
                if (isPlayer) playerAuroraVeilTurns = 5 else opponentAuroraVeilTurns = 5
            }
            "おいかぜ" -> {
                if (isPlayer) playerTailwindTurns = 4 else opponentTailwindTurns = 4
            }
            "トリックルーム" -> {
                trickRoomTurnsRemaining = if (trickRoomTurnsRemaining > 0) 0 else 5
            }
            "にほんばれ" -> setWeather(BattleWeather.SUN, 5)
            "あまごい" -> setWeather(BattleWeather.RAIN, 5)
            "すなあらし" -> setWeather(BattleWeather.SANDSTORM, 5)
            "ゆきげしき" -> setWeather(BattleWeather.SNOW, 5)
            "エレキフィールド" -> setTerrain(BattleTerrain.ELECTRIC, 5)
            "グラスフィールド" -> setTerrain(BattleTerrain.GRASSY, 5)
            "サイコフィールド" -> setTerrain(BattleTerrain.PSYCHIC, 5)
            "ミストフィールド" -> setTerrain(BattleTerrain.MISTY, 5)
            "じこさいせい", "はねやすめ", "なまける", "つきのひかり", "あさのひざし", "こうごうせい", "ねむる" -> {
                turnHadSwitchOrHeal = true
            }
            "きりばらい" -> {
                playerHasStealthRock = false
                opponentHasStealthRock = false
                if (isPlayer) {
                    opponentReflectTurns = 0
                    opponentLightScreenTurns = 0
                    opponentAuroraVeilTurns = 0
                } else {
                    playerReflectTurns = 0
                    playerLightScreenTurns = 0
                    playerAuroraVeilTurns = 0
                }
            }
            "こうそくスピン" -> {
                if (isPlayer) playerHasStealthRock = false else opponentHasStealthRock = false
            }
            "かわらわり", "サイコファング" -> {
                if (isPlayer) {
                    opponentReflectTurns = 0
                    opponentLightScreenTurns = 0
                    opponentAuroraVeilTurns = 0
                } else {
                    playerReflectTurns = 0
                    playerLightScreenTurns = 0
                    playerAuroraVeilTurns = 0
                }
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
                val targetSlot = if (isPlayer) {
                    opponentActiveKey?.let { opponentSlots[it] }
                } else {
                    playerActiveKey?.let { playerSlots[it] }
                }
                val targetAbility = targetSlot?.revealedAbility.orEmpty()
                if (targetSlot != null && targetAbility != "クリアボディ" && targetAbility != "しろいけむり") {
                    targetSlot.attackRank = (targetSlot.attackRank - 1).coerceIn(-6, 6)
                }
            }
        }
        rebuildFieldSummary()
    }

    private fun applyGenericLogToEngineState(text: String): Boolean {
        val noSpace = text.replace(Regex("\\s+"), "")
        var changed = false

        when {
            noSpace.contains("砂あらし") && (noSpace.contains("おさまった") || noSpace.contains("止んだ") || noSpace.contains("やんだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("砂あらし") -> {
                setWeather(BattleWeather.SANDSTORM, 5); changed = true
            }
            noSpace.contains("雨") && (noSpace.contains("やんだ") || noSpace.contains("止んだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("雨") && (noSpace.contains("降") || noSpace.contains("ふり")) -> {
                setWeather(BattleWeather.RAIN, 5); changed = true
            }
            noSpace.contains("日差し") && (noSpace.contains("戻った") || noSpace.contains("もどった")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("日差し") -> {
                setWeather(BattleWeather.SUN, 5); changed = true
            }
            noSpace.contains("雪") && (noSpace.contains("やんだ") || noSpace.contains("止んだ")) -> {
                setWeather(BattleWeather.NONE, 0); changed = true
            }
            noSpace.contains("雪") && (noSpace.contains("降") || noSpace.contains("ふり")) -> {
                setWeather(BattleWeather.SNOW, 5); changed = true
            }
        }

        when {
            noSpace.contains("エレキフィールド") -> {
                setTerrain(if (noSpace.contains("消え") || noSpace.contains("きえ")) BattleTerrain.NONE else BattleTerrain.ELECTRIC, 5)
                changed = true
            }
            noSpace.contains("グラスフィールド") -> {
                setTerrain(if (noSpace.contains("消え") || noSpace.contains("きえ")) BattleTerrain.NONE else BattleTerrain.GRASSY, 5)
                changed = true
            }
            noSpace.contains("サイコフィールド") -> {
                setTerrain(if (noSpace.contains("消え") || noSpace.contains("きえ")) BattleTerrain.NONE else BattleTerrain.PSYCHIC, 5)
                changed = true
            }
            noSpace.contains("ミストフィールド") -> {
                setTerrain(if (noSpace.contains("消え") || noSpace.contains("きえ")) BattleTerrain.NONE else BattleTerrain.MISTY, 5)
                changed = true
            }
            noSpace.contains("ゆがんだ時空が元に戻った") || noSpace.contains("時空がもとに戻った") -> {
                trickRoomTurnsRemaining = 0; changed = true
            }
            noSpace.contains("時空をゆがめた") -> {
                trickRoomTurnsRemaining = 5; changed = true
            }
        }

        val mentionsOpponentSide = noSpace.contains("相手") || noSpace.contains("あいて")
        val isEnded = noSpace.contains("なくなった") || noSpace.contains("きえた") || noSpace.contains("消えた") || noSpace.contains("止んだ")
        when {
            noSpace.contains("リフレクター") -> {
                val turns = if (isEnded) 0 else 5
                if (mentionsOpponentSide) opponentReflectTurns = turns else playerReflectTurns = turns
                changed = true
            }
            noSpace.contains("ひかりのかべ") -> {
                val turns = if (isEnded) 0 else 5
                if (mentionsOpponentSide) opponentLightScreenTurns = turns else playerLightScreenTurns = turns
                changed = true
            }
            noSpace.contains("オーロラベール") -> {
                val turns = if (isEnded) 0 else 5
                if (mentionsOpponentSide) opponentAuroraVeilTurns = turns else playerAuroraVeilTurns = turns
                changed = true
            }
            noSpace.contains("おいかぜ") -> {
                val turns = if (isEnded) 0 else 4
                if (mentionsOpponentSide) opponentTailwindTurns = turns else playerTailwindTurns = turns
                changed = true
            }
            noSpace.contains("ステルスロック") || noSpace.contains("とがった岩") -> {
                val active = !isEnded
                if (mentionsOpponentSide) opponentHasStealthRock = active else playerHasStealthRock = active
                changed = true
            }
        }

        val targetSlot = resolveLogTargetSlot(noSpace)
        if (targetSlot != null) {
            when {
                noSpace.contains("やけど") && !noSpace.contains("治った") -> {
                    targetSlot.statusCondition = "やけど"; changed = true
                }
                noSpace.contains("まひ") && !noSpace.contains("治った") -> {
                    targetSlot.statusCondition = "まひ"; changed = true
                }
                noSpace.contains("もうどく") && !noSpace.contains("治った") -> {
                    targetSlot.statusCondition = "もうどく"; changed = true
                }
                noSpace.contains("どく") && !noSpace.contains("治った") && !noSpace.contains("どくびし") -> {
                    targetSlot.statusCondition = "どく"; changed = true
                }
                (noSpace.contains("ねむり") || noSpace.contains("眠って")) && !noSpace.contains("目が覚めた") -> {
                    targetSlot.statusCondition = "ねむり"; changed = true
                }
                (noSpace.contains("こおり") || noSpace.contains("凍って")) && !noSpace.contains("とけた") -> {
                    targetSlot.statusCondition = "こおり"; changed = true
                }
                noSpace.contains("目が覚めた") || noSpace.contains("こおりがとけた") || noSpace.contains("状態異常が治った") -> {
                    targetSlot.statusCondition = null; changed = true
                }
            }

            val isUp = noSpace.contains("上がった") || noSpace.contains("あがった")
            val isDown = noSpace.contains("下がった") || noSpace.contains("さがった")
            if (isUp || isDown) {
                val magnitude = when {
                    noSpace.contains("ぐぐーんと") || noSpace.contains("がくーんと") -> 3
                    noSpace.contains("ぐーんと") || noSpace.contains("がくっと") -> 2
                    else -> 1
                }
                val delta = if (isUp) magnitude else -magnitude
                when {
                    noSpace.contains("特攻") || noSpace.contains("とくこう") -> {
                        targetSlot.spAttackRank = (targetSlot.spAttackRank + delta).coerceIn(-6, 6); changed = true
                    }
                    noSpace.contains("特防") || noSpace.contains("とくぼう") -> {
                        targetSlot.spDefenseRank = (targetSlot.spDefenseRank + delta).coerceIn(-6, 6); changed = true
                    }
                    noSpace.contains("攻撃") || noSpace.contains("こうげき") -> {
                        targetSlot.attackRank = (targetSlot.attackRank + delta).coerceIn(-6, 6); changed = true
                    }
                    noSpace.contains("防御") || noSpace.contains("ぼうぎょ") -> {
                        targetSlot.defenseRank = (targetSlot.defenseRank + delta).coerceIn(-6, 6); changed = true
                    }
                    noSpace.contains("素早さ") || noSpace.contains("すばやさ") -> {
                        targetSlot.speedRank = (targetSlot.speedRank + delta).coerceIn(-6, 6); changed = true
                    }
                }
            } else if (noSpace.contains("能力変化がもとに戻った") || noSpace.contains("能力が元に戻った")) {
                playerActiveKey?.let { playerSlots[it]?.resetRanks() }
                opponentActiveKey?.let { opponentSlots[it]?.resetRanks() }
                changed = true
            }
        }

        if (changed) {
            rebuildFieldSummary()
        }
        return changed
    }

    private fun resolveLogTargetSlot(noSpaceLog: String): MutableTrackedSlot? {
        val pSlot = playerActiveKey?.let { playerSlots[it] }
        val oSlot = opponentActiveKey?.let { opponentSlots[it] }

        if (noSpaceLog.contains("相手の") || noSpaceLog.contains("あいての")) {
            return oSlot
        }
        if (oSlot != null && oSlot.displayName.length >= 2 && noSpaceLog.contains(oSlot.displayName)) {
            return oSlot
        }
        if (pSlot != null && pSlot.displayName.length >= 2 && noSpaceLog.contains(pSlot.displayName)) {
            return pSlot
        }
        return pSlot
    }

    private fun setWeather(weather: BattleWeather, turns: Int) {
        currentWeather = weather
        weatherTurnsRemaining = if (weather == BattleWeather.NONE) 0 else turns
    }

    private fun setTerrain(terrain: BattleTerrain, turns: Int) {
        currentTerrain = terrain
        terrainTurnsRemaining = if (terrain == BattleTerrain.NONE) 0 else turns
    }

    private fun currentFieldState(): BattleFieldState = BattleFieldState(
        weather = currentWeather,
        weatherTurns = weatherTurnsRemaining,
        terrain = currentTerrain,
        terrainTurns = terrainTurnsRemaining,
        trickRoomTurns = trickRoomTurnsRemaining,
    )

    private fun advanceTrackedFieldTurns() {
        if (weatherTurnsRemaining > 0) {
            weatherTurnsRemaining -= 1
            if (weatherTurnsRemaining <= 0) currentWeather = BattleWeather.NONE
        }
        if (terrainTurnsRemaining > 0) {
            terrainTurnsRemaining -= 1
            if (terrainTurnsRemaining <= 0) currentTerrain = BattleTerrain.NONE
        }
        if (trickRoomTurnsRemaining > 0) trickRoomTurnsRemaining -= 1
        if (playerReflectTurns > 0) playerReflectTurns -= 1
        if (playerLightScreenTurns > 0) playerLightScreenTurns -= 1
        if (playerAuroraVeilTurns > 0) playerAuroraVeilTurns -= 1
        if (playerTailwindTurns > 0) playerTailwindTurns -= 1
        if (opponentReflectTurns > 0) opponentReflectTurns -= 1
        if (opponentLightScreenTurns > 0) opponentLightScreenTurns -= 1
        if (opponentAuroraVeilTurns > 0) opponentAuroraVeilTurns -= 1
        if (opponentTailwindTurns > 0) opponentTailwindTurns -= 1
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

    private suspend fun finalizeAndSaveMatch(isPlayerWin: Boolean) {
        matchAlreadySaved = true
        deepSearchJob?.cancel()
        selectionJob?.cancel()
        val finalTurn = turnNumber.coerceAtLeast(1)
        val endLog = if (isPlayerWin) "試合終了: WIN" else "試合終了: LOSE"
        appendTurnLog(endLog)

        recordPoint(
            phaseType = TimelinePhaseType.TURN_END,
            turn = finalTurn,
            winRate = if (isPlayerWin) 1.0 else 0.0,
            logs = currentTurnLogs.toList(),
        )

        val playerSelIds = playerRevealedOrder.take(3).map { playerSlots[it]?.pokemonId }
        val oppSelIds = opponentRevealedOrder.take(3).map { opponentSlots[it]?.pokemonId }

        val match = BattleMatchEntity(
            playedAtEpochMs = System.currentTimeMillis(),
            playerName = playerName,
            opponentName = opponentName,
            playerRate = playerRate,
            opponentRate = opponentRate,
            isWin = isPlayerWin,
            totalTurns = finalTurn,
            playerPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(playerSelIds.filterNotNull()),
            opponentPreviewIdsCsv = BattleMatchEntity.encodeIdsCsv(
                selectionOpponentIds.ifEmpty { oppSelIds.filterNotNull() },
            ),
            playerSelected1Id = playerSelIds.getOrNull(0),
            playerSelected2Id = playerSelIds.getOrNull(1),
            playerSelected3Id = playerSelIds.getOrNull(2),
            opponentSelected1Id = oppSelIds.getOrNull(0),
            opponentSelected2Id = oppSelIds.getOrNull(1),
            opponentSelected3Id = oppSelIds.getOrNull(2),
        )

        withContext(Dispatchers.IO) {
            historyRepo.saveCompletedMatch(match, timelinePoints.toList())
        }

        resetSession()
        OverlayStateHolder.setMode(OverlayDisplayMode.PRE_BATTLE)
        OverlayStateHolder.setStatusNote(
            "${if (isPlayerWin) "WIN" else "LOSE"} を検知し、履歴モードへ自動保存しました（${finalTurn}T）",
        )
    }

    private fun getOrCreateSlot(
        isPlayer: Boolean,
        rawName: String,
    ): MutableTrackedSlot {
        val map = if (isPlayer) playerSlots else opponentSlots
        val order = if (isPlayer) playerRevealedOrder else opponentRevealedOrder
        map[rawName]?.let { return it }

        val matched = matchCatalogByName(rawName, isPlayer = isPlayer)
        val userMatched = if (isPlayer) findUserPokemonByName(rawName, matched.singleOrNull()?.pokemonId) else null
        val resolvedId = userMatched?.pokemonId ?: matched.singleOrNull()?.pokemonId
        val resolvedName = resolvedId?.let { pokemonById[it]?.pokemonName } ?: rawName

        if (resolvedId != null) {
            map.values.firstOrNull { it.pokemonId == resolvedId }?.let { return it }
        }

        val initialBelief = if (!isPlayer && resolvedId != null) {
            pokemonById[resolvedId]?.let { PokemonStatBelief.initial(it) }
        } else {
            null
        }

        val slot = MutableTrackedSlot(
            slotKey = rawName,
            pokemonId = resolvedId,
            displayName = resolvedName,
            statBelief = initialBelief,
        )
        map[rawName] = slot
        if (rawName !in order) {
            order.add(rawName)
        }
        return slot
    }

    private fun findUserPokemonByName(rawName: String, pokemonId: Int?): UserPokemonEntity? {
        val selectedPartyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
        val searchPools = listOf(selectedPartyEntities, userPokemonCatalog)
        for (pool in searchPools) {
            if (pool.isEmpty()) continue
            if (pokemonId != null) {
                pool.firstOrNull { it.pokemonId == pokemonId }?.let { return it }
            }
            pool.firstOrNull { u ->
                u.nickname.isNotBlank() && (u.nickname == rawName || rawName.contains(u.nickname))
            }?.let { return it }
        }
        return null
    }

    private fun checkOpponentDisambiguationIfNeeded(
        rawName: String,
        slot: MutableTrackedSlot,
    ) {
        if (slot.pokemonId != null || rawName in promptedRawNames) return
        val matched = matchCatalogByName(rawName, isPlayer = false)
        val selectionIdSet = selectionOpponentIds.toSet()

        if (matched.size >= 2) {
            promptedRawNames.add(rawName)
            pendingDisambiguationRawName = rawName
            val prioritized = matched.sortedByDescending { it.pokemonId in selectionIdSet }
            OverlayStateHolder.openDisambiguation(
                title = "「$rawName」のフォルムを選択",
                candidates = prioritized.take(6).map { p ->
                    val inPreview = p.pokemonId in selectionIdSet
                    OverlayDisambiguationCandidate(
                        pokemonId = p.pokemonId,
                        displayName = p.pokemonName,
                        detail = if (inPreview) "相手6体に存在（図鑑ID: ${p.pokemonId}）" else "図鑑ID: ${p.pokemonId}",
                    )
                },
            )
        } else if (matched.isEmpty() && rawName.length >= 2) {
            promptedRawNames.add(rawName)
            pendingDisambiguationRawName = rawName

            val resolvedOpponentIds = opponentSlots.values.mapNotNull { it.pokemonId }.toSet()
            val previewEntities = selectionOpponentIds.mapNotNull { pokemonById[it] }
            val unresolvedPreview = previewEntities.filter { it.pokemonId !in resolvedOpponentIds }
            val nnSource = when {
                unresolvedPreview.isNotEmpty() -> unresolvedPreview
                previewEntities.isNotEmpty() -> previewEntities
                else -> pokemonCatalog.take(6)
            }
            val isFromPreview = previewEntities.isNotEmpty()

            val candidates = nnSource.take(6).map { p ->
                OverlayDisambiguationCandidate(
                    pokemonId = p.pokemonId,
                    displayName = p.pokemonName,
                    detail = if (isFromPreview) {
                        "相手6体から選択（NN: $rawName）"
                    } else {
                        "ニックネーム個体「$rawName」の割り当て"
                    },
                )
            }
            if (candidates.isNotEmpty()) {
                OverlayStateHolder.openDisambiguation(
                    title = "「$rawName」の正体を選択（NN補正）",
                    candidates = candidates,
                )
            }
        }
    }

    private fun matchCatalogByName(
        rawName: String,
        isPlayer: Boolean = false,
    ): List<PokemonEntity> {
        if (pokemonCatalog.isEmpty() || rawName.isBlank()) return emptyList()

        val normQuery = normalizeForCatalogMatch(rawName)
        if (normQuery.length < 2) return emptyList()

        val exact = pokemonCatalog.filter { normalizeForCatalogMatch(it.pokemonName) == normQuery }
        if (exact.isNotEmpty()) return exact

        val skelQuery = toKatakanaSkeleton(normQuery)
        val skeletonExact = pokemonCatalog.filter {
            toKatakanaSkeleton(normalizeForCatalogMatch(it.pokemonName)) == skelQuery
        }
        if (skeletonExact.isNotEmpty()) return skeletonExact

        val priorityPool: List<PokemonEntity> = if (isPlayer) {
            getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
                .mapNotNull { pokemonById[it.pokemonId] }
                .distinctBy { it.pokemonId }
        } else {
            selectionOpponentIds.mapNotNull { pokemonById[it] }.distinctBy { it.pokemonId }
        }

        if (priorityPool.isNotEmpty()) {
            val maxDistPriority = if (skelQuery.length >= 5) 2 else 1
            val bestPriority = findClosestByEditDistance(skelQuery, priorityPool, maxDistPriority)
            if (bestPriority.isNotEmpty()) return bestPriority
        }

        val contains = pokemonCatalog.filter {
            val normCand = normalizeForCatalogMatch(it.pokemonName)
            normCand.contains(normQuery) || normQuery.contains(normCand)
        }
        if (contains.isNotEmpty()) return contains

        if (skelQuery.length >= 4) {
            val bestCatalog = findClosestByEditDistance(skelQuery, pokemonCatalog, maxDist = 1)
            if (bestCatalog.isNotEmpty()) return bestCatalog
        }

        return emptyList()
    }

    private fun findClosestByEditDistance(
        skelQuery: String,
        pool: List<PokemonEntity>,
        maxDist: Int,
    ): List<PokemonEntity> {
        var bestDist = Int.MAX_VALUE
        val bestList = mutableListOf<PokemonEntity>()
        for (entity in pool) {
            val skelCand = toKatakanaSkeleton(normalizeForCatalogMatch(entity.pokemonName))
            if (abs(skelCand.length - skelQuery.length) > maxDist) continue
            val d = levenshteinDistance(skelQuery, skelCand)
            if (d <= maxDist) {
                if (d < bestDist) {
                    bestDist = d
                    bestList.clear()
                    bestList.add(entity)
                } else if (d == bestDist) {
                    bestList.add(entity)
                }
            }
        }
        return bestList
    }

    private fun normalizeForCatalogMatch(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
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
            'ヴ' to 'ウ',
            'ァ' to 'ア', 'ィ' to 'イ', 'ゥ' to 'ウ', 'ェ' to 'エ', 'ォ' to 'オ',
            'ャ' to 'ヤ', 'ュ' to 'ユ', 'ョ' to 'ヨ', 'ッ' to 'ツ',
        )
        return buildString(s.length) {
            for (ch in s) append(map[ch] ?: ch)
        }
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
                curr[j] = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost,
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private fun appendTurnLog(line: String) {
        if (line.isBlank()) return
        if (currentTurnLogs.lastOrNull() == line) return
        currentTurnLogs.add("${currentTurnLogs.size + 1}.$line")
    }

    private fun recordPoint(
        phaseType: TimelinePhaseType,
        turn: Int,
        winRate: Double,
        logs: List<String>,
    ) {
        val playerTeamSnapshots = playerRevealedOrder.take(3).mapNotNull { playerSlots[it]?.toSnapshot() }
        val oppTeamSnapshots = opponentRevealedOrder.take(3).mapNotNull { opponentSlots[it]?.toSnapshot() }

        val payload = TimelineSnapshotPayload(
            logs = logs,
            playerTeam = playerTeamSnapshots,
            opponentTeam = oppTeamSnapshots,
            activeFieldDetail = fieldSummary,
        )

        timelinePoints.add(
            BattleTimelinePointEntity(
                matchId = 0L,
                sequenceIndex = timelinePoints.size,
                phaseType = phaseType.name,
                turnNumber = turn,
                winRate = winRate.coerceIn(0.0, 1.0),
                playerActivePokemonId = playerActiveKey?.let { playerSlots[it]?.pokemonId },
                opponentActivePokemonId = opponentActiveKey?.let { opponentSlots[it]?.pokemonId },
                playerActionText = playerLastActionText,
                opponentActionText = opponentLastActionText,
                playerSwitchFromId = playerSwitchFromId,
                opponentSwitchFromId = opponentSwitchFromId,
                fieldSummary = fieldSummary,
                snapshotJson = payload.toJsonString(),
            ),
        )
    }

    private fun estimateCurrentWinRate(): Double {
        val pHpSum = (0 until 3).sumOf { idx ->
            playerRevealedOrder.getOrNull(idx)?.let { playerSlots[it]?.hpPercent } ?: 100
        }
        val oHpSum = (0 until 3).sumOf { idx ->
            opponentRevealedOrder.getOrNull(idx)?.let { opponentSlots[it]?.hpPercent } ?: 100
        }
        val diff = (pHpSum - oHpSum) / 300.0
        return (0.50 + diff * 0.45).coerceIn(0.05, 0.95)
    }

    // ---- Step 10-2 & 10-3: 実計算エンジン直結 ＋ 二段構え AI（30秒安全弁付き） ----

    private fun refreshOverlayRecommendations(forceRecompute: Boolean = false) {
        val state = buildCurrentBattleState()
        if (state == null) {
            updateFallbackRecommendations()
            return
        }

        val signature = buildStateSignature(state)
        if (!forceRecompute && signature == lastComputedSignature) {
            return
        }
        lastComputedSignature = signature

        val lookup = createTypeLookup()
        val resolver = TurnResolver(lookup)
        val policy = OpponentPolicy(resolver, lookup, policyProfile)
        val evaluator = MatchEvaluator(resolver)
        val engine = ExpectimaxEngine(resolver, policy, evaluator)

        val quickEvals = engine.evaluatePlayerActions(state, depth = 1)
        if (quickEvals.isEmpty()) {
            updateFallbackRecommendations()
            return
        }
        OverlayStateHolder.updateActionRankings(
            rankings = formatOverlayRankings(state, resolver, quickEvals),
            rateLabel = "$rateProfileLabel [即応]",
        )

        deepSearchJob?.cancel()
        val expectedSig = signature
        deepSearchJob = aiScope.launch {
            val deepEvals = withTimeoutOrNull(DEEP_SEARCH_TIMEOUT_MS) {
                engine.evaluatePlayerActions(state, depth = 2)
            }
            if (isActive && expectedSig == lastComputedSignature && !deepEvals.isNullOrEmpty()) {
                OverlayStateHolder.updateActionRankings(
                    rankings = formatOverlayRankings(state, resolver, deepEvals),
                    rateLabel = "$rateProfileLabel [深読み]",
                )
            }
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
        for (key in pKeys) {
            val slot = playerSlots[key] ?: continue
            val built = buildBattlePokemonFromSlot(slot, isPlayer = true) ?: continue
            if (key == pActiveKey) pActiveIdx = pTeam.size
            pTeam.add(built)
        }

        // 自分の選出3体がまだ全員場に出ていない間は、選択中パーティの未登場メンバーを控え候補として連携する
        if (pTeam.size < 3) {
            val existingIds = pTeam.map { it.participant.pokemon.pokemonId }.toMutableSet()
            val selectedPartyEntities = getSelectedPartyUserEntities(OverlayStateHolder.state.value.selectedPartyId)
            for (userEntity in selectedPartyEntities) {
                if (userEntity.pokemonId in existingIds) continue
                val benchPokemon = buildBattlePokemonFromUserEntity(
                    userEntity = userEntity,
                    isRevealedInMatch = false,
                ) ?: continue
                pTeam.add(benchPokemon)
                existingIds.add(userEntity.pokemonId)
            }
        }

        val oTeam = mutableListOf<BattlePokemonState>()
        var oActiveIdx = 0
        for (key in oKeys) {
            val slot = opponentSlots[key] ?: continue
            val built = buildBattlePokemonFromSlot(slot, isPlayer = false) ?: continue
            if (key == oActiveKey) oActiveIdx = oTeam.size
            oTeam.add(built)
        }

        if (pTeam.isEmpty() || oTeam.isEmpty()) return null

        return BattleState(
            player = TeamState(
                team = pTeam,
                activeIndex = pActiveIdx,
                hasStealthRock = playerHasStealthRock,
                reflectTurns = playerReflectTurns,
                lightScreenTurns = playerLightScreenTurns,
                auroraVeilTurns = playerAuroraVeilTurns,
                tailwindTurns = playerTailwindTurns,
            ),
            opponent = TeamState(
                team = oTeam,
                activeIndex = oActiveIdx,
                hasStealthRock = opponentHasStealthRock,
                reflectTurns = opponentReflectTurns,
                lightScreenTurns = opponentLightScreenTurns,
                auroraVeilTurns = opponentAuroraVeilTurns,
                tailwindTurns = opponentTailwindTurns,
            ),
            turn = turnNumber.coerceAtLeast(1),
            field = currentFieldState(),
        )
    }

    private fun buildBattlePokemonFromSlot(
        slot: MutableTrackedSlot,
        isPlayer: Boolean,
    ): BattlePokemonState? {
        val pid = slot.pokemonId ?: return null
        val basePokemon = pokemonById[pid] ?: return null

        val activeMegaForm = if (slot.isMegaEvolved) {
            slot.megaForm ?: megaFormRegistry.findMegaForm(
                basePokemonId = pid,
                pokemonName = basePokemon.pokemonName,
                megaStoneName = slot.revealedItem,
            ).also { slot.megaForm = it }
        } else {
            null
        }
        val pokemon = activeMegaForm?.applyTo(basePokemon) ?: basePokemon
        val userEntity = if (isPlayer) findUserPokemonByName(slot.displayName, pid) else null

        val isBurned = slot.statusCondition == "やけど"
        val isParalyzed = slot.statusCondition == "まひ"
        val megaAbilityName = activeMegaForm?.ability1Id?.let { abilityById[it]?.abilityName }

        val participant = if (userEntity != null) {
            val resolvedItem = slot.revealedItem ?: userEntity.itemId?.let { itemById[it]?.itemName }
            val resolvedAbility = megaAbilityName
                ?: slot.revealedAbility
                ?: (userEntity.abilityId ?: pokemon.ability1Id)?.let { abilityById[it]?.abilityName }

            BattleParticipant(
                pokemon = pokemon,
                level = userEntity.level,
                iv = userEntity.toIvStatSet(),
                ev = userEntity.toEvStatSet(),
                nature = MasterDataMapper.toNatureModifier(natureById[userEntity.natureId]),
                attackRank = slot.attackRank,
                defenseRank = slot.defenseRank,
                spAttackRank = slot.spAttackRank,
                spDefenseRank = slot.spDefenseRank,
                speedRank = slot.speedRank,
                isBurned = isBurned,
                isParalyzed = isParalyzed,
                statusCondition = slot.statusCondition,
                itemName = resolvedItem,
                abilityName = resolvedAbility,
            )
        } else {
            // 相手個体：PokemonStatBelief（リアルタイム観測）＋ MetaPriorRegistry（使用率事前分布）で動的に構築
            val prior = metaPriorRegistry.find(pid, basePokemon.pokemonName)
            val belief = if (!isPlayer) {
                val b = ensureOpponentBelief(slot)
                if (b != null && b.pokemon.baseSpe != pokemon.baseSpe) {
                    b.withMegaForm(pokemon).also { slot.statBelief = it }
                } else {
                    b
                }
            } else {
                PokemonStatBelief.initial(pokemon)
            }
            val (ev, nature) = belief?.toEstimatedEvAndNature(prior?.spreads?.firstOrNull())
                ?: (StatSet(4, 252, 0, 0, 0, 252) to NatureModifier(null, null))

            val resolvedItem = slot.revealedItem ?: slot.suspectedItem ?: prior?.topItems?.firstOrNull()
            val resolvedAbility = megaAbilityName
                ?: slot.revealedAbility
                ?: prior?.topAbilities?.firstOrNull()
                ?: pokemon.ability1Id?.let { abilityById[it]?.abilityName }

            BattleParticipant(
                pokemon = pokemon,
                level = 50,
                iv = StatSet.MAX_IV,
                ev = ev,
                nature = nature,
                attackRank = slot.attackRank,
                defenseRank = slot.defenseRank,
                spAttackRank = slot.spAttackRank,
                spDefenseRank = slot.spDefenseRank,
                speedRank = slot.speedRank,
                isBurned = isBurned,
                isParalyzed = isParalyzed,
                statusCondition = slot.statusCondition,
                itemName = resolvedItem,
                abilityName = resolvedAbility,
            )
        }

        val maxHp = participant.actualStats.hp.coerceAtLeast(1)
        val currentHp = when {
            isPlayer && slot.currentHpExact != null -> slot.currentHpExact!!.coerceIn(0, maxHp)
            else -> ((maxHp * slot.hpPercent) / 100.0).roundToInt().coerceIn(0, maxHp)
        }

        val revealedMoveEntities = slot.revealedMoves.mapNotNull { moveByName[it] }
        val registeredMoves = userEntity?.moveIds()?.mapNotNull { it?.let(moveById::get) }.orEmpty()
        val priorMoves = if (!isPlayer) {
            metaPriorRegistry.find(pid, basePokemon.pokemonName)?.topMoves
                ?.mapNotNull { moveByName[it] }
                .orEmpty()
        } else {
            emptyList()
        }

        val moves = when {
            registeredMoves.isNotEmpty() -> registeredMoves
            revealedMoveEntities.size >= 4 -> revealedMoveEntities.take(4)
            else -> (revealedMoveEntities + priorMoves + pickDefaultMovesForPokemon(pokemon))
                .distinctBy { it.moveId }
                .take(4)
        }

        val battleDisplayName = if (activeMegaForm != null) {
            "メガ${slot.displayName}${activeMegaForm.variant}"
        } else {
            slot.displayName
        }

        return BattlePokemonState(
            displayName = battleDisplayName,
            participant = participant,
            currentHp = currentHp,
            moves = moves,
            revealedMoveIds = revealedMoveEntities.map { it.moveId }.toSet(),
            isRevealedInMatch = true,
        )
    }

    private fun pickDefaultMovesForPokemon(pokemon: PokemonEntity): List<MoveEntity> {
        val preferPhysical = pokemon.baseAtk >= pokemon.baseSpa
        val preferredCategory = if (preferPhysical) "物理" else "特殊"
        val stabTypes = setOfNotNull(pokemon.type1Id, pokemon.type2Id)

        val stabMoves = moveCatalog
            .filter { it.typeId in stabTypes && (it.power ?: 0) in 60..120 && it.category.contains(preferredCategory) }
            .sortedByDescending { it.power ?: 0 }
            .take(2)

        val coverageMoves = moveCatalog
            .filter { it.typeId !in stabTypes && (it.power ?: 0) in 75..100 && it.category.contains(preferredCategory) }
            .sortedByDescending { it.power ?: 0 }
            .take(2)

        val combined = (stabMoves + coverageMoves).distinctBy { it.moveId }
        return if (combined.isNotEmpty()) {
            combined
        } else {
            moveCatalog.filter { (it.power ?: 0) > 0 }.take(4)
        }
    }

    private fun formatOverlayRankings(
        state: BattleState,
        resolver: TurnResolver,
        evaluations: List<ActionEvaluation>,
    ): List<OverlayActionRank> {
        val pActive = state.player.active
        val oActive = state.opponent.active
        val pSpeed = pActive.computeEffectiveSpeed(state.field, state.player)
        val oSpeed = oActive.computeEffectiveSpeed(state.field, state.opponent)
        val trickRoom = state.field.trickRoomTurns > 0
        val speedTag = when {
            pSpeed == oSpeed -> "同速"
            (if (trickRoom) pSpeed < oSpeed else pSpeed > oSpeed) -> "先制"
            else -> "後攻"
        }

        return evaluations.take(3).mapIndexed { index, eval ->
            val scoreText = String.format("%+.1f", eval.expectedScore)
            val reason = when (val act = eval.action) {
                is BattleAction.UseMove -> {
                    val dmg = resolver.calculateDamage(
                        attacker = pActive,
                        defender = oActive,
                        move = act.move,
                        field = state.field,
                        defenderTeam = state.opponent,
                    )
                    val minPct = ((dmg.rolls.minOrNull() ?: 0) * 100.0 / oActive.maxHp).roundToInt()
                    val maxPct = ((dmg.rolls.maxOrNull() ?: 0) * 100.0 / oActive.maxHp).roundToInt()
                    if (maxPct > 0) {
                        "$speedTag / 目安 $minPct〜$maxPct%"
                    } else {
                        val topOpp = eval.branches.maxByOrNull { it.opponentAction.probability }
                            ?.opponentAction?.action?.label ?: "変化技"
                        "$speedTag / 想定: $topOpp"
                    }
                }
                is BattleAction.SwitchTo -> {
                    val topOpp = eval.branches.maxByOrNull { it.opponentAction.probability }
                        ?.opponentAction?.action?.label ?: "相手行動"
                    "受け出し / 相手想定: $topOpp"
                }
            }
            OverlayActionRank(
                rank = index + 1,
                actionLabel = eval.action.label,
                scoreText = scoreText,
                subNote = reason,
            )
        }
    }

    private fun buildStateSignature(state: BattleState): String {
        val pPart = state.player.team.joinToString(",") { formatPokemonSig(it) }
        val oPart = state.opponent.team.joinToString(",") { formatPokemonSig(it) }
        val f = state.field
        val fieldSig = "${f.weather.name}:${f.weatherTurns}|${f.terrain.name}:${f.terrainTurns}|TR${f.trickRoomTurns}|" +
                "P:${state.player.hasStealthRock}:${state.player.reflectTurns}:${state.player.lightScreenTurns}:${state.player.auroraVeilTurns}:${state.player.tailwindTurns}|" +
                "O:${state.opponent.hasStealthRock}:${state.opponent.reflectTurns}:${state.opponent.lightScreenTurns}:${state.opponent.auroraVeilTurns}:${state.opponent.tailwindTurns}"
        return "${state.turn}|${state.player.activeIndex}|${state.opponent.activeIndex}|$pPart|$oPart|$fieldSig|${policyProfile.name}"
    }

    private fun formatPokemonSig(p: BattlePokemonState): String {
        val part = p.participant
        val pk = part.pokemon
        val ev = part.ev
        return "${pk.pokemonId}:${pk.type1Id}:${pk.type2Id}:${pk.baseAtk}:${pk.baseSpa}:${pk.baseSpe}:" +
                "${ev.hp}/${ev.attack}/${ev.defense}/${ev.spAttack}/${ev.spDefense}/${ev.speed}:" +
                "${part.nature.up?.name.orEmpty()}:${p.currentHp}:${p.revealedMoveIds.size}:" +
                "${part.attackRank}/${part.defenseRank}/${part.spAttackRank}/${part.spDefenseRank}/${part.speedRank}:" +
                "${part.statusCondition.orEmpty()}:${part.itemName.orEmpty()}:${part.abilityName.orEmpty()}"
    }

    private fun createTypeLookup(): TypeChartLookup {
        val chart = cachedTypeChart
        return TypeChartLookup { moveTypeId, defType1Id, defType2Id ->
            val m1 = chart[moveTypeId to defType1Id] ?: 1.0
            val m2 = if (defType2Id != null && defType2Id != defType1Id) {
                chart[moveTypeId to defType2Id] ?: 1.0
            } else {
                1.0
            }
            m1 * m2
        }
    }

    private fun updateFallbackRecommendations() {
        val pSlot = playerActiveKey?.let { playerSlots[it] }
        val oSlot = opponentActiveKey?.let { opponentSlots[it] }
        val pHp = pSlot?.hpPercent ?: 100
        val oHp = oSlot?.hpPercent ?: 100
        val winPct = (estimateCurrentWinRate() * 100).toInt()

        val rankings = listOf(
            OverlayActionRank(1, "対面データ待機中", "勝率 ${winPct}%", "自分HP ${pHp}% / 相手HP ${oHp}%"),
            OverlayActionRank(2, "コマンド画面を認識中", "-", "ポケモン名を取得すると実計算を開始"),
        )
        OverlayStateHolder.updateActionRankings(
            rankings = rankings,
            rateLabel = rateProfileLabel,
        )
    }

    private fun resolvePolicyProfile(rate: Double): OpponentPolicyProfile = when {
        rate >= 1750.0 -> OpponentPolicyProfile.HIGH_RATE
        rate < 1550.0 -> OpponentPolicyProfile.LOW_RATE
        else -> OpponentPolicyProfile.STANDARD
    }

    private companion object {
        const val DEEP_SEARCH_TIMEOUT_MS = 30_000L
        const val USER_CACHE_REFRESH_INTERVAL_MS = 2_000L

        val ITEM_KEYWORDS = listOf(
            "のみ", "たべのこし", "くろいヘドロ", "ゴツゴツ", "タスキ",
            "メガネ", "ハチマキ", "スカーフ", "ナイト", "いのちのたま",
            "チョッキ", "きせき", "ブーツ", "たつじん", "ふうせん",
            "ブーストエナジー", "ハーブ", "レンズ", "おふだ", "ジュエル",
        )
    }
}