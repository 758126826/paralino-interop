package app.paralino.android.interop.ui.standing

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.paralino.android.interop.model.ConsentScope
import app.paralino.android.interop.standing.AllowedTimeWindow
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingSyncResult
import app.paralino.android.interop.standing.StandingValidity
import app.paralino.android.interop.ui.InteropFeature
import app.paralino.android.interop.ui.InteropSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 长期授权设置宿主（第二十七阶段 B 接线）：成员页/绑定页入口落点。
 *
 * 一次授权八项功能开关 + 保存开关 + 有效期（+ 可选时间段），
 * 点确认即签名落盘本机并同步 relay /standing/；命中后对方请求
 * 免弹直接执行（屏幕/截屏系统弹窗仍每次必弹，表单内已明示）。
 * 已有生效授权时进编辑模式回填现值，底部有一键撤销（二次确认）。
 * 保存/撤销/同步结果都如实弹窗，不假装成功。
 */
@Composable
fun StandingGrantHostScreen(
    peerDeviceId: String,
    peerName: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember(context) {
        StandingGrantRepository(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    var existing by remember(peerDeviceId) {
        mutableStateOf(runCatching { repository.load(peerDeviceId) }.getOrNull())
    }
    var form by remember(peerDeviceId) {
        mutableStateOf(existing.toFormState(peerName))
    }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmRevoke by remember { mutableStateOf(false) }
    val isActive = existing?.let {
        !it.revoked && !it.isExpiredAt(System.currentTimeMillis())
    } == true

    fun refreshFrom(grant: StandingGrant?) {
        existing = grant
        form = grant.toFormState(peerName)
    }

    val callbacks = remember(peerDeviceId, peerName) {
        object : StandingGrantFormCallbacks {
            override fun onFeatureToggle(feature: InteropFeature, enabled: Boolean) {
                form = form.copy(
                    items = form.orderedItems.map {
                        if (it.feature == feature) it.copy(enabled = enabled) else it
                    },
                    errorMessage = null,
                )
            }

            override fun onSaveAllowedChange(allowed: Boolean) {
                form = form.copy(saveAllowed = allowed, errorMessage = null)
            }

            override fun onValidityChange(option: StandingValidityOption) {
                form = form.copy(validity = option, errorMessage = null)
            }

            override fun onTimeWindowEnabledChange(enabled: Boolean) {
                form = form.copy(
                    timeWindow = form.timeWindow.copy(enabled = enabled),
                    errorMessage = null,
                )
            }

            override fun onPickStartTime() = pickTime(
                context = context,
                minuteOfDay = form.timeWindow.startMinuteOfDay,
            ) { picked ->
                form = form.copy(
                    timeWindow = form.timeWindow.copy(startMinuteOfDay = picked),
                    errorMessage = null,
                )
            }

            override fun onPickEndTime() = pickTime(
                context = context,
                minuteOfDay = form.timeWindow.endMinuteOfDay,
            ) { picked ->
                form = form.copy(
                    timeWindow = form.timeWindow.copy(endMinuteOfDay = picked),
                    errorMessage = null,
                )
            }

            override fun onConfirm() {
                val current = form
                if (!current.canConfirm) return
                form = current.copy(isSaving = true, errorMessage = null)
                scope.launch {
                    val result = runCatching {
                        val scopes = current.enabledFeatures
                            .mapNotNull { ConsentScope.fromWireName(it.scopeWireName) }
                            .toSet()
                        val window = if (current.timeWindow.enabled) {
                            AllowedTimeWindow(
                                startMinuteOfDay = current.timeWindow.startMinuteOfDay,
                                endMinuteOfDay = current.timeWindow.endMinuteOfDay,
                                timeZoneId = StandingGrantRepository.localTimeZoneId(),
                            )
                        } else {
                            null
                        }
                        val grant = withContext(Dispatchers.IO) {
                            repository.save(
                                peerDeviceId = peerDeviceId,
                                scopes = scopes,
                                saveAllowed = current.saveAllowed,
                                validity = current.validity.toCore(),
                                timeWindow = window,
                            )
                        }
                        grant to repository.sync(grant)
                    }
                    result.onSuccess { (grant, sync) ->
                        refreshFrom(grant)
                        notice = when (sync) {
                            StandingSyncResult.Synced ->
                                "长期授权已保存并同步。以后${peerName}发起已开的" +
                                    "${grant.scopes.size} 项功能，不再弹同意窗，" +
                                    "直接开始并常驻提示；屏幕/截屏仍会弹系统弹窗。" +
                                    "随时可回到这里修改或一键撤销。"
                            is StandingSyncResult.Failed -> sync.message
                        }
                    }.onFailure { error ->
                        form = current.copy(
                            isSaving = false,
                            errorMessage = error.message ?: "保存失败，请重试",
                        )
                    }
                }
            }

            override fun onSkip() = onBack()
            override fun onBack() = onBack()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (isActive) {
            StandingGrantEditScreen(
                state = form,
                callbacks = callbacks,
                modifier = Modifier.weight(1f),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            ) {
                InteropSecondaryButton(
                    text = "一键撤销长期授权",
                    onClick = { confirmRevoke = true },
                    enabled = !form.isSaving,
                    danger = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "撤销后立即生效：以后每次请求都回到逐次确认弹窗。" +
                        "正在进行的查看请在共享提示里点「停止」。",
                )
            }
        } else {
            StandingGrantSetupScreen(
                state = form,
                callbacks = callbacks,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (confirmRevoke) {
        AlertDialog(
            onDismissRequest = { confirmRevoke = false },
            title = { Text("撤销长期授权？") },
            text = {
                Text(
                    "撤销后，${peerName}以后发起任何功能都要你逐次点「同意」，" +
                        "不再自动开始。已保存到对方手机的内容不会因此删除。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRevoke = false
                        form = form.copy(isSaving = true, errorMessage = null)
                        scope.launch {
                            val result = runCatching {
                                val revoked = withContext(Dispatchers.IO) {
                                    repository.revoke(peerDeviceId)
                                }
                                revoked to revoked?.let { repository.sync(it) }
                            }
                            result.onSuccess { (revoked, sync) ->
                                refreshFrom(revoked)
                                notice = when {
                                    revoked == null ->
                                        "当前没有生效中的长期授权，无需撤销。"
                                    sync is StandingSyncResult.Failed ->
                                        "长期授权已在本机撤销并立即生效。" + sync.message
                                    else ->
                                        "长期授权已撤销并同步。以后每次请求都" +
                                            "回到逐次确认弹窗。"
                                }
                            }.onFailure { error ->
                                form = form.copy(
                                    isSaving = false,
                                    errorMessage = error.message
                                        ?: "撤销失败，授权仍生效，请重试",
                                )
                            }
                        }
                    },
                ) { Text("确认撤销") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = false }) { Text("取消") }
            },
        )
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text("长期授权") },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text("知道了") }
            },
        )
    }
}

/** 现行授权 → 表单回填；无记录/已撤销默认全关（不预置任何一项）。 */
private fun StandingGrant?.toFormState(peerName: String): StandingGrantFormState {
    val grant = this
    if (grant == null || grant.revoked) {
        return StandingGrantFormState(deviceName = peerName)
    }
    val enabledWireNames = grant.scopes.map { it.wireName }.toSet()
    return StandingGrantFormState(
        deviceName = peerName,
        items = InteropFeature.entries.map { feature ->
            StandingFeatureItem(
                feature = feature,
                enabled = feature.scopeWireName in enabledWireNames,
            )
        },
        saveAllowed = grant.saveAllowed,
        validity = when (grant.validity) {
            StandingValidity.DAYS_30 -> StandingValidityOption.THIRTY_DAYS
            StandingValidity.DAYS_90 -> StandingValidityOption.NINETY_DAYS
            StandingValidity.UNTIL_REVOKED -> StandingValidityOption.UNTIL_REVOKED
        },
        timeWindow = grant.allowedTimeWindow?.let { window ->
            StandingTimeWindow(
                enabled = true,
                startMinuteOfDay = window.startMinuteOfDay,
                endMinuteOfDay = window.endMinuteOfDay,
            )
        } ?: StandingTimeWindow(),
        version = grant.version.toInt(),
    )
}

private fun StandingValidityOption.toCore(): StandingValidity = when (this) {
    StandingValidityOption.THIRTY_DAYS -> StandingValidity.DAYS_30
    StandingValidityOption.NINETY_DAYS -> StandingValidity.DAYS_90
    StandingValidityOption.UNTIL_REVOKED -> StandingValidity.UNTIL_REVOKED
}

private fun pickTime(
    context: android.content.Context,
    minuteOfDay: Int,
    onPicked: (Int) -> Unit,
) {
    TimePickerDialog(
        context,
        { _, hour, minute -> onPicked(hour * 60 + minute) },
        minuteOfDay / 60,
        minuteOfDay % 60,
        true,
    ).show()
}
