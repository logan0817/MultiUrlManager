# MultiUrlManager

[English](README_EN.md) · [文档目录](docs/README.md) · [更新记录](CHANGELOG.md)

按环境或业务切换 Android 应用的 API 地址，重启后保留选择。核心库负责配置和持久化，管理页与 OkHttp 路由按需接入。

**[2.0.0](https://central.sonatype.com/artifact/io.github.logan0817/multiurlmanager/2.0.0) 已发布到 Maven Central。** 从旧版升级请看 [1.x 迁移指南](docs/migration-2.0.md)，仍在使用 1.3.1 的项目可查阅[旧版接入文档](docs/stable-1.3.1.md#快速接入)。

[体验 Demo](#demo) · [快速接入](#快速接入) · [正式包](#正式包固定生产环境) · [常用 API](#常用-api) · [管理页](#调试管理页) · [Retrofit](#retrofit-接入)

## 快速接入

### 1. 添加核心依赖

最低 API 24。依赖仓库使用 `mavenCentral()`，三个模块保持同一版本。

```kotlin
dependencies {
    implementation("io.github.logan0817:multiurlmanager:2.0.0")

    // 可选。管理页只进入 Debug，自动路由需要网络模块。
    debugImplementation("io.github.logan0817:multiurlmanager-ui:2.0.0")
    implementation("io.github.logan0817:multiurlmanager-okhttp:2.0.0")
}
```

### 2. 放入配置文件

把开发地址放在 `app/src/debug/assets/base_urls_config.json`。`configKey` 标识业务，切换环境时保持不变。`defaultEnvironment` 决定首次启动的环境，之后优先使用设备上次保存的选择。

```json
{
  "schemaVersion": 1,
  "defaultEnvironment": "production",
  "environments": [
    {
      "id": "production",
      "name": "Production",
      "urls": [
        {"configKey": "order", "url": "https://order.example.com/", "select": true}
      ]
    },
    {
      "id": "dev",
      "name": "Development",
      "urls": [
        {"configKey": "order", "url": "https://order.dev.example.com/", "select": true}
      ]
    }
  ]
}
```

### 正式包固定生产环境

在 `app/src/release/assets/base_urls_config.json` 只放生产环境。将所有上线业务列入 `requiredKeys`，每个业务只保留一个选中的 HTTPS 地址。`src/main/assets` 不放同名文件。

```json
{
  "schemaVersion": 1,
  "defaultEnvironment": "production",
  "environments": [{
    "id": "production",
    "name": "Production",
    "requiredKeys": ["order"],
    "urls": [
      {"configKey": "order", "url": "https://order.example.com/", "select": true}
    ]
  }]
}
```

### 3. 初始化并读取

在应用模块启用 `buildFeatures { buildConfig = true }`。标准 Debug/Release 项目用宿主的 `BuildConfig.DEBUG` 控制切换。多渠道或可调试的正式包请用[显式开关](docs/advanced.md#正式包固定生产环境)。将 `BuildConfig` 导入改为宿主的 namespace，示例域名替换为实际生产地址。

```kotlin
import android.app.Application
import com.example.demo.BuildConfig
import com.logan.multiurlmanager.library.MultiUrlManager

class DemoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MultiUrlManager.install(this, allowSwitching = BuildConfig.DEBUG)
    }
}

suspend fun orderBaseUrl(): String? =
    MultiUrlManager.get().awaitReady().url("order")
```

传 `true` 允许切换并保存，传 `false` 只读包内唯一的 `production`，跳过设备配置的读取、迁移和写入。只做生产包可直接传 `false`。`install(this)` 默认锁定生产环境。只有显式传入 `allowSwitching = true` 才会启用设备配置及切换。

**发版前**核对最终包的业务清单与完整生产地址。框架检查环境、必选业务和 HTTPS 格式，无法判断一个合法域名是否属于你的生产服务。可参考 [Demo 打包检查](scripts/ci/check-release-apk.py) 或使用[独立地址核验](docs/advanced.md#正式包固定生产环境)。

首次读取 `orderBaseUrl()` 应得到 `https://order.example.com/`。`awaitReady()` 加载失败会抛出 `UrlException`，此时停止创建业务请求并[报告错误](TROUBLESHOOTING.md)，不要回退到测试地址。就绪后 `url` 对未知或未选中的业务返回 `null`。

### 可选：用 Kotlin 代替 JSON

只需要固定生产地址时，跳过上面的 JSON，用下面的函数替换 `onCreate` 中的安装调用。每个 `service` 自动成为必选业务。

```kotlin
import android.app.Application
import com.logan.multiurlmanager.library.MultiUrlManager

fun Application.installUrls() = MultiUrlManager.install(this) {
    production {
        service("order", "https://order.example.com/")
        service("login", "https://login.example.com/")
    }
}
```

两种来源选一种。声明代码环境后不会合并 JSON。需要纯代码调试切换时，在 `src/debug` 中声明[多环境](docs/migration-2.0.md#代码定义)，避免将开发地址编入正式包。

## 常用 API

以下 `urls` 均为 `MultiUrlManager.get().awaitReady()` 返回的实例。切换和编辑在保存成功后生效，固定模式拒绝修改。

| 操作 | 调用 |
| --- | --- |
| 当前环境和只读状态 | `urls.currentEnvironment.id` · `urls.isReadOnly` |
| 读取业务地址，缺失时抛错 | `urls.requireUrl("order")` |
| 全部已选地址 | `urls.activeUrls()` |
| 查看环境和候选 | `urls.environments()` · `urls.candidates("order")` |
| 切换整套环境 | `urls.switchEnvironment("dev")` |
| 选择已有候选 | `urls.select("order", url)` |
| 新增并选用 | `urls.addAndSelect("order", url)` |
| 恢复当前环境的订单地址 | `urls.restoreService("order")` |
| 监听单个业务或全部生效地址 | `urls.observeUrl("order")` · `urls.activeState` |
| 检查加载、缺失业务及存储状态 | `MultiUrlManager.get().diagnose()` |

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult

suspend fun switchToDev(onFailure: (String) -> Unit): String? {
    val urls = MultiUrlManager.get().awaitReady()
    return when (val result = urls.switchEnvironment("dev")) {
        // 用本次提交的快照读取结果，避免混入其他页面的后续切换。
        is UpdateResult.Success -> result.snapshot.activeEnvironmentId
        is UpdateResult.Failure -> {
            onFailure(result.error.code.name)
            null
        }
    }
}
```

## 调试管理页

在 `src/debug` 的 Activity 中打开管理页。选择 Development 后取消，地址保持不变。点「保存并生效」后再读取，订单地址应为 `https://order.dev.example.com/`，重启后仍保留。

```kotlin
import android.app.Activity
import com.logan.multiurlmanager.library.UrlManagerUi

fun Activity.openEnvironmentEditor() = UrlManagerUi.open(this)
```

## Retrofit 接入

已有 Retrofit 项目保留接口和转换器。一个 Service 绑定一个业务，复用同一个 Service 即可跟随切换。

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.OkHttpClient
import retrofit2.Retrofit

suspend fun orderRetrofit(client: OkHttpClient): Retrofit {
    val router = UrlRouter.create(MultiUrlManager.get().awaitReady(), client)
    return Retrofit.Builder()
        .baseUrl(router.baseUrl)
        // 后面再调用 client() 会覆盖路由工厂。
        .callFactory(router.bind("order"))
        .build()
}
```

用 `orderRetrofit(client).create(Orders::class.java)` 创建已有接口。请求进入路由拦截器时选址，已选址的请求不会中途换环境。原生 OkHttp 用 `router.newCall(router.request("order", "orders/42").build())`。

## 进阶与维护

[多业务、批量编辑与监听](docs/advanced.md) · [管理页返回结果](docs/editor.md) · [混合业务与鉴权](docs/routing.md) · [配置交换](docs/configuration-transfer.md) · [Java 回调](docs/migration-2.0.md#java) · [维护与验证](docs/maintaining.md)

## Demo

**体验切换请选择 Debug。** [Release](app/src/release/assets/base_urls_config.json) 固定生产环境，不包含管理页。可用以下任一方式获取 Demo。

- **本地构建**　运行 `bash ./gradlew :app:assembleDebug`，安装 `app/build/outputs/apk/debug/app-debug.apk`。
- **下载 CI 测试包**　登录 GitHub，在 [main 分支的 CI 记录](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush) 中选择一次成功构建，在 Artifacts 中选择 `demo-<版本>-debug-<运行次数>`。解压后安装 APK，同目录附 SHA-256 校验文件。早期构建只有 `candidate-…` 时，安装其中的 `apk/app.apk`。下载过期后可从对应提交本地构建。

旧版 APK、本地构建和 CI 测试包可能使用不同签名。需要保留已安装 Demo 的数据时，请用另一台设备或模拟器体验。

Demo 首次启动默认使用 [Development](app/src/debug/assets/base_urls_config.json)。打开「管理环境与地址」，选中 Development 下的订单备用地址，点击「保存并生效」。订单地址变为 `https://order-backup.dev.example.com/`，登录地址保持不变。示例域名仅供观察切换结果。

<img src="docs/assets/editor-v2-zh.png" width="270" alt="管理页中的环境、订单地址和保存按钮" />

[MIT 许可证](LICENSE) · 项目参考 [BaseUrlManager](https://github.com/jenly1314/BaseUrlManager)。
