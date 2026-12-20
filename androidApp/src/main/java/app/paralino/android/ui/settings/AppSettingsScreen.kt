package app.paralino.android.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource as androidStringResource
import app.paralino.android.R
import app.paralino.android.interop.ui.standing.StandingManageHostScreen
import app.paralino.android.interop.ui.vault.VaultEntryCard
import app.paralino.android.interop.ui.vault.VaultHostScreen
import app.paralino.android.ui.theme.AppBackgroundStore
import app.paralino.core.ui.theme.glassCard
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    var showAppearanceExtras by remember { mutableStateOf(false) }
    if (showAppearanceExtras) {
        // 外观与更多（任务 G 第 7/8/10/11/12 条）：字体大小、深色
        // 模式、个人数据导出、桌面快捷方式、版本更新检查，独立
        // 一页滚动看全，不挤原设置列表。
        Scaffold(
            modifier = Modifier.safeDrawingPadding().fillMaxSize(),
            topBar = {
                DefaultToolbar(
                    title = androidStringResource(R.string.mylove_settings_appearance_more),
                    navigationIcon = {
                        ToolbarButtons.Back { showAppearanceExtras = false }
                    },
                )
            },
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 40.dp),
            ) {
                AppearanceSettingsCard()
                DataExportSettingsCard()
                ShortcutSettingsCard()
                AppUpdateSettingsCard()
                app.paralino.android.interop.ui.CrashLogSettingsCard()
            }
        }
        return
    }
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
            // 保险库：设置页最顶部第一张卡（主页功能区也有同款
            // 入口）。录制/截屏/相册等按类型文件夹存放，点开先
            // 过应用锁；保存成功提示也可直达对应分类。
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 20.dp),
            ) {
                VaultEntryCard(onClick = { showVault = true })
            }
            // 语言选择（简体中文/English/跟随系统）：Android 专属 per-app locale，
            // 不进 common 的 AppSettingsScreenCore，避免影响 iOS。
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp),
            ) {
                LanguageSettingsItem()
            }
            // 长期授权管理（第二十七阶段 B）：原设置页内入口，
            // 一次授权、长期有效、随时可撤销；成员页也可逐人设置。
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp)
                    .fillMaxWidth()
                    .glassCard(RoundedCornerShape(16.dp))
                    .clickable { showStandingManage = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = androidStringResource(R.string.mylove_settings_standing),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = androidStringResource(R.string.mylove_settings_standing_desc),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                    ),
                )
            }
            // 背景图片（任务3）：从相册选图作全应用背景，毛玻璃卡片透出；
            // 复制进应用私有目录持久化，重启不丢；可恢复默认渐变。
            BackgroundImageSettingsCard()
            // 外观与更多入口（任务 G）：字体/深色/导出/快捷方式/更新。
            Row(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp)
                    .fillMaxWidth()
                    .glassCard(RoundedCornerShape(16.dp))
                    .clickable { showAppearanceExtras = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = androidStringResource(R.string.mylove_settings_appearance_more),
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = androidStringResource(R.string.mylove_settings_appearance_more_desc),
                        style = MaterialTheme.typography.body2.copy(
                            color = MaterialTheme.colors.onSurface
                                .copy(alpha = 0.82f),
                        ),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "›",
                    style = MaterialTheme.typography.h6.copy(
                        color = MaterialTheme.colors.onSurface
                            .copy(alpha = 0.45f),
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
@Composable
private fun BackgroundImageSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    AppBackgroundStore.init(context)
    val version by AppBackgroundStore.versionFlow.collectAsState()
    val hasCustom = version > 0L
    var errorText by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = AppBackgroundStore.setFromUri(context, uri)
                errorText = if (ok) null else context.getString(R.string.mylove_settings_background_error)
            }
        }
    }

    val preview by produceState<Bitmap?>(initialValue = null, version) {
        value = if (version > 0L) {
            withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(
                        AppBackgroundStore.backgroundFile(context).absolutePath,
                    )
                } catch (e: Exception) {
                    null
                }
            }
        } else {
            null
        }
    }

    Column(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = androidStringResource(R.string.mylove_settings_background),
                    style = MaterialTheme.typography.subtitle1.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = androidStringResource(
                        if (hasCustom) {
                            R.string.mylove_settings_background_custom
                        } else {
                            R.string.mylove_settings_background_default
                        }
                    ),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
                    ),
                )
            }
            val currentPreview = preview
            if (hasCustom && currentPreview != null) {
                Spacer(modifier = Modifier.width(12.dp))
                Image(
                    bitmap = currentPreview.asImageBitmap(),
                    contentDescription = androidStringResource(R.string.mylove_settings_background_preview),
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        errorText?.let { message ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.error,
                ),
            )
        }
        Row {
            TextButton(
                onClick = {
                    picker.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                },
            ) {
                Text(text = androidStringResource(if (hasCustom) R.string.mylove_settings_background_change else R.string.mylove_settings_background_pick))
            }
            if (hasCustom) {
                TextButton(onClick = { AppBackgroundStore.clear(context) }) {
                    Text(text = androidStringResource(R.string.mylove_settings_background_restore))
                }
            }
        }
    }
}
