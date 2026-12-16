package app.paralino.android.interop.ui.applock

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ui.InteropSecondaryButton
import app.paralino.android.interop.ui.interopAccentContent
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppTheme

/**
 * 设置 / 修改手势图案页。
 *
 * 流程状态（本地步骤机，核心判定经回调/回填）：
 * - [CredentialSetupMode.SET_NEW]：绘制新图案 → 再画一次确认，
 *   两次节点序列完全一致才回调保存；不一致变红抖动并停留在确认步重画，
 *   也可点「重新绘制」回到第一步；
 * - [CredentialSetupMode.CHANGE]：先画旧图案并回调
 *   [AppLockCredentialCallbacks.onVerifyOldPattern]，接入层校验后把
 *   [oldCredentialVerified] 置 true 才进入绘制新图案（失败填
 *   [oldVerifyError] 并触发变红抖动）；新图案不得与旧图案相同（本地比对）。
 * - 单次绘制不足 [MIN_PATTERN_NODES] 个点：本地提示，不进入下一步、不提交；
 * - 保存回调 [AppLockCredentialCallbacks.onSavePattern] 后由接入层
 *   哈希存储（节点编号 0..8 行优先）并导航离开；[isSaving] 期间禁用绘制。
 *
 * @param oldCredentialVerified 修改模式下旧图案是否已验过（接入层回填；
 *   页面离开/保存完成后接入层须重置为 false）。
 */
@Composable
fun SetPatternScreen(
    mode: CredentialSetupMode,
    callbacks: AppLockCredentialCallbacks,
    modifier: Modifier = Modifier,
    oldCredentialVerified: Boolean = false,
    oldVerifyError: String? = null,
    isSaving: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    var step by remember(mode) {
        mutableStateOf(
            if (mode == CredentialSetupMode.CHANGE) {
                SetPatternStep.VERIFY_OLD
            } else {
                SetPatternStep.DRAW_NEW
            },
        )
    }
    var oldPattern by remember { mutableStateOf<List<Int>>(emptyList()) }
    var firstPattern by remember { mutableStateOf<List<Int>>(emptyList()) }
    var localError by remember { mutableStateOf<String?>(null) }
    var successFlash by remember { mutableStateOf(false) }
    var errorTrigger by remember { mutableIntStateOf(0) }
    var resetTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(oldCredentialVerified) {
        if (oldCredentialVerified && step == SetPatternStep.VERIFY_OLD) {
            step = SetPatternStep.DRAW_NEW
            localError = null
            resetTrigger += 1
        }
    }
    LaunchedEffect(oldVerifyError) {
        if (oldVerifyError != null && step == SetPatternStep.VERIFY_OLD) {
            errorTrigger += 1
        }
    }

    val title = when (step) {
        SetPatternStep.VERIFY_OLD -> L10n.t("先画出旧图案")
        SetPatternStep.DRAW_NEW ->
            if (mode == CredentialSetupMode.CHANGE) L10n.t("绘制新图案") else L10n.t("设置手势图案")
        SetPatternStep.CONFIRM_NEW -> L10n.t("再画一次确认")
    }
    val subtitle = when (step) {
        SetPatternStep.VERIFY_OLD -> L10n.t("修改前先确认是你本人在操作。")
        SetPatternStep.DRAW_NEW -> L10n.tp(L10n.t("连接至少 "), (MIN_PATTERN_NODES), L10n.t(" 个点，点越多越难猜。"))
        SetPatternStep.CONFIRM_NEW -> L10n.t("两次图案一致才能保存，防止记错。")
    }
    val stepCount = if (mode == CredentialSetupMode.CHANGE) 3 else 2
    val displayStep = if (mode == CredentialSetupMode.CHANGE) {
        step.ordinal + 1
    } else {
        step.ordinal
    }

    fun onPatternDrawn(nodes: List<Int>) {
        if (isSaving) return
        when (step) {
            SetPatternStep.VERIFY_OLD -> {
                if (!isPatternValid(nodes)) {
                    localError = L10n.tp(L10n.t("图案至少连接 "), (MIN_PATTERN_NODES), L10n.t(" 个点。"))
                    errorTrigger += 1
                } else {
                    localError = null
                    oldPattern = nodes
                    callbacks.onVerifyOldPattern(nodes)
                }
            }
            SetPatternStep.DRAW_NEW -> {
                when {
                    !isPatternValid(nodes) -> {
                        localError = L10n.tp(L10n.t("图案至少连接 "), (MIN_PATTERN_NODES), L10n.t(" 个点，再试一次。"))
                        errorTrigger += 1
                    }
                    mode == CredentialSetupMode.CHANGE && nodes == oldPattern -> {
                        localError = L10n.t("新图案不能和旧的一样，换一个吧。")
                        errorTrigger += 1
                    }
                    else -> {
                        localError = null
                        firstPattern = nodes
                        successFlash = true
                        step = SetPatternStep.CONFIRM_NEW
                        resetTrigger += 1
                    }
                }
            }
            SetPatternStep.CONFIRM_NEW -> {
                if (nodes == firstPattern) {
                    localError = null
                    successFlash = true
                    callbacks.onSavePattern(nodes)
                } else {
                    localError = L10n.t("两次图案不一致，再画一次确认图案。")
                    successFlash = false
                    errorTrigger += 1
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp)
            .padding(top = 20.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) AppLockBackButton(onBack = onBack)
            Spacer(Modifier.weight(1f))
            Text(
                text = L10n.tp(L10n.t("第 "), (displayStep), " / ", (stepCount), L10n.t(" 步")),
                style = MaterialTheme.typography.caption.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                ),
            )
        }
        Spacer(Modifier.height(28.dp))
        AppLockIconBadge(
            icon = CoreAppIcons.HandSwipeTouch.asPainterResource(),
            badgeSize = 88.dp,
            iconSize = 40.dp,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.body2.copy(
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                lineHeight = 20.sp,
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))

        val bannerError = localError ?: if (step == SetPatternStep.VERIFY_OLD) {
            oldVerifyError
        } else {
            null
        }
        if (bannerError != null) {
            AppLockBanner(text = bannerError, kind = AppLockBannerKind.ERROR)
            Spacer(Modifier.height(16.dp))
        } else if (step == SetPatternStep.CONFIRM_NEW) {
            AppLockBanner(
                text = L10n.tp(L10n.t("第一遍已记录（"), (firstPattern.size), L10n.t(" 个点），请再画一次同样的图案。")),
                kind = AppLockBannerKind.SUCCESS,
            )
            Spacer(Modifier.height(16.dp))
        }

        PatternLockView(
            onPatternComplete = ::onPatternDrawn,
            enabled = !isSaving,
            state = if (successFlash && step == SetPatternStep.CONFIRM_NEW) {
                PatternDrawState.SUCCESS
            } else {
                PatternDrawState.IDLE
            },
            errorTrigger = errorTrigger,
            resetTrigger = resetTrigger,
        )
        Spacer(Modifier.height(14.dp))

        if (step == SetPatternStep.CONFIRM_NEW) {
            InteropSecondaryButton(
                text = L10n.t("重新绘制"),
                onClick = {
                    firstPattern = emptyList()
                    localError = null
                    successFlash = false
                    step = SetPatternStep.DRAW_NEW
                    resetTrigger += 1
                },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
        }

        if (isSaving) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = interopAccentContent(),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = L10n.t("正在保存…"),
                    style = MaterialTheme.typography.body2.copy(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        Text(
            text = L10n.t("忘记图案将无法打开保存库，应用里没有找回入口。") +
                L10n.t("建议同时设置密码 / PIN 作为备用解锁方式。"),
            style = MaterialTheme.typography.body2.copy(
                fontSize = 12.5.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                lineHeight = 18.sp,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

private enum class SetPatternStep { VERIFY_OLD, DRAW_NEW, CONFIRM_NEW }

private val previewPatternCallbacks = object : AppLockCredentialCallbacks {
    override fun onVerifyOldPassword(password: String) = Unit
    override fun onVerifyOldPattern(nodes: List<Int>) = Unit
    override fun onSavePassword(newPassword: String) = Unit
    override fun onSavePattern(nodes: List<Int>) = Unit
}

@Preview(name = L10n.t("设置手势 · 浅色"), showBackground = true, heightDp = 860)
@Composable
private fun SetPatternPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            SetPatternScreen(
                mode = CredentialSetupMode.SET_NEW,
                callbacks = previewPatternCallbacks,
                onBack = {},
            )
        }
    }
}

@Preview(
    name = L10n.t("修改手势 · 深色（验旧图案）"),
    showBackground = true,
    heightDp = 860,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SetPatternPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            SetPatternScreen(
                mode = CredentialSetupMode.CHANGE,
                callbacks = previewPatternCallbacks,
                oldVerifyError = L10n.t("旧图案不正确，再试一次。"),
                onBack = {},
            )
        }
    }
}
