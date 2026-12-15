package app.paralino.android.interop.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * 横竖屏口径（单 Activity 应用，二选一取「视频页可横屏、其余竖屏」）：
 *
 * - 全应用默认竖屏锁定：AndroidManifest 给 MainActivity 声明
 *   screenOrientation="portrait"。地图/群组/设置/相册等页面都是
 *   竖屏排版，横屏只会拉变形、挤掉内容，没有收益。
 * - 只有实时视频观看页（实时屏幕/前置/后置摄像头）放开横屏：
 *   对方横屏画面（横屏游戏/视频/摄像头横握）竖屏看上下大黑边，
 *   横过来才能看满。进入观看页时 [VideoViewerOrientationEffect]
 *   把 requestedOrientation 改为 FULL_USER（四向都可转，但尊重
 *   系统自动旋转开关，用户锁了方向就不转），离开观看页恢复
 *   PORTRAIT。麦克风页无画面，不放开。
 * - 旋转不重建 Activity：Manifest 同时声明
 *   configChanges="orientation|screenSize|screenLayout|keyboardHidden"，
 *   旋转只触发 Compose 按新尺寸重组。旧实现无此声明，旋转会
 *   重建 Activity，观看页状态（remember）丢失、DisposableEffect
 *   onDispose 误判「离开查看页」把正在看的会话停掉——清单第 4 项
 *   记的「旋转屏幕会停发起会话」即此根因，本次一并修掉。
 *   观看页布局已做横屏紧凑适配（ViewerScreen isLandscape）。
 */
@Composable
fun VideoViewerOrientationEffect() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val activity = context.findActivity()
        activity?.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        onDispose {
            activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
