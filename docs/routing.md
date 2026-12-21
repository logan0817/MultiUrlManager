# 让 Retrofit 请求跟着环境切换

[基础接入](../README.md#快速接入) → **网络接入** → [多业务与进阶配置](advanced.md)

假设应用已经能读取 `order` 地址。现在要让同一个订单接口在保存后访问新地址。**通常只改创建 Retrofit 的地方**。没有管理页也可以通过代码切换。

## 1. 加入网络模块

网络模块可复用宿主已有的 Retrofit。示例使用项目验证过的 2.11.0。

```kotlin
dependencies {
    implementation("io.github.logan0817:multiurlmanager-okhttp:2.0.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
}
```

## 2. 一个 Service 绑定一个业务

保留接口、转换器和宿主 OkHttpClient。仅调整 Retrofit 构建，返回的 Service 可以跨环境复用。

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET

interface Orders {
    @GET("orders")
    suspend fun list(): ResponseBody
}

suspend fun orders(client: OkHttpClient): Orders {
    val urls = MultiUrlManager.get().awaitReady()
    val router = UrlRouter.create(urls, client)
    return Retrofit.Builder()
        // Retrofit 使用占位地址，真实目标在请求进入路由拦截器时确定。
        .baseUrl(router.baseUrl)
        // 整个 Service 共用 order，后面再调用 client() 会覆盖工厂。
        .callFactory(router.bind("order"))
        .build()
        .create(Orders::class.java)
}

suspend fun switchToDev(): UpdateResult =
    MultiUrlManager.get().awaitReady().switchEnvironment("dev")
```

已有相对路径 `orders` 会接到选中地址的路径后面。若旧的 `baseUrl` 带 `/api/`，请把该前缀写进每个候选地址一次。

## 3. 先离线验证，再发请求

`preview` 使用当前已提交的配置，不发请求，也不锁定后续请求的目标。

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.OkHttpClient

suspend fun previewOrder(client: OkHttpClient): String {
    val urls = MultiUrlManager.get().awaitReady()
    return UrlRouter.create(urls, client).preview("order", "orders").url.toString()
}
```

| 操作 | 按首页配置，`previewOrder(client)` 应返回 |
| --- | --- |
| 全新安装，使用 Production | `https://order.example.com/orders` |
| 在管理页选择 Development，尚未保存 | 仍为 `https://order.example.com/orders` |
| 保存后，或 `switchToDev()` 返回 `UpdateResult.Success` 后 | `https://order.dev.example.com/orders` |

预览验证的是路由计算。验证 Retrofit 绑定时，用实际服务替换示例域名，在切换前后复用同一个 Service，核对真实请求的主机和路径。

## 只有混合业务才需要 Tag

如果一个 Service 同时包含订单、登录接口，把工厂改为 `router.tagged()`，为每个方法单独传业务。先在每个环境里[添加 login 配置](advanced.md#增加第二个业务)。

```kotlin
import com.logan.multiurlmanager.okhttp.RouteKey
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Tag

interface MixedApi {
    @GET("orders") suspend fun orders(@Tag key: RouteKey): ResponseBody
    @GET("session") suspend fun login(@Tag key: RouteKey): ResponseBody
}

fun mixedApi(router: UrlRouter): MixedApi = Retrofit.Builder()
    .baseUrl(router.baseUrl)
    // 混合业务逐个请求传 RouteKey，漏传会在发送前失败。
    .callFactory(router.tagged())
    .build()
    .create(MixedApi::class.java)

suspend fun loadSession(api: MixedApi) = api.login(RouteKey("login")).use { it.string() }
```

## 原生 OkHttp

`router.request("order", "orders/42")` 会添加业务标记。用 `router.newCall(router.request("order", "orders/42").build())` 创建调用，随后按原有方式异步执行。外部链接和第三方请求继续使用原始 client。

## 保存何时生效

- 每个请求进入路由拦截器时读取一次已提交的路由表。已经选好目标的请求继续使用原环境。仅创建、仍在排队的请求可能使用新环境。
- 传入的 client 会派生出受管客户端。路由在应用拦截器首位运行。宿主签名与鉴权在它之后从 `RouteContext` 读取本次环境。账号、Cookie、缓存、重定向和 401 处理由宿主隔离。
- 缺少业务、绑定和 Tag 冲突、来源主机不符或提前附加鉴权头，都会导致请求在发送前失败。`router.observe { ... }` 在请求线程通知选址或拒绝，回调应快速返回，结束时关闭订阅。

[可编译的 Kotlin 实例](../app/src/main/java/com/logan/multiurlmanager/NetworkIntegrationExample.kt) · [Java 示例](../app/src/main/java/com/logan/multiurlmanager/RoutingJavaIntegrationExample.java) · [故障排查](../TROUBLESHOOTING.md)
