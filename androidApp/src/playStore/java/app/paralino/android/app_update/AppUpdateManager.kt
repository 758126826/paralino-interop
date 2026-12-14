package app.paralino.android.app_update

import android.app.Application
import app.paralino.core.app_update.IAppUpdateManager
import app.paralino.core.models.base.ConfigData
import app.paralino.core.provider.ICoroutineScopeProvider

class AppUpdateManager(
    private val appClass: Application,
    private val scopeProvider: ICoroutineScopeProvider
) : IAppUpdateManager() {
    override fun startUpdateProcess(data: ConfigData) {
        // 原作者商店链接已清除；自有更新渠道未定前不跳转任何外部页面。
    }
}
