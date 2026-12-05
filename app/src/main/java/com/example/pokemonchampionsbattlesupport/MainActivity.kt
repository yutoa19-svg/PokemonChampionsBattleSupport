package com.example.pokemonchampionsbattlesupport

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.overlay.OverlayControlPanel
import com.example.pokemonchampionsbattlesupport.ui.calculator.DamageCalcScreen
import com.example.pokemonchampionsbattlesupport.ui.common.LockScreenOrientation
import com.example.pokemonchampionsbattlesupport.ui.history.BattleHistoryHostScreen
import com.example.pokemonchampionsbattlesupport.ui.party.PartyScreen
import com.example.pokemonchampionsbattlesupport.ui.pokemon.PokemonHomeScreen
import com.example.pokemonchampionsbattlesupport.ui.settings.SettingsScreen
import com.example.pokemonchampionsbattlesupport.ui.simulator.BattleSimulatorScreen
import com.example.pokemonchampionsbattlesupport.ui.theme.PokemonChampionsBattleSupportTheme
import com.example.pokemonchampionsbattlesupport.ui.usage.UsageStatsScreen
import com.example.pokemonchampionsbattlesupport.ui.userpokemon.UserPokemonScreen

private enum class MainTab(
    val label: String,
    val badge: String,
) {
    POKEDEX("図鑑", "📖"),
    USAGE("使用率", "📊"),
    USER_POKEMON("育成", "⚡"),
    PARTY("パーティ", "🛡"),
    CALCULATOR("計算", "⚔"),
    BATTLE("対戦", "🤖"),
}

private enum class BattleSubMode {
    ANALYSIS,
    SETTINGS,
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PokemonChampionsBattleSupportTheme {
                PokemonChampionsApp()
            }
        }
    }
}

@Composable
private fun PokemonChampionsApp() {
    val context = LocalContext.current
    val settingsRepository = remember(context) { AppSettingsRepository.getInstance(context) }
    val modeSettings by settingsRepository.settings.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(MainTab.POKEDEX) }
    var battleSubMode by rememberSaveable { mutableStateOf(BattleSubMode.ANALYSIS) }
    var isHistoryModeOpen by rememberSaveable { mutableStateOf(false) }

    // 履歴・分析モード中は横画面フルスクリーン表示
    if (isHistoryModeOpen) {
        BattleHistoryHostScreen(
            onCloseHistoryMode = { isHistoryModeOpen = false },
        )
        return
    }

    // 通常の管理・計算画面は縦画面固定
    LockScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Text(
                                text = tab.badge,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        val bottomPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottomPadding)
                .consumeWindowInsets(bottomPadding),
        ) {
            when (selectedTab) {
                MainTab.POKEDEX -> PokemonHomeScreen()
                MainTab.USAGE -> UsageStatsScreen()
                MainTab.USER_POKEMON -> UserPokemonScreen()
                MainTab.PARTY -> PartyScreen()
                MainTab.CALCULATOR -> DamageCalcScreen()
                MainTab.BATTLE -> BattleHubScreen(
                    subMode = battleSubMode,
                    modeSettings = modeSettings,
                    onSelectSubMode = { battleSubMode = it },
                    onOpenHistoryMode = { isHistoryModeOpen = true },
                )
            }
        }
    }
}

@Composable
private fun BattleHubScreen(
    subMode: BattleSubMode,
    modeSettings: AppModeSettings,
    onSelectSubMode: (BattleSubMode) -> Unit,
    onOpenHistoryMode: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 解析モード・履歴モード・設定の切り替えバー
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = subMode == BattleSubMode.ANALYSIS,
                onClick = { onSelectSubMode(BattleSubMode.ANALYSIS) },
                label = { Text("解析モード") },
            )
            FilterChip(
                selected = false,
                enabled = modeSettings.historyModeEnabled,
                onClick = onOpenHistoryMode,
                label = { Text("履歴・分析 (横)") },
            )
            FilterChip(
                selected = subMode == BattleSubMode.SETTINGS,
                onClick = { onSelectSubMode(BattleSubMode.SETTINGS) },
                label = { Text("設定") },
            )
        }
        HorizontalDivider()

        Box(modifier = Modifier.weight(1f)) {
            when (subMode) {
                BattleSubMode.ANALYSIS -> {
                    if (modeSettings.analysisModeEnabled) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            OverlayControlPanel(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                BattleSimulatorScreen()
                            }
                        }
                    } else {
                        DisabledModePlaceholder(
                            title = "解析モードはOFFになっています",
                            onOpenSettings = { onSelectSubMode(BattleSubMode.SETTINGS) },
                        )
                    }
                }
                BattleSubMode.SETTINGS -> SettingsScreen()
            }
        }
    }
}

@Composable
private fun DisabledModePlaceholder(
    title: String,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Button(onClick = onOpenSettings) {
                Text("設定画面でONにする")
            }
        }
    }
}