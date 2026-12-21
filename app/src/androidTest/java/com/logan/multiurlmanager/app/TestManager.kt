package com.logan.multiurlmanager.app

import android.os.Looper
import com.logan.multiurlmanager.library.BaseUrlManager
import com.logan.multiurlmanager.library.MultiUrlManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

internal fun installedManager(): BaseUrlManager {
    if (BaseUrlManager.instance == null) {
        check(Looper.myLooper() != Looper.getMainLooper())
        runBlocking { withTimeout(10000) { MultiUrlManager.get().awaitReady() } }
    }
    return requireNotNull(BaseUrlManager.instance)
}
