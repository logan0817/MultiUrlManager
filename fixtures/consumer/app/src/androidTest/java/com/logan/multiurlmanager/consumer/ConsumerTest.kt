package com.logan.multiurlmanager.consumer

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConsumerTest {
    @Test fun minifiedPublishedAarPersistsAndLoads() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, ConsumerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ConsumerActivity
        try {
            assertEquals("https://consumer.example.com/", activity.roundTrip())
            assertTrue("未提供宿主asset时保留AAR兼容空配置", activity.emptyBundledConfiguration())
            assertTrue("混淆后的导入导出必须保留快照且预览不落盘", activity.configurationExchange())
            assertTrue("混淆后的路由必须替换来源前缀并携带当前快照上下文", activity.routeIntegration())
            assertTrue("2.0 核心与网络 API 必须可在 R8 下消费", activity.newApi())
            val editor = instrumentation.startActivitySync(Intent().setClassName(
                instrumentation.targetContext.packageName,
                "com.logan.multiurlmanager.library.BaseUrlManagerActivity"
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try { assertNotNull(editor) }
            finally { instrumentation.runOnMainSync { editor.finish() } }
        }
        finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
