package app.paralino.android.interop.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 自有账号主壳（第十七阶段）：自有会话有效、但上游数据层
 * （群组/位置）尚未就绪时的主界面落点。
 *
 * 门控口径：进不进主界面只看自有会话（AccountSession），
 * 上游账号状态不再决定进出。新用户在自有服务器注册后直接
 * 落到这里，不跳上游登录、不崩溃；群组/位置等功能给中文
 * 空状态说明，等自有数据层接通后替换为真实列表。
 */
@Composable
fun OwnMainShellScreen(
    maskedIdentifier: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Text(
            text = "My Love",
            style = MaterialTheme.typography.h5.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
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
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(text = "退出登录", fontSize = 15.sp)
        }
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
