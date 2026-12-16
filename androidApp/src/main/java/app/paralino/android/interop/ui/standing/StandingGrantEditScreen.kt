package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

import android.content.res.Configuration
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.core.ui.theme.AppTheme

/**
 * 常设授权编辑页（设置 → 常设授权管理 → 修改）。
 *
 * 二选一说明：本组选择「独立编辑页文件 + 复用设置页表单」——
 * 编辑与首次设置的字段完全相同（十二功能开关 / 保存开关 / 有效期三档 /
 * 时间段），表单实现只保留一份（StandingGrantSetupScreen.kt 内的
 * StandingGrantForm），本文件只做编辑模式的入口封装，避免两份表单
 * 文案与校验漂移；同时保留独立文件与独立入口函数，导航层可按
 * 「设置 / 修改」两个目的地分别挂载、分别埋点。
 *
 * 编辑模式与设置模式的差异（由表单 mode 驱动）：
 * - 标题「修改常设授权」，无「暂不设置，跳过」按钮；
 * - 明示版本递增：当前 vN，保存后 vN+1，旧版本随即失效、
 *   对方设备收到新版本后只能按新设置自动执行；
 * - 逐项关掉的项回到逐次确认；全部关闭保存即撤销长期授权
 *   （不在编辑页里用「全关保存」冒充撤销，避免状态含糊）；
 * - 铁律文案不变：一次同意、长期有效、随时可撤销；系统硬弹窗
 *   无法免除（屏幕共享 / 截屏每次必弹，其余首次授权后不再弹）；
 *   常设授权只免我方确认窗；自动执行发通知可点击停止。
 *
 * 无状态：[state] 须回填该设备当前设置且 [StandingGrantFormState.version]
 * 为当前版本；变更经 [callbacks] 上报，onConfirm 即保存并递增版本
 * （递增与同步在核心层，UI 只展示提示）。
 */
@Composable
fun StandingGrantEditScreen(
    state: StandingGrantFormState,
    callbacks: StandingGrantFormCallbacks,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
) {
    StandingGrantForm(
        state = state,
        callbacks = callbacks,
        mode = StandingGrantFormMode.EDIT,
        modifier = modifier,
        showBack = showBack,
    )
}

@Preview(name = L10n.t("常设授权编辑 · 浅色"), showBackground = true, heightDp = 1600)
@Composable
private fun StandingEditPreviewLight() {
    AppTheme(useDarkTheme = false) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantEditScreen(
                state = previewStandingFormState().copy(version = 3),
                callbacks = previewStandingFormCallbacks,
            )
        }
    }
}

@Preview(
    name = L10n.t("常设授权编辑 · 深色"),
    showBackground = true,
    heightDp = 1600,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun StandingEditPreviewDark() {
    AppTheme(useDarkTheme = true) {
        Surface(color = MaterialTheme.colors.background) {
            StandingGrantEditScreen(
                state = previewStandingFormState().copy(
                    version = 1,
                    items = defaultStandingFeatureItems().map {
                        it.copy(enabled = it.feature == InteropFeature.LOCATION)
                    },
                    saveAllowed = true,
                    validity = StandingValidityOption.NINETY_DAYS,
                    timeWindow = StandingTimeWindow(
                        enabled = true,
                        startMinuteOfDay = 22 * 60,
                        endMinuteOfDay = 7 * 60,
                    ),
                ),
                callbacks = previewStandingFormCallbacks,
            )
        }
    }
}
