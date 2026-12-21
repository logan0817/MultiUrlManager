package com.logan.multiurlmanager.okhttp

import com.logan.multiurlmanager.library.RoutingTable
import com.logan.multiurlmanager.library.UrlResolver
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Tag
import java.io.IOException

class RouterTest {
    interface Api {
        @GET("orders/%2F?x=a%20b") fun orders(): Call<ResponseBody>
        @GET("session") fun login(@Tag key: RouteKey): Call<ResponseBody>
    }

    @Test fun bindingFollowsExecutionTimeAndRejectsUnmanagedOrigins() {
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.start()
                second.start()
                var table = RoutingTable("dev", 1, mapOf("order" to first.url("/api/").toString()))
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val context = requireNotNull(chain.request().tag(RouteContext::class.java))
                    chain.proceed(chain.request().newBuilder().header("X-Env", context.environmentId).build())
                }.build()
                val router = UrlRouter.create(object : UrlResolver {
                    override fun routingTable() = table
                }, client)
                val events = mutableListOf<RouteEvent>()
                val sub = router.observe { events.add(it) }
                val builder = Retrofit.Builder().baseUrl(router.baseUrl)
                val api = builder.callFactory(router.bind("order")).build().create(Api::class.java)
                val mixed = builder.callFactory(router.tagged()).build().create(Api::class.java)
                val later = api.orders()
                later.request()
                first.enqueue(MockResponse().setBody("A"))
                api.orders().execute().body()!!.use { assertEquals("A", it.string()) }
                assertEquals("/api/orders/%2F?x=a%20b", first.takeRequest().path)
                table = RoutingTable("test", 2, mapOf("order" to second.url("/v2/").toString(),
                    "login" to first.url("/").toString()))
                second.enqueue(MockResponse().setBody("B"))
                later.execute().body()!!.close()
                assertEquals("test", second.takeRequest().getHeader("X-Env"))
                assertEquals(second.url("/v2/orders"), router.preview("order", "orders").url)
                first.enqueue(MockResponse().setBody("C"))
                mixed.login(RouteKey("login")).execute().body()!!.close()
                assertEquals("/session", first.takeRequest().path)
                assertThrows(IOException::class.java) { api.login(RouteKey("login")).execute() }
                assertThrows(IOException::class.java) { mixed.orders().execute() }
                assertThrows(IOException::class.java) {
                    router.newCall(router.request("order", "test").url(first.url("/other")).build()).execute()
                }
                assertEquals(3, events.filterIsInstance<RouteEvent.Rejected>().size)
                assertEquals(3, events.filterIsInstance<RouteEvent.Resolved>().size)
                assertEquals(2, first.requestCount)
                assertEquals(1, second.requestCount)
                sub.close()
                client.connectionPool.evictAll()
            }
        }
    }
}
