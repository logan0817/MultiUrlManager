# MultiUrlManager

[![Maven Central](https://img.shields.io/badge/Maven_Central-2.0.0-2563eb)](https://central.sonatype.com/artifact/io.github.logan0817/multiurlmanager/2.0.0) [![CI](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml) [![Android API 24+](https://img.shields.io/badge/Android-API_24%2B-18794e)](#demo) [![MIT](https://img.shields.io/badge/License-MIT-475569)](LICENSE)

[English](README_EN.md) · [文档目录](docs/README.md) · [更新记录](CHANGELOG.md)

按环境切换整套 API，也能只换一个业务的地址。接入路由并保存后，已有的 Retrofit Service 在下次请求时自动使用新地址。

**[下载体验包 · 2.0.0 APK](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk)**　[扫码安装与操作演示](#demo)

[快速接入](#快速接入) · [生产配置](#正式包固定生产环境) · [常用 API](#常用-api) · [管理页](#调试管理页) · [Retrofit](#retrofit-接入) · [升级指南](docs/migration-2.0.md)

## 快速接入

### 1. 添加核心依赖

最低 API 24。依赖仓库使用 `mavenCentral()`，三个模块保持同一版本。

```kotlin
dependencies {
    implementation("io.github.logan0817:multiurlmanager:2.0.0")

    // 可选。管理页进入 Debug 或独立 demo 变体，自动路由需要网络模块。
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

[**下载 Android 体验包**](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk) · [校验 SHA-256](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk.sha256) · [版本说明](https://github.com/logan0817/MultiUrlManager/releases/tag/v2.0.0)

手机扫码可直接下载 APK，无需登录 GitHub。Android 7.0 及以上可安装。体验包 `com.logan.multiurlmanager.demo` 关闭调试，能与原示例应用共存，配置分别保存。

| 切换演示 | 扫码下载 |
| :---: | :---: |
| <img src="docs/assets/demo-switch.gif" width="242" alt="选择订单备用地址，保存后切换到测试环境" /> | <a href="https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk"><img src="docs/assets/demo-2.0.0-qr.png" width="212" alt="扫码下载 MultiUrlManager Demo 2.0.0" /></a> |

1. 打开「管理环境与地址」，在 Development 选择订单备用地址，点「保存并生效」。订单改用 `https://order-backup.dev.example.com/`，登录地址保持不变。
2. 选择 Testing 并保存，订单、登录一起切到测试环境。切回 Development，之前选的备用地址仍然保留。

[示例配置](app/src/debug/assets/base_urls_config.json)使用保留域名，操作不会发送业务请求。想从源码运行，可用 `bash ./gradlew :app:assembleDebug`。宿主正式包仍应按[生产配置](#正式包固定生产环境)禁用切换。

## 模块与版本

只读地址或用代码切换时只需核心库。管理页和网络路由可分别引入，三个模块使用相同版本。

```mermaid
flowchart LR
    UI["管理页 · multiurlmanager-ui"] --> Core["核心 · multiurlmanager"]
    HTTP["路由 · multiurlmanager-okhttp"] --> Core
```

| 版本 | 接入建议 |
| --- | --- |
| 2.0.0 | 当前稳定版，最低 API 24。默认锁定生产环境，开发构建显式开启切换 |
| 1.3.1 | [旧版文档](docs/stable-1.3.1.md#快速接入)保留原有 API。升级时按[迁移指南](docs/migration-2.0.md)拆分依赖并保留设备选择 |

[MIT 许可证](LICENSE) · 项目参考 [BaseUrlManager](https://github.com/jenly1314/BaseUrlManager)。
