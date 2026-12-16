package app.paralino.android.interop.ui.account

import app.paralino.android.utils.L10n

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.interop.ServerConfig
import app.paralino.android.interop.account.AccountClient
import app.paralino.android.interop.account.AccountIdentifierType
import app.paralino.android.interop.account.AccountProfile
import app.paralino.android.interop.account.AccountProfileResult
import app.paralino.android.interop.account.AccountSession
import app.paralino.android.interop.account.AccountSessionStore
import app.paralino.android.interop.account.ChangePasswordResult
import app.paralino.android.interop.account.DeleteAccountResult
import app.paralino.android.interop.account.RememberedPasswordStore
import app.paralino.android.interop.ui.billing.paywallEntitlementStore
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.ui.theme.glassCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 设置页个人账户（任务 C）：设置根页顶部卡 + 完整个人账户页。
 *
 * 卡片显示当前账号（脱敏）或未登录状态，点进个人账户页：
 * 账号信息（登录账号/类型/邮箱验证/注册与登录时间/已登记
 * 设备数）、账号安全（单设备登录说明、修改密码、忘记密码
 * 路径）、危险区注销账号（后果说明 + 输入密码与确认词
 * 二次确认，服务器真实删除账号及关联数据，成功清本机会话/
 * 记住密码/本地权益并回登录页）、退出登录。进页即向服务器
 * 拉一次账号资料校验会话：
 * 若已被其他设备登录顶掉，回调 [PersonalAccountScreen] 的
 * onSessionReplaced，由上层清本机会话、弹窗提示并回登录页；
 * 网络失败只提示加载失败，保留本机信息展示，不误踢下线。
 *
 * 顶掉只失效账号会话：设备登记、群组、好友、绑定关系不在
 * 本页处理，也不受顶掉影响。
 */

/** 设置根页顶部的个人账户卡；未登录点进登录/注册，已登录点进个人账户页。 */
@Composable
fun PersonalAccountSettingsCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessionStore = remember(context) {
        AccountSessionStore(context.applicationContext)
    }
    val session = remember(sessionStore) { sessionStore.load() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = L10n.t("个人账户"),
                style = MaterialTheme.typography.subtitle1.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (session != null) {
                    L10n.tp(L10n.t("已登录："), (session.maskedIdentifier), " · ") +
                        L10n.t("账号信息 / 账号安全 / 修改密码")
                } else {
                    L10n.t("未登录 · 点这里登录或注册")
                },
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = L10n.t("单设备登录：同一账号在其他设备登录后，本机自动退出"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "›",
            style = MaterialTheme.typography.h6,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
        )
    }
}

/**
 * 个人账户完整页。退出登录先通知服务器结束会话（尽力而为）
 * 再清本机并回调 [onLogout] 回登录页；被顶掉回调
 * [onSessionReplaced]（上层负责清会话+弹窗+回登录页）。
 */
@Composable
fun PersonalAccountScreen(
    onBack: () -> Unit,
    onLogout: () -> Unit,
    onSessionReplaced: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionStore = remember(context) {
        AccountSessionStore(context.applicationContext)
    }
    val client = remember(sessionStore) {
        ServerConfig.accountClient(sessionStore.authTokenProvider())
    }
    var session by remember(sessionStore) {
        mutableStateOf<AccountSession?>(sessionStore.load())
    }
    var profile by remember { mutableStateOf<AccountProfile?>(null) }
    var loadingProfile by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var changingPassword by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var loggingOut by remember { mutableStateOf(false) }
    // 注销账号：后果说明弹窗 → 密码+确认词弹窗 → 成功弹窗回登录页。
    var showDeleteConsequences by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var deleteConfirmText by remember { mutableStateOf("") }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deletingAccount by remember { mutableStateOf(false) }
    var accountDeleted by remember { mutableStateOf(false) }

    fun showStatus(message: String, isError: Boolean) {
        statusMessage = message
        statusIsError = isError
    }

    fun refreshProfile(clearStatusOnSuccess: Boolean = true) {
        val current = session ?: return
        if (loadingProfile) return
        loadingProfile = true
        scope.launch {
            when (val result = client.fetchProfile(current)) {
                is AccountProfileResult.Success -> {
                    profile = result.profile
                    if (clearStatusOnSuccess) statusMessage = null
                }
                is AccountProfileResult.SessionReplaced ->
                    onSessionReplaced(current.token)
                is AccountProfileResult.Failed ->
                    showStatus(result.message, isError = true)
            }
            loadingProfile = false
        }
    }

    // 进页校验一次会话：被顶掉立即提示回登录页，不等下次操作。
    LaunchedEffect(Unit) { refreshProfile() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(L10n.t("‹ 返回")) }
            Spacer(Modifier.width(4.dp))
            Text(
                text = L10n.t("个人账户"),
                style = MaterialTheme.typography.h6.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
        Spacer(Modifier.height(12.dp))

        val currentSession = session
        if (currentSession == null) {
            AccountSectionCard(title = L10n.t("账号信息")) {
                Text(
                    text = L10n.t("当前未登录。登录后这里显示账号信息、账号安全") +
                        L10n.t("和修改密码。"),
                    style = MaterialTheme.typography.body2,
                )
            }
            return@Column
        }

        statusMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.body2,
                color = if (statusIsError) {
                    MaterialTheme.colors.error
                } else {
                    AppColors.accentDark
                },
            )
            Spacer(Modifier.height(12.dp))
        }

        AccountSectionCard(title = L10n.t("账号信息")) {
            AccountInfoRow(L10n.t("登录账号"), currentSession.maskedIdentifier)
            AccountInfoRow(
                L10n.t("账号类型"),
                (profile?.kind ?: currentSession.identifierType).label + L10n.t("账号"),
            )
            if ((profile?.kind ?: currentSession.identifierType) ==
                AccountIdentifierType.EMAIL
            ) {
                AccountInfoRow(
                    L10n.t("邮箱验证"),
                    when (profile?.emailVerified ?: currentSession.emailVerified) {
                        true -> L10n.t("已验证")
                        false -> L10n.t("未验证")
                        null -> L10n.t("未知")
                    },
                )
            }
            AccountInfoRow(L10n.t("注册时间"), formatAccountTime(profile?.createdAtMs))
            AccountInfoRow(
                L10n.t("最近登录"),
                formatAccountTime(
                    profile?.lastLoginAtMs ?: profile?.sessionStartedAtMs,
                ),
            )
            AccountInfoRow(
                L10n.t("本机登录时间"),
                formatAccountTime(
                    profile?.sessionStartedAtMs ?: currentSession.savedAtMs,
                ),
            )
            val currentCount = profile?.currentDeviceCount
            AccountInfoRow(
                L10n.t("当前登录设备"),
                when {
                    currentCount == null ->
                        profile?.deviceCount?.let { L10n.tp(L10n.t("已登记 "), (it), L10n.t(" 台")) }
                            ?: L10n.t("加载中或暂未获取")
                    currentCount > 0 -> L10n.t("本机 1 台（单设备登录）")
                    else -> L10n.t("暂无（本机还没完成设备登记）")
                },
            )
            val historyCount = profile?.let {
                val proven = it.deviceCount ?: 0
                val current = it.currentDeviceCount ?: 0
                val unproven = it.unprovenDeviceCount ?: 0
                maxOf(proven - current, 0) + unproven
            } ?: 0
            if (historyCount > 0) {
                AccountInfoRow(
                    L10n.t("历史设备"),
                    L10n.tp((historyCount), L10n.t(" 台已失效或被顶掉，不计登录；")) +
                        L10n.t("可在群组页「我的设备」清理"),
                )
            }
            AccountInfoRow(
                L10n.t("登录有效期至"),
                formatAccountTime(currentSession.expiresAtMs),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { refreshProfile() },
                    enabled = !loadingProfile,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(L10n.t("刷新账号状态"))
                }
                if (loadingProfile) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator()
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        AccountSectionCard(title = L10n.t("账号安全")) {
            Text(
                text = L10n.t("单设备登录：同一账号只能在一台设备保持登录。") +
                    L10n.t("在其他设备登录后，本机登录自动失效，下次打开或") +
                    L10n.t("操作时会提示「已在其他设备登录」并回到登录页。") +
                    L10n.t("群组、好友和设备绑定关系不受影响，重新登录即可恢复。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            )
            profile?.passwordChangedAtMs?.let { changedAt ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = L10n.tp(L10n.t("密码最近修改："), (formatAccountTime(changedAt))),
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = L10n.t("修改密码"),
                style = MaterialTheme.typography.subtitle2.copy(
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(Modifier.height(8.dp))
            AccountPasswordField(
                label = L10n.t("当前密码"),
                value = currentPassword,
                enabled = !changingPassword,
                onValueChange = { currentPassword = it },
            )
            Spacer(Modifier.height(10.dp))
            AccountPasswordField(
                label = L10n.tp(L10n.t("新密码（至少 "), (AccountClient.MIN_PASSWORD_LENGTH), L10n.t(" 位）")),
                value = newPassword,
                enabled = !changingPassword,
                onValueChange = { newPassword = it },
            )
            Spacer(Modifier.height(10.dp))
            AccountPasswordField(
                label = L10n.t("再输入一次新密码"),
                value = confirmPassword,
                enabled = !changingPassword,
                onValueChange = { confirmPassword = it },
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    when {
                        currentPassword.isEmpty() ->
                            showStatus(L10n.t("请输入当前密码"), isError = true)
                        newPassword != confirmPassword ->
                            showStatus(L10n.t("两次输入的新密码不一致"), isError = true)
                        else -> {
                            changingPassword = true
                            scope.launch {
                                when (
                                    val result = client.changePassword(
                                        currentSession,
                                        currentPassword,
                                        newPassword,
                                    )
                                ) {
                                    is ChangePasswordResult.Success -> {
                                        val saved = sessionStore
                                            .savePreservingRememberMe(
                                                result.session,
                                            )
                                        session = result.session
                                        // 已记住密码且正是本账号时同步
                                        // 更新，避免下次回填旧密码。
                                        val rememberedStore =
                                            RememberedPasswordStore(
                                                context.applicationContext,
                                            )
                                        val remembered = rememberedStore.load()
                                        val identifier = result.session.phone
                                            ?: result.session.email
                                        if (remembered != null &&
                                            identifier != null &&
                                            remembered.matches(
                                                result.session
                                                    .identifierType,
                                                identifier,
                                            )
                                        ) {
                                            rememberedStore.save(
                                                result.session
                                                    .identifierType,
                                                identifier,
                                                newPassword,
                                            )
                                        }
                                        currentPassword = ""
                                        newPassword = ""
                                        confirmPassword = ""
                                        showStatus(
                                            if (saved.saved) {
                                                L10n.t("密码已修改，本机继续登录，") +
                                                    L10n.t("旧登录令牌已失效")
                                            } else {
                                                L10n.t("密码已修改，但本机登录状态") +
                                                    L10n.t("保存失败，请重新登录")
                                            },
                                            isError = !saved.saved,
                                        )
                                        refreshProfile(
                                            clearStatusOnSuccess = false,
                                        )
                                    }
                                    is ChangePasswordResult.SessionReplaced ->
                                        onSessionReplaced(currentSession.token)
                                    is ChangePasswordResult.Failed ->
                                        showStatus(
                                            result.message,
                                            isError = true,
                                        )
                                }
                                changingPassword = false
                            }
                        }
                    }
                },
                enabled = !changingPassword,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = AppColors.accentDark,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = if (changingPassword) L10n.t("正在修改…") else L10n.t("确认修改密码"),
                    fontSize = 15.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                // 找回口径与登录页一致（第六十七阶段多因素评分）：
                // 邮箱/手机号账号都走登录页「账号找回」。
                text = L10n.t("忘记当前密码：退出登录后在登录页点「账号找回」，") +
                    L10n.t("用旧密码、绑定邮箱验证码、常用设备、常用网络等") +
                    L10n.t("信息重置；仍找不回请联系作者 JL39023。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            )
        }
        Spacer(Modifier.height(12.dp))

        AccountSectionCard(title = L10n.t("危险区")) {
            Text(
                text = L10n.t("注销账号后，账号和关联数据会被服务器删除，") +
                    L10n.t("不能恢复：已登记设备、所在群组、好友、设备绑定、") +
                    L10n.t("长期授权、邀请码与邀请减免、已付费开通的完整功能") +
                    L10n.t("都会失效。订单和交易流水只保留匿名审计记录") +
                    L10n.t("（金额、交易号、时间，不关联你的账号）。") +
                    L10n.t("注销后自动退出登录；同一手机号/邮箱可以重新") +
                    L10n.t("注册，但那是全新账号，旧数据不会回来。"),
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.82f),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showDeleteConsequences = true },
                enabled = !deletingAccount && !loggingOut,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colors.error,
                ),
            ) {
                Text(
                    text = if (deletingAccount) L10n.t("正在注销…") else L10n.t("注销账号"),
                    fontSize = 15.sp,
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        OutlinedButton(
            onClick = { confirmLogout = true },
            enabled = !loggingOut && !deletingAccount,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = if (loggingOut) L10n.t("正在退出…") else L10n.t("退出登录"),
                fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(L10n.t("退出登录")) },
            text = {
                Text(
                    L10n.t("退出后本机登录失效，需要重新输入账号密码登录。") +
                        L10n.t("群组、好友和设备绑定关系保留。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLogout = false
                        val current = session
                        loggingOut = true
                        scope.launch {
                            // 服务器结束会话尽力而为，失败也清本机。
                            if (current != null) client.logout(current)
                            sessionStore.clear()
                            session = null
                            loggingOut = false
                            onLogout()
                        }
                    },
                ) { Text(L10n.t("确认退出")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    if (showDeleteConsequences) {
        AlertDialog(
            onDismissRequest = { showDeleteConsequences = false },
            title = { Text(L10n.t("注销账号？")) },
            text = {
                Text(
                    L10n.t("注销后以下内容会被服务器删除且不能恢复：\n") +
                        L10n.t("· 这个账号本身（手机号/邮箱登录、密码）\n") +
                        L10n.t("· 已登记设备和所在群组（你是群主的群会转给") +
                        L10n.t("其他成员，没人的群会解散）\n") +
                        L10n.t("· 好友、设备绑定、长期授权（对方会收到授权") +
                        L10n.t("已撤销）\n") +
                        L10n.t("· 邀请码、邀请减免和已付费的完整功能") +
                        L10n.t("（注销不退款）\n") +
                        L10n.t("· 位置记录、群聊和 SOS 记录中你发出的部分\n\n") +
                        L10n.t("只保留匿名审计：订单/交易流水的金额、交易号、") +
                        L10n.t("时间（不关联账号），以及防滥用的封禁与邀请") +
                        L10n.t("防刷记录。对方手机里已经保存的内容，服务器") +
                        L10n.t("无法收回。\n\n") +
                        L10n.t("注销成功后自动退出登录。同一手机号/邮箱可") +
                        L10n.t("重新注册为全新账号，旧数据不恢复。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConsequences = false
                        deletePassword = ""
                        deleteConfirmText = ""
                        deleteError = null
                        showDeleteConfirm = true
                    },
                ) {
                    Text(
                        text = L10n.t("我已了解，继续注销"),
                        color = MaterialTheme.colors.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConsequences = false }) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    if (showDeleteConfirm) {
        val confirmReady = deletePassword.isNotEmpty() &&
            (deleteConfirmText.trim() == AccountClient.DELETE_CONFIRM_TEXT ||
                deleteConfirmText.trim() == L10n.t(L10n.t(AccountClient.DELETE_CONFIRM_TEXT)))
        AlertDialog(
            onDismissRequest = {
                if (!deletingAccount) showDeleteConfirm = false
            },
            title = { Text(L10n.t("确认注销账号")) },
            text = {
                Column {
                    Text(
                        text = L10n.tp(L10n.t("账号 "), (session?.maskedIdentifier ?: ""), " ") +
                            L10n.t("注销后不能恢复。请输入当前密码，并输入") +
                            L10n.tp("「", (L10n.t(AccountClient.DELETE_CONFIRM_TEXT)), L10n.t("」确认。")),
                        style = MaterialTheme.typography.body2,
                    )
                    Spacer(Modifier.height(12.dp))
                    AccountPasswordField(
                        label = L10n.t("当前密码"),
                        value = deletePassword,
                        enabled = !deletingAccount,
                        onValueChange = { deletePassword = it },
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = deleteConfirmText,
                        onValueChange = { deleteConfirmText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                        enabled = !deletingAccount,
                        singleLine = true,
                        label = {
                            Text(
                                L10n.tp(L10n.t("输入「"), (L10n.t(AccountClient.DELETE_CONFIRM_TEXT)), "」"),
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                    )
                    deleteError?.let { message ->
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.error,
                        )
                    }
                    if (deletingAccount) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator()
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = L10n.t("正在注销，请勿关闭应用…"),
                                style = MaterialTheme.typography.body2,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val current = session
                        if (current != null) {
                        deletingAccount = true
                        deleteError = null
                        scope.launch {
                            when (
                                val result = client.deleteAccount(
                                    current,
                                    deletePassword,
                                )
                            ) {
                                is DeleteAccountResult.Success -> {
                                    // 账号已删：清记住密码（仅本账号）、
                                    // 本地付费权益令牌与本机会话，
                                    // 成功弹窗确认后回登录页。
                                    val rememberedStore =
                                        RememberedPasswordStore(
                                            context.applicationContext,
                                        )
                                    val remembered = rememberedStore.load()
                                    val identifier = current.phone
                                        ?: current.email
                                    if (remembered != null &&
                                        identifier != null &&
                                        remembered.matches(
                                            current.identifierType,
                                            identifier,
                                        )
                                    ) {
                                        rememberedStore.clear()
                                    }
                                    runCatching {
                                        paywallEntitlementStore(context)
                                            .clear()
                                    }
                                    sessionStore.clear()
                                    session = null
                                    deletePassword = ""
                                    deleteConfirmText = ""
                                    deletingAccount = false
                                    showDeleteConfirm = false
                                    accountDeleted = true
                                }
                                is DeleteAccountResult.SessionReplaced -> {
                                    deletingAccount = false
                                    showDeleteConfirm = false
                                    onSessionReplaced(current.token)
                                }
                                is DeleteAccountResult.Failed -> {
                                    deletingAccount = false
                                    deleteError = result.message
                                }
                            }
                        }
                        }
                    },
                    enabled = confirmReady && !deletingAccount,
                ) {
                    Text(
                        text = L10n.t("确认注销"),
                        color = if (confirmReady && !deletingAccount) {
                            MaterialTheme.colors.error
                        } else {
                            MaterialTheme.colors.onSurface
                                .copy(alpha = 0.38f)
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false },
                    enabled = !deletingAccount,
                ) {
                    Text(L10n.t("取消"))
                }
            },
        )
    }

    if (accountDeleted) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text(L10n.t("账号已注销")) },
            text = {
                Text(
                    L10n.t("账号和关联数据已删除，本机已退出登录。") +
                        L10n.t("同一手机号/邮箱可以重新注册为全新账号，") +
                        L10n.t("旧数据不会恢复。"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        accountDeleted = false
                        onLogout()
                    },
                ) { Text(L10n.t("回登录页")) }
            },
        )
    }
}

@Composable
private fun AccountSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.subtitle1.copy(
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun AccountInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f),
            modifier = Modifier.width(96.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.body2.copy(
                fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AccountPasswordField(
    label: String,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        enabled = enabled,
        singleLine = true,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Next,
        ),
        shape = RoundedCornerShape(14.dp),
    )
}

private fun formatAccountTime(epochMs: Long?): String {
    if (epochMs == null || epochMs <= 0) return L10n.t("暂未获取")
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        .format(Date(epochMs))
}
