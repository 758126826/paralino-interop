package app.paralino.android.interop.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 断网状态监测（任务 F）：群聊页顶部状态条与恢复自动
 * 重连提示的数据源。复用清单已有的 ACCESS_NETWORK_STATE
 * 权限，只看系统有没有可用网络，不发探测请求。
 *
 * 口径：有网络且带 INTERNET 能力算在线；连上需要网页
 * 登录的公共 Wi-Fi 时系统仍报在线，实际发不出消息会走
 * 发送失败可重试，不在这里冒充已验证连通服务器。
 * 初始值 null 表示还没判定，界面不显示状态条防误报。
 */
object ConnectivityMonitor {

    private val mutableOnline = MutableStateFlow<Boolean?>(null)

    /** true 在线、false 断网、null 未判定。 */
    val online: StateFlow<Boolean?> = mutableOnline

    @Volatile
    private var started = false

    /** 幂等启动：重复调用只注册一次系统回调。 */
    fun start(context: Context) {
        if (started) return
        val appContext = context.applicationContext
        val manager = appContext
            .getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return
        started = true
        mutableOnline.value = isOnlineNow(manager)
        runCatching {
            manager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        mutableOnline.value = isOnlineNow(manager)
                    }

                    override fun onLost(network: Network) {
                        // 丢掉一条网络可能还有另一条（如 Wi-Fi
                        // 切移动数据），以当前默认网络为准重判。
                        mutableOnline.value = isOnlineNow(manager)
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities,
                    ) {
                        mutableOnline.value = isOnlineNow(manager)
                    }
                },
            )
        }.onFailure {
            // 注册失败不崩：状态条只认启动时的一次判定，
            // 轮询同步本身仍会按原节奏自动重试。
            started = false
        }
    }

    private fun isOnlineNow(manager: ConnectivityManager): Boolean {
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return false
        return capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
        )
    }
}
