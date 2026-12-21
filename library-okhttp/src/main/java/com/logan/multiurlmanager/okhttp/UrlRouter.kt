package com.logan.multiurlmanager.okhttp

import com.logan.multiurlmanager.library.ServiceKey
import com.logan.multiurlmanager.library.Subscription
import com.logan.multiurlmanager.library.UrlResolver
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

// 保留 Service 绑定值和调用方的显式 RouteKey，拦截器才有机会拒绝冲突，避免静默覆盖。
internal class BoundService(val key: String)

/** 表示进入 HTTP 发送阶段之前的路由决策。Resolved 不代表服务器收到请求或返回成功。 */
sealed class RouteEvent {
    class Resolved(val key: String, val environmentId: String, val revision: Long) : RouteEvent()
    class Rejected(val key: String?, val reason: String) : RouteEvent()
}

data class RoutePreview(val context: RouteContext, val url: HttpUrl)

/** 受管工厂只接受框架来源。普通第三方请求请交给原始 client。 */
class UrlRouter private constructor(resolver: UrlResolver, client: OkHttpClient) : Call.Factory {
    /** 提供给 Retrofit 的占位地址，应搭配 [bind] 或 [tagged]。实际主机在请求执行时解析。 */
    val baseUrl = "https://multiurl.invalid/".toHttpUrl()
    private val observers = CopyOnWriteArraySet<Observer>()
    private val interceptor = UrlRoutingInterceptor(resolver, baseUrl) { event ->
        observers.forEach { observer ->
            try { observer.onEvent(event) } catch (_: Exception) { /* 诊断失败不能改变本次请求 */ }
        }
    }
    private val managed = client.newBuilder().apply {
        require((interceptors() + networkInterceptors()).none { it is UrlRoutingInterceptor }) { "Routing already installed" }
        // 只调整派生客户端。后续鉴权和签名必须读到改写后的 URL 与同一请求的 RouteContext。
        interceptors().add(0, interceptor)
    }.build()

    fun interface Observer { fun onEvent(event: RouteEvent) }

    /** 同步接收请求线程的选址结果或拒绝原因，不代表 HTTP 响应。避免阻塞，结束时关闭订阅。 */
    fun observe(observer: Observer): Subscription {
        observers += observer
        return Subscription { observers -= observer }
    }

    fun bind(key: ServiceKey) = bind(key.value)
    /**
     * 为整个 Retrofit Service 绑定业务。仅标记请求，排队期间的切换仍会影响最终选址。
     * 使用此工厂后再调用 Retrofit.Builder.client 会覆盖绑定。
     */
    fun bind(key: String): Call.Factory {
        val route = RouteKey(key)
        return Call.Factory { incoming ->
            val request = incoming.newBuilder().tag(BoundService::class.java, BoundService(key))
            if (incoming.tag(RouteKey::class.java) == null) request.tag(RouteKey::class.java, route)
            newCall(request.build())
        }
    }

    /** 用于混合业务的 Service。每个请求都需要通过 Retrofit 的 Tag 传入 [RouteKey]。 */
    fun tagged(): Call.Factory = this
    override fun newCall(request: Request): Call = managed.newCall(request)

    /** 构造原生 OkHttp 受管请求，路径应为相对路径。构建后交给同一路由器的 [newCall]。 */
    fun request(service: String, relativePath: String): Request.Builder {
        require(!relativePath.startsWith('/') && !relativePath.contains('\\') &&
            !Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(relativePath)) { "Expected a relative path" }
        val url = requireNotNull(baseUrl.resolve(relativePath))
        require(url.scheme == baseUrl.scheme && url.host == baseUrl.host && url.port == baseUrl.port)
        return Request.Builder().url(url).tag(RouteKey::class.java, RouteKey(service))
    }

    /** 按当前已提交地址计算目标，不联网、不发送事件，也不锁定后续请求的环境。 */
    @Throws(IOException::class)
    fun preview(service: String, relativePath: String): RoutePreview {
        val routed = interceptor.route(request(service, relativePath).build())
        return RoutePreview(checkNotNull(routed.tag(RouteContext::class.java)), routed.url)
    }

    companion object {
        /** 从宿主客户端派生受管客户端并把路由放在首位，原客户端仍可用于第三方请求。 */
        @JvmStatic fun create(resolver: UrlResolver, client: OkHttpClient) = UrlRouter(resolver, client)
    }
}
