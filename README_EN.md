# MultiUrlManager

[中文](README.md) · [Documentation](docs/README.md) · [Changelog](CHANGELOG.md)

Switch Android API base URLs by environment or service. Selections persist across restarts. The editor and OkHttp routing are optional.

**[2.0.0](https://central.sonatype.com/artifact/io.github.logan0817/multiurlmanager/2.0.0) is available on Maven Central.** See the [migration guide](docs/migration-2.0.md) when upgrading or the [1.3.1 guide](docs/stable-1.3.1-en.md#quick-start) for existing 1.x projects.

[Try the demo](#demo) · [Quick start](#quick-start) · [Release](#production-only-release) · [Common APIs](#common-apis) · [Editor](#debug-editor) · [Retrofit](#retrofit-integration)

## Quick start

### 1. Add the core library

Requires API 24+. Use `mavenCentral()` and keep all modules on the same version.

```kotlin
dependencies {
    implementation("io.github.logan0817:multiurlmanager:2.0.0")

    // Optional. Only Debug includes the editor. Add the network module for routing.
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

**Use Debug to try switching.** The [Release configuration](app/src/release/assets/base_urls_config.json) locks the app to production and the build omits the editor.

- **Build locally** with `bash ./gradlew :app:assembleDebug` and install `app/build/outputs/apk/debug/app-debug.apk`.
- **Download a CI test build** by signing in to GitHub and opening a successful [main build](https://github.com/logan0817/MultiUrlManager/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush). Under Artifacts, download `demo-<version>-debug-<attempt>`. Extract and install the APK. A SHA-256 checksum is included. For older runs, use `apk/app.apk` inside `candidate-…`. If the artifact has expired, build locally from the same commit.

Older APKs, local builds and CI builds may use different signing keys. To keep an existing installation and its data, try the demo on another device or emulator.

The demo starts in [Development](app/src/debug/assets/base_urls_config.json) on first launch. Open **Manage environments & URLs**, select the order backup in **Development** and tap **Save and apply**. The order URL changes to `https://order-backup.dev.example.com/` while the sign-in URL stays the same. The demo uses sample domains.

<img src="docs/assets/editor-v2-light.png" width="270" alt="Choosing an order service address in the development environment" />

Inspired by [BaseUrlManager](https://github.com/jenly1314/BaseUrlManager). [MIT license](LICENSE).
