package app.paralino.android.interop.friend

import kotlinx.coroutines.flow.MutableStateFlow

/** 待处理好友申请数（红点角标共用，宿主轮询写入）。 */
object FriendRequestBadge {
    val pendingCount = MutableStateFlow(0)
}
