# 2.0 进阶用法

[文档目录](README.md) · [基础接入](../README.md#快速接入) · [管理页](editor.md) · [网络](routing.md)

以下示例沿用[首页配置](../README.md#快速接入)，默认使用可编辑模式。

## 用代码切换

在用户确认时切换。每次启动都调用 `switchEnvironment` 会覆盖上次选择。

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult
import com.logan.multiurlmanager.library.UrlException

suspend fun chooseDevelopment(): String {
    val urls = try {
        MultiUrlManager.get().awaitReady()
    } catch (error: UrlException) {
        return "初始化失败，错误码 ${error.error.code}"
    }
    return when (val result = urls.switchEnvironment("dev")) {
        is UpdateResult.Success -> if (result.changed) "已切换到开发环境" else "已经是开发环境"
        is UpdateResult.Failure -> "切换失败，错误码 ${result.error.code}"
    }
}
```

`get()` 的前提是 Application 已调用 `install`。初始化失败由 `awaitReady()` 抛出 `UrlException`，写入失败通过 `UpdateResult.Failure` 返回。常见错误码和处理步骤见[排查表](../TROUBLESHOOTING.md)。

## 增加第二个业务

如果还需要登录服务，用这份完整文件替换首页示例。两个环境都声明 `order` 和 `login`。订单有一个备用地址。切换环境影响两个业务，在开发环境选用备用地址只影响订单。

```json
{
  "schemaVersion": 1,
  "defaultEnvironment": "production",
  "businessNames": {"order": "订单", "login": "登录"},
  "environments": [
    {
      "id": "production", "name": "生产环境", "requiredKeys": ["order", "login"],
      "urls": [
        {"configKey": "order", "url": "https://order.example.com/", "select": true},
        {"configKey": "login", "url": "https://login.example.com/", "select": true}
      ]
    },
    {
      "id": "dev", "name": "开发环境", "requiredKeys": ["order", "login"],
      "urls": [
        {"configKey": "order", "url": "https://order.dev.example.com/", "select": true},
        {"configKey": "order", "url": "https://order-backup.dev.example.com/", "select": false, "remark": "备用"},
        {"configKey": "login", "url": "https://login.dev.example.com/", "select": true}
      ]
    }
  ]
}
```

- `id` 和 `configKey` 用于查询和匹配设备历史配置。改展示名时改 `name` 或 `businessNames`，保留 ID 和键。
- 同一环境、同一业务最多一个 `select: true`。在 `requiredKeys` 中声明的业务必须有选中地址才能作为当前环境保存。可选业务未选中时 `url(key)` 返回 `null`。
- 地址支持 HTTP(S) 和路径前缀，推荐使用 HTTPS，末尾写 `/`。不要放账号、密码、查询参数或片段。库会规范化主机和默认端口，规范化后相同的候选会被判重。
- 已安装过的设备可能保留本地选择。要验证首次默认值，用新的模拟器或单独的测试包。不要清除有用的设备配置。

## 选择、添加和恢复

下面的操作针对当前环境。已选地址不一定是打包时的默认地址。

| 需求 | 调用 | 结果 |
| --- | --- | --- |
| 读订单地址 | `urls.url("order")` | 未选中时返回 `null`。需要区分未知业务和未选中时，使用 `requireUrl` 并检查 `UrlException` 的错误码 |
| 读备注和候选 | `urls.endpoint("order")`、`urls.candidates("order")` | 前者为当前选中的一项，后者为候选列表 |
| 仅选已有地址 | `urls.select("order", url)` | 找不到候选时返回 UNKNOWN_CANDIDATE |
| 先添加，暂不选用 | `urls.addCandidate("order", url)` | 当前选择不变，重复地址会失败 |
| 添加并立即选用 | `urls.addAndSelect("order", url)` | 地址已存在时选中该项 |
| 删除候选 | `urls.removeCandidate("order", url)` | 删除必选业务的选中项时，需在同一草稿中选好替代项 |
| 恢复内置配置 | `restoreService("order")`、`restoreEnvironment()` | 需要当前环境有打包默认值 |
| 恢复全部 | `urls.restoreAll()` | 会丢弃自定义环境和本地修改，先让用户确认 |

## 一次保存多项修改

`edit` 把多项操作作为一次提交。下面只在提交成功后同时切换环境和订单地址。需要前面的多业务配置。

```kotlin
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult

suspend fun useBackup(urls: MultiUrlManager): UpdateResult = urls.edit {
    // 后续 select 作用于草稿中的 dev。找不到候选时，两项修改都不会提交。
    switchEnvironment("dev")
    select("order", "https://order-backup.dev.example.com/")
}
```

需要先弹出确认框时，改用 `beginEdit()`，操作草稿后调用 `preview()`，确认时才调用 `commit()`。取消时丢弃草稿。预览能展示差异，保存时仍会检查必选项、版本冲突和写盘结果。若草稿中的操作已失败，`preview()` 会抛出 `UrlException`，请重新创建草稿。

自定义环境也在草稿中处理。`createEnvironment("qa", "联调", "dev")` 复制 dev，随后 `switchEnvironment("qa")` 才会切换。仅自定义环境支持重命名和删除。删除当前环境前先选定替代环境。

## 监听变化

| 想刷新什么 | 选择 |
| --- | --- |
| 仅订单地址变化 | `urls.observeUrl("order")`，相同地址不会重复通知 |
| 当前环境或生效地址 | `urls.activeState`，适合维护网络服务映射 |
| 包括备注和候选的完整页面 | `urls.configurationState`，见 [Demo 首页](../app/src/main/java/com/logan/multiurlmanager/MainActivity.kt) |
| Java 回调 | `urls.subscribe(listener)`，结束时调用返回对象的 `close()` |

先等待初始化成功再订阅。状态流表示最新状态，连续写入可能合并通知。需要记录每次操作时，检查该次提交结果的 `changes`。需要同一版本的环境和地址时，只读一次 `routingTable()`。

## 正式包固定生产环境

常规接入用[首页的 JSON 或 Kotlin 写法](../README.md#正式包固定生产环境)。有多个构建变体时，参考 [Demo 构建配置](../app/build.gradle.kts)，默认将 `ALLOW_SWITCHING` 设为 `false`，仅在允许切换的变体设为 `true`。应用入口只需 `MultiUrlManager.install(this, allowSwitching = BuildConfig.ALLOW_SWITCHING)`。

仓库的 `demo` 变体使用独立包名，关闭调试并显式允许切换。`release` 使用生产配置，不包含管理页。接入自己的应用时，按构建用途指定开关，避免将体验包的策略带到生产包。

### 可选的独立地址核验

若要在启动时识别格式正确但填错的域名、端口、路径或缺失的业务，使用下方重载替换首页安装调用。审核清单必须独立于 [Release JSON](../app/src/release/assets/base_urls_config.json)。单参数 `fixedEnvironment(id)` 只锁定指定环境，允许其他环境和备用候选存在。

```kotlin
import android.app.Application
import com.example.demo.BuildConfig
import com.logan.multiurlmanager.library.MultiUrlManager

class ProductionAwareApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MultiUrlManager.install(this, allowSwitching = BuildConfig.BUILD_TYPE == "debug") {
            // 只对明确的调试构建开放编辑。其他构建必须提供与审核清单一致的配置。
            if (BuildConfig.BUILD_TYPE != "debug") {
                fixedEnvironment("production", mapOf(
                    "order" to "https://order.example.com/",
                    "login" to "https://login.example.com/"
                ))
            }
        }
    }
}
```

[Demo](../app/src/main/java/com/logan/multiurlmanager/App.kt) 在 [APK 检查](../scripts/ci/check-release-apk.py) 中独立比对业务地址，应用内只保留一份生产配置。宿主需要按实际业务维护审核清单，不能从待检查的配置自动生成。

验收时检查最终 APK 的 `assets/base_urls_config.json`、合并清单和实际路由。生产包应仅含生产配置，无管理页 Activity。即使设备曾保存开发地址，初始化成功后仍应满足 `isReadOnly == true`、`currentEnvironment.id == "production"` 和全部业务地址匹配。地址校验失败时禁止继续发送业务请求。普通客户端、重定向与第三方请求仍由宿主管理。

## 更多选择

需要直接用 Kotlin 声明环境、限制主机或从 Java 调用时，见[迁移示例](migration-2.0.md#代码定义)。导入团队配置前先看[合并与替换的区别](configuration-transfer.md#合并与替换)。
