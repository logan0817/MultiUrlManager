package com.logan.multiurlmanager

import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.okhttp.RouteContext
import com.logan.multiurlmanager.okhttp.RouteKey
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Tag
import java.io.Closeable
import java.net.URI

/**
 * 无额外网络依赖的接入样例。使用方用 ApiService 的位置创建自己的 Retrofit Service。
 * 在途请求继续使用旧实例；token、cookie 和业务缓存由宿主按环境自行处理。
 */
class NetworkIntegrationExample(private val manager: MultiUrlManager) : Closeable {
    data class ApiService(val baseUrl: URI) {
        fun endpoint(relativePath: String): URI {
            val relative = URI(relativePath)
            require(!relative.isAbsolute && relative.rawAuthority == null && !relativePath.startsWith('/'))
            return baseUrl.resolve(relative)
        }
    }

    @Volatile
    private var services = manager.activeUrls().mapValues { ApiService(URI(it.value)) }
    private val subscription = manager.subscribe { state ->
        val previous = services
        services = state.urls.mapValues { (key, value) ->
            previous[key]?.takeIf { it.baseUrl.toString() == value } ?: ApiService(URI(value))
        }
    }

    fun service(key: String): ApiService? = services[key]
    override fun close() = subscription.close()
}

/**
 * 可选 OkHttp 模块的真实 Retrofit 接入；构造时不发送请求。
 * 宿主按 RouteContext.environmentId 查询凭据；CookieJar、401 刷新和业务缓存仍由宿主管理。
 */
class RoutingNetworkExample(
    manager: MultiUrlManager,
    tokenFor: (RouteContext) -> String?
) : Closeable {
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val context = checkNotNull(chain.request().tag(RouteContext::class.java))
            val request = chain.request().newBuilder()
            tokenFor(context)?.let { request.header("Authorization", "Bearer $it") }
            chain.proceed(request.build())
        }
        .build()
    private val router = UrlRouter.create(manager, client)
    private val orders = Retrofit.Builder().baseUrl(router.baseUrl)
        .callFactory(router.bind("order")).build().create(Orders::class.java)
    private val mixed = Retrofit.Builder().baseUrl(router.baseUrl)
        .callFactory(router.tagged()).build().create(Mixed::class.java)

    fun order(id: String) = orders.order(id)
    fun login() = mixed.login(RouteKey("login"))
    fun nativeOrder() = router.newCall(router.request("order", "orders").build())

    override fun close() {
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    interface Orders {
        @GET("orders/{id}")
        fun order(@Path("id") id: String): Call<ResponseBody>
    }

    interface Mixed {
        @GET("orders")
        fun orders(@Tag route: RouteKey): Call<ResponseBody>

        @GET("session")
        fun login(@Tag route: RouteKey): Call<ResponseBody>
    }
}
