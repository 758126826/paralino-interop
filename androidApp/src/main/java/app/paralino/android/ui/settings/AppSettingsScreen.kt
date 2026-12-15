package app.paralino.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import app.paralino.android.interop.ui.standing.StandingManageHostScreen
import app.paralino.android.interop.ui.vault.VaultHostScreen
import app.paralino.core.ui.theme.AppColors
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.core.resources.moko.*
import app.paralino.core.presentation.settings.generic.AppSettingsViewModel
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.settings.AppSettingsScreenCore
import dev.icerock.moko.resources.compose.stringResource
import org.koin.androidx.compose.koinViewModel

@Composable
fun AppSettingsScreen(
    appState: MainAppState,
    vm: AppSettingsViewModel = koinViewModel()
) {
    var showStandingManage by remember { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }
    if (showVault) {
        VaultHostScreen(
            onBack = { showVault = false },
            modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        )
        return
    }
    if (showStandingManage) {
        StandingManageHostScreen(
            onBack = { showStandingManage = false },
            modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        )
        return
    }

    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } }
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // 语言选择（简体中文/English/跟随系统）：Android 专属 per-app locale，
            // 不进 common 的 AppSettingsScreenCore，避免影响 iOS。
            Box(modifier = Modifier.padding(horizontal = 20.dp).padding(top = 20.dp)) {
                LanguageSettingsItem()
            }
            // 长期授权管理（第二十七阶段 B）：原设置页内入口，
            // 一次授权、长期有效、随时可撤销；成员页也可逐人设置。
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colors.surface)
                    .border(
                        width = 1.dp,
                        color = AppColors.accent.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .clickable { showStandingManage = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = "长期授权管理",
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "一次授权、长期有效、随时可撤销 · 命中后免频繁点确定",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colors.surface)
                    .border(
                        width = 1.dp,
                        color = AppColors.accent.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .clickable { showVault = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = "保险库",
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "查看已保存的相册 / 截屏 / 录制 · 加密保存在本机，应用锁保护",
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                AppSettingsScreenCore(
                    vm = vm,
                    appState = appState,
                    paddingValues = PaddingValues(0.dp),
                    onAppThemeClick = {
                        appState.navController.navigate(AppScreen.Settings.AppTheme)
                    },
                    onMeasurementSystemClick = {
                        appState.navController.navigate(AppScreen.Settings.MeasurementSystem)
                    },
                    onNotificationGroupingClick = {
                        appState.navController.navigate(AppScreen.Settings.NotificationGrouping)
                    },
                    onMapInteractionsClick = {
                        appState.navController.navigate(AppScreen.Settings.MapInteractions)
                    },
                    onNavigationAppClick = {},
                    onPlaceSearchSettingsClick = {
                        appState.navController.navigate(AppScreen.Settings.PlaceSearch)
                    },
                    onPersonalSpaceSettingsClick = {
                        appState.navController.navigate(AppScreen.Settings.PersonalSpaceFeature)
                    },
                    onNotificationSocketSettingsClick = {
                        appState.navController.navigate(AppScreen.Settings.NotificationSocket)
                    },
                    onMapSourceSettingsClick = {
                        appState.navController.navigate(AppScreen.Settings.MapsProvider)
                    }
                )
            }
        }
    }
}