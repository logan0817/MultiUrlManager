# 开发与验证

只想接入 SDK 时，从[基础教程](../README.md#快速接入)开始。本页供修改框架、示例或文档的维护者使用。[架构决策与历史验收](plans/v2.0.0-implementation-plan.md)记录了本地测试范围与限制。

## 2.0 模块与职责

| 改动 | 从哪里看起 | 需要保持的行为 |
| --- | --- | --- |
| 初始化、查询、状态流 | [MultiUrlManager](../library-android/src/main/java/com/logan/multiurlmanager/library/MultiUrlManager.kt) 和 [ConfigurationSnapshot](../library-android/src/main/java/com/logan/multiurlmanager/library/ConfigurationSnapshot.kt) | 安装与就绪分开。修改备注不触发生效地址通知 |
| 草稿与持久化 | [UrlEditor](../library-android/src/main/java/com/logan/multiurlmanager/library/UrlEditor.kt) → [BaseUrlManager](../library-android/src/main/java/com/logan/multiurlmanager/library/BaseUrlManager.kt) → [StateStore](../library-android/src/main/java/com/logan/multiurlmanager/library/internal/StateStore.kt) | 按 revision 检查冲突，成功落盘后发布。写入结果不确定时保护已有数据 |
| 网络请求 | [UrlRouter](../library-okhttp/src/main/java/com/logan/multiurlmanager/okhttp/UrlRouter.kt) → [UrlRoutingInterceptor](../library-okhttp/src/main/java/com/logan/multiurlmanager/okhttp/UrlRoutingInterceptor.kt) | 每个请求读取同一份路由表，路径编码、请求体和上下文应一致 |
| 管理页 | [入口与结果](../library-ui/src/main/java/com/logan/multiurlmanager/library/UrlManagerUi.kt) → [Activity](../library-ui/src/main/java/com/logan/multiurlmanager/library/BaseUrlManagerActivity.kt) · [资源目录](../library-ui/src/main/res/) | 草稿与已保存状态分离，取消不落盘，加载、固定模式与旋转恢复要可区分 |
| 宿主接入 | [Application](../app/src/main/java/com/logan/multiurlmanager/App.kt) · [打包配置](../app/build.gradle.kts) · [独立消费者](../fixtures/consumer/app/build.gradle.kts) | 同时检查源码接入和 Maven 制品接入，Debug 与正式包应按宿主策略加载配置 |

两个可选模块各自依赖核心。核心不包含界面和网络依赖。保留 1.x 入口是为了兼容已有调用方。修改这些入口前，核对历史版本 **ABI**，即旧代码编译后实际调用的类名和方法签名。

## 本地验证顺序

从仓库根目录运行。使用 JDK 17、SDK 36 和项目 Wrapper。核心字节码目标为 JVM 11，其他模块为 JVM 17。Windows 将 `bash ./gradlew` 换成 `gradlew.bat`。

**1. 先检查文档和脚本。** 本地文件、章节链接、中英文首页和可选模块的依赖版本、配置文件和示例格式在这里检查，Kotlin 示例另见第 3 步。

```bash
python3 -B scripts/ci/check-docs.py
python3 -B -m unittest discover -s scripts/ci -p 'test_*.py'
```

**2. 验证代码与打包。** 修改公开 API 时，先生成本地 Release 制品再检查 API。新建基线前应先确认变更是否兼容，不能直接重写基线让检查通过。

```bash
bash ./gradlew :library-android:testDebugUnitTest :library-okhttp:testDebugUnitTest
bash ./gradlew :app:lintDebug :library-android:lintDebug :library-ui:lintDebug :library-okhttp:lintDebug
bash ./gradlew :app:assembleDebug :app:assembleDemo :app:lintDemo :app:assembleRelease publishReleasePublicationToCiRepository
python3 -B scripts/ci/check-release-apk.py
python3 -B scripts/ci/check-api.py
```

[APK 校验脚本](../scripts/ci/check-release-apk.py) 使用 `ANDROID_HOME` 下的 Build Tools 36.0.0，检查三个变体的包名、版本、调试标志、管理页与实际配置。Debug 与 Demo 共享 [页面入口](../app/src/switchable/) 和调试地址，只有 Debug 允许调试。Release 独立核对生产地址清单。分发步骤见 [Demo 下载与验收](ci-and-release.md#demo-下载与验收)。

**3. 用独立应用编译文档代码。** 这个工程依赖 `build/ci/maven` 中的真实制品。更新库后先重新执行第 2 步的本地发布命令。

```bash
bash ./gradlew -p fixtures/consumer :app:assembleDebug :app:assembleMinified :app:assembleMinifiedAndroidTest :production:assembleMinified :production:assembleInvalid
```

[生产验收宿主](../fixtures/consumer/production/build.gradle.kts) 只依赖核心和网络模块。正常变体复用 Demo 的 Release JSON，错误变体缺少必选的登录地址。每个变体在干净设备运行两次，第一次写入损坏的设备状态，第二次验证冷启动后该文件未被改写。Retrofit 与 OkHttp 的末端拦截器记录完整 URL 并返回本地响应。初始化失败时两种请求都应在到达该拦截器前失败。上述检查随候选设备测试自动运行。

**4. 验证实际行为。** 根据改动检查设备场景。网络变化关注排队期间切换、标签冲突、鉴权顺序和编码路径。页面变化检查搜索、取消、保存、冲突、旋转、深浅色与系统栏。存储变化使用 [升级夹具](../fixtures/upgrade/) 覆盖 1.0.6、1.1.0、1.2.0 和 1.3.1，确认保留数据。R8 编译通过后还需要运行压缩版消费测试。

完整测试 APK、升级变体和设备矩阵以 [CI 配置](../.github/workflows/ci.yml) 为准。产物在 [artifacts.py](../scripts/ci/artifacts.py) 中登记，设备终态由 [instrumentation.py](../scripts/ci/instrumentation.py) 解析。记录版本、设备、测试数、跳过项和失败复跑情况。构建成功只证明相应构建步骤完成。

## 怎么更新教程

面向首次使用本库的 Android 开发者。首页包含常用 API、分变体配置、安装、管理页与网络接入。进阶场景单独说明，代码注释优先解释调用时机、状态来源和失败处理。省略 Gradle 同步、清单注册和协程基础。

- 首次接入的 JSON 和地址预期写在中英文首页。同步修改 [ConfigurationTest](../library-android/src/test/java/com/logan/multiurlmanager/library/ConfigurationTest.kt)。测试读取原文，并另外核对进阶配置和 1.3.1 中英文配置。增加新的 JSON 来源时，更新 [Gradle 测试输入](../library-android/build.gradle.kts)。
- 完整 Kotlin 示例保留 import 和必需声明。新增、拆分或移动示例时检查 [prepareReadmeExamples](../fixtures/consumer/app/build.gradle.kts) 的文件清单和预期数量。2.0 代码块按独立包编译，1.3.1 同一教程内的代码块共享包。生成文件位于 `fixtures/consumer/app/build/generated/readme/kotlin/`，修复应写回原文。
- 文档中的 Gradle 片段、XML、Java 片段和单行调用不属于 Kotlin 示例编译范围。需要核对真实宿主时看 [Kotlin 网络示例](../app/src/main/java/com/logan/multiurlmanager/NetworkIntegrationExample.kt) 和 [Java 网络示例](../app/src/main/java/com/logan/multiurlmanager/RoutingJavaIntegrationExample.java)。
- Demo 的安装包由构建生成，不把 APK 或 AAB 存入源码目录。检查[首页体验步骤](../README.md#demo)中的变体、安装包路径和截图，与 [Debug 配置](../app/src/debug/assets/base_urls_config.json)及实际页面保持一致。旧版教程的源码链接固定到对应版本标签。
- 版本升级同步检查 `gradle.properties`、中英文入口、各模块依赖、[迁移说明](migration-2.0.md) 和 [更新记录](../CHANGELOG.md)。[1.x 开发记录](development.md)保留旧命令和发布证据。
