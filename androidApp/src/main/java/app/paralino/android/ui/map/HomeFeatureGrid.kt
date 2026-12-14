package app.paralino.android.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.iconPainter
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors

// 主界面功能宫格（第二十八阶段问题 3）：登录后落点原地图主页
// 顶部直接放八项入口，不用再层层点进群组或设置找互通。
// 点功能先选成员（复用互通面板宿主的成员选择），选完直接
// 发起请求；仍须对方同意，没有静默查看。游客点任一项先弹
// 注册或登录提示，不进路由、不创建账号、不上传信息。
// 摄像头入口默认前置摄像头，后置在互通面板内切换。

private data class HomeGridItem(
    val label: String,
    // null 表示「更多功能」，走功能对照补齐页，不选成员。
    val feature: InteropFeature?,
)

private val homeGridItems = listOf(
    HomeGridItem(label = "位置", feature = InteropFeature.LOCATION),
    HomeGridItem(label = "相册", feature = InteropFeature.ALBUM),
    HomeGridItem(label = "截屏", feature = InteropFeature.SCREEN_CAPTURE),
    HomeGridItem(label = "实时屏幕", feature = InteropFeature.SCREEN_LIVE),
    HomeGridItem(label = "摄像头", feature = InteropFeature.CAMERA_FRONT),
    HomeGridItem(label = "麦克风", feature = InteropFeature.MIC),
    HomeGridItem(label = "应用情况", feature = InteropFeature.APPS_USAGE),
    HomeGridItem(label = "更多功能", feature = null),
)

@Composable
fun HomeFeatureGrid(
    isGuest: Boolean,
    onFeatureClick: (InteropFeature) -> Unit,
    onMoreClick: () -> Unit,
    onGuestRegisterLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 游客拦截提示（被点功能名），null 不弹窗。
    var guestBlockedLabel by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.dp,
                color = AppColors.accent.copy(alpha = 0.35f),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "功能",
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (isGuest) {
                    "游客模式 · 点功能先注册/登录"
                } else {
                    "点功能选成员 · 对方同意后开始"
                },
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            )
        }
        Spacer(Modifier.height(6.dp))
        homeGridItems.chunked(4).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rowItems.forEach { item ->
                    HomeGridCell(
                        item = item,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val feature = item.feature
                            when {
                                isGuest -> guestBlockedLabel = item.label
                                feature != null -> onFeatureClick(feature)
                                else -> onMoreClick()
                            }
                        },
                    )
                }
            }
        }
    }

    guestBlockedLabel?.let { label ->
        AlertDialog(
            onDismissRequest = { guestBlockedLabel = null },
            title = { Text("先注册/登录") },
            text = {
                Text(
                    "游客模式不能使用「$label」。注册或登录后，点功能选一位" +
                        "群组成员就能发起请求，对方同意后才会开始；" +
                        "地图可以继续浏览，游客浏览不会创建账号，" +
                        "也不会上传任何信息。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestBlockedLabel = null
                        onGuestRegisterLogin()
                    },
                ) { Text("去注册/登录") }
            },
            dismissButton = {
                TextButton(onClick = { guestBlockedLabel = null }) {
                    Text("先看看地图")
                }
            },
        )
    }
}

@Composable
private fun HomeGridCell(
    item: HomeGridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = item.label }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(AppColors.accent.copy(alpha = 0.16f))
                .border(
                    width = 1.dp,
                    color = AppColors.accent.copy(alpha = 0.40f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = homeGridIconPainter(item),
                contentDescription = null,
                tint = if (MaterialTheme.colors.isLight) {
                    AppColors.accentDark
                } else {
                    AppColors.accentLight
                },
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = item.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun homeGridIconPainter(item: HomeGridItem): Painter {
    val feature = item.feature
    return when (feature) {
        // 宫格里「摄像头」用镜头圆点图标，比面板内前置头像图标更直观。
        InteropFeature.CAMERA_FRONT ->
            CoreAppIcons.CircleWithDot.asPainterResource()
        null -> CoreAppIcons.MoreVert.asPainterResource()
        else -> feature.iconPainter()
    }
}
