package com.logan.multiurlmanager.upgrade11

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.multiurlmanager.library.BaseUrlManager
import com.logan.multiurlmanager.library.SaveResult
import com.logan.multiurlmanager.library.UrlEnvironment
import com.logan.multiurlmanager.library.UrlSnapshot
import com.logan.multiurlmanager.library.bean.BaseUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 由真实 1.3.1 先保存自定义环境，2.0 引入同 ID 的必选业务后仍能切换和重启。 */
@RunWith(AndroidJUnit4::class)
class EnvironmentCollisionUpgradeTest {
    @Test fun keepsUserSelectionAndAddsNewBuiltIn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val production = UrlEnvironment("production", "生产", listOf(
            BaseUrl("order", "https://prod.example.com/", true, time = 1)
        ))
        val custom = UrlEnvironment("qa", "本地联调", listOf(
            BaseUrl("order", "https://local.example.com/", true, "设备备注", 2)
        ))
        val packaged = UrlEnvironment("qa", "内置测试", listOf(
            BaseUrl("order", "https://qa.example.com/", true, time = 3)
        ), setOf("order"))
        val definitions = if (BuildConfig.LEGACY) listOf(production) else listOf(production, packaged)
        val manager = BaseUrlManager.builder(context).setDefaultEnvironment(production.id)
            .setEnvironments(definitions).build()
        if (BuildConfig.LEGACY) {
            val initial = manager.snapshot()
            assertEquals(0L, initial.revision)
            val draft = initial.copy(environmentId = custom.id, environments = initial.environments + custom)
            assertTrue(manager.save(draft) is SaveResult.Success)
            assertEquals(draft.copy(revision = 1), manager.snapshot())
            return
        }

        val migrated = custom.copy(id = "qa-local")
        val expected = listOf(production, migrated, packaged)
        if (InstrumentationRegistry.getArguments().getString("attempt") == "0") {
            assertEquals(UrlSnapshot(2, migrated.id, expected), manager.snapshot())
            // 旧实现会因另一个环境的必选声明冲突，连切回生产都无法保存。
            assertTrue(manager.switchEnvironment(production.id) is SaveResult.Success)
            assertTrue(manager.switchEnvironment(packaged.id) is SaveResult.Success)
            assertEquals(packaged.urls.single().url, manager.getUrl("order"))
            assertTrue(manager.switchEnvironment(migrated.id) is SaveResult.Success)
        }
        assertEquals(UrlSnapshot(5, migrated.id, expected), manager.snapshot())
        assertEquals(custom.urls.single().url, manager.getUrl("order"))
    }
}
