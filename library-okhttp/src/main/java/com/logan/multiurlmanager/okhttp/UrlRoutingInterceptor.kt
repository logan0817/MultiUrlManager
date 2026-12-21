package com.logan.multiurlmanager.okhttp

import com.logan.multiurlmanager.library.BaseUrlManager
import com.logan.multiurlmanager.library.UrlSnapshot
import com.logan.multiurlmanager.library.UrlResolver
import com.logan.multiurlmanager.library.RoutingTable
import okhttp3.HttpUrl
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.URI

/**
 * 注册为 application interceptor，并放在依赖目标环境的鉴权与签名之前。
 * 手动注册时，无 RouteKey 的普通请求原样通过。[UrlRouter] 的专用客户端则拒绝缺少标记的请求，
 * 防止把占位地址当成真实目标。带标记的请求按登记来源的完整路径前缀替换。
 * 每个 Call 进入拦截器时读取一次快照，排队请求会使用届时已成功提交的配置。
 *
 * 受管请求不得提前附加鉴权、Cookie、Host 或签名头；它们应由后续拦截器按
 * RouteContext 生成。自定义鉴权头、CookieJar 及 Authenticator 的环境隔离由宿主负责。
 */
class UrlRoutingInterceptor private constructor(
    private val snapshotProvider: (() -> UrlSnapshot)?,
    sourceBaseUrls: Map<String, String>,
    private val resolver: UrlResolver?,
    private val managedOrigin: HttpUrl?,
    private val event: (RouteEvent) -> Unit
) : Interceptor {
    internal constructor(snapshotProvider: () -> UrlSnapshot, sourceBaseUrls: Map<String, String>) :
        this(snapshotProvider, sourceBaseUrls, null, null, {})

    constructor(manager: BaseUrlManager, sourceBaseUrls: Map<String, String>) :
        this(null, sourceBaseUrls, manager, null, {})

    constructor(resolver: UrlResolver, sourceBaseUrls: Map<String, String>) :
        this(null, sourceBaseUrls, resolver, null, {})

    internal constructor(resolver: UrlResolver, source: HttpUrl, event: (RouteEvent) -> Unit) :
        this(null, emptyMap(), resolver, source, event)

    // 缓存严格绑定本次读取的表。并发切换时旧请求只使用局部引用。
    private class Parsed(val table: RoutingTable) {
        val targets = ConcurrentHashMap<String, HttpUrl>()
    }
    @Volatile private var parsed: Parsed? = null

    private val sources = sourceBaseUrls.map { (key, value) ->
        RouteKey(key).configKey to parseBaseUrl(value)
    }.toMap()

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val key = request.tag(RouteKey::class.java)?.configKey
        if (key == null && managedOrigin == null) return chain.proceed(request)
        val routed = try {
            route(request)
        } catch (e: IOException) {
            event(RouteEvent.Rejected(key, e.message.orEmpty()))
            throw e
        }
        val context = checkNotNull(routed.tag(RouteContext::class.java))
        event(RouteEvent.Resolved(context.configKey, context.environmentId, context.revision))
        return chain.proceed(routed)
    }

    @Throws(IOException::class)
    internal fun route(request: Request): Request {
        val key = request.tag(RouteKey::class.java)?.configKey ?: throw IOException("Missing RouteKey")
        val bound = request.tag(BoundService::class.java)
        if (bound != null && bound.key != key) throw IOException("Conflicting RouteKey")
        val source = managedOrigin ?: sources[key] ?: throw IOException("No source Base URL registered for route: $key")
        val url = request.url
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw IOException("Managed requests must not contain URL credentials")
        }
        val prefix = source.encodedPathSegments.dropLast(1)
        if (url.scheme != source.scheme || url.host != source.host || url.port != source.port ||
            url.encodedPathSegments.size <= prefix.size ||
            url.encodedPathSegments.take(prefix.size) != prefix
        ) {
            throw IOException("Request is outside the registered source Base URL for route: $key")
        }
        // 即使 host 相同也可能属于不同环境，不能根据 host 相同而信任旧凭据。
        val unsafeHeader = request.headers.names().firstOrNull { name ->
            PREBOUND_HEADERS.any { it.equals(name, ignoreCase = true) }
        }
        if (unsafeHeader != null) {
            throw IOException("Add $unsafeHeader after URL routing using RouteContext")
        }
        val table = try {
            resolver?.routingTable()
        } catch (error: Exception) {
            throw IOException("Unable to read URL routing configuration", error)
        }
        val snapshot = try {
            snapshotProvider?.invoke()
        } catch (error: Exception) {
            throw IOException("Unable to read URL routing configuration", error)
        }
        val target = try {
            if (table != null) {
                // 以表实例而非 revision 为缓存键，重载或更换数据源时相同版本号也可能对应不同地址。
                // 竞争时允许重复解析，但本次调用始终使用与局部 table 配对的缓存。
                val cache = parsed?.takeIf { it.table === table } ?: Parsed(table).also { parsed = it }
                cache.targets.getOrPut(key) { parseBaseUrl(requireNotNull(table.targets[key])) }
            } else parseBaseUrl(requireNotNull(snapshot?.effectiveUrls()?.get(key)))
        } catch (error: Exception) {
            throw IOException("No valid selected Base URL for route: $key", error)
        }
        // 两端都按已编码的路径段拼接，仅移除 Base URL 尾部空段。避免把 %2F 解码成路径分隔符。
        val segments = target.encodedPathSegments.dropLast(1) + url.encodedPathSegments.drop(prefix.size)
        val routedUrl = url.newBuilder()
            .scheme(target.scheme)
            .host(target.host)
            .port(target.port)
            .encodedPath("/" + segments.joinToString("/"))
            .build()
        val routed = request.newBuilder()
            .url(routedUrl)
            .tag(RouteContext::class.java, RouteContext(table?.environmentId ?: snapshot!!.environmentId,
                table?.revision ?: snapshot!!.revision, key, target))
            .build()
        return routed
    }

    private companion object {
        val PREBOUND_HEADERS = setOf("Authorization", "Proxy-Authorization", "Cookie", "Host", "Signature", "Signature-Input")

        fun parseBaseUrl(value: String): HttpUrl {
            val uri = URI(value)
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
                "Base URL must not contain credentials, query or fragment"
            }
            return value.toHttpUrl().also {
                require(it.encodedPath.endsWith('/')) { "Base URL must end with /" }
            }
        }
    }
}
