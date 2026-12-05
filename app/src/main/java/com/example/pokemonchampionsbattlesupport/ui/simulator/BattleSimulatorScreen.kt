package com.example.pokemonchampionsbattlesupport.ui.simulator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pokemonchampionsbattlesupport.data.db.entity.PokemonEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.UserPokemonEntity
import com.example.pokemonchampionsbattlesupport.domain.ai.ActionEvaluation
import com.example.pokemonchampionsbattlesupport.domain.ai.OpponentPolicyProfile
import com.example.pokemonchampionsbattlesupport.domain.estimator.PokemonStatBelief
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleSide
import com.example.pokemonchampionsbattlesupport.domain.simulator.BattleState

private data class SlotPickerTarget(
    val isPlayer: Boolean,
    val slotIndex: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BattleSimulatorScreen(
    modifier: Modifier = Modifier,
    viewModel: BattleSimulatorViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var pickerTarget by remember { mutableStateOf<SlotPickerTarget?>(null) }

    val pokemonMap = remember(uiState.pokemonList) {
        uiState.pokemonList.associateBy { it.pokemonId }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("3vs3 対戦AIサポート") },
                actions = {
                    if (uiState.battleState != null) {
                        TextButton(onClick = viewModel::resetBattle) {
                            Text("選出へ戻る")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        val battleState = uiState.battleState
        if (battleState == null) {
            SetupView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                uiState = uiState,
                onPickSlot = { isPlayer, idx -> pickerTarget = SlotPickerTarget(isPlayer, idx) },
                onSelectProfile = viewModel::selectPolicyProfile,
                onStartBattle = viewModel::startBattle,
            )
        } else {
            ActiveBattleView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                uiState = uiState,
                state = battleState,
                onSelectProfile = viewModel::selectPolicyProfile,
                onExecuteAction = { eval -> viewModel.executeTurn(eval.action) },
                onRecordTurnOrder = viewModel::recordTurnOrderObservation,
            )
        }
    }

    val target = pickerTarget
    if (target != null) {
        SlotPickerDialog(
            title = if (target.isPlayer) "自分の選出 枠${target.slotIndex + 1}" else "相手の選出 枠${target.slotIndex + 1}",
            allowUserBox = target.isPlayer,
            userPokemonList = uiState.userPokemonList,
            pokemonList = uiState.pokemonList,
            pokemonMap = pokemonMap,
            onSelectUserPokemon = { up ->
                viewModel.selectPlayerSlotUserPokemon(target.slotIndex, up)
                pickerTarget = null
            },
            onSelectMasterPokemon = { p ->
                viewModel.selectSlotMasterPokemon(target.isPlayer, target.slotIndex, p)
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupView(
    modifier: Modifier,
    uiState: BattleSimulatorUiState,
    onPickSlot: (Boolean, Int) -> Unit,
    onSelectProfile: (OpponentPolicyProfile) -> Unit,
    onStartBattle: () -> Unit,
) {
    val profiles = listOf(
        OpponentPolicyProfile.STANDARD,
        OpponentPolicyProfile.LOW_RATE,
        OpponentPolicyProfile.HIGH_RATE,
    )

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("自分の選出（最大3体）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    uiState.playerSlots.forEachIndexed { idx, slot ->
                        OutlinedButton(
                            onClick = { onPickSlot(true, idx) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("枠${idx + 1}: ${slot.displayName}")
                        }
                    }
                }
            }
        }

        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("相手の選出（最大3体）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    uiState.opponentSlots.forEachIndexed { idx, slot ->
                        OutlinedButton(
                            onClick = { onPickSlot(false, idx) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("枠${idx + 1}: ${slot.displayName}")
                        }
                    }
                }
            }
        }

        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("相手行動モデル（レート帯想定）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        profiles.forEach { profile ->
                            FilterChip(
                                selected = uiState.selectedProfile.name == profile.name,
                                onClick = { onSelectProfile(profile) },
                                label = { Text(profile.name) },
                            )
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = onStartBattle,
                enabled = uiState.isReadyToStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("対戦シミュレーションを開始")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveBattleView(
    modifier: Modifier,
    uiState: BattleSimulatorUiState,
    state: BattleState,
    onSelectProfile: (OpponentPolicyProfile) -> Unit,
    onExecuteAction: (ActionEvaluation) -> Unit,
    onRecordTurnOrder: (Boolean) -> Unit,
) {
    val activeBelief = uiState.opponentBeliefs.getOrNull(state.opponent.activeIndex)
    val profiles = listOf(
        OpponentPolicyProfile.STANDARD,
        OpponentPolicyProfile.LOW_RATE,
        OpponentPolicyProfile.HIGH_RATE,
    )

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            BattleFieldCard(state = state)
        }

        if (activeBelief != null) {
            item {
                SpeedEstimatorCard(
                    belief = activeBelief,
                    playerSpeed = state.player.active.effectiveSpeed,
                    onOpponentMovedFirst = { onRecordTurnOrder(true) },
                    onPlayerMovedFirst = { onRecordTurnOrder(false) },
                )
            }
        }

        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                profiles.forEach { profile ->
                    FilterChip(
                        selected = uiState.selectedProfile.name == profile.name,
                        onClick = { onSelectProfile(profile) },
                        label = { Text(profile.name) },
                    )
                }
            }
        }

        item {
            Text(
                text = if (state.isTerminal) "試合終了" else "AI 推奨行動ランキング（タップで1ターン進行）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        items(uiState.recommendations) { eval ->
            RecommendationCard(
                eval = eval,
                onClick = { onExecuteAction(eval) },
            )
        }

        if (uiState.battleLogs.isNotEmpty()) {
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("バトルログ", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        uiState.battleLogs.takeLast(8).forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun BattleFieldCard(state: BattleState) {
    val pActive = state.player.active
    val oActive = state.opponent.active

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Turn ${state.turn}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "残数: 自分 ${state.player.aliveCount} vs 相手 ${state.opponent.aliveCount}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (state.isTerminal) {
                val msg = when (state.winner) {
                    BattleSide.PLAYER -> "自分の勝利！"
                    BattleSide.OPPONENT -> "相手の勝利..."
                    null -> "引き分け"
                }
                Text(msg, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }

            Text(
                text = "相手: ${oActive.displayName}  HP ${oActive.currentHp}/${oActive.maxHp} (${(oActive.hpRatio * 100).toInt()}%)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            LinearProgressIndicator(
                progress = { oActive.hpRatio.toFloat() },
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )

            HorizontalDivider()

            Text(
                text = "自分: ${pActive.displayName}  HP ${pActive.currentHp}/${pActive.maxHp} (${(pActive.hpRatio * 100).toInt()}%) / S=${pActive.effectiveSpeed}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            LinearProgressIndicator(
                progress = { pActive.hpRatio.toFloat() },
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
        }
    }
}

@Composable
private fun SpeedEstimatorCard(
    belief: PokemonStatBelief,
    playerSpeed: Int,
    onOpponentMovedFirst: () -> Unit,
    onPlayerMovedFirst: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "相手ステータス推定（${belief.pokemon.pokemonName}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = belief.speedRangeText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onOpponentMovedFirst,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("相手が先制 (S≧$playerSpeed)")
                }
                FilledTonalButton(
                    onClick = onPlayerMovedFirst,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("自分が先制 (S≦$playerSpeed)")
                }
            }
        }
    }
}

@Composable
private fun RecommendationCard(
    eval: ActionEvaluation,
    onClick: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = eval.action.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "評価値: ${"%+.1f".format(eval.expectedScore)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            eval.branches.take(3).forEach { branch ->
                val pct = (branch.opponentAction.probability * 100).toInt()
                Text(
                    text = "・対 ${branch.opponentAction.action.label}（${branch.opponentAction.category.label} $pct%）→ ${"%+.1f".format(branch.score)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SlotPickerDialog(
    title: String,
    allowUserBox: Boolean,
    userPokemonList: List<UserPokemonEntity>,
    pokemonList: List<PokemonEntity>,
    pokemonMap: Map<Int, PokemonEntity>,
    onSelectUserPokemon: (UserPokemonEntity) -> Unit,
    onSelectMasterPokemon: (PokemonEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var fromBox by remember(allowUserBox, userPokemonList) {
        mutableStateOf(allowUserBox && userPokemonList.isNotEmpty())
    }
    var query by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowUserBox) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = fromBox,
                            onClick = { fromBox = true },
                            label = { Text("育成ボックス") },
                        )
                        FilterChip(
                            selected = !fromBox,
                            onClick = { fromBox = false },
                            label = { Text("図鑑") },
                        )
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("ポケモン名で検索...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    if (fromBox) {
                        val filtered = userPokemonList.filter { up ->
                            val name = pokemonMap[up.pokemonId]?.pokemonName.orEmpty()
                            query.isBlank() ||
                                    name.contains(query.trim(), ignoreCase = true) ||
                                    up.nickname.contains(query.trim(), ignoreCase = true)
                        }
                        items(filtered, key = { it.userPokemonId }) { up ->
                            val baseName = pokemonMap[up.pokemonId]?.pokemonName ?: "ID:${up.pokemonId}"
                            val label = if (up.nickname.isNotBlank()) "${up.nickname}（$baseName）" else baseName
                            Text(
                                text = label,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectUserPokemon(up) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                    } else {
                        val filtered = if (query.isBlank()) {
                            pokemonList
                        } else {
                            pokemonList.filter { it.pokemonName.contains(query.trim(), ignoreCase = true) }
                        }
                        items(filtered, key = { it.pokemonId }) { p ->
                            Text(
                                text = p.pokemonName,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectMasterPokemon(p) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
    )
}