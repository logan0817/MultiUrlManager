# 从 1.x 迁移到 2.0

2.0.0 已冻结，发布前可在本地验证。最低 API 24，使用 JDK 17 构建。请先[准备本地仓库](local-setup.md)，再按下表替换依赖。新项目从[基础接入](../README.md#快速接入)开始。公开版本仍为 1.3.1。

## 先调整依赖

| 原项目用法 | 2.0 需要的模块 |
| --- | --- |
| 只读写地址 | 使用 `multiurlmanager` |
| 还要用旧 Activity、Contract、主题或适配器 | 增加 `multiurlmanager-ui`。引用在 main 时用 implementation，移到 debug 后才改为 debugImplementation |
| 需要动态网络路由 | 增加 `multiurlmanager-okhttp`。已有老拦截器时先移除，再接入 UrlRouter |

## 接入顺序

1. 保持所有制品版本一致，先补齐原有代码依赖的 UI 和网络模块。旧同步写入仍需在后台执行。
2. 保留 assets、环境 ID 和业务键。旧数组和 schema v1 均可读取。没有状态文件时才迁移旧 SharedPreferences。未修改的业务组跟随新默认，用户覆盖和显式删除保留。损坏文件或未知版本不会自动重置。
3. 正式包用 `MultiUrlManager.install(this)` 固定唯一生产环境。需要保留原有设备选择、迁移数据和切换功能的构建显式使用 `MultiUrlManager.install(this, allowSwitching = true)`，检查**所有首次读取点**。安装立即返回，磁盘加载与迁移在后台完成。未安装时 `get()` 抛出 `IllegalStateException`，加载中同步查询抛出 `UrlException`，错误码为 `NOT_READY`。Kotlin 等待 `awaitReady()`，Java 用 [whenReady](#java)。
4. 按需迁移[管理入口](editor.md)和[网络工厂](routing.md)。[固定模式](../README.md#正式包固定生产环境)跳过普通模式的设备配置，原文件保留。

## 内置环境与设备配置重名

假设用户在设备上创建或导入了 `qa`，新版应用首次内置同 ID 的环境。若上一版保存的默认定义不含 `qa`，新内置环境使用 `qa`，设备环境改为 `qa-local`。该 ID 已占用时从 `qa-local-1` 开始顺延。原来的名称、地址、备注、必选业务和选中项保留。若正在使用设备环境，升级后继续使用原地址。

迁移与默认值合并只增加一次 `revision`。宿主如果在库外保存了环境 ID，升级后应从 `currentEnvironment.id` 重新读取当前环境，并核对关联的账号和缓存。缺少旧默认定义时无法完整判断来源，必选声明一致时保留原 ID，冲突时保留独立的设备副本。

## 代码定义

已有 JSON 的项目可以跳过这一节。下面的多环境示例只放在 `src/debug`，从调试包的 Application 调用 `installWithCode(this)`。发布包使用[单一生产环境](../README.md#正式包固定生产环境)，避免把开发域名打进正式包。

```kotlin
import android.app.Application
import com.logan.multiurlmanager.library.MultiUrlManager

fun installWithCode(application: Application) = MultiUrlManager.install(application, allowSwitching = true) {
    // 首次安装的默认值，不覆盖设备已有选择。
    defaultEnvironment("dev")
    business("order", "订单")
    urlPolicy {
        httpsOnly()
        allowSubdomainsOf("example.com")
    }
    environment("dev", "开发") {
        service("order") {
            primary("https://dev.example.com/api/")
            candidate("https://backup.example.com/api/", "备用")
            required()
        }
    }
    environment("production", "生产") {
        service("order", "https://api.example.com/")
    }
}
```

代码定义会整体替代 assets。使用自定义环境 ID 时显式指定 `defaultEnvironment`，否则普通模式会回退到旧版默认键 `release_defaults`。策略默认接受 HTTP(S)，`allowHost` 匹配指定主机，`allowSubdomainsOf` 只匹配带点边界的子域。需要根域时也要调用 `allowHost`。收紧策略前请检查历史自定义地址。

## 调用迁移

| 1.x | 2.0 |
| --- | --- |
| BaseUrlManager.builder(context).build() | MultiUrlManager.install(context, allowSwitching = true) |
| BaseUrlManager.instance | 传递安装得到的实例，或用 MultiUrlManager.get() |
| getUrl / getBaseUrl | url / endpoint，必须存在时 requireUrl |
| snapshot().effectiveUrls() | activeUrls()，无需复制完整候选 |
| select | 仅选已有地址用 select，新增并使用改为 addAndSelect |
| addBaseURL / remove | addCandidate / removeCandidate |
| updateBaseURL / saveAsync | edit 或 beginEdit、preview、commit |
| restoreDefaults | restoreService / restoreEnvironment / restoreAll |
| addListener | activeState、observeUrl、configurationState 或 subscribe |
| BaseUrlManagerActivity | UrlManagerUi.open 或 UrlManagerContract |

下面沿用上方代码定义的备用地址。`confirm` 由宿主提供，返回 false 时直接丢弃草稿。调用方捕获 `UrlException` 处理初始化或预览错误，检查返回结果处理提交错误。

```kotlin
import com.logan.multiurlmanager.library.Change
import com.logan.multiurlmanager.library.MultiUrlManager
import com.logan.multiurlmanager.library.UpdateResult

suspend fun confirmBackup(
    urls: MultiUrlManager,
    confirm: suspend (List<Change>) -> Boolean
): UpdateResult? {
    val draft = urls.awaitReady().beginEdit()
    draft.switchEnvironment("dev")
    draft.select("order", "https://backup.example.com/api/")
    if (!confirm(draft.preview())) return null
    // 等待确认期间配置可能已变更。遇到 CONFLICT 时应重建草稿并重新确认。
    return draft.commit()
}
```

单次批量修改也可使用 `urls.edit { ... }`。草稿绑定创建时的 revision，操作出错后整份草稿不能提交，重新创建后再试。preview 对无效操作抛出 UrlException。冲突时重新读取并应用选项。存储失败会保护磁盘，先成功 `reload()` 再提交。restoreAll 会丢弃自定义环境并恢复首次默认选择，调用前应提示用户。

查询结果不可变。activeState 仅在环境或有效地址变化时更新，configurationState 包含备注和候选。StateFlow 用于观察最新状态，快速提交可能合并。Java 订阅结束时调用 close。诊断使用 diagnose，查看初始化、只读、存储保护和未选业务。

## Java

沿用已安装的管理器。以下片段在用户确认切换后执行，`showError` 由宿主实现。

```java
MultiUrlManager urls = MultiUrlManager.get();
// 在主线程回调一次。已经就绪时可能同步执行。
urls.whenReady(state -> {
    if (state instanceof Initialization.Failed) {
        showError(((Initialization.Failed) state).getError());
    } else if (state instanceof Initialization.Ready) {
        urls.switchEnvironmentAsync("production", result -> {
            if (result instanceof UpdateResult.Failure) {
                showError(((UpdateResult.Failure) result).getError());
            }
        });
    }
});
```

## 网络

删除旧路由拦截器，把原 client 传给 `UrlRouter.create`。单业务用 `bind`，混合业务用 `tagged` 配合 `@Tag`。将旧 Base URL 的路径前缀移入候选地址，并检查签名拦截器是否基于本次请求的 `RouteContext` 取值。详见[网络接入和切换验证](routing.md)。

## 编辑和交换

选择只修改草稿，底部保存后才改变后续请求。使用搜索定位候选，分组右侧加号添加地址，更多菜单编辑、复制、删除或恢复业务默认。自定义环境可复制、重命名和删除。删除当前自定义环境先选择替代目标。

保留[交换文件规则](configuration-transfer.md)。通过 inspectImport 检查后，在草稿上调用 importConfiguration，预览并确认后提交。导出只读取已保存配置。大型编辑恢复数据临时保存在应用私有缓存，缓存丢失时需要重新编辑。文件导入仍执行既有容量保护。

## 管理页布局

以下截图来自 API 36 模拟器上的 Demo。[查看中文界面](assets/editor-v2-zh.png)。横屏时环境选择和搜索并排，底栏始终可用，候选列表独立滚动。

<p>
  <img src="assets/editor-v2-light.png" width="260" alt="浅色管理页，按业务选择候选地址">
  <img src="assets/editor-v2-dark.png" width="260" alt="深色管理页，已选地址带勾选与高对比描边">
</p>
<p><img src="assets/editor-v2-landscape.png" width="540" alt="横屏管理页，环境选择和搜索并排"></p>

[2.0 架构与实施记录](plans/v2.0.0-implementation-plan.md) · [Kotlin 网络接入示例](../app/src/main/java/com/logan/multiurlmanager/NetworkIntegrationExample.kt) · [Java 网络接入示例](../app/src/main/java/com/logan/multiurlmanager/RoutingJavaIntegrationExample.java)
