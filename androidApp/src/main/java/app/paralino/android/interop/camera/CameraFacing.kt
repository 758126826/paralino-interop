package app.paralino.android.interop.camera

import app.paralino.android.utils.L10n

import app.paralino.android.interop.model.ConsentScope
import kotlinx.serialization.Serializable

/**
 * 摄像头朝向。前置与后置是两个独立授权范围（[ConsentScope.CAMERA_FRONT] /
 * [ConsentScope.CAMERA_BACK]），互不推导：对方同意开后置，不等于同意开前置。
 * 会话中切换朝向时，目标朝向必须同样在本次授权范围内（见 CameraShareController）。
 */
@Serializable
enum class CameraFacing {
    FRONT,
    BACK;

    /** 对应的授权范围，签票据与校验时用它，不能用另一个朝向的票据顶替。 */
    val consentScope: ConsentScope
        get() = when (this) {
            FRONT -> ConsentScope.CAMERA_FRONT
            BACK -> ConsentScope.CAMERA_BACK
        }

    /** 给用户看的中文名，用于确认弹窗、常驻通知与审计 detail。 */
    val displayName: String
        get() = when (this) {
            FRONT -> L10n.t("前置摄像头")
            BACK -> L10n.t("后置摄像头")
        }

    fun opposite(): CameraFacing = when (this) {
        FRONT -> BACK
        BACK -> FRONT
    }

    companion object {
        /** 由授权范围反查朝向；非摄像头范围返回 null。 */
        fun fromScope(scope: ConsentScope): CameraFacing? = when (scope) {
            ConsentScope.CAMERA_FRONT -> FRONT
            ConsentScope.CAMERA_BACK -> BACK
            else -> null
        }

        /** Intent extra 等字符串场景的安全解析，非法值返回 null 而不是抛错。 */
        fun fromNameOrNull(name: String?): CameraFacing? =
            entries.firstOrNull { it.name == name }
    }
}
