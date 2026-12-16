package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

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
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.standing.AllowedTimeWindow
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingSelfCheckReport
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
 * 一次授权十二项功能开关 + 保存开关 + 有效期（+ 可选时间段），
 * 首次默认全开 + 保存开 + 直至撤销；关掉的项对方请求直接
 * 静默拒绝不弹窗，申请方明示已关闭（首次同意后永不弹窗）；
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
    // 同步失败时保留已落盘授权，弹窗里可直接「重新同步」，不静默。
    var retrySyncGrant by remember { mutableStateOf<StandingGrant?>(null) }
    var checking by remember { mutableStateOf(false) }
    var lastReport by remember(peerDeviceId) {
        mutableStateOf<StandingSelfCheckReport?>(
            runCatching { repository.lastSelfCheck(peerDeviceId) }.getOrNull(),
        )
    }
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
                if (current.isSaving) return
                // 逐项全关保存 = 撤销长期授权（已有授权时）；从未开通
                // 则无可撤销，直接说清，不静默。
                if (current.enabledCount == 0) {
                    if (existing == null || existing?.revoked == true) {
                        notice = L10n.t("还没打开任何一项功能，也没有生效中的") +
                            L10n.t("长期授权。打开任意一项再点开通，或点跳过。")
                        return
                    }
                    form = current.copy(isSaving = true, errorMessage = null)
                    scope.launch {
                        val result = runCatching {
                            val revoked = withContext(Dispatchers.IO) {
                                repository.revoke(peerDeviceId)
                            }
                            revoked to revoked?.let { repository.sync(it) }
                        }
                        result.onSuccess { (revoked, sync) ->
                            // 全部关闭：正在共享的立刻停（与共享设置
                            // 开关同一数据源、同一口径）。
                            existing?.scopes?.forEach {
                                InteropSessionManager.stopSession(
                                    peerDeviceId, it,
                                )
                            }
                            refreshFrom(revoked)
                            notice = when {
                                revoked == null ->
                                    L10n.t("当前没有生效中的长期授权。")
                                sync is StandingSyncResult.Failed ->
                                    L10n.t("已全部关闭，长期授权已在本机撤销") +
                                        L10n.t("并立即生效。") + sync.message
                                else ->
                                    L10n.t("已全部关闭并同步撤销。以后对方请求") +
                                        L10n.t("直接不开始、不弹窗打扰你，申请方") +
                                        L10n.t("会看到已关闭。")
                            }
                        }.onFailure { error ->
                            val reason = error.message
                                ?: L10n.tp(L10n.t("撤销失败（"), (error.javaClass.simpleName), "）")
                            form = current.copy(
                                isSaving = false, errorMessage = reason,
                            )
                            notice = L10n.tp(L10n.t("全部关闭失败，授权仍生效："), (reason))
                        }
                    }
                    return
                }
                if (!current.timeWindow.isValid) {
                    notice = L10n.t("时间段的开始和结束不能是同一时刻。") +
                        L10n.t("改一下时间，或者关掉「限定时间段」按全天开通") +
                        L10n.t("（不选时间段也能开通，默认全天）。")
                    return
                }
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
                        // 本次关掉的项正在共享中：立刻停该项共享。
                        ((existing?.scopes ?: emptySet()) - grant.scopes)
                            .forEach {
                                InteropSessionManager.stopSession(
                                    peerDeviceId, it,
                                )
                            }
                        refreshFrom(grant)
                        retrySyncGrant = if (sync is StandingSyncResult.Failed) {
                            grant
                        } else {
                            null
                        }
                        notice = when (sync) {
                            StandingSyncResult.Synced ->
                                L10n.t("开通成功：已签名保存到本机并同步到服务器。") +
                                    L10n.tp(L10n.t("以后"), (peerName), L10n.t("发起已开的")) +
                                    L10n.tp((grant.scopes.size), L10n.t(" 项功能，不再弹同意窗，")) +
                                    L10n.t("直接开始并常驻提示；屏幕/截屏仍会弹系统弹窗。") +
                                    L10n.t("随时可回到这里修改或一键撤销。")
                            is StandingSyncResult.Failed ->
                                L10n.t("已签名保存到本机并已生效（对方请求命中即免弹），") +
                                    L10n.t("但") + sync.message +
                                    L10n.t("。可点「重新同步」再试一次。")
                        }
                    }.onFailure { error ->
                        // 失败必须弹窗说清卡在哪一步；只在长表单顶部
                        // 横幅报错，用户在底部根本看不见，等于点了没反应。
                        val reason = error.message
                            ?: L10n.tp(L10n.t("保存失败（"), (error.javaClass.simpleName), L10n.t("），请重试"))
                        form = current.copy(
                            isSaving = false,
                            errorMessage = reason,
                        )
                        notice = L10n.tp(L10n.t("开通失败，授权没有保存："), (reason))
                    }
                }
            }

            override fun onSkip() = onBack()
            override fun onBack() = onBack()
        }
    }

    fun runSelfCheck() {
        if (checking) return
        checking = true
        scope.launch {
            val report = runCatching { repository.selfCheck(peerDeviceId) }
            checking = false
            report.onSuccess {
                lastReport = it
                existing = runCatching { repository.load(peerDeviceId) }
                    .getOrNull() ?: existing
                notice = L10n.tp(L10n.t("自检结果（"), (it.summaryText), "）：\n") + it.detailText
            }.onFailure { error ->
                notice = L10n.t("自检没跑完：") +
                    (error.message ?: error.javaClass.simpleName) +
                    L10n.t("。授权本身不受影响，可稍后再自检。")
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp),
        ) {
            StandingSelfCheckCard(
                statusText = when {
                    existing == null ->
                        L10n.t("还没开通。默认十二项全开，点「开通常设授权」") +
                            L10n.t("即签名保存并同步；不想给的项逐项关掉，") +
                            L10n.t("时间段不选默认全天。")
                    existing?.revoked == true ->
                        L10n.t("已撤销，当前对方请求直接不开始、不弹窗。") +
                            L10n.t("重新打开开关") +
                            L10n.t("点开通即可再次生效。")
                    existing?.isExpiredAt(System.currentTimeMillis()) == true ->
                        L10n.t("已过期，当前对方请求直接不开始、不弹窗。") +
                            L10n.t("点保存修改") +
                            L10n.t("即可重新生效。")
                    else ->
                        L10n.tp(L10n.t("生效中：已开 "), (existing?.scopes?.size ?: 0), L10n.t(" 项 · ")) +
                            L10n.tp(L10n.t("版本 v"), (existing?.version ?: 0), " · ") +
                            (if (existing?.allowedTimeWindow == null) {
                                L10n.t("全天")
                            } else {
                                L10n.t("限定时间段")
                            }) +
                            L10n.t("。对方请求命中即免弹（屏幕/截屏仍弹系统弹窗）。")
                },
                lastSyncText = existing?.let {
                    runCatching { repository.lastSyncText(it.grantId) }
                        .getOrNull()
                },
                lastReport = lastReport,
                checking = checking,
                onSelfCheck = { runSelfCheck() },
            )
            Spacer(Modifier.height(14.dp))
        }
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
                    text = L10n.t("一键撤销长期授权"),
                    onClick = { confirmRevoke = true },
                    enabled = !form.isSaving,
                    danger = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = L10n.t("撤销后立即生效：以后对方请求直接不开始、") +
                        L10n.t("不弹窗打扰你，申请方明示已关闭；正在向对方") +
                        L10n.t("共享的会立刻停止。"),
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
            title = { Text(L10n.t("撤销长期授权？")) },
            text = {
                Text(
                    L10n.tp(L10n.t("撤销后，"), (peerName), L10n.t("以后发起任何功能都要你逐次点「同意」，")) +
                        L10n.t("不再自动开始。已保存到对方手机的内容不会因此删除。"),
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
                                existing?.scopes?.forEach {
                                    InteropSessionManager.stopSession(
                                        peerDeviceId, it,
                                    )
                                }
                                refreshFrom(revoked)
                                notice = when {
                                    revoked == null ->
                                        L10n.t("当前没有生效中的长期授权，无需撤销。")
                                    sync is StandingSyncResult.Failed ->
                                        L10n.t("长期授权已在本机撤销并立即生效。") + sync.message
                                    else ->
                                        L10n.t("长期授权已撤销并同步。以后对方请求") +
                                            L10n.t("直接不开始、不弹窗，申请方") +
                                            L10n.t("明示已关闭。")
                                }
                            }.onFailure { error ->
                                val reason = error.message
                                    ?: L10n.tp(L10n.t("撤销失败（"), (error.javaClass.simpleName), "）")
                                form = form.copy(
                                    isSaving = false,
                                    errorMessage = reason,
                                )
                                notice = L10n.tp(L10n.t("撤销失败，授权仍生效："), (reason))
                            }
                        }
                    },
                ) { Text(L10n.t("确认撤销")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevoke = false }) { Text(L10n.t("取消")) }
            },
        )
    }

    notice?.let { text ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text(L10n.t("长期授权")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { notice = null }) { Text(L10n.t("知道了")) }
            },
            dismissButton = if (retrySyncGrant == null) {
                null
            } else {
                val grant = retrySyncGrant!!
                @Composable {
                    TextButton(
                        onClick = {
                            notice = null
                            scope.launch {
                                when (val sync = repository.sync(grant)) {
                                    StandingSyncResult.Synced -> {
                                        retrySyncGrant = null
                                        notice = L10n.t("重新同步成功：长期授权已") +
                                            L10n.t("同步到服务器，本机一直生效中。")
                                    }
                                    is StandingSyncResult.Failed ->
                                        notice = L10n.t("重新同步还是没成功：") +
                                            sync.message +
                                            L10n.t("。本机授权已生效，不影响免弹。")
                                }
                            }
                        },
                    ) { Text(L10n.t("重新同步")) }
                }
            },
        )
    }
}

/**
 * 现行授权 → 表单回填；无记录/已撤销默认十二项全开 + 保存开 +
 * 直至撤销（一次开通全部，逐项关在表单里改）；已有授权严格按
 * 现行逐项开关回填，绝不把主人关掉的项默认打开。
 */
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
            StandingValidity.HOUR_1 -> StandingValidityOption.ONE_HOUR
            StandingValidity.HOURS_24 -> StandingValidityOption.ONE_DAY
            StandingValidity.DAYS_7 -> StandingValidityOption.SEVEN_DAYS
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
    StandingValidityOption.ONE_HOUR -> StandingValidity.HOUR_1
    StandingValidityOption.ONE_DAY -> StandingValidity.HOURS_24
    StandingValidityOption.SEVEN_DAYS -> StandingValidity.DAYS_7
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
