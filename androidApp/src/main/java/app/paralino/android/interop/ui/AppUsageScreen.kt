package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.AppTheme

/**
 * 应用情况页：对方当前前台应用 + 最近使用列表。
 *
 * 铁律落地：
 * - 只有对方同意（互通确认）且对方手机已开启系统「使用情况访问」权限时才有数据；
 * - 权限未授予时展示引导卡片，写清需要对方本人在自己手机上开启，
 *   不提供任何绕过路径、不静默采集；
 * - 顶部常驻授权提示 + 停止按钮（与相册页一致）。
 *
 * 无状态：数据与权限状态由调用方传入。
 */

/** 一个应用的使用情况。 */
data class AppUsageItem(
    val appName: String,
    /** 包名，如 com.tencent.mm，可空；仅作辅助识别展示。 */
    val packageName: String? = null,
    /** 最近使用文案，如「5 分钟前」「正在使用」。 */
    val lastUsedText: String,
    /** 使用时长文案，如「今天 1 小时 20 分」。 */
    val usageText: String,
    /** 时长占比 0f..1f，用于列表里的占比条；调用方按最长者归一化。 */
    val usageFraction: Float = 0f,
    /** 是否真在前台；false 表示最近使用的其他应用（同意瞬间本软件在前台时回退）。 */
    val isCurrentForeground: Boolean = false,
)

/**
 * @param hasUsagePermission 对方手机是否已开启系统「使用情况访问」权限。
 * @param currentApp 当前前台应用；无数据（如对方锁屏）时传 null，展示空态文案。
 * @param onRequestPermission 权限未授予时点击引导按钮（建议：向对方发送开启引导请求）。
 */
@Composable
fun AppUsageScreen(
    memberName: String,
    hasUsagePermission: Boolean,
    currentApp: AppUsageItem?,
    recentApps: List<AppUsageItem>,
    onStopViewing: () -> Unit,
    modifier: Modifier = Modifier,
    expiresText: String? = null,
    onBack: (() -> Unit)? = null,
    onRequestPermission: (() -> Unit)? = null,
    /** 加载失败文案，非空时展示错误横幅（与空状态 / 无权限区分）；可空。 */
    errorText: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 32.dp),
    ) {
        // 顶部栏
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colors.surface)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = CoreAppIcons.ChevronLeft.asPainterResource(),
                        contentDescription = L10n.t("返回"),
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.8f),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.tp((memberName), L10n.t("的应用情况")),
                    style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (hasUsagePermission) L10n.t("对方已授权 · 同步可见") else L10n.t("等待对方开启系统权限"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        if (errorText != null) {
            InteropErrorBanner(text = errorText, onRetry = onRetry)
            Spacer(Modifier.height(14.dp))
        }
        if (!hasUsagePermission) {
            UsagePermissionGuideCard(
                memberName = memberName,
                onRequestPermission = onRequestPermission,
            )
            return@Column
        }

        // 授权提示条：常驻 + 停止
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.10f else 0.26f))
                .border(1.dp, AppColors.accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = CoreAppIcons.Visibility.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = interopAccentContent(),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.tp((memberName), L10n.t("已同意共享应用情况")),
                    style = MaterialTheme.typography.body2.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = interopAccentContent(),
                    ),
                )
                if (expiresText != null) {
                    Text(
                        text = expiresText,
                        style = MaterialTheme.typography.caption.copy(
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                        ),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppColors.redMain)
                    .clickable(onClick = onStopViewing)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("停止查看"),
                    style = MaterialTheme.typography.button.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        // 当前前台应用大卡片
        Text(
            text = if (currentApp?.isCurrentForeground == true) L10n.t("正在使用") else L10n.t("当前 / 最近应用"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(10.dp))
        if (currentApp != null) {
            CurrentAppCard(app = currentApp)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colors.surface)
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("当前没有前台应用（对方可能已锁屏）"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(22.dp))

        Text(
            text = L10n.t("最近使用"),
            style = MaterialTheme.typography.subtitle1.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(10.dp))
        if (recentApps.isEmpty()) {
            Text(
                text = L10n.t("暂无最近使用记录"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                ),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colors.surface)
                    .padding(vertical = 6.dp),
            ) {
                recentApps.forEachIndexed { index, app ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 72.dp, end = 16.dp)
                                .height(1.dp)
                                .background(MaterialTheme.colors.onSurface.copy(alpha = 0.08f)),
                        )
                    }
                    RecentAppRow(app = app)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = L10n.t("应用情况只包含应用名与使用时长，不包含聊天内容等应用内数据"),
            style = MaterialTheme.typography.caption.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            ),
        )
    }
}

@Composable
private fun CurrentAppCard(app: AppUsageItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 12.dp, shape = RoundedCornerShape(24.dp), spotColor = AppColors.accentDark)
            .clip(RoundedCornerShape(24.dp))
            .background(
                brush = androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(AppColors.accentDark, AppColors.accent),
                ),
            )
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppInitialAvatar(appName = app.appName, size = 64, onAccent = true)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (app.isCurrentForeground) L10n.t("当前前台应用") else L10n.t("最近使用的其他应用"),
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.85f),
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = app.appName,
                style = MaterialTheme.typography.h5.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 包名只作小字辅助；名称回退为包名时不重复显示。
            if (!app.packageName.isNullOrBlank() && app.packageName != app.appName) {
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.caption.copy(
                        color = Color.White.copy(alpha = 0.75f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${app.lastUsedText} · ${app.usageText}",
                style = MaterialTheme.typography.body2.copy(
                    color = Color.White.copy(alpha = 0.88f),
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentAppRow(app: AppUsageItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppInitialAvatar(appName = app.appName, size = 44, onAccent = false)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.appName,
                style = MaterialTheme.typography.subtitle2.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 包名只作小字辅助；名称回退为包名时不重复显示。
            if (!app.packageName.isNullOrBlank() && app.packageName != app.appName) {
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.caption.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = app.lastUsedText,
                style = MaterialTheme.typography.caption.copy(
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.58f),
                ),
                maxLines = 1,
            )
            Spacer(Modifier.height(7.dp))
            // 使用时长占比条
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(MaterialTheme.colors.onSurface.copy(alpha = 0.10f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = app.usageFraction.coerceIn(0f, 1f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                                listOf(AppColors.accentDark, AppColors.accent),
                            ),
                        ),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = app.usageText,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
                color = interopAccentContent(),
            ),
            maxLines = 1,
        )
    }
}

/** 应用图标占位：首字头像。接入时可换成真实应用图标，尺寸保持一致即可。 */
@Composable
private fun AppInitialAvatar(appName: String, size: Int, onAccent: Boolean) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 3.2f).dp))
            .background(
                if (onAccent) {
                    Color.White.copy(alpha = 0.22f)
                } else {
                    AppColors.accent.copy(alpha = if (MaterialTheme.colors.isLight) 0.14f else 0.24f)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = appName.trim().take(1).ifEmpty { "?" },
            style = MaterialTheme.typography.h6.copy(
                color = if (onAccent) Color.White else interopAccentContent(),
                fontWeight = FontWeight.Bold,
                fontSize = (size / 2.4f).sp,
            ),
        )
    }
}

/** 权限未授予引导卡片：写清必须由对方本人在自己手机上开启。 */
@Composable
private fun UsagePermissionGuideCard(
    memberName: String,
    onRequestPermission: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 6.dp, shape = RoundedCornerShape(24.dp), spotColor = AppColors.accentDark)
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colors.surface)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(AppColors.highlightGold.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.Warning.asPainterResource(),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = interopGoldContent(),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = L10n.t("还差一步：开启系统权限"),
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
            ),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = L10n.tp(L10n.t("查看应用情况需要"), (memberName), L10n.t("在自己的手机上开启系统的")) +
                L10n.t("「使用情况访问」权限。这个权限只能由本人手动开启，无法远程代开。"),
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.68f),
                lineHeight = 20.sp,
            ),
        )
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colors.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GuideStep(number = "1", text = L10n.tp(L10n.t("请"), (memberName), L10n.t("打开手机「设置」")))
            GuideStep(number = "2", text = L10n.t("搜索并进入「使用情况访问」"))
            GuideStep(number = "3", text = L10n.t("找到 My Love，打开「允许使用情况访问」"))
            GuideStep(number = "4", text = L10n.t("回到这里，重新发起请求并等对方同意"))
        }
        if (onRequestPermission != null) {
            Spacer(Modifier.height(20.dp))
            InteropPrimaryButton(
                text = L10n.tp(L10n.t("发送开启引导给"), (memberName)),
                onClick = onRequestPermission,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GuideStep(number: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(AppColors.accentDark.copy(alpha = if (MaterialTheme.colors.isLight) 0.12f else 0.34f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.Bold,
                    color = interopAccentContent(),
                ),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            ),
        )
    }
}

private fun previewRecentApps(): List<AppUsageItem> = listOf(
    AppUsageItem(L10n.t("微信"), "com.tencent.mm", L10n.t("5 分钟前"), L10n.t("1 小时 20 分"), 1f),
    AppUsageItem(L10n.t("抖音"), "com.ss.android.ugc.aweme", L10n.t("32 分钟前"), L10n.t("46 分钟"), 0.58f),
    AppUsageItem(L10n.t("高德地图"), "com.autonavi.minimap", L10n.t("1 小时前"), L10n.t("18 分钟"), 0.23f),
    AppUsageItem(L10n.t("相机"), "com.android.camera", L10n.t("今天 09:41"), L10n.t("6 分钟"), 0.08f),
)

@Preview(name = L10n.t("应用情况 · 浅色"), showBackground = true, heightDp = 820)
@Composable
private fun AppUsagePreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            AppUsageScreen(
                memberName = L10n.t("妈妈"),
                hasUsagePermission = true,
                currentApp = AppUsageItem(L10n.t("微信"), "com.tencent.mm", L10n.t("正在使用"), L10n.t("今天 1 小时 20 分"), 1f),
                recentApps = previewRecentApps(),
                onStopViewing = {},
                expiresText = L10n.t("授权还剩 52 分钟"),
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("应用情况 · 未授权引导（深色）"),
    showBackground = true,
    heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun AppUsagePreviewDarkGuide() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            AppUsageScreen(
                memberName = L10n.t("妈妈"),
                hasUsagePermission = false,
                currentApp = null,
                recentApps = emptyList(),
                onStopViewing = {},
                onBack = {},
                onRequestPermission = {},
            )
        }
    }
}
