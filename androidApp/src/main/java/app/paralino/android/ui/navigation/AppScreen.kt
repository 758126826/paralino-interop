package app.paralino.android.ui.navigation

import androidx.navigation3.runtime.NavKey
import app.paralino.core.models.settings.RawPresentationDataType
import app.paralino.core.presentation.billing.BillingScreenSourceType
import app.paralino.core.presentation.login.LoginScreenUiType
import app.paralino.core.presentation.places.create.CreatePlaceScreenStep
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenStep
import app.paralino.core.presentation.share.SharingStartPresentationType
import app.paralino.core.utils.DeeplinkType
import kotlinx.serialization.Serializable

sealed interface AppScreen : NavKey {

    object LoggedOut {

        /** 自有账号页（手机号默认页签）：未登录首屏默认路由。 */
        @Serializable
        data object OwnAccount : AppScreen

        @Serializable
        data object Welcome : AppScreen

        @Serializable
        data object WelcomeOnboarding : AppScreen

        @Serializable
        data class Login(val screenUiType: LoginScreenUiType? = null) : AppScreen

        @Serializable
        data object ProfileSetup : AppScreen

        @Serializable
        data object EmailVerification : AppScreen

        @Serializable
        data object ChangeEmail : AppScreen

        @Serializable
        data object AccountRecovery : AppScreen

        @Serializable
        data object PasswordConfirmation : AppScreen

        @Serializable
        data class PasswordReset(
            val userId: String,
            val secret: String,
            val expire: String?,
        ) : AppScreen {
            constructor(deeplink: DeeplinkType.PasswordReset) : this(
                userId = deeplink.userId,
                secret = deeplink.secret,
                expire = deeplink.expire
            )
        }
    }

    object MainHome {

        @Serializable
        data class MainMap(val groupId: String? = null) : AppScreen

        @Serializable
        data class SharingStart(
            val groupId: String? = null,
            val presentation: SharingStartPresentationType = SharingStartPresentationType.FULL
        ) : AppScreen

        @Serializable
        data object PersonalSpace : AppScreen

        @Serializable
        data object PersonalSpaceSettings : AppScreen

        @Serializable
        data class GroupDetails(val groupId: String) : AppScreen

        @Serializable
        data class GroupSettings(val groupId: String) : AppScreen

        /** 互通面板宿主（选成员 → InteropPanelScreen）；只传 groupId，状态以会话层为准。 */
        @Serializable
        data class InteropPanel(val groupId: String) : AppScreen

        /** 自有账号页（已登录主流程内从互通面板账号卡进入）。 */
        @Serializable
        data object OwnAccount : AppScreen

        /** 自有主壳（第二十四阶段）：三卡入口，游客/已登录共用。 */
        @Serializable
        data object OwnShell : AppScreen

        /** 自有群组页：创建/邀请码加入/我的群组/成员（relay /group/）。 */
        @Serializable
        data object OwnGroups : AppScreen

        /** 自有位置共享地图页：高德瓦片，游客可浏览。 */
        @Serializable
        data object OwnMap : AppScreen

        /** 自有互通面板：成员来自自有群组（InteropPanelHostScreen 自有模式）。 */
        @Serializable
        data object OwnInterop : AppScreen

        // 群组页功能宫格直达：带功能参数进互通面板宿主，先选成员，
        // 选完直接发起该功能请求（featureWireName 为功能线名）。
        @Serializable
        data class OwnInteropFeature(val featureWireName: String) : AppScreen

        // 功能宫格「更多功能」：设置项目目录页（只有 12 项
        // 设置宫格，点图标进该项独立页、返回回目录页）。
        // sectionWireName 仅兼容旧版保存的返回栈（旧版带名
        // 进长页定位）；新入口不再传，传了也直接显示该项
        // 独立页，不再往下翻定位。
        @Serializable
        data class OwnMoreFeatures(
            val sectionWireName: String? = null,
        ) : AppScreen

        // 功能框下方设置项目宫格点图标：直接进该项独立设置页
        // （sectionWireName 为设置项枚举名），不经过「更多
        // 功能」目录页，返回回主页/群组页原处。
        @Serializable
        data class OwnSettingsSection(
            val sectionWireName: String,
        ) : AppScreen

        // 已加入群组列表点成员：直达该成员互通面板（自有模式，
        // 成员须仍在自有群组里，宿主加载后校验再打开）。
        @Serializable
        data class OwnInteropMember(
            val deviceId: String,
            val memberName: String,
        ) : AppScreen

        /** 好友页：搜索添加/申请列表/好友列表（relay /friend/）。 */
        @Serializable
        data object OwnFriends : AppScreen

        // 好友列表点好友：直达该好友互通面板（宿主按 accountId
        // 复核好友关系、取当前代表设备，不信路由里的旧 deviceId）。
        @Serializable
        data class OwnInteropFriend(
            val accountId: String,
            val memberName: String,
        ) : AppScreen

        /** 社交专区（微信式四页签：消息/通讯录/发现/我），与家人互通分开。 */
        @Serializable
        data object OwnSocial : AppScreen

        /** My Love 功能说明重看（主壳「功能说明」，游客/登录都可进）。 */
        @Serializable
        data object OwnOnboarding : AppScreen

        @Serializable
        data class BatteryNotificationSettings(val groupId: String) : AppScreen

        @Serializable
        data class GroupCreate(val groupId: String? = null) : AppScreen

        @Serializable
        data class GroupJoinWelcome(val groupId: String) : AppScreen

        @Serializable
        data class GroupMemberAdd(
            val groupId: String? = null,
            val code: String? = null,
            val isOnboarding: Boolean = false
        ) : AppScreen

        @Serializable
        data class PlacesList(val groupId: String, val isOnboarding: Boolean = false) : AppScreen

        @Serializable
        data class PrivacyZonesList(val groupId: String, val isOnboarding: Boolean = false) : AppScreen

        @Serializable
        data class PrivacyZoneCreate(
            val groupId: String,
            val zoneId: String?,
            val editStep: CreatePrivacyZoneScreenStep? = null,
            val lat: Double? = null,
            val lng: Double? = null
        ) : AppScreen

        @Serializable
        data class PrivacyZoneDetail(val groupId: String, val zoneId: String) : AppScreen

        @Serializable
        data class PlaceCreate(
            val groupId: String,
            val placeId: String?,
            val editStep: CreatePlaceScreenStep?,
            val lat: Double? = null,
            val lng: Double? = null
        ) : AppScreen

        @Serializable
        data class PlaceDetail(val groupId: String, val placeId: String) : AppScreen

        @Serializable
        data class PlaceAlerts(val groupId: String, val placeId: String) : AppScreen

        @Serializable
        data class PlaceSensitivity(val groupId: String, val placeId: String) : AppScreen

        @Serializable
        data class PlaceImprovements(val groupId: String, val placeId: String) : AppScreen

        @Serializable
        data class FalseLocations(val groupId: String, val placeId: String) : AppScreen

        @Serializable
        data class WifiNetworks(val placeId: String?) : AppScreen

        @Serializable
        data class LocationHistoryDelete(val groupId: String) : AppScreen

        @Serializable
        data class FreePlanNoticeScreen(val groupId: String? = null) : AppScreen
    }

    object Settings {

        @Serializable
        data object SettingsRoot : AppScreen

        @Serializable
        data object PersonalCodes : AppScreen

        @Serializable
        data object BlockList : AppScreen

        @Serializable
        data object UserDevices : AppScreen

        @Serializable
        data object ProfileDetails : AppScreen {

            @Serializable
            data object EditProfile : AppScreen

            @Serializable
            data object ChangeEmail : AppScreen

            @Serializable
            data object ChangePassword : AppScreen

            @Serializable
            data object ConvertAccount : AppScreen
        }

        @Serializable
        data object Licences : AppScreen

        @Serializable
        data object LicenceCode : AppScreen

        @Serializable
        data object AppStatusDebug : AppScreen

        @Serializable
        data object AppStatus : AppScreen

        @Serializable
        data object GeneralInfo : AppScreen

        @Serializable
        data object LocationSettings : AppScreen

        @Serializable
        data object WelcomeOnboarding : AppScreen

        @Serializable
        data object LegalConsent : AppScreen

        @Serializable
        data object AppSettings : AppScreen

        @Serializable
        data object AppTheme : AppScreen

        @Serializable
        data object MeasurementSystem : AppScreen

        @Serializable
        data object PlaceSearch : AppScreen

        @Serializable
        data object PersonalSpaceFeature : AppScreen

        @Serializable
        data object NotificationSocket : AppScreen

        @Serializable
        data object NotificationGrouping : AppScreen

        @Serializable
        data object MapInteractions : AppScreen

        @Serializable
        data object MapsProvider : AppScreen
    }

    /**
     * Screens opened from both home and settings.
     */
    object Common {

        @Serializable
        data class RawDataScreen(val type: RawPresentationDataType) : AppScreen

        @Serializable
        data object Subscriptions : AppScreen

        @Serializable
        data class BillingPaywall(
            val groupId: String? = null,
            val type: BillingScreenSourceType = BillingScreenSourceType.UPGRADE_DEFAULT
        ) : AppScreen
    }
}
