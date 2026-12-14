package app.paralino.core.models.base

import app.paralino.core.models.ApiServerConfig

enum class BackendDatabaseType(val id: String) {
    DATA(id = BackendResourceIDs.databaseDataID),
    KEYS(id = BackendResourceIDs.databaseKeysID),
    PRODUCT(id = BackendResourceIDs.databaseProductID)
}

object BackendResourceIDs {

    val productionServerConfig = ApiServerConfig(
        serverUrl = "https://api.paralino.app",
        projectId = "paralino-app",
        publicServerUrl = "https://papi.paralino.app"
    )

    // fork 定版（第十六阶段 A 组）：原作者可见信息全部清除。
    // 上游找回/验证链接、官网、下载、帮助、隐私/条款、商店、
    // 订阅管理、反馈门户一律不再指向原作者；联系方式只留作者本人
    // 微信 JL39023。空串链接的调用点已全部屏蔽/改道，不得再打开。
    const val passwordResetUrl = ""
    const val emailConfirmationUrl = ""

    const val homeUrl = ""
    const val downloadUrl = ""
    const val downloadLandingPageUrl = ""
    const val sourceCodeUrl = ""
    const val helpSupportUrl = ""
    const val privacyPolicyUrl = ""
    const val termsOfUseUrl = ""

    const val storeUrlGooglePlay = ""
    const val storeUrlDeeplinkAppleAppStore = ""
    const val storeUrlDeeplinkAppleAppStoreReview = ""
    const val subscriptionUrlGooglePlay = ""
    const val subscriptionUrlAppleAppStore = ""

    /** 作者本人联系方式（微信），界面唯一对外联系入口。 */
    const val supportContact = "JL39023"
    const val supportEmail = ""
    const val feedbackPortalHome = ""
    const val feedbackPortalChangelog = ""

    const val uniqueIdPlaceholder = "unique()"

    const val databaseKeysID = "data_keys"
    const val databaseDataID = "data_main"
    const val databaseProductID = "product"

    const val collectionGroupsID: String = "groups"
    const val collectionGroupMembersID: String = "group_members"
    const val collectionGroupSettingsID: String = "group_settings"
    const val collectionMemberLocationsID: String = "locations"
    const val collectionPersonalLocationsID = "personal_locations"
    const val collectionPersonalCodeID: String = "personal_ids"
    const val collectionLocationFocusID: String = "location_focus"
    const val collectionPlacesID: String = "places"
    const val collectionPlacesSettingsID: String = "places_settings"
    const val collectionPrivacyZonesID: String = "privacy_zones"

    const val collectionGroupKeysID: String = "group_keys"
    const val collectionGroupMembersKeysID: String = "group_member_keys"
    const val collectionGroupDeviceKeysID: String = "group_device_keys"
    const val collectionPersonalIdKeysID: String = "personal_id_keys"
    const val collectionPersonalGroupKeysID: String = "personal_group_keys"
    const val collectionUserKeysID: String = "user_keys"
    const val collectionUserDevicesID: String = "devices"
    const val collectionPushNotificationID: String = "push_notifications"
    const val collectionUserConfigID: String = "user_config"
    const val collectionUserPlansID: String = "plans"
    const val collectionBlockedID: String = "blocked"
}