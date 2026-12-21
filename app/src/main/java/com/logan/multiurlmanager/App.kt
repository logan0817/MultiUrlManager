package com.logan.multiurlmanager

import android.app.Application
import com.logan.multiurlmanager.library.MultiUrlManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Debug 和独立 Demo 开放切换。Release 仅使用经 CI 核验的生产地址。
        MultiUrlManager.install(this, allowSwitching = BuildConfig.ALLOW_SWITCHING)
    }
}
