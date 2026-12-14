package app.paralino.android.ui.settings

import androidx.compose.foundation.layout.Box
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