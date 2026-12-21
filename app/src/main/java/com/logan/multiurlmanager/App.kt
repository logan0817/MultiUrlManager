package com.logan.multiurlmanager

import android.app.Application
import com.logan.multiurlmanager.library.MultiUrlManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 仅 Debug 开放切换。生产地址来自 Release 资源，打包后由 CI 独立核验。
        MultiUrlManager.install(this, allowSwitching = BuildConfig.ALLOW_SWITCHING)
    }
}
