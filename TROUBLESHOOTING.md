# 常见问题

[2.0 基础接入](README.md#快速接入) · [文档目录](docs/README.md) · [1.x 排查](#1x-常见问题)

## 2.0 按现象排查

### 第一次接入

| 现象 | 先检查 |
| --- | --- |
| 找不到 2.0.0 | 确认依赖仓库包含 `mavenCentral()`，并核对[模块坐标](README.md#1-添加核心依赖)。如果试用过本地构建，移除临时文件仓库后再验证公开依赖 |
| 找不到 UrlManagerUi 或 UrlManagerContract | 是否加了 `multiurlmanager-ui`。只用 debugImplementation 时，入口应放在 [Debug 源集](docs/editor.md) |
| 提示 Call MultiUrlManager.install first | 当前应用进程还没有执行安装。确保安装早于首次 `get()`，特别是启动组件和网络模块 |
| NOT_READY | 已开始加载，尚未就绪。协程用 `awaitReady()`，回调用 `whenReady`。不要用固定延时猜加载时间 |
| INVALID_CONFIGURATION | 检查 APK 中的 `assets/base_urls_config.json`，默认环境是否存在，`schemaVersion` 是否为数字 1，必选业务是否已选中。仅在允许切换时检查设备保存的地址是否符合当前策略 |
| `url("order")` 返回 null | 检查当前环境内是否有 `configKey` 为 `order` 且 `select` 为 true 的候选。展示名不能作为业务键 |

### 页面已经切换，请求仍然访问旧地址

1. 先看管理页「检查配置」中的生效环境，确认点击过「保存并生效」。切换尚在草稿中时，网络不会改变。
2. 再看 `urls.routingTable()` 中的环境、版本和目标。如果选错，核对 `switchEnvironment` 或 `select` 的返回结果。已有保存优先于首次默认值。
3. 调用 [router.preview](docs/routing.md#3-先离线验证再发请求) 核对最终路径。预览正确时，检查真实 Retrofit 是否使用相同的 `baseUrl` 和 `callFactory`。如果请求访问 `multiurl.invalid`，重点检查是否又用 `.client(...)` 覆盖了工厂。
4. 重新发起请求。已选址的旧请求不会中途改变目标。若仍有差异，核对请求是否走了普通 client、缓存或重定向。`RouteEvent.Resolved` 只说明完成选址。

### 保存失败或管理页只读

安装后即使加载失败，也可以查看 `MultiUrlManager.get().diagnose()`。先看初始化状态，再看 `readOnly` 和 `storageUncertain`。`missing` 包括可选业务，不能直接当成保存失败的原因。

| 错误码 | 处理方式 |
| --- | --- |
| UNKNOWN_ENVIRONMENT / UNKNOWN_SERVICE | 使用配置声明的稳定 ID 和业务键。检查是否把显示名作为 ID 传入 |
| UNKNOWN_CANDIDATE | `select` 只选现有候选。需要新增时使用 `addAndSelect` |
| INVALID_URL | 检查协议、域名限制和端口，去掉用户名、密码、查询及片段 |
| REQUIRED_SERVICE_MISSING | 为提示的业务选一个地址，再保存整份草稿 |
| READ_ONLY | 当前是固定环境。确认是否在调试包误用了 `fixedEnvironment`。需要改模式时修改启动配置并重新启动进程 |
| CONFLICT | 编辑期间别人已提交。保留用户意图，重新读取最新配置并生成草稿，让用户确认差异 |
| STORAGE_FAILURE / STORAGE_UNCERTAIN | 先检查内部存储。若已成功初始化，在协程中执行 `reload()` 并检查结果，确认磁盘状态后再编辑。若初始化就失败，修复配置或存储问题后重新启动 |

遇到存储问题时请保留现场，避免清除设备数据、强行修改版本号或反复提交。反馈时提供库版本、Android 版本、构建类型、错误码和脱敏的复现步骤。不要附带完整的私有地址、账号信息或凭据。

## 1.x 常见问题

以下内容适用于旧版 BaseUrlManager 接入。

### 初始化失败或 instance 为 null

确认在同一进程的 Application 初始化，并在 Manifest 注册该 Application；初始化失败时保留异常原因。默认环境 id 必须存在于配置中。首次选择的优先级是：显式 `setDefaultEnvironment` / `setFileConfigKey` > JSON 的 `defaultEnvironment` > 兼容回退 `release_defaults`。README 示例已在 JSON 指定 `production`，无需额外调用 `setDefaultEnvironment`。库不根据宿主 DEBUG 自动推断环境。

重复初始化必须使用一致配置。宿主 assets 的文件名必须为 `base_urls_config.json`，schemaVersion 仅支持 1；未知格式或非法字段不会悄悄使用其他地址。参见 [配置](docs/configuration.md)。

### 改了列表或 JSON，但请求仍使用旧地址

`dynamicUrls` 是副本，直接修改不生效，改用快照显式保存。已有用户覆盖会影响默认配置；核对当前环境与保存结果，必要时在页面恢复当前环境默认值并保存。

仅使用核心库时，已有网络对象不会自动改变 baseUrl。收到变更通知后由宿主替换对应 Service；正在执行的请求保持旧地址。参见 [页面与网络](docs/ui-and-network.md)。

使用 1.2.0 可选路由时，确认已注册 `UrlRoutingInterceptor`，请求带有 `RouteKey`，业务键和来源 Base URL 匹配。只添加依赖不会启用路由；已进入拦截器的请求沿用进入时的配置，后续受管请求才读取新配置。完整步骤见[网络路由](docs/network-routing.md)。

### 管理页只读或正式包仍能切到开发环境

`setFixedEnvironment("production")` 会使核心和页面只读，仅使用包内指定环境。2.0 的 `MultiUrlManager.install(this)` 也默认锁定生产环境。需要切换的调试包应使用 `MultiUrlManager.install(this, allowSwitching = true)`，并在新进程初始化；同一进程不能用重复初始化更换运行模式。

普通模式下，Release 覆盖安装仍会保留已有选择；修改 `defaultEnvironment` 或仅替换 Release 的同名 JSON，不能强制已有用户切换到生产环境。2.0 默认安装会跳过设备数据，并校验唯一的生产环境和所有必选地址。请核对[正式包配置](README.md#正式包固定生产环境)。

### 地址无法保存

只接受有效 HTTP(S)，不能包含用户名密码、query、fragment；端口必须有效。批量数据不能有重复候选或同组多选；requiredKeys 必须有选择。保存冲突表示草稿 revision 过期，应重新加载再编辑。

STORAGE 失败不能视为成功。保留草稿，检查应用内部存储空间、文件权限与诊断。写入结果无法确认时后续写入会暂停，应重新读取状态或重启确认后再编辑。不要通过清空用户数据掩盖写入失败。

### 升级后出现历史配置或损坏状态

旧记录没有环境身份，会进入 `legacy` 环境，首次保持旧地址。原 SharedPreferences 保留作迁移前备份；1.1 后续修改不会回写旧备份。全部旧记录无效或新状态损坏时需要明确处理，不静默切换默认服务器。备份、恢复与降级限制见 [迁移](docs/migration-1.1.md)。

### Gradle、SDK 或 Java 错误

接入自己的 App 时，`minSdk` 至少 24；当前 AndroidX 传递依赖的元数据要求 `compileSdk` 至少 35、AGP 至少 8.6.0。`checkDebugAarMetadata` 错误应按首个错误核对这两项，不能只提高 `minSdk`。这些最低要求不代表所有版本组合都已验证。

本仓库已验证 JDK 17、Gradle 8.14.3、AGP 8.13.0 与 SDK 36。开发本仓库时使用项目 Wrapper，确认 Android Studio Gradle JVM 和命令行 JAVA_HOME 指向可用 JDK 17；`local.properties` 仅保留本机 SDK 路径。不要用删除全局缓存或刷新全部依赖作为通用修复。

构建首次错误比末尾失败摘要更有用。一次构建没有输出时检查原进程，不重复启动。完整入口见 [开发](docs/development.md)。

### 混淆或发布消费问题

先生成本轮本地 Maven 候选，再构建独立消费 fixture，避免用源码 project 依赖代替 AAR 验收。状态序列化使用显式字段映射；不要添加全包 keep 掩盖真实字段/反射问题。混淆编译通过后仍要运行 minified 仪器测试。

CI required 失败时检查 quality 与两个设备矩阵的结果；设备输出必须有完整测试终态。发布中断先查 deployment ID，禁止重复上传同版本。参见 [CI 与发布](docs/ci-and-release.md)。
