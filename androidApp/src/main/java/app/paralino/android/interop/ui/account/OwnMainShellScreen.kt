package app.paralino.android.interop.ui.account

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.core.ui.theme.AppColors

/**
 * 自有账号主壳（第十七阶段）：自有会话有效、但上游数据层
 * （群组/位置）尚未就绪时的主界面落点。
 *
 * 门控口径：进不进主界面只看自有会话（AccountSession），
 * 上游账号状态不再决定进出。新用户在自有服务器注册后直接
 * 落到这里，不跳上游登录、不崩溃；群组/位置等功能给中文
 * 空状态说明，等自有数据层接通后替换为真实列表。
 *
 * 游客版（第二十二阶段，[isGuest]=true、无会话）：显示「游客模式」、
 * 地图卡（中国默认浏览说明）、互通功能面板卡（八项功能可见，
 * 点击任一提示先注册/登录并可跳账号页）、「注册/登录」入口与
 * 「退出游客模式」。游客只浏览，不创建账号、不上传任何信息；
 * 绑定/邀请/付费/互通请求一律拦截到注册/登录。
 */
@Composable
fun OwnMainShellScreen(
    maskedIdentifier: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    isGuest: Boolean = false,
    onRegisterLoginClick: () -> Unit = {},
    onExitGuestMode: () -> Unit = {},
) {
    // 游客点击互通功能时的拦截提示（功能名），null 不弹窗。
    var guestBlockedFeature by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Text(
            text = "My Love",
            style = MaterialTheme.typography.h5.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        if (isGuest) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppColors.accent.copy(alpha = 0.18f))
                        .border(
                            1.dp,
                            AppColors.accent.copy(alpha = 0.55f),
                            RoundedCornerShape(percent = 50),
                        )
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "游客模式",
                        style = MaterialTheme.typography.body2.copy(
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "未注册 · 只浏览，不上传任何信息",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                )
            }
            Spacer(Modifier.height(20.dp))

            EmptyStateCard(
                title = "地图",
                body = "地图默认显示中国范围，可自由浏览。游客模式只看地图与" +
                    "功能介绍，不上传你的位置；注册并与家人互相确认后，" +
                    "对方位置才会显示在地图上。",
            )
            Spacer(Modifier.height(12.dp))

            // 互通功能面板卡：八项功能全部可见，游客点击任一拦截提示。
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                elevation = 1.dp,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "互通功能",
                        style = MaterialTheme.typography.subtitle1.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "绑定对方设备后，在对方同意下使用。游客可先看" +
                            "有哪些功能；绑定、邀请、付费和互通请求需先注册/登录。",
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
                    )
                    Spacer(Modifier.height(12.dp))
                    InteropFeature.entries.chunked(2).forEach { rowFeatures ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowFeatures.forEachIndexed { index, feature ->
                                if (index > 0) Spacer(Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            AppColors.accent.copy(alpha = 0.10f),
                                        )
                                        .border(
                                            1.dp,
                                            AppColors.accent.copy(alpha = 0.35f),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable {
                                            guestBlockedFeature = feature.title
                                        }
                                        .padding(
                                            horizontal = 12.dp,
                                            vertical = 10.dp,
                                        ),
                                ) {
                                    Text(
                                        text = feature.title,
                                        style = MaterialTheme.typography.body1.copy(
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = feature.description,
                                        style = MaterialTheme.typography.body2,
                                        color = MaterialTheme.colors.onSurface
                                            .copy(alpha = 0.68f),
                                    )
                                }
                            }
                            if (rowFeatures.size == 1) {
                                Spacer(Modifier.width(10.dp))
                                Spacer(Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onRegisterLoginClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(text = "注册/登录", fontSize = 15.sp)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onExitGuestMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = "退出游客模式", fontSize = 15.sp)
            }
        } else {
            Text(
                text = "已登录：$maskedIdentifier",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(20.dp))

            EmptyStateCard(
                title = "群组",
                body = "还没有群组。群组功能正在迁移到自己的服务器，" +
                    "接通后可在这里创建群组、邀请家人加入。",
            )
            Spacer(Modifier.height(12.dp))
            EmptyStateCard(
                title = "位置共享",
                body = "位置共享正在迁移到自己的服务器。" +
                    "接通后，互相确认的家人位置会显示在这里。",
            )
            Spacer(Modifier.height(12.dp))
            EmptyStateCard(
                title = "互通",
                body = "绑定对方设备后，可在对方同意下查看相册、屏幕、" +
                    "摄像头等。免费截屏只显示右半边，左半边马赛克；" +
                    "付费 ¥50 解锁完整截屏与摄像头/屏幕功能。",
            )
            Spacer(Modifier.height(24.dp))
            OutlinedButton(
                onClick = onLogout,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = "退出登录", fontSize = 15.sp)
            }
        }
    }

    guestBlockedFeature?.let { featureTitle ->
        AlertDialog(
            onDismissRequest = { guestBlockedFeature = null },
            title = { Text("先注册/登录") },
            text = {
                Text(
                    "游客模式不能使用「$featureTitle」。绑定对方设备、邀请好友、" +
                        "付费开通和互通请求都需要先注册/登录；注册后仍要对方" +
                        "同意才能查看。游客浏览不会创建账号，也不会上传任何信息。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guestBlockedFeature = null
                        onRegisterLoginClick()
                    },
                ) { Text("去注册/登录") }
            },
            dismissButton = {
                TextButton(onClick = { guestBlockedFeature = null }) {
                    Text("先看看")
                }
            },
        )
    }
}

@Composable
private fun EmptyStateCard(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
            )
        }
    }
}
