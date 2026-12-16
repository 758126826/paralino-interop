package app.paralino.android.interop.ui.standing

import app.paralino.android.utils.L10n

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.paralino.android.interop.standing.StandingGrant
import app.paralino.android.interop.standing.StandingGrantRepository
import app.paralino.android.interop.standing.StandingSelfCheckReport
import app.paralino.android.interop.standing.StandingSyncResult
import app.paralino.android.interop.standing.StandingValidity
import app.paralino.android.interop.session.InteropSessionManager
import app.paralino.android.interop.ui.InteropFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 长期授权管理宿主（设置页入口，第二十七阶段 B）：列出本机发出的
 * 全部长期授权，修改跳 [StandingGrantHostScreen] 回填编辑，
 * 续期/撤销直接落盘并同步 relay。成员显示名在设置页拿不到时
 * 用设备尾号标识，不编造名字；成员页入口则带真实显示名。
 */
@Composable
fun StandingManageHostScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember(context) {
        StandingGrantRepository(context.applicationContext)
    }
    val scope = rememberCoroutineScope()
    var grants by remember {
        mutableStateOf(runCatching { repository.listIssued() }.getOrDefault(emptyList()))
    }
    var editing by remember { mutableStateOf<StandingGrantSummary?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var lastReport by remember {
        mutableStateOf<StandingSelfCheckReport?>(
            runCatching { repository.lastSelfCheck(null) }.getOrNull(),
        )
    }

    fun refresh() {
        grants = runCatching { repository.listIssued() }.getOrDefault(emptyList())
    }

    val target = editing
    if (target != null) {
        StandingGrantHostScreen(
            peerDeviceId = target.deviceId,
            peerName = target.deviceName,
            onBack = {
                editing = null
                refresh()
            },
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp),
        ) {
            val active = grants.filter {
                !it.revoked && !it.isExpiredAt(System.currentTimeMillis())
            }
            StandingSelfCheckCard(
                statusText = if (grants.isEmpty()) {
                    L10n.t("还没有长期授权。到成员页点「长期授权」，打开开关") +
                        L10n.t("点开通即可；时间段不选默认全天。")
                } else {
                    L10n.tp(L10n.t("共 "), (grants.size), L10n.t(" 份授权，生效中 "), (active.size), L10n.t(" 份。")) +
                        L10n.t("生效中的命中即免弹（屏幕/截屏仍弹系统弹窗），") +
                        L10n.t("随时可修改或一键撤销。")
                },
                lastSyncText = active.firstOrNull()?.let {
                    runCatching { repository.lastSyncText(it.grantId) }
                        .getOrNull()
                },
                lastReport = lastReport,
                checking = checking,
                onSelfCheck = {
                    if (!checking) {
                        checking = true
                        scope.launch {
                            // 优先自检第一份生效授权；没有则查身份与服务器。
                            val peer = active.firstOrNull()?.granteeDeviceId
                            val report = runCatching {
                                repository.selfCheck(peer)
                            }
                            checking = false
                            report.onSuccess {
                                lastReport = it
                                refresh()
                                notice = L10n.tp(L10n.t("自检结果（"), (it.summaryText), "）：\n") +
                                    it.detailText
                            }.onFailure { error ->
                                notice = L10n.t("自检没跑完：") +
                                    (error.message
                                        ?: error.javaClass.simpleName) +
                                    L10n.t("。授权本身不受影响，可稍后再自检。")
                            }
                        }
                    }
                },
            )
            Spacer(Modifier.height(14.dp))
        }
        StandingGrantManageScreen(
        grants = grants.map { it.toSummary() },
        nowMillis = System.currentTimeMillis(),
        callbacks = object : StandingGrantManageCallbacks {
            override fun onEdit(grant: StandingGrantSummary) {
                editing = grant
            }

            override fun onRenew(
                grant: StandingGrantSummary,
                option: StandingValidityOption,
            ) {
                scope.launch {
                    val result = runCatching {
                        val current = withContext(Dispatchers.IO) {
                            repository.load(grant.deviceId)
                        } ?: throw IllegalStateException(L10n.t("这份长期授权已不存在"))
                        val renewed = withContext(Dispatchers.IO) {
                            repository.save(
                                peerDeviceId = grant.deviceId,
                                scopes = current.scopes,
                                saveAllowed = current.saveAllowed,
                                validity = option.toCoreValidity(),
                                timeWindow = current.allowedTimeWindow,
                                forceRenew = true,
                            )
                        }
                        renewed to repository.sync(renewed)
                    }
                    refresh()
                    notice = result.fold(
                        onSuccess = { (_, sync) ->
                            if (sync is StandingSyncResult.Failed) {
                                L10n.t("已续期并在本机生效。") + sync.message
                            } else {
                                L10n.t("已续期并同步，命中后继续免弹直接执行。")
                            }
                        },
                        onFailure = { it.message ?: L10n.t("续期失败，请重试") },
                    )
                }
            }

            override fun onRevoke(grant: StandingGrantSummary) {
                scope.launch {
                    val result = runCatching {
                        val before = withContext(Dispatchers.IO) {
                            repository.load(grant.deviceId)
                        }
                        val revoked = withContext(Dispatchers.IO) {
                            repository.revoke(grant.deviceId)
                        }
                        // 撤销即全部关闭：正在共享的立刻停。
                        before?.scopes?.forEach {
                            InteropSessionManager.stopSession(
                                grant.deviceId, it,
                            )
                        }
                        revoked to revoked?.let { repository.sync(it) }
                    }
                    refresh()
                    notice = result.fold(
                        onSuccess = { (revoked, sync) ->
                            when {
                                revoked == null -> L10n.t("当前没有生效中的长期授权。")
                                sync is StandingSyncResult.Failed ->
                                    L10n.t("已在本机撤销并立即生效。") + sync.message
                                else -> L10n.t("已撤销并同步，正在共享的已停止，以后对方请求直接不开始、不弹窗，申请方明示已关闭。")
                            }
                        },
                        onFailure = { it.message ?: L10n.t("撤销失败，授权仍生效，请重试") },
                    )
                }
            }

            override fun onBack() = onBack()
        },
            showAddDevice = false,
            modifier = Modifier.weight(1f),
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
        )
    }
}

private fun StandingGrant.toSummary(): StandingGrantSummary {
    val now = System.currentTimeMillis()
    return StandingGrantSummary(
        grantId = grantId,
        deviceId = granteeDeviceId,
        deviceName = L10n.t("成员设备 ···") + granteeDeviceId.takeLast(6),
        status = resolveStandingStatus(
            expiresAt,
            revokedAt,
            now,
            totalDurationMillis = validity.durationMs,
        ),
        enabledFeatures = scopes.mapNotNull {
            InteropFeature.fromWireName(it.wireName)
        },
        saveAllowed = saveAllowed,
        validity = when (validity) {
            StandingValidity.HOUR_1 -> StandingValidityOption.ONE_HOUR
            StandingValidity.HOURS_24 -> StandingValidityOption.ONE_DAY
            StandingValidity.DAYS_7 -> StandingValidityOption.SEVEN_DAYS
            StandingValidity.DAYS_30 -> StandingValidityOption.THIRTY_DAYS
            StandingValidity.DAYS_90 -> StandingValidityOption.NINETY_DAYS
            StandingValidity.UNTIL_REVOKED -> StandingValidityOption.UNTIL_REVOKED
        },
        timeWindow = allowedTimeWindow?.let {
            StandingTimeWindow(
                enabled = true,
                startMinuteOfDay = it.startMinuteOfDay,
                endMinuteOfDay = it.endMinuteOfDay,
            )
        } ?: StandingTimeWindow(),
        grantedAtMillis = issuedAt,
        expiresAtMillis = expiresAt,
        revokedAtMillis = revokedAt,
        version = version.toInt(),
    )
}

private fun StandingValidityOption.toCoreValidity(): StandingValidity = when (this) {
    StandingValidityOption.ONE_HOUR -> StandingValidity.HOUR_1
    StandingValidityOption.ONE_DAY -> StandingValidity.HOURS_24
    StandingValidityOption.SEVEN_DAYS -> StandingValidity.DAYS_7
    StandingValidityOption.THIRTY_DAYS -> StandingValidity.DAYS_30
    StandingValidityOption.NINETY_DAYS -> StandingValidity.DAYS_90
    StandingValidityOption.UNTIL_REVOKED -> StandingValidity.UNTIL_REVOKED
}
