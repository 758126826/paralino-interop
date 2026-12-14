package app.paralino.android.interop.ui.bind

import app.paralino.android.interop.bind.BindClient
import app.paralino.android.interop.bind.BindRequestItem
import app.paralino.android.interop.bind.BindableDevice
import app.paralino.android.interop.bind.BoundPeer

/**
 * 手机号绑定设备 UI 状态（第十三阶段 B 组）。
 *
 * 与邀请减免严格区分：邀请码（ML 开头）只用于 ¥50 付费减免；
 * 绑定对方设备不用邀请码，输入对方手机号只是查找设备，
 * 对方在自己设备上确认后才绑上，知道号码不能冒充、不能强绑。
 *
 * 无状态 Composable 约定（同 ui/invite）：上层用 bind/BindClient
 * 拉数据后映射成本文件状态，动作经 [BindActions] 上报；
 * 完整手机号不进状态回显之外的任何展示，列表只显示尾号。
 */

/** 我的手机号绑定状态。 */
sealed interface MyPhoneBindUiState {
    data object Idle : MyPhoneBindUiState
    data object Binding : MyPhoneBindUiState
    data class Success(val phoneTail: String) : MyPhoneBindUiState
    data class Failed(val message: String) : MyPhoneBindUiState
}

/** 按对方手机号查找状态。Empty = 没查到（对方未绑手机号或号码有误）。 */
sealed interface BindLookupUiState {
    data object Idle : BindLookupUiState
    data object Searching : BindLookupUiState
    data class Found(val devices: List<BindableDevice>) : BindLookupUiState
    data object Empty : BindLookupUiState
    data class Failed(val message: String) : BindLookupUiState
}

/** 对某台查到设备的绑定请求状态（按 deviceId 存于 [BindUiState.requestStates]）。 */
sealed interface BindRequestUiState {
    data object Sending : BindRequestUiState

    /** 请求已发出，等对方确认；此时还没有绑上。 */
    data object Sent : BindRequestUiState
    data class Failed(val message: String) : BindRequestUiState
}

/** 绑定列表（已绑定 / 收到请求 / 发出请求）加载状态。 */
sealed interface BindListUiState {
    data object Loading : BindListUiState
    data class Loaded(
        val bound: List<BoundPeer> = emptyList(),
        val incoming: List<BindRequestItem> = emptyList(),
        val outgoing: List<BindRequestItem> = emptyList(),
    ) : BindListUiState

    data class Failed(val message: String) : BindListUiState
}

data class BindUiState(
    /** 本机已绑定手机号尾号；null = 还没绑定（别人按手机号查不到我）。 */
    val myPhoneTail: String? = null,
    /** 我的手机号输入框文本（绑定 / 换绑共用）。 */
    val myPhoneInput: String = "",
    val myPhoneState: MyPhoneBindUiState = MyPhoneBindUiState.Idle,
    /** 对方手机号输入框文本（查找用）。 */
    val lookupInput: String = "",
    val lookupState: BindLookupUiState = BindLookupUiState.Idle,
    /** 各设备绑定请求状态，键为 deviceId。 */
    val requestStates: Map<String, BindRequestUiState> = emptyMap(),
    val listState: BindListUiState = BindListUiState.Loading,
    /** 正在处理中的请求 ID（同意 / 拒绝防重复点）。 */
    val respondingRequestIds: Set<String> = emptySet(),
    /** 正在处理中的对方设备 ID（解绑 / 拉黑 / 取消拉黑防重复点）。 */
    val busyPeerIds: Set<String> = emptySet(),
    /** 顶部结果提示（如「已绑定，授权请到常设授权里设置」），可空。 */
    val notice: String? = null,
) {
    val canBindMyPhone: Boolean
        get() = myPhoneState !is MyPhoneBindUiState.Binding &&
            BindClient.isValidPhone(BindClient.normalizePhone(myPhoneInput))

    val canLookup: Boolean
        get() = lookupState !is BindLookupUiState.Searching &&
            BindClient.isValidPhone(BindClient.normalizePhone(lookupInput))
}

/**
 * 账号手机号预填衔接（第十五阶段 B 组）：自有账号登录后，
 * 账号手机号（AccountSessionStore.bindPhoneCandidate）自动作为
 * 「我的手机号」绑定候选预填。只在尚未绑定、输入框为空、候选合法时
 * 预填，不覆盖用户已输入内容；预填不等于已绑定，用户仍须点
 * 绑定按钮确认，绑定成功也不自动开通互通授权。
 */
fun BindUiState.withAccountPhoneCandidate(candidate: String?): BindUiState {
    if (myPhoneTail != null || myPhoneInput.isNotBlank()) return this
    val normalized = candidate?.let { BindClient.normalizePhone(it) } ?: return this
    if (!BindClient.isValidPhone(normalized)) return this
    return copy(myPhoneInput = normalized)
}

/** 手机号输入过滤：只留数字、最多 11 位（粘贴 +86 时由 BindClient 规范化兜底）。 */
fun sanitizePhoneInput(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    val trimmed = if (digits.length == 13 && digits.startsWith("86")) {
        digits.drop(2)
    } else {
        digits
    }
    return trimmed.take(11)
}

interface BindActions {
    fun onBack()

    /** 重新拉取 GET /bind/list（进页 / 重试 / 动作成功后刷新均走此回调）。 */
    fun onRefresh()

    fun onMyPhoneInputChange(raw: String)

    /** 绑定 / 换绑我的手机号：上层调 BindClient.bindMyPhone，结果经状态回流。 */
    fun onBindMyPhoneSubmit()

    fun onLookupInputChange(raw: String)

    /** 按对方手机号查找：上层调 BindClient.lookupByPhone。 */
    fun onLookupSubmit()

    /** 对查到的设备发起绑定请求：上层调 BindClient.requestBind。 */
    fun onRequestBind(device: BindableDevice)

    /** 同意收到的绑定请求：上层调 BindClient.respond(accept=true) 后刷新列表。 */
    fun onAcceptRequest(request: BindRequestItem)

    /** 拒绝收到的绑定请求：上层调 BindClient.respond(accept=false) 后刷新列表。 */
    fun onRejectRequest(request: BindRequestItem)

    /** 解绑已绑定设备（UI 已二次确认）：上层调 BindClient.unbind 后刷新列表。 */
    fun onUnbind(peer: BoundPeer)

    /** 拉黑对方设备（UI 已二次确认）：上层调 BindClient.block 后刷新列表。 */
    fun onBlock(peer: BoundPeer)

    /** 取消拉黑：上层调 BindClient.unblock 后刷新列表（不自动恢复绑定）。 */
    fun onUnblock(peer: BoundPeer)

    /**
     * 打开常设授权设置（绑定成功不自动全开互通授权）。
     * 默认空实现：未接线时 UI 不展示该按钮（见 BindDeviceScreen 参数）。
     */
    fun onOpenStandingGrant() {}

    fun onDismissNotice() {}
}
