package app.paralino.android.interop.ui

import app.paralino.android.utils.L10n

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.session.DiagStage
import app.paralino.android.interop.session.SessionDiagnostics
import app.paralino.core.ui.theme.AppColors

/**
 * 会话诊断条（第二十七阶段 A）：查看界面顶部常驻一行，
 * 显示数据回传走到哪一步（已同意→对方采集→已发送→已收到→
 * 已解密→已显示），失败时红色并带原因码，方便真机反馈定位。
 * 阶段进度点：已到达的阶段亮 accent，未到达灰色。
 */
@Composable
fun SessionDiagnosticsBar(
    diagnostics: SessionDiagnostics?,
    modifier: Modifier = Modifier,
) {
    val diag = diagnostics ?: SessionDiagnostics()
    val failed = diag.stage == DiagStage.FAILED
    val progressStages = listOf(
        DiagStage.CONSENTED,
        DiagStage.COLLECTING,
        DiagStage.SENT,
        DiagStage.RECEIVED,
        DiagStage.DECRYPTED,
        DiagStage.DISPLAYED,
    )
    val reachedIndex = progressStages.indexOf(diag.stage)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (failed) {
                    AppColors.redMain.copy(alpha = 0.10f)
                } else {
                    MaterialTheme.colors.onSurface.copy(alpha = 0.05f)
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            progressStages.forEachIndexed { index, stage ->
                val reached = !failed && reachedIndex >= index
                Spacer(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                failed -> AppColors.redMain.copy(alpha = 0.45f)
                                reached -> AppColors.accent
                                else -> MaterialTheme.colors.onSurface
                                    .copy(alpha = 0.22f)
                            },
                        ),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stage.label,
                    style = MaterialTheme.typography.caption.copy(
                        fontSize = 11.sp,
                        fontWeight = if (stage == diag.stage) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                        color = when {
                            failed -> AppColors.redMain
                            reached -> MaterialTheme.colors.onSurface
                            else -> MaterialTheme.colors.onSurface
                                .copy(alpha = 0.45f)
                        },
                    ),
                )
                if (index < progressStages.lastIndex) {
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        if (diag.detail.isNotBlank() || diag.code.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            // 诊断行可能带坐标/原因码：长按整行复制，方便发给排查的人。
            CopyableText(
                text = diag.displayText(),
                copyLabel = L10n.t("诊断信息"),
                style = MaterialTheme.typography.caption.copy(
                    fontSize = 11.5.sp,
                    color = if (failed) {
                        AppColors.redMain
                    } else {
                        MaterialTheme.colors.onSurface.copy(alpha = 0.66f)
                    },
                ),
            )
        }
    }
}
