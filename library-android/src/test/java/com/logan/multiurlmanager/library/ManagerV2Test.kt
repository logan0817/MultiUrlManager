package com.logan.multiurlmanager.library

import com.logan.multiurlmanager.library.internal.StateStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ManagerV2Test {
    @Test fun atomicEditAndSelectionRules() = runBlocking {
        val spec = UrlConfiguration().apply {
            environment("dev", "Development") {
                service("order") { primary("https://a.test/"); required() }
            }
            environment("prod", "Live") { service("order", "https://b.test/") }
        }.definition()
        var saved = UrlSnapshot(0, "dev", spec.environments)
        val engine = BaseUrlManager(spec.environments, saved, object : StateStore {
            override fun read() = saved
            override fun write(state: UrlSnapshot) { saved = state }
        }) { it() }
        val urls = MultiUrlManager(spec) { engine }.awaitReady()
        val stale = urls.beginEdit()
        val original = urls.routingTable()
        val failed = urls.edit { switchEnvironment("prod"); select("order", "https://missing.test/") }
        assertEquals(ErrorCode.UNKNOWN_CANDIDATE, (failed as UpdateResult.Failure).error.code)
        assertSame(original, urls.routingTable())
        assertEquals(ErrorCode.REQUIRED_SERVICE_MISSING,
            (urls.removeCandidate("order", "https://a.test") as UpdateResult.Failure).error.code)
        assertThrows(UnsupportedOperationException::class.java) { (urls.activeUrls() as MutableMap).clear() }
        val result = urls.edit { switchEnvironment("prod"); addAndSelect("order", "https://c.test") }
        assertTrue((result as UpdateResult.Success).changed)
        assertEquals(1L, saved.revision)
        assertEquals("https://c.test/", urls.requireUrl(ServiceKey("order")))
        assertEquals("https://a.test/", original.targets["order"])
        assertEquals(ErrorCode.CONFLICT, (stale.commit() as UpdateResult.Failure).error.code)
        val active = urls.activeState.value
        urls.addCandidate("order", "https://d.test")
        assertSame(active, urls.activeState.value)
        assertEquals(2L, urls.routingTable().revision)
        urls.edit { createEnvironment("qa", "QA", "prod"); switchEnvironment("qa") }
        assertEquals(3, urls.candidates("order").size)
        urls.edit { switchEnvironment("dev"); deleteEnvironment("qa") }
        assertEquals(2, urls.environments().size)
    }

    @Test fun policyUsesDomainBoundaries() {
        val policy = PolicyBuilder().apply { httpsOnly(); allowSubdomainsOf("test.org") }.build()
        policy.check("https://api.test.org/")
        for (value in listOf("https://badtest.org/", "https://test.org/", "http://api.test.org/")) {
            assertThrows(IllegalArgumentException::class.java) { policy.check(value) }
        }
    }
}
