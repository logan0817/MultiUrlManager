package com.logan.multiurlmanager.library

import java.util.Collections
import java.net.URI
import java.util.Locale

/** 跨环境的稳定业务标识，与配置文件中的 configKey 一致。显示名称可变，不参与寻址。 */
data class ServiceKey(val value: String) {
    init { require(value.isNotBlank() && value == value.trim()) }
}

data class Endpoint(val url: String, val remark: String?, val createdAt: Long)

// 先复制再包装，切断源集合的别名。只声明 Kotlin List/Map 仍允许 Java 调用方修改内容。
internal fun <T> Collection<T>.frozen(): List<T> = Collections.unmodifiableList(ArrayList(this))
internal fun <K, V> Map<K, V>.frozen(): Map<K, V> = Collections.unmodifiableMap(LinkedHashMap(this))

class ServiceGroup internal constructor(
    val key: String,
    val required: Boolean,
    val selectedUrl: String?,
    val candidates: List<Endpoint>
)

class Environment internal constructor(val id: String, val name: String, val services: Map<String, ServiceGroup>)

class ActiveState internal constructor(val environmentId: String, val urls: Map<String, String>)

/** 路由只读取这份表，版本号和目标必须来自同一次提交。 */
class RoutingTable(val environmentId: String, val revision: Long, targets: Map<String, String>) {
    val targets = targets.frozen()
}

/**
 * 网络层的同步读取接口。实现应返回完整、不可变的已提交路由表，避免在请求线程执行磁盘 IO。
 * 路由未变时可复用表实例，供拦截器复用已经解析的地址。
 */
interface UrlResolver {
    fun routingTable(): RoutingTable
}

/** 一次已提交或草稿配置的只读视图。需要环境、地址和版本一致时从同一快照读取。 */
class ConfigurationSnapshot internal constructor(source: UrlSnapshot) {
    val revision = source.revision
    val activeEnvironmentId = source.environmentId
    val environments = source.environments.map { env ->
        val grouped = env.urls.groupBy { it.configKey }
        // 删除最后一个候选后仍保留必选组，管理页才能定位缺失项并允许补录。
        val services = (grouped.keys + env.requiredKeys).associateWith { key ->
            val items = grouped[key].orEmpty()
            ServiceGroup(key, key in env.requiredKeys, items.singleOrNull { it.select }?.url,
                items.map { Endpoint(it.url, it.remark, it.time) }.frozen())
        }
        Environment(env.id, env.name, services.frozen())
    }.frozen()
    val current = environments.single { it.id == activeEnvironmentId }
    val routing = RoutingTable(activeEnvironmentId, revision, source.effectiveUrls())
}

enum class ErrorCode {
    NOT_READY, INVALID_CONFIGURATION, UNKNOWN_ENVIRONMENT, UNKNOWN_SERVICE, UNKNOWN_CANDIDATE,
    INVALID_URL, REQUIRED_SERVICE_MISSING, READ_ONLY, CONFLICT, STORAGE_FAILURE, STORAGE_UNCERTAIN
}

data class UrlError(val code: ErrorCode, val message: String, val environmentId: String? = null, val key: String? = null)
class UrlException(val error: UrlError) : IllegalStateException(error.message)

sealed class Initialization {
    object Initializing : Initialization()
    object Ready : Initialization()
    class Failed(val error: UrlError) : Initialization()
}

/** Success.changed 为 false 表示本次没有实际变化。Failure 中的错误码用于决定如何恢复。 */
sealed class UpdateResult {
    class Success internal constructor(val snapshot: ConfigurationSnapshot, val changed: Boolean, val changes: List<Change>) : UpdateResult()
    class Failure(val error: UrlError) : UpdateResult()
}

/**
 * 展示一项编辑差异。环境切换的 before/after 是环境 ID，选址变化使用地址，
 * 备注变化使用备注文本并通过 url 标识候选。环境级操作没有 service。
 */
data class Change(val environmentId: String, val service: String?, val kind: Kind, val before: String?, val after: String?, val url: String? = null) {
    enum class Kind { SWITCH, ENVIRONMENT, SELECTION, ADDED, REMOVED, REMARK }
}

data class DiagnosticReport(
    val initialization: Initialization, val environmentId: String?, val revision: Long?,
    val readOnly: Boolean, val storageUncertain: Boolean, val missing: List<String>
)

internal data class UrlPolicy(val secure: Boolean = false, val hosts: Set<String> = emptySet(), val suffixes: Set<String> = emptySet()) {
    fun check(url: String) {
        if (!secure && hosts.isEmpty() && suffixes.isEmpty()) return
        val uri = URI(url)
        val host = uri.host.lowercase(Locale.ROOT)
        require(!secure || uri.scheme == "https") { "HTTPS required" }
        require(hosts.isEmpty() && suffixes.isEmpty() || host in hosts || suffixes.any { host.endsWith(".$it") }) {
            "Host rejected by URL policy"
        }
    }

    fun validate(environments: List<UrlEnvironment>) = environments.forEach { env ->
        env.urls.forEachIndexed { index, item ->
            try { check(item.url) } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("${env.id}.urls[$index] (${item.configKey}): ${e.message}")
            }
        }
    }
}
