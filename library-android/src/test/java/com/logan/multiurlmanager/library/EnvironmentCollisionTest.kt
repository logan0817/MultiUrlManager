package com.logan.multiurlmanager.library

import com.logan.multiurlmanager.library.bean.BaseUrl
import com.logan.multiurlmanager.library.internal.DefaultMerger
import org.junit.Assert.*
import org.junit.Test

class EnvironmentCollisionTest {
    private val prod = UrlEnvironment("prod", "生产", listOf(BaseUrl("order", "https://prod.test/", true)))
    private val local = UrlEnvironment("qa", "本地联调", listOf(BaseUrl("order", "https://local.test/", true, "自选", 9)))
    private val packaged = prod.copy(id = "qa", name = "测试", requiredKeys = setOf("order"))

    @Test fun activeCustomKeepsSelectionAndSkipsReservedIds() {
        val reserved = local.copy(id = "qa-local")
        val state = UrlSnapshot(7, "qa", listOf(prod, local, reserved))
        val defaults = listOf(prod, packaged, prod.copy(id = "qa-local-1"))
        val result = DefaultMerger.merge(state, listOf(prod), defaults)
        assertEquals(8L, result.revision)
        assertEquals("qa-local-2", result.environmentId)
        assertEquals(local.copy(id = result.environmentId), result.environments.single { it.id == result.environmentId })
        assertEquals(listOf(prod, local.copy(id = "qa-local-2"), reserved, packaged, defaults.last()), result.environments)
        assertSame(result, DefaultMerger.merge(result, defaults, defaults))
    }

    @Test fun sameRequirementsDoNotTurnInactiveCustomIntoBuiltIn() {
        val state = UrlSnapshot(3, "prod", listOf(prod, local))
        val next = packaged.copy(requiredKeys = emptySet())
        val result = DefaultMerger.merge(state, listOf(prod), listOf(prod, next))
        assertEquals("prod", result.environmentId)
        assertEquals(listOf(prod, local.copy(id = "qa-local"), next), result.environments)
    }

    @Test fun inconsistentStoredBaselineIsRepairedWithoutLosingLocalData() {
        // 早期实现可能已写入新基线，但本地同名环境仍持有另一套必选声明。
        val state = UrlSnapshot(4, "qa", listOf(prod, local))
        val defaults = listOf(prod, packaged)
        val result = DefaultMerger.merge(state, defaults, defaults)
        assertEquals(UrlSnapshot(5, "qa-local", listOf(prod, local.copy(id = "qa-local"), packaged)), result)
        assertSame(result, DefaultMerger.merge(result, defaults, defaults))
    }

    @Test fun genuineBuiltInUpgradeAndLegacyWithoutBaselineKeepIds() {
        val state = UrlSnapshot(4, "qa", listOf(prod, local))
        assertSame(state, DefaultMerger.merge(state, emptyList(), listOf(prod, local)))
        val updated = DefaultMerger.merge(state, listOf(prod, local), listOf(prod, packaged))
        assertEquals(UrlSnapshot(5, "qa", listOf(prod, packaged)), updated)
    }
}
