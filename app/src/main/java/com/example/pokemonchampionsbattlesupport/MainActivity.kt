package com.example.pokemonchampionsbattlesupport

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.pokemonchampionsbattlesupport.data.preferences.AppModeSettings
import com.example.pokemonchampionsbattlesupport.data.preferences.AppSettingsRepository
import com.example.pokemonchampionsbattlesupport.data.repository.MetaPriorsAutoUpdater
import com.example.pokemonchampionsbattlesupport.overlay.OverlayControlPanel
import com.example.pokemonchampionsbattlesupport.ui.calculator.DamageCalcScreen
import com.example.pokemonchampionsbattlesupport.ui.common.LockScreenOrientation
import com.example.pokemonchampionsbattlesupport.ui.history.BattleHistoryHostScreen
import com.example.pokemonchampionsbattlesupport.ui.party.PartyScreen
import com.example.pokemonchampionsbattlesupport.ui.pokemon.PokemonHomeScreen
import com.example.pokemonchampionsbattlesupport.ui.settings.SettingsScreen
import com.example.pokemonchampionsbattlesupport.ui.theme.PokemonChampionsBattleSupportTheme
import com.example.pokemonchampionsbattlesupport.ui.usage.UsageStatsScreen
import com.example.pokemonchampionsbattlesupport.ui.userpokemon.UserPokemonScreen
import kotlinx.coroutines.launch

/** 下部メニュー5タブ（左から並べる順） */
private enum class MainTab(
    val label: String,
    @DrawableRes val iconRes: Int,
    val isFeaturedCenter: Boolean = false,
) {
    USAGE("使用率", R.drawable.ic_nav_usage),
    TRAINING("育成", R.drawable.ic_nav_training),
    BATTLE("対戦", R.drawable.ic_nav_battle, isFeaturedCenter = true),
    CALCULATOR("計算", R.drawable.ic_nav_calc),
    HISTORY("履歴", R.drawable.ic_nav_history),
}

/** 左上「≡」ドロワー内の画面（あとから項目を足す場合はここに1行追加するだけ） */
private enum class DrawerScreen(
    val label: String,
) {
    POKEDEX("図鑑"),
    SETTINGS("設定"),
}

/** 「育成」タブ内のサブ切り替え（育成個体 / パーティ） */
private enum class TrainingSubTab(val label: String) {
    USER_POKEMON("育成個体"),
    PARTY("パーティ"),
}

private val BOTTOM_BAR_HEIGHT = 68.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 設定時刻を過ぎていて未更新ならバックグラウンドで最新の使用率データを自動取得
        lifecycleScope.launch {
            MetaPriorsAutoUpdater(applicationContext).syncIfDue()
        }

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

    // 初期画面を別作成するまでは仮で中央の「対戦」を表示
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.BATTLE) }
    var activeDrawerScreen by rememberSaveable { mutableStateOf<DrawerScreen?>(null) }
    var trainingSubTab by rememberSaveable { mutableStateOf(TrainingSubTab.USER_POKEMON) }
    var isHistoryModeOpen by rememberSaveable { mutableStateOf(false) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // 履歴・分析モード中は横画面フルスクリーン表示
    if (isHistoryModeOpen) {
        BattleHistoryHostScreen(
            onCloseHistoryMode = { isHistoryModeOpen = false },
        )
        return
    }

    // 通常の管理・計算画面は縦画面固定
    LockScreenOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)

    // 戻るボタンでドロワーを閉じる／ドロワー画面から下部タブへ戻す
    BackHandler(enabled = drawerState.isOpen || activeDrawerScreen != null) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            activeDrawerScreen = null
        }
    }

    val currentTitle = activeDrawerScreen?.label ?: selectedTab.label

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(260.dp)) {
                Text(
                    text = "メニュー",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                )
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))

                DrawerScreen.entries.forEach { screen ->
                    NavigationDrawerItem(
                        label = { Text(screen.label) },
                        selected = activeDrawerScreen == screen,
                        onClick = {
                            activeDrawerScreen = screen
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                }
            }
        },
    ) {
        // 中央の対戦アイコンが下部バーの上へ自然に飛び出せるよう、外枠 Box で重ねる
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    AppTopBar(
                        title = currentTitle,
                        onOpenMenu = { scope.launch { drawerState.open() } },
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = innerPadding.calculateTopPadding())
                        .consumeWindowInsets(WindowInsets.statusBars)
                        .navigationBarsPadding()
                        .padding(bottom = BOTTOM_BAR_HEIGHT),
                ) {
                    val drawerScreen = activeDrawerScreen
                    if (drawerScreen != null) {
                        when (drawerScreen) {
                            DrawerScreen.POKEDEX -> PokemonHomeScreen()
                            DrawerScreen.SETTINGS -> SettingsScreen()
                        }
                    } else {
                        when (selectedTab) {
                            MainTab.USAGE -> UsageStatsScreen()
                            MainTab.TRAINING -> TrainingHubScreen(
                                subTab = trainingSubTab,
                                onSelectSubTab = { trainingSubTab = it },
                            )
                            MainTab.BATTLE -> BattleHubScreen(
                                modeSettings = modeSettings,
                                onOpenSettings = { activeDrawerScreen = DrawerScreen.SETTINGS },
                            )
                            MainTab.CALCULATOR -> DamageCalcScreen()
                            MainTab.HISTORY -> {
                                if (modeSettings.historyModeEnabled) {
                                    // 横画面フルスクリーンの履歴モードを開くボタン表示（通常はタブ押下で直接遷移）
                                    DisabledModePlaceholder(
                                        title = "履歴・分析（横画面）",
                                        buttonText = "履歴を開く",
                                        onAction = { isHistoryModeOpen = true },
                                    )
                                } else {
                                    DisabledModePlaceholder(
                                        title = "履歴・分析モードはOFFになっています",
                                        buttonText = "設定画面でONにする",
                                        onAction = { activeDrawerScreen = DrawerScreen.SETTINGS },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 下部5タブカスタムナビゲーションバー（中央の対戦を拡大・強調）
            CustomBottomNavBar(
                selectedTab = if (activeDrawerScreen == null) selectedTab else null,
                onSelectTab = { tab ->
                    activeDrawerScreen = null
                    if (tab == MainTab.HISTORY && modeSettings.historyModeEnabled) {
                        isHistoryModeOpen = true
                    } else {
                        selectedTab = tab
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun AppTopBar(
    title: String,
    onOpenMenu: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(48.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onOpenMenu) {
                    HamburgerIcon()
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun HamburgerIcon() {
    val lineColor = MaterialTheme.colorScheme.onSurface
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        repeat(3) {
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(2.4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(lineColor),
            )
        }
    }
}

@Composable
private fun CustomBottomNavBar(
    selectedTab: MainTab?,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val centerOverflow = 18.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .height(BOTTOM_BAR_HEIGHT + centerOverflow),
    ) {
        // 下部バー本体の背景帯
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(BOTTOM_BAR_HEIGHT),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            shadowElevation = 8.dp,
        ) {
            HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter))
        }

        // 5つのアイコンとラベル文字（中央の対戦のみ上へ飛び出すサイズ）
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
        ) {
            MainTab.entries.forEach { tab ->
                val isSelected = selectedTab == tab
                val iconSize = when {
                    tab.isFeaturedCenter && isSelected -> 62.dp
                    tab.isFeaturedCenter -> 56.dp
                    isSelected -> 36.dp
                    else -> 32.dp
                }
                val itemAlpha = if (isSelected || tab.isFeaturedCenter) 1f else 0.72f

                Column(
                    modifier = Modifier
                        .weight(if (tab.isFeaturedCenter) 1.25f else 1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(tab) },
                        )
                        .padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Image(
                        painter = painterResource(id = tab.iconRes),
                        contentDescription = tab.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(iconSize)
                            .alpha(itemAlpha),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        fontSize = if (tab.isFeaturedCenter) 11.sp else 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrainingHubScreen(
    subTab: TrainingSubTab,
    onSelectSubTab: (TrainingSubTab) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrainingSubTab.entries.forEach { tab ->
                FilterChip(
                    selected = subTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    label = { Text(tab.label) },
                )
            }
        }
        HorizontalDivider()
        Box(modifier = Modifier.weight(1f)) {
            when (subTab) {
                TrainingSubTab.USER_POKEMON -> UserPokemonScreen()
                TrainingSubTab.PARTY -> PartyScreen()
            }
        }
    }
}

@Composable
private fun BattleHubScreen(
    modeSettings: AppModeSettings,
    onOpenSettings: () -> Unit,
) {
    if (modeSettings.analysisModeEnabled) {
        Column(modifier = Modifier.fillMaxSize()) {
            OverlayControlPanel(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    } else {
        DisabledModePlaceholder(
            title = "解析モードはOFFになっています",
            buttonText = "設定画面でONにする",
            onAction = onOpenSettings,
        )
    }
}

@Composable
private fun DisabledModePlaceholder(
    title: String,
    buttonText: String,
    onAction: () -> Unit,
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
            Button(onClick = onAction) {
                Text(buttonText)
            }
        }
    }
}