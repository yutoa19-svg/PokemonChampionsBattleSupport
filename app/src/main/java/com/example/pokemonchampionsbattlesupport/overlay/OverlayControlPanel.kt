package com.example.pokemonchampionsbattlesupport.overlay

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pokemonchampionsbattlesupport.data.db.AppDatabase
import com.example.pokemonchampionsbattlesupport.data.repository.UserDataRepository
import com.example.pokemonchampionsbattlesupport.data.userdb.UserDatabase
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.BattleMatchEntity
import com.example.pokemonchampionsbattlesupport.data.userdb.entity.PartyEntity
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverlayControlPanel(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val overlayState by OverlayStateHolder.state.collectAsStateWithLifecycle()
    val allMatches by remember(context) {
        UserDatabase.getInstance(context).battleHistoryDao().observeAllMatches()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasNotificationPermission by remember { mutableStateOf(checkNotificationPermission(context)) }
    var syncedPartyCount by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotificationPermission = granted || checkNotificationPermission(context)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            scope.launch {
                syncedPartyCount = syncRegisteredPartiesToOverlay(context)
                BattleOverlayService.startCapture(context, result.resultCode, data)
            }
        } else {
            OverlayStateHolder.setStatusNote("画面解析の許可がキャンセルされました")
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                hasNotificationPermission = checkNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        syncedPartyCount = syncRegisteredPartiesToOverlay(context)
    }

    val statusLabel = when {
        !overlayState.isServiceRunning -> "停止中"
        overlayState.isCaptureRunning -> "OCR解析ON (${overlayState.mode.label})"
        overlayState.isOverlayVisible -> "表示中 (${overlayState.mode.label})"
        else -> "通知待機中"
    }
    val statusColor = when {
        !overlayState.isServiceRunning -> MaterialTheme.colorScheme.onSurfaceVariant
        overlayState.isCaptureRunning -> Color(0xFF1565C0)
        overlayState.isOverlayVisible -> Color(0xFF2E7D32)
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ゲーム上オーバーレイ ＆ 自動OCR解析",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "状態: $statusLabel / 連携パーティ: ${if (syncedPartyCount > 0) "${syncedPartyCount}件" else "サンプル"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                    )
                }
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(if (expanded) "閉じる ▲" else "テスト操作 ▼", fontSize = 12.sp)
                }
            }

            if (!hasOverlayPermission || !hasNotificationPermission) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!hasOverlayPermission) {
                        Button(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                ).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("①「他のアプリの上に重ねて表示」を許可")
                        }
                    }
                    if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        OutlinedButton(
                            onClick = {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("② 通知権限を許可（表示／終了ボタン用）")
                        }
                    }
                }
            } else {
                // オーバーレイ起動・表示・終了
                if (!overlayState.isServiceRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    syncedPartyCount = syncRegisteredPartiesToOverlay(context)
                                    BattleOverlayService.start(context, showImmediately = false)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1.2f),
                        ) {
                            Text("通知に常駐して開始", fontSize = 12.sp)
                        }
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    syncedPartyCount = syncRegisteredPartiesToOverlay(context)
                                    BattleOverlayService.start(context, showImmediately = true)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("すぐ表示", fontSize = 12.sp)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { OverlayStateHolder.toggleVisibility() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                if (overlayState.isOverlayVisible) "オーバーレイを隠す" else "オーバーレイを表示",
                                fontSize = 12.sp,
                            )
                        }
                        Button(
                            onClick = { BattleOverlayService.stop(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(0.65f),
                        ) {
                            Text("終了", fontSize = 12.sp)
                        }
                    }
                }

                // リアルタイム画面解析（MediaProjection + ML Kit OCR）の開始・停止ボタン
                if (!overlayState.isCaptureRunning) {
                    Button(
                        onClick = {
                            val projectionManager = context.getSystemService(
                                Context.MEDIA_PROJECTION_SERVICE,
                            ) as MediaProjectionManager
                            mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("画面解析（自動OCR・履歴保存）を開始", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "OCR: ${overlayState.lastOcrSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { BattleOverlayService.stopCapture(context) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("解析停止", fontSize = 11.sp)
                        }
                    }
                }
            }

            if (expanded) {
                HorizontalDivider()
                Text(
                    text = "表示モード切替テスト（他アプリ上・横画面での位置確認用）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OverlayDisplayMode.entries.forEach { mode ->
                        FilterChip(
                            selected = overlayState.mode == mode,
                            onClick = {
                                if (mode == OverlayDisplayMode.DISAMBIGUATION) {
                                    OverlayStateHolder.openDisambiguation(
                                        title = "フォルム／ニックネーム候補を選択",
                                        candidates = listOf(
                                            OverlayDisambiguationCandidate(null, "ヒートロトム", "ほのお / でんき"),
                                            OverlayDisambiguationCandidate(null, "ウォッシュロトム", "みず / でんき"),
                                            OverlayDisambiguationCandidate(null, "カットロトム", "くさ / でんき"),
                                        ),
                                    )
                                } else if (mode == OverlayDisplayMode.DISCONNECT_CONFIRM) {
                                    OverlayStateHolder.openDisconnectConfirm()
                                } else {
                                    OverlayStateHolder.setMode(mode)
                                }
                            },
                            label = { Text(mode.label, fontSize = 11.sp) },
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            syncedPartyCount = syncRegisteredPartiesToOverlay(context)
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("登録パーティ一覧を再同期", fontSize = 12.sp)
                }
            }
        }
        }

        RecentBattleStatsCard(matches = allMatches)
    }
}

@Composable
private fun RecentBattleStatsCard(
    matches: List<BattleMatchEntity>,
    modifier: Modifier = Modifier,
) {
    val thirtyDaysMs = 30L * 24L * 60L * 60L * 1000L
    val cutoff = remember(matches.size) { System.currentTimeMillis() - thirtyDaysMs }
    val recentMatches = remember(matches, cutoff) {
        matches
            .filter { it.playedAtEpochMs >= cutoff }
            .sortedByDescending { it.playedAtEpochMs }
    }
    val totalGames = recentMatches.size
    val wins = recentMatches.count { it.isWin }
    val losses = totalGames - wins
    val winRatePct = if (totalGames > 0) wins * 100.0 / totalGames else null

    val latestRate = remember(recentMatches, matches) {
        recentMatches.firstOrNull { it.playerRate > 0.0 }?.playerRate
            ?: matches.maxByOrNull { it.playedAtEpochMs }?.takeIf { it.playerRate > 0.0 }?.playerRate
    }
    val peakRate = remember(recentMatches) {
        recentMatches.mapNotNull { it.playerRate.takeIf { r -> r > 0.0 } }.maxOrNull()
    }

    fun formatRate(rate: Double?): String {
        if (rate == null) return "—"
        return if (rate % 1.0 == 0.0) {
            rate.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rate)
        }
    }

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "直近30日間の戦績サマリー",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )

            if (totalGames == 0) {
                Text(
                    text = "直近30日間の対戦記録はまだありません。画面解析を開始して対戦すると勝率・レートが自動で集計されます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "勝率",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = winRatePct?.let { String.format(Locale.JAPAN, "%.1f%%", it) } ?: "—",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if ((winRatePct ?: 0.0) >= 50.0) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = "${totalGames}戦（${wins}勝 ${losses}敗）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = "最新レート",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = formatRate(latestRate),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (peakRate != null) {
                            Text(
                                text = "期間最高: ${formatRate(peakRate)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun checkNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}

private suspend fun syncRegisteredPartiesToOverlay(context: Context): Int = withContext(Dispatchers.IO) {
    val userDb = UserDatabase.getInstance(context)
    val masterDb = AppDatabase.getInstance(context)
    val userRepo = UserDataRepository(
        userPokemonDao = userDb.userPokemonDao(),
        partyDao = userDb.partyDao(),
    )

    val parties = mutableListOf<PartyEntity>()
    userDb.query(
        """
        SELECT party_id, party_name,
               slot1_user_pokemon_id, slot2_user_pokemon_id, slot3_user_pokemon_id,
               slot4_user_pokemon_id, slot5_user_pokemon_id, slot6_user_pokemon_id,
               memo, updated_at
        FROM parties
        ORDER BY updated_at DESC
        """.trimIndent(),
        null,
    ).use { cursor ->
        while (cursor.moveToNext()) {
            parties.add(
                PartyEntity(
                    partyId = cursor.getLong(0),
                    partyName = cursor.getString(1) ?: "",
                    slot1UserPokemonId = if (cursor.isNull(2)) null else cursor.getLong(2),
                    slot2UserPokemonId = if (cursor.isNull(3)) null else cursor.getLong(3),
                    slot3UserPokemonId = if (cursor.isNull(4)) null else cursor.getLong(4),
                    slot4UserPokemonId = if (cursor.isNull(5)) null else cursor.getLong(5),
                    slot5UserPokemonId = if (cursor.isNull(6)) null else cursor.getLong(6),
                    slot6UserPokemonId = if (cursor.isNull(7)) null else cursor.getLong(7),
                    memo = cursor.getString(8) ?: "",
                    updatedAt = cursor.getLong(9),
                ),
            )
        }
    }

    if (parties.isEmpty()) {
        OverlayStateHolder.loadPreviewSamplesIfEmpty()
        return@withContext 0
    }

    val userPokemonMap = userRepo.observeUserPokemon().first().associateBy { it.userPokemonId }
    val pokemonNameMap = masterDb.pokemonDao().observeAll().first().associate { it.pokemonId to it.pokemonName }

    val summaries = parties.map { party ->
        val names = party.slotIds()
            .mapNotNull { slotId -> slotId?.let(userPokemonMap::get) }
            .map { up ->
                val baseName = pokemonNameMap[up.pokemonId] ?: "ID:${up.pokemonId}"
                if (up.nickname.isNotBlank()) up.nickname else baseName
            }
        OverlayPartySummary(
            partyId = party.partyId,
            partyName = party.partyName.ifBlank { "パーティ #${party.partyId}" },
            memberSummary = names.joinToString(" / "),
        )
    }

    OverlayStateHolder.updateAvailableParties(summaries)
    OverlayStateHolder.loadPreviewSamplesIfEmpty()
    summaries.size
}