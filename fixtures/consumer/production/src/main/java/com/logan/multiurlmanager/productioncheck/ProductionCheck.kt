package com.logan.multiurlmanager.productioncheck

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.logan.multiurlmanager.library.ErrorCode
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult
import com.logan.multiurlmanager.library.UrlException
import com.logan.multiurlmanager.okhttp.UrlRouter
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import java.io.File
import java.io.IOException

/** 每次运行都启动独立进程，验证发布 AAR 经过 R8 优化后的真实安装路径。 */
class ProductionCheck : Instrumentation() {
    interface Orders {
        @GET("orders/42")
        fun order(): Call<ResponseBody>
    }

    private lateinit var stage: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        stage = arguments?.getString("stage").orEmpty()
        start()
    }

    override fun onStart() {
        val result = runCatching { runBlocking { verifyInstallation() } }
        val report = Bundle().apply {
            putString("verification", result.exceptionOrNull()?.stackTraceToString() ?: stage)
        }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
    }

    private suspend fun verifyInstallation() {
        val app = targetContext
        val invalid = app.packageName.endsWith(".invalid")
        val file = File(app.filesDir, "multiurlmanager-state.json")
        val sentinel = "ignored debug state"
        // 首次运行必须没有设备配置。重启时验证上一进程写入的损坏文件完整保留。
        fun checkStorage() {
            when (stage) {
                "fresh" -> check(!file.exists())
                "restart" -> check(file.readText() == sentinel)
                else -> error("Missing stage")
            }
        }
        checkStorage()
        val urls = MultiUrlManager.install(app)
        val seen = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            // 路由、Retrofit 解析和请求执行均走真实实现，在联网前记录最终地址并就地响应。
            seen.add(chain.request().url.toString())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("ok".toResponseBody()).build()
        }.build()
        val router = UrlRouter.create(urls, client)
        val orders = Retrofit.Builder().baseUrl(router.baseUrl).callFactory(router.bind("order"))
            .build().create(Orders::class.java)
        val startup = runCatching { urls.awaitReady() }
        if (invalid) {
            check((startup.exceptionOrNull() as UrlException).error.code == ErrorCode.INVALID_CONFIGURATION)
            check(runCatching { orders.order().execute() }.exceptionOrNull() is IOException)
            check(runCatching { router.newCall(router.request("login", "session").build()).execute() }
                .exceptionOrNull() is IOException)
            check(seen.isEmpty())
        } else {
            startup.getOrThrow()
            check(urls.isReadOnly && urls.currentEnvironment.id == "production")
            check(urls.activeUrls() == mapOf("order" to "https://order.example.com/", "login" to "https://login.example.com/"))
            check((urls.switchEnvironment("dev") as UpdateResult.Failure).error.code == ErrorCode.READ_ONLY)
            check((urls.addAndSelect("order", "https://alternate.example.com/") as UpdateResult.Failure)
                .error.code == ErrorCode.READ_ONLY)
            check(orders.order().execute().body()?.use { it.string() } == "ok")
            router.newCall(router.request("login", "session").build()).execute().use { check(it.isSuccessful) }
            check(seen == listOf("https://order.example.com/orders/42", "https://login.example.com/session"))
        }
        checkStorage()
        if (stage == "fresh") file.writeText(sentinel)
    }
}
