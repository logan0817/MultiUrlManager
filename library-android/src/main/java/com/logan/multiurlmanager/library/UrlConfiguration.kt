package com.logan.multiurlmanager.library

import com.logan.multiurlmanager.library.bean.BaseUrl
import java.util.Locale

@DslMarker
annotation class UrlDsl

@UrlDsl
class PolicyBuilder {
    private var secure = false
    private val hosts = mutableSetOf<String>()
    private val suffixes = mutableSetOf<String>()
    fun httpsOnly() { secure = true }
    fun allowHost(host: String) { hosts += name(host) }
    /** 仅匹配带点边界的子域。若还允许根域，请同时调用 [allowHost]。 */
    fun allowSubdomainsOf(host: String) { suffixes += name(host) }
    private fun name(value: String) = value.lowercase(Locale.ROOT).also {
        require(it.isNotBlank() && !it.startsWith('.') && !it.endsWith('.') && '*' !in it)
    }
    internal fun build() = UrlPolicy(secure, hosts.toSet(), suffixes.toSet())
}

@UrlDsl
class ServiceBuilder internal constructor(private val key: String) {
    internal val items = mutableListOf<BaseUrl>()
    internal var required = false
    /** 声明该环境中业务的默认选中项。每个业务最多一项，已有设备选择按合并规则保留。 */
    @JvmOverloads fun primary(url: String, remark: String? = null) { items += BaseUrl(key, url, true, remark) }
    /** 声明可手动选择的备用地址，网络错误不会触发自动切换。 */
    @JvmOverloads fun candidate(url: String, remark: String? = null) { items += BaseUrl(key, url, false, remark) }
    /** 该业务必须有选中地址，才能将所属环境保存为当前环境。 */
    fun required() { required = true }
}

@UrlDsl
class EnvironmentBuilder internal constructor(private val id: String, private val name: String) {
    private val services = linkedMapOf<String, ServiceBuilder>()
    fun service(key: String, url: String) = service(key) { primary(url) }
    fun service(key: String, block: ServiceBuilder.() -> Unit) {
        require(ServiceKey(key).value !in services) { "Duplicate service: $key" }
        services[key] = ServiceBuilder(key).apply(block)
    }
    internal fun build() = build(false)

    // 生产模式按声明收集必选键。空 service 也必须保留，才能在加载时发现缺失的主地址。
    internal fun build(requireAll: Boolean) = UrlEnvironment(id, name, services.values.flatMap { it.items },
        if (requireAll) services.keys.toSet() else services.filterValues { it.required }.keys.toSet())
}

internal data class Definition(
    val default: String?, val fixed: String?, val names: Map<String, String>,
    val environments: List<UrlEnvironment>, val policy: UrlPolicy, val fixedTargets: Map<String, String>?,
    val strictProduction: Boolean
)

@UrlDsl
class UrlConfiguration {
    /**
     * 纯代码声明生产地址。每个 service 都是必选业务，无需重复填写 requiredKeys。
     * 这里只定义数据，是否允许切换由安装入口决定。开发环境请用 environment 单独声明。
     */
    fun production(block: EnvironmentBuilder.() -> Unit) = apply {
        val env = EnvironmentBuilder("production", "Production").apply(block).build(requireAll = true)
        environments += env
        if (default == null) default = env.id
    }

    private var default: String? = null
    private var fixed: String? = null
    private var fixedTargets: Map<String, String>? = null
    private var policy = UrlPolicy()
    private val names = linkedMapOf<String, String>()
    private val environments = mutableListOf<UrlEnvironment>()
    /** 指定首次使用的环境。已有设备选择优先，运行时切换请用 [MultiUrlManager.switchEnvironment]。 */
    fun defaultEnvironment(id: String) = apply { default = id }
    /** 锁定到指定的打包环境，跳过普通模式的设备配置读写。宿主仍需自行排除非生产资源。 */
    fun fixedEnvironment(id: String) = apply { fixed = id }

    /**
     * 严格固定模式。仅允许一个环境，每个业务必须恰有一条已选中的 HTTPS 地址，且全部为必选业务。
     * [expectedUrls] 是由宿主独立确认的完整业务映射，使用规范化的地址（包括路径和末尾斜线）。
     * JSON 的 defaultEnvironment 必须等于 [id]。校验在发布实例前完成，失败不会回退到设备配置。
     * 只需要只读访问某个环境、仍允许多个候选时使用单参数重载。
     */
    fun fixedEnvironment(id: String, expectedUrls: Map<String, String>) = apply {
        fixed = id
        fixedTargets = expectedUrls.toMap()
    }
    fun business(key: String, name: String) = apply { names[ServiceKey(key).value] = name }
    /** 添加内置环境。显式声明环境后使用代码中的整套定义，需同时声明所需的全部环境。 */
    fun environment(id: String, name: String, block: EnvironmentBuilder.() -> Unit) = apply {
        environments += EnvironmentBuilder(id, name).apply(block).build()
    }
    fun environment(value: UrlEnvironment) = apply { environments += value }
    /** 限制允许的协议和主机。启用更严格的策略前应先核对历史设备地址。 */
    fun urlPolicy(block: PolicyBuilder.() -> Unit) = apply { policy = PolicyBuilder().apply(block).build() }
    // 安装时捕获独立定义。BaseUrl 默认时间来自当前时钟，需忽略它才能识别等价的重复安装。
    internal fun definition() = Definition(default, fixed, names.toMap(), environments.map { env ->
        env.copy(urls = env.urls.map { it.copy(time = 0) }, requiredKeys = env.requiredKeys.toSet())
    }, policy, fixedTargets, false)
}

/** 只验证已经过 UrlRules 规范化的定义，不对地址做模糊匹配，也不把业务地址写入异常。 */
internal fun validateFixedTargets(
    id: String,
    declaredDefault: String?,
    definitions: List<UrlEnvironment>,
    expected: Map<String, String>?
) {
    require(id == declaredDefault && definitions.singleOrNull()?.id == id) {
        "Expected a single fixed environment matching the declared default"
    }
    val environment = definitions.single()
    // requiredKeys 是打包时声明的业务集合。额外提供审核表时再逐项比对完整地址。
    // 单独比较数量，防止 associate 折叠同一业务的多个候选。
    val targets = environment.urls.associate { it.configKey to it.url }
    require(targets.isNotEmpty() && environment.requiredKeys == targets.keys &&
        environment.urls.size == targets.size && environment.urls.all { it.select && it.url.startsWith("https://") } &&
        (expected == null || targets == expected)) {
        "Fixed environment must contain exactly the approved HTTPS endpoints"
    }
}
