# MultiUrlManager

[![Maven Central](https://img.shields.io/badge/Maven_Central-2.0.0-2563eb)](https://central.sonatype.com/artifact/io.github.logan0817/multiurlmanager/2.0.0) [![CI](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml) [![Android API 24+](https://img.shields.io/badge/Android-API_24%2B-18794e)](#demo) [![MIT](https://img.shields.io/badge/License-MIT-475569)](LICENSE)

[中文](README.md) · [Documentation](docs/README.md) · [Changelog](CHANGELOG.md)

Switch every API to a new environment or change a single service URL. With routing enabled, existing Retrofit services pick up saved URLs on the next request.

**[Download demo · 2.0.0 APK](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk)**　[QR code and walkthrough](#demo)

[Quick start](#quick-start) · [Production](#production-only-release) · [Common APIs](#common-apis) · [Editor](#debug-editor) · [Retrofit](#retrofit-integration) · [Migration](docs/migration-2.0.md)

## Quick start

### 1. Add the core library

Requires API 24+. Use `mavenCentral()` and keep all modules on the same version.

```kotlin
dependencies {
    implementation("io.github.logan0817:multiurlmanager:2.0.0")

    // Optional. The editor is used by Debug and the standalone demo. Add the network module for routing.
    debugImplementation("io.github.logan0817:multiurlmanager-ui:2.0.0")
    implementation("io.github.logan0817:multiurlmanager-okhttp:2.0.0")
}
```

### 2. Configure each variant

Use `app/src/debug/assets/base_urls_config.json` for development. Keep `configKey` stable across environments. In Debug, saved selections take precedence over the first-run default.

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

### Production-only release

Use only production in `app/src/release/assets/base_urls_config.json`. List every service in `requiredKeys` with one selected HTTPS URL each. Keep this file out of `src/main/assets`.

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

### 3. Initialize and read

Enable `buildFeatures { buildConfig = true }`. Import the app module’s `BuildConfig` and replace the sample URLs with approved production addresses. Use DEBUG only for standard debug and non-debuggable release builds. For custom variants use an explicit [build flag](docs/advanced.md#正式包固定生产环境).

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

Pass `true` to switch and persist choices, or `false` to use only the packaged production environment without accessing device state. Omitting the flag locks production. Only explicitly enabling switching uses saved choices.

**Before release**, verify services and full URLs in the final APK. Validation checks the environment, required services and HTTPS, but cannot infer ownership. See the [APK check](scripts/ci/check-release-apk.py) or [independent URL checks](docs/advanced.md#正式包固定生产环境).

On first use, `orderBaseUrl()` returns `https://order.example.com/`. On initialization failure, `awaitReady()` throws `UrlException`. Stop requests and [report the error](TROUBLESHOOTING.md). After initialization, `url` returns `null` for unknown or unselected services.

### Alternative: Kotlin instead of JSON

For production only, skip JSON and call this function instead of the install call above. Each service is required automatically.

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

Code definitions replace the entire JSON configuration. Keep [development environments](docs/migration-2.0.md#代码定义) in `src/debug`.

## Common APIs

Use `val urls = MultiUrlManager.get().awaitReady()`. Changes apply after a successful save. Fixed mode rejects edits.

| Task | Call |
| --- | --- |
| Environment and lock | `urls.currentEnvironment.id` · `urls.isReadOnly` |
| Require a selected URL | `urls.requireUrl("order")` |
| Active URLs | `urls.activeUrls()` |
| Environments and candidates | `urls.environments()` · `urls.candidates("order")` |
| Switch environment | `urls.switchEnvironment("dev")` |
| Select an existing URL | `urls.select("order", url)` |
| Add and select | `urls.addAndSelect("order", url)` |
| Reset order in this environment | `urls.restoreService("order")` |
| Observe one service or all active URLs | `urls.observeUrl("order")` · `urls.activeState` |
| Inspect initialization and storage | `MultiUrlManager.get().diagnose()` |

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult

suspend fun switchToDev(onFailure: (String) -> Unit): String? {
    val urls = MultiUrlManager.get().awaitReady()
    return when (val result = urls.switchEnvironment("dev")) {
        // Use this commit’s snapshot even if another screen switches again.
        is UpdateResult.Success -> result.snapshot.activeEnvironmentId
        is UpdateResult.Failure -> {
            onFailure(result.error.code.name)
            null
        }
    }
}
```

## Debug editor

Open the editor from a `src/debug` Activity. Cancel leaves the URL unchanged. Save Development to use `https://order.dev.example.com/` across restarts.

```kotlin
import android.app.Activity
import com.logan.multiurlmanager.library.UrlManagerUi

fun Activity.openEnvironmentEditor() = UrlManagerUi.open(this)
```

## Retrofit integration

Keep existing interfaces and converters. Bind each Service to one key and reuse it after switching.

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.okhttp.UrlRouter
import okhttp3.OkHttpClient
import retrofit2.Retrofit

suspend fun orderRetrofit(client: OkHttpClient): Retrofit {
    val router = UrlRouter.create(MultiUrlManager.get().awaitReady(), client)
    return Retrofit.Builder()
        .baseUrl(router.baseUrl)
        // Calling client() afterwards would replace this factory.
        .callFactory(router.bind("order"))
        .build()
}
```

Create your service with `orderRetrofit(client).create(Orders::class.java)`. The interceptor selects the target once at execution. For OkHttp use `router.newCall(router.request("order", "orders/42").build())`.

## Further reading

[Batch edits and observation](docs/advanced.md) · [Editor results](docs/editor.md) · [Mixed services and authentication](docs/routing.md) · [Configuration exchange](docs/configuration-transfer.md) · [Java callbacks](docs/migration-2.0.md#java)

## Demo

[**Download the Android demo**](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk) · [SHA-256 checksum](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk.sha256) · [Release notes](https://github.com/logan0817/MultiUrlManager/releases/tag/v2.0.0)

Scan the code to download the APK without a GitHub account. Requires Android 7.0 or later. The non-debuggable demo uses `com.logan.multiurlmanager.demo` and keeps its settings separate from the original sample app.

| Switching URLs | Scan to download |
| :---: | :---: |
| <img src="docs/assets/demo-switch.gif" width="242" alt="Save the backup order URL and switch to Testing" /> | <a href="https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk"><img src="docs/assets/demo-2.0.0-qr.png" width="212" alt="Download MultiUrlManager Demo 2.0.0" /></a> |

1. Open **Manage environments & URLs**, select the backup order URL in **Development** and tap **Save and apply**. The order URL changes to `https://order-backup.dev.example.com/`. The sign-in URL stays the same.
2. Choose **Testing** and save to switch both services. Switch back to **Development** to see the saved backup URL.

The [sample configuration](app/src/debug/assets/base_urls_config.json) uses reserved domains. The demo sends no service requests. To build from source, run `bash ./gradlew :app:assembleDebug`. Keep switching disabled for your app’s [production release](#production-only-release).

## Modules and versions

Use the core alone to read or change URLs in code. The editor and routing modules are independent. Keep all installed modules on the same version.

```mermaid
flowchart LR
    UI["Editor · multiurlmanager-ui"] --> Core["Core · multiurlmanager"]
    HTTP["Routing · multiurlmanager-okhttp"] --> Core
```

| Version | Integration |
| --- | --- |
| 2.0.0 | Current stable release, API 24+. Production is read-only by default. Enable switching explicitly for development builds. |
| 1.3.1 | See the [archived guide](docs/stable-1.3.1-en.md#quick-start) or [migrate to 2.0](docs/migration-2.0.md) to update dependencies and retain saved choices. |

Inspired by [BaseUrlManager](https://github.com/jenly1314/BaseUrlManager). [MIT license](LICENSE).
