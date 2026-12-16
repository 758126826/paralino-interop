package app.paralino.android.interop.ui.vault

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.paralino.android.interop.vault.VaultItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors

/**
 * 保险库入口共用件：主页功能/设置区与设置页顶部共用同一张
 * 醒目卡，保存成功提示直达分类也走同一全屏宿主。
 * 根因（入口找不到）：此前保险库只有设置页语言项下方一处
 * 入口，主页无入口、保存提示不可点，用户存完不知道去哪看。
 */
@Composable
fun VaultEntryCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colors.surface)
            .border(
                width = 1.5.dp,
                color = AppColors.accent.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = L10n.t("保险库入口") }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AppColors.roseLight),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = CoreAppIcons.ShieldLock.asPainterResource(),
                contentDescription = null,
                tint = AppColors.accentDark,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = L10n.t("保险库"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = L10n.t("已保存的录制 / 录音 / 截屏 / 相册照片都在这里") +
                    L10n.t(" · 按类型分文件夹 · 加密存本机，应用锁保护"),
                style = MaterialTheme.typography.body2.copy(
                    color = MaterialTheme.colors.onSurface
                        .copy(alpha = 0.82f),
                ),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = L10n.t("打开 ›"),
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.Bold,
                color = AppColors.accentDark,
            ),
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(AppColors.roseLight)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/** 全屏打开保险库（任意界面可挂，不依赖当前导航栈）。 */
@Composable
fun VaultFullScreenDialog(
    initialType: VaultItemType? = null,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colors.background,
        ) {
            VaultHostScreen(
                onBack = onDismiss,
                initialType = initialType,
                modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            )
        }
    }
}

/**
 * 保存成功提示对应的保险库分类；非保存成功提示返回 null。
 * 文案来源 InteropSessionManager 的 notice（截屏/相册/录制
 * 三条保存成功提示），改那边的文案须同步改这里。
 */
fun vaultSavedTypeOfNotice(notice: String): VaultItemType? = when {
    L10n.t("屏幕录制已保存到保险库") in notice -> VaultItemType.SCREEN_RECORD
    L10n.t("摄像头录制已保存到保险库") in notice -> VaultItemType.CAMERA_RECORD
    L10n.t("录音已保存到保险库") in notice -> VaultItemType.AUDIO_RECORD
    L10n.t("截屏已保存到保险库") in notice -> VaultItemType.SCREENSHOT
    L10n.t("照片已保存到保险库") in notice -> VaultItemType.ALBUM_PHOTO
    else -> null
}

/** 保存成功后明示查看位置（与主页/设置页顶部入口口径一致）。 */
fun vaultSavedLocationText(type: VaultItemType): String =
    L10n.t("查看位置：主页「保险库」或设置页顶部「保险库」→") +
        L10n.tp("「", (type.labelZh), L10n.t("」分类。点「去保险库查看」直达该分类。"))
