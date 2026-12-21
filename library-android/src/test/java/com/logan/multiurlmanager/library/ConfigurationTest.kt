package com.logan.multiurlmanager.library

import com.logan.multiurlmanager.library.utils.BaseUrlConfigLoader
import org.junit.Assert.*
import org.junit.Test

class ConfigurationTest {
    private val environment = """{"id":"production","name":"生产","urls":[{"configKey":"order","url":"https://order.example.com/","select":true}]}"""

    private fun example(name: String): BaseUrlConfigLoader.Configuration {
        val root = java.io.File(requireNotNull(System.getProperty("multiurlmanager.projectRoot")))
        val text = root.resolve(name).readText()
        val source = requireNotNull(Regex("""(?ms)^```json\s*\n(.*?)^```\s*$""").find(text)) { name }.groupValues[1]
        return BaseUrlConfigLoader.parseConfiguration(source)
    }

    @Test fun releaseExamplesMatchIndependentApprovedTargets() {
        val root = java.io.File(requireNotNull(System.getProperty("multiurlmanager.projectRoot")))
        val order = mapOf("order" to "https://order.example.com/")
        for (name in listOf("README.md", "README_EN.md")) {
            val blocks = Regex("""(?ms)^```json\s*\n(.*?)^```\s*$""").findAll(root.resolve(name).readText()).toList()
            assertEquals(name, 2, blocks.size)
            val release = BaseUrlConfigLoader.parseConfiguration(blocks.last().groupValues[1])
            validateFixedTargets("production", release.defaultEnvironment, release.environments, order)
        }
        val demo = BaseUrlConfigLoader.parseConfiguration(root.resolve("app/src/release/assets/base_urls_config.json").readText())
        validateFixedTargets("production", demo.defaultEnvironment, demo.environments,
            order + ("login" to "https://login.example.com/"))
    }

    @Test fun strictProductionRejectsIncorrectOrIncompleteDefinitions() {
        val approved = mapOf("order" to "https://order.example.com/")
        val prod = example("README.md").environments.single { it.id == "production" }.copy(requiredKeys = approved.keys)
        val url = prod.urls.single()
        fun rejected(envs: List<UrlEnvironment>, id: String? = "production", targets: Map<String, String> = approved) {
            assertThrows(IllegalArgumentException::class.java) {
                validateFixedTargets("production", id, envs, targets)
            }
        }
        rejected(emptyList())
        rejected(listOf(prod), null)
        rejected(listOf(prod), "dev")
        rejected(listOf(prod.copy(id = "dev")))
        rejected(listOf(prod, prod.copy(id = "dev")))
        rejected(listOf(prod.copy(requiredKeys = emptySet())))
        rejected(listOf(prod.copy(urls = emptyList(), requiredKeys = emptySet())), targets = emptyMap())
        rejected(listOf(prod.copy(urls = listOf(url.copy(select = false)))))
        rejected(listOf(prod.copy(urls = listOf(url, url.copy(url = "https://backup.example.com/", select = false)))))
        for (wrong in listOf("https://dev.example.com/", "https://order.example.com/api/", "https://order.example.com:8443/")) {
            rejected(listOf(prod.copy(urls = listOf(url.copy(url = wrong)))))
        }
        val http = "http://order.example.com/"
        rejected(listOf(prod.copy(urls = listOf(url.copy(url = http)))), targets = mapOf("order" to http))
    }

    @Test fun quickStartLoadsTheDocumentedOrderAddresses() {
        val config = example("README.md")
        assertEquals(config, example("README_EN.md"))
        assertEquals("production", config.defaultEnvironment)
        assertEquals(mapOf(
            "production" to "https://order.example.com/",
            "dev" to "https://order.dev.example.com/"
        ), config.environments.associate { env ->
            env.id to env.urls.single { it.configKey == "order" && it.select }.url
        })
    }

    @Test fun readmeExamplesUseTheActualConfigurationParser() {
        val examples = listOf("docs/stable-1.3.1.md", "docs/stable-1.3.1-en.md").map(::example)
        assertEquals(examples[0], examples[1])
        val advanced = example("docs/advanced.md")
        assertEquals(examples[0].environments.map { it.id }, advanced.environments.map { it.id })
        advanced.environments.forEach { env ->
            assertEquals(setOf("order", "login"), env.requiredKeys)
            assertEquals(env.requiredKeys, env.urls.filter { it.select }.map { it.configKey }.toSet())
        }
        assertTrue(advanced.environments.single { it.id == "dev" }.urls.any {
            it.configKey == "order" && !it.select && it.url == "https://order-backup.dev.example.com/"
        })
        assertEquals("production", advanced.defaultEnvironment)
        assertEquals("production", examples[0].defaultEnvironment)
        assertEquals(setOf("production", "dev"), examples[0].environments.map { it.id }.toSet())
        examples[0].environments.forEach { environment ->
            assertEquals(setOf("order", "login"), environment.requiredKeys)
            assertEquals(2, environment.urls.count { it.select })
        }
    }

    @Test fun jsonDeclaresDefaultWithoutCodeSelectingAnEnvironment() {
        val config = BaseUrlConfigLoader.parseConfiguration("""{"schemaVersion":1,"defaultEnvironment":"production","environments":[$environment]}""")
        assertEquals("production", config.defaultEnvironment)
        assertEquals("https://order.example.com/", config.environments.single().urls.single().url)
    }

    @Test fun unknownOrInvalidDefaultIsRejected() {
        for (value in listOf("\"missing\"", "\"\"", "null", "1", "true")) {
            assertThrows(Exception::class.java) {
                BaseUrlConfigLoader.parseConfiguration("""{"schemaVersion":1,"defaultEnvironment":$value,"environments":[$environment]}""")
            }
        }
    }

    @Test fun malformedSchemaVersionIsNeverCoercedToVersionOne() {
        for (version in listOf("1.5", "\"1\"", "true", "null", "2")) {
            val source = """{"schemaVersion":$version,"environments":[$environment]}"""
            assertThrows(IllegalArgumentException::class.java) {
                BaseUrlConfigLoader.parseConfiguration(source)
            }
            val state = """{"schemaVersion":$version,"revision":0,"environmentId":"production","environments":[$environment]}"""
            assertThrows(IllegalArgumentException::class.java) {
                com.logan.multiurlmanager.library.internal.StateCodec.decode(state)
            }
        }
    }

    @Test fun legacyFixedArraysAndExistingModernFilesRemainSupported() {
        val legacy = BaseUrlConfigLoader.parseConfiguration("""{"debug_defaults":[],"release_defaults":[{"configKey":"order","url":"https://order.example.com/","select":true}]}""")
        assertNull(legacy.defaultEnvironment)
        assertEquals(listOf("debug_defaults", "release_defaults"), legacy.environments.map { it.id })
        assertNull(BaseUrlConfigLoader.parseConfiguration("""{"schemaVersion":1,"environments":[$environment]}""").defaultEnvironment)
    }

    @Test fun businessNamesAreOptionalAndDoNotChangeQueryKeys() {
        val config = BaseUrlConfigLoader.parseConfiguration(
            """{"schemaVersion":1,"businessNames":{"order":"订单服务"},"environments":[$environment]}"""
        )
        assertEquals(mapOf("order" to "订单服务"), config.businessNames)
        assertEquals("order", config.environments.single().urls.single().configKey)
        assertTrue(BaseUrlConfigLoader.parseConfiguration(
            """{"schemaVersion":1,"environments":[$environment]}"""
        ).businessNames.isEmpty())
    }

    @Test fun invalidOrUnknownBusinessNamesAreRejected() {
        for (names in listOf("null", "[]", "1", "{\"order\":1}", "{\"order\":\" \"}", "{\"missing\":\"未知\"}")) {
            assertThrows(Exception::class.java) {
                BaseUrlConfigLoader.parseConfiguration(
                    """{"schemaVersion":1,"businessNames":$names,"environments":[$environment]}"""
                )
            }
        }
    }
}
