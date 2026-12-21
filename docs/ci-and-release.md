# CI 与发布

当前稳定版 **2.0.0** 已发布到 Maven Central。查看 [2.0.0 发布记录](#200-正式发布记录)、[本地构建与验收](maintaining.md)或[发布前置条件](#发布前置条件)。

## 2.0 验证范围

以 [CI 工作流](../.github/workflows/ci.yml)、[候选清单生成器](../scripts/ci/artifacts.py) 和 [设备测试入口](../scripts/ci/run-instrumentation.py) 为准。以下是验收要求，实际结果需核对对应提交。

| 环节 | 核对内容 |
| --- | --- |
| quality | 文档、脚本、JVM、Lint、Demo、三份 Release 制品、API 基线、Kotlin/Java 消费、R8 和升级夹具 |
| device | API 24 和 36 各自下载同一份候选。schema 4 包含 15 套件、41 个 APK，覆盖核心、管理页、网络、Demo、压缩消费、生产配置正常与缺失时的冷启动和重启，以及四个历史版本的 Debug 和 Release 升级 |
| required | 汇总同轮结果。构建成功不能替代设备运行，旧版结果不能替代当前候选 |

2.0 批次必须包含 `io.github.logan0817` 下同版本的 `multiurlmanager`、`multiurlmanager-ui` 和 `multiurlmanager-okhttp`。两个可选模块分别依赖核心，不互相依赖。正式号使用 `X.Y.Z`，当前脚本另外支持开发后缀 `-SNAPSHOT`。

### Demo 下载与验收

| 用途 | 变体 | 分发与校验 |
| --- | --- | --- |
| [公开体验包](../README.md#demo) | `demo` | 包名 `com.logan.multiurlmanager.demo`，可切换、不可调试。GitHub Release 附 APK 和校验文件，不受 Actions 保留期影响 |
| 开发测试 | `debug` | main 推送后从同轮候选 `apk/app.apk` 提取 `demo-<版本>-debug-<attempt>`，沿用仓库默认保留期。完整候选保留 14 天，设备验收以同轮 required 为准 |
| 生产策略示例 | `release` | 不可切换、不可调试，不含管理页，验证包内生产配置 |

公开体验包单独验收。CI 构建未签名包并检查内容，设备矩阵使用 Debug。三种 APK 均不参与 Maven Central 发布。

1. 从拟分发的提交按[维护指南](maintaining.md#本地验证顺序)构建，取 `app/build/outputs/apk/demo/app-demo-unsigned.apk`。记录源码提交、版本和对应 CI。2.0.0 的独立体验变体于库发布后补充，原始 `v2.0.0` 标签不含该变体。
2. 在受控环境使用 Android Build Tools 的 `apksigner` 和独立 Demo 密钥签名。执行 `apksigner verify --print-certs`，核对证书 SHA-256 为 `75af76f2465a17df5305de745757f7fe82dd42244c8f6a4e6a78836d182c0ff8`。更新时沿用同一证书并递增版本码。签名材料不进入 Git 或工作流产物。
3. 在隔离设备验证与 Debug 共存、订单单独切换、整套切换、重启和切回原环境。用签名后的 APK 生成 `MultiUrlManager-Demo-<版本>.apk.sha256`，与同名 APK 一起添加到对应 Release。保留已有版本附件。
4. 从公开链接重新下载，核对 SHA-256 与签名。同步更新中英文首页链接、二维码和演示画面。二维码直接编码该版本的 APK 链接，发布前用扫码工具反向确认。

### 2.0 发版检查

1. **确认版本和文档。** 冻结时同步 `gradle.properties`、中英文首页、[管理页](editor.md)和[网络接入](routing.md)的版本。检查[迁移指南](migration-2.0.md)、[本地接入](local-setup.md)、[排查指南](../TROUBLESHOOTING.md)与[更新记录](../CHANGELOG.md)中的版本说明。公开仓库可用后再更新稳定版入口，保留 1.x 历史记录。
2. **检查模块依赖。** `artifacts.py` 在生成和复核候选时检查 POM 与 Gradle 模块元数据。核心不依赖本项目的可选模块，UI 和 OkHttp 各自只依赖同版本核心。POM 的核心依赖须对编译可见。声明了 Gradle 元数据的 POM 必须有对应 `.module` 文件，库的编译和运行变体都要核对。
3. **核对发布文件。** 当前每个坐标有 AAR、POM、源码 JAR、Javadoc JAR 和 `.module`，共 15 份。每份原件和对应签名各附四种校验和，签名包共 150 个条目。核对具体文件名、内容和签名，数量仅供交叉检查。`test_central.py` 使用临时密钥和模拟的 Central 响应验证这条路径。
4. **核对受测来源。** 本地试构建可验证正式版本的文件名、依赖和 R8 消费。实际发行仍按[发布前置条件](#发布前置条件)核对正式提交、同轮 CI 和设备结果。

## 1.3.1 普通验证

以下数量是 1.3.1 发版时的范围。

1.3.1 发版时源码与 Maven Central 稳定版均为 `1.3.1`，Demo versionCode 为 `10`。正式候选 `b207937` 的 [main CI #31 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/43001113961) 完整通过 quality、API 24/36 和 required；两端各 64 项测试、36 个升级阶段、零跳过。下述 1.3.0 CI 与发布记录属于历史发行证据。1.3.0 正式候选提交 `1825626` 的开发分支 [CI #27](https://github.com/logan0817/MultiUrlManager/actions/runs/42975843616) 与 [main CI #28](https://github.com/logan0817/MultiUrlManager/actions/runs/42978138859) 均完整通过 quality、API 24/36 和 required。此前 `1.3.0-SNAPSHOT` 的开发验收与历史边界见 [1.3.0 计划](plans/v1.3.0-implementation-plan.md)。

CI 覆盖 PR、main push、merge_group 与手动验证，使用标准 Ubuntu 24.04、JDK 17。1.3.0 工作流另配置 `feat/v1.3.0-development` 分支 push，便于获授权后收集 API 24/36 结果；配置触发条件不等于本轮已获推送或云端执行授权。使用开发分支 push 验收时避免同时触发等价 PR 验证。PR 新提交取消该 PR 旧运行；非 PR 按 run ID 独立分组，避免同一 main 分支的后续提交替换此前 pending 验证。发布单独串行，不取消正在执行的发布。

quality 显式初始化 SDK 命令路径，并创建仅包含 `android-36` 平台的临时 SDK 视图，复用已安装的构建工具和已接受的许可。这样运行器预装 API 37 等新平台时，不会改变 Lint 的最高平台判断；所有 Lint 检查保持启用。升级项目 SDK 基线时须同步该步骤。设备 job 仍分别使用 API 24/36 的完整模拟器环境。

| job | 内容 | 超时 |
| --- | --- | --- |
| quality | Python 脚本测试（含真实临时 GPG 密钥）、文档/图片/JSON/XML、actionlint、JVM（含 README JSON）、Lint、Debug/Release、仪器 APK、本地 Maven、publication/项目批次名、1.0.6/1.1.0/1.2.0 核心及 1.2.0 网络公开 ABI、Kotlin/Java 源码及旧二进制消费、真实双制品 AAR/R8 与中英文 README Kotlin 示例编译 | 30 分钟 |
| device / API 24、36 | 下载同轮候选，校验身份与摘要，安装应用/库/混淆消费 APK，执行 10 套件、30 APK 的仪器测试及 1.0.6/1.1.0/1.2.0 Debug/Release 真实旧库覆盖升级，共 36 个升级阶段 | 各 35 分钟 |
| required | 总是汇总 quality、device 的结果；失败、取消、跳过均不通过 | 5 分钟 |

设备矩阵 `fail-fast: false`，收集两端结果，不在设备 job 重建应用。`google_apis;x86_64` API 24/36 镜像已在云端完成下载、启动和测试执行；不能把设备启动成功视为测试通过，仍须核对该提交全部套件与 required 的终态。

仓库维护者可把 `CI / required` 作为预期的分支保护入口，实际 GitHub UI 显示名以首次运行结果为准；首次启用需核对再配置。工作流不会自行修改分支规则、合并队列、环境审批或仓库权限。

Actions 固定完整 SHA，checkout 不保留写凭据，PR 不使用 secrets，也不使用 pull_request_target 执行 PR 内容。Gradle 缓存仅由 setup-gradle 管理，v6 显式使用 `cache-provider: basic`；仅 main push 可写，开发分支、PR、合并队列和手动运行只读。没有额外 Build Scan 或付费缓存服务上传。缓存未命中仍执行完整任务。

## 公开 ABI 门槛

[check-api.py](../scripts/ci/check-api.py) 分别检查 2.0 核心、管理页和网络的公开基线。旧版核心中的页面类型迁至 UI，校验旧基线时合并两个模块。检查使用固定 SHA-256 的 Maven Central 原始 AAR，并将仓库基线和当前 Release AAR 分别与发行文件对照。

| 历史版本 | 核心公开类 / 成员 | OkHttp 公开类 / 成员 |
| --- | --- | --- |
| 1.0.6 | 17 / 105 | 无 |
| 1.1.0 | 27 / 239 | 无 |
| 1.2.0 | 27 / 261 | 3 / 25 |
| 1.3.1 | [39 / 365](api-baseline-1.3.1.json) | [3 / 25](api-baseline-1.3.1-okhttp.json) |

1.3.1 基线增加文件交换类型。两个 OkHttp 发行文件内容相同，仍分别校验坐标和摘要。独立 compatibility 工程以 1.1.0、1.2.0 和 current 编译 Kotlin/Java，再运行于 current AAR。ABI 对比不验证设备数据。1.3.1 的升级夹具还覆盖新增内置环境与本地 ID 冲突后的保存和二次启动。各 API 共 54 个升级阶段。

## 同轮候选与测试判定

`scripts/ci/artifacts.py` 生成 `build/ci/candidate/manifest.json`，记录实际受测 SHA、PR head、event、run ID、attempt、版本、工具链、APK 包名/runner 与逐文件 SHA-256。2.0 使用 schema 4，含管理页和 1.3.1 升级套件。1.3.x 使用 schema 3，旧 schema 仅用于对应历史版本。

设备只下载 artifact `candidate-<run-id>-<attempt>`，核验身份、文件摘要与必需套件，拒绝未声明文件或越界路径。不能从历史成功运行补取缺失产物。

`scripts/ci/run-instrumentation.py` 安装 APK 并保存输出。解析器同时要求非零测试数、全部用例终态、成功摘要与唯一成功 instrumentation 终态；断言失败、崩溃、截断、零用例、全部跳过均失败。adb 退出码为 0 本身不构成通过。

报告保留 14 天：JVM/Lint、各 API 测试文本、logcat、错误诊断。采证失败不覆盖测试原始结论。取消时尽力上传，强制停止不保证产物一定可用。部分重跑不能复用上一次 attempt 的候选：发生暂态环境失败时使用 **Re-run all jobs**，不能仅重跑 device。当前不自动重试测试；定位为环境故障后由维护者确认再重跑，不能用重跑掩盖断言失败。

## 发布前置条件

本机发布与可选云端发布共用以下候选门槛：

1. `APP_VERSION_NAME` 为对应正式版本，不能含 SNAPSHOT；消费 fixture 使用同一版本。
2. tag 指向 main 上提交，且该 SHA 有完整成功的 main push CI，两个设备矩阵与 required 均已完成。
3. CI 候选仍在保留期内，对应版本的所有制品均包含 AAR、POM、sources、javadoc；版本、许可证、SCM 与依赖准确。1.1.0 历史候选仍按当时的单制品范围核对。

## 可选云端发布（未启用）

当前日常发布采用下文的本机流程，本节仅在未来明确选择云端发布时适用。发布工作流分为 `upload` 和 `publish` 两次显式手动操作，每次都输入同一正式版本的 `vX.Y.Z` tag。默认 `upload` 只上传并验收到 `VALIDATED`，不会正式发布；`publish` 必须指定此前验收的 deployment ID，不能隐式新建上传。两次操作都必须满足：

1. `release` environment 已由维护者设置保护和审批；仓库套餐是否支持需实际核实。未设置保护并不会自动获得人工审批，启用前必须确认。
2. 仅在该 environment 配置 `CENTRAL_USERNAME`、`CENTRAL_PASSWORD`、`SIGNING_KEY_BASE64`、`SIGNING_PASSWORD` secrets，并设置公开变量 `SIGNING_FINGERPRINT` 为预期发布密钥的完整 40 或 64 位十六进制指纹。签名私钥为 ASCII 或二进制私钥文件的 base64，不写入仓库或 artifacts。上传会显式选钥，并逐文件验签核对主钥或签名子钥指纹；导入成功本身不代表签名身份正确。

发布 workflow 仅允许从 main 发起。无凭据的 source job 验证 tag、版本、祖先关系与 CI 来源；经环境审批后 publish job 下载所选 CI 的同一候选，重新核验 manifest，使用临时 GPG 目录签名，并通过 [Central Portal API](https://central.sonatype.org/publish/publish-portal-api/) 上传固定文件，不重新编译。

`upload` 采用 USER_MANAGED，批次名为 `io.github.logan0817-MultiUrlManager-<version>`，2.0 按三个坐标核验，1.2.x 和 1.3.x 按核心与网络两个坐标核验，1.1.0 保留单坐标恢复。取得 deployment ID 后轮询状态，在 VALIDATED 核对 ID、坐标和部署文件与受测候选一致，然后结束。Central 可同时返回同一坐标的基础 purl 与 `?type=aar` purl，校验接受二者及其组合，仍拒绝重复、其他类型、业务库或版本；VALIDATED 的坐标为空也会失败。审核完成后，再以 `action=publish`、同一 tag 和该 deployment ID 调度工作流；重新核验候选与部署内容后才调用正式发布 API。PUBLISHED 响应可能不再提供组件 purl，此时仍要求原 deployment ID 一致，并逐个下载公开 AAR/POM/JAR/module 与受测候选对比 SHA-256；文件不可用或内容不一致均失败，不能只依据状态成功。[Central 官方 API](https://central.sonatype.org/publish/publish-portal-api/) 明确区分上传、VALIDATED 和正式发布。

普通 CI 不含生产凭据，候选签名前后内容不改动。临时签名材料随临时目录删除；`release-status` artifact 只保留公开签名包、完整指纹、deployment ID、公开状态与验证结果，不包含私钥或口令。

## 默认本机发布流程

本项目默认使用本机发布。三个 Android 库通过 Gradle `maven-publish` 生成候选，经 CI 验收后对同一份文件签名，再按授权上传。可选的 [Release 工作流](../.github/workflows/release.yml) 不参与默认流程。

| 配置 | 本机配置 | MultiUrlManager 对应入口 |
| --- | --- | --- |
| Central Portal token | 用户级 `mavenCentralUsername` / `mavenCentralPassword` | 继续保存在本机用户级配置，仅供受控的本机上传与查询使用；不是网站登录密码，不上传至 GitHub |
| GPG 选钥 | `signing.gnupg.keyName` 完整指纹、本机 keyring | 本机签名直接复用，核对完整指纹；私钥保留在本机 keyring |
| GPG 程序与目录 | `signing.gnupg.executable` / `signing.gnupg.homeDir` | 离线准备按需复用；口令由 GPG agent 处理 |
| 发布阶段 | 上传 USER_MANAGED 后人工正式发布 | 上传已签名候选，核对 VALIDATED 后在原 deployment 正式发布 |
| 批次名 | namespace、项目名、版本 | `io.github.logan0817-MultiUrlManager-<version>` |

同账户不代表两个项目自动使用同一签名密钥。维护者应核对预期指纹与有效 token；仓库内离线签名脚本不会读取、复制或改写用户级 Central 凭据。本机 GPG agent 负责私钥解锁，不为本流程导出私钥或向 GitHub 配置签名口令。

离线检查真实 Gradle publication 与批次名，不签名、不上传，SNAPSHOT 也可执行：

```bash
bash ./gradlew verifyCentralDeploymentName
```

需要提前检查本机签名时，使用已经封存并核验摘要的**正式版本候选目录**，确保项目 `APP_VERSION_NAME` 与候选版本一致，并沿用用户级 `~/.gradle/gradle.properties` 的配置：

```properties
signing.gnupg.keyName=<完整发布密钥指纹>
```

```bash
bash ./gradlew prepareCentralBundle \
  -PcentralCandidateDir=/absolute/path/to/candidate \
  --no-configuration-cache
```

该任务只生成 `build/central/multiurlmanager-<version>.zip`，逐文件核对 GPG 签名及完整指纹，并为文件和签名生成 MD5/SHA-1/SHA-256/SHA-512。可用 `SIGNING_FINGERPRINT` 环境变量代替 `signing.gnupg.keyName`；GPG 程序可用 `GPG_EXECUTABLE` 指定。它不重新构建、不读取 Central token、不联网上传，也不会将本地 manifest 当作成功云端 CI 的证明；不能绕过正式发布的 main CI 来源检查。1.1.0 已通过独立上传和正式发布操作完成发行；若以后改为 SNAPSHOT，任务会在签名前拒绝执行。已存在的 ZIP 不自动覆盖，须先核对旧包。

日常发布按以下顺序执行：

1. 确认上述发布门槛，选定 tag 对应的成功 main CI run 和 attempt，下载该轮 `candidate-<run-id>-<attempt>`；核对归档摘要、manifest 身份与逐文件摘要，不能用本机重编译替换受测文件。
2. 对该候选执行上述 `prepareCentralBundle`，核对批次名、Maven 坐标与完整签名指纹，保留签名 ZIP。
3. 在 [Central Portal](https://central.sonatype.com/publishing) 上传签名 ZIP，采用 USER_MANAGED。也可由维护者在本机通过 [官方 Publisher API](https://central.sonatype.org/publish/publish-portal-api/) 上传；仓库内 `publish-central.py` 的默认远端入口使用云端内存签名配置，不直接读取用户级 Gradle token，不能把该入口当作本机 GPG 上传命令。
4. 保存 deployment ID；达到 VALIDATED 后核对部署内容与签名包一致，再对该 deployment 执行正式发布。中断时先查原 ID，不重复上传同版本。
5. 确认 PUBLISHED，下载公开 Maven 文件、签名和校验和，与受测候选及签名包比对；再用仅依赖公开 Maven Central 的独立宿主验证构建、R8 和设备消费。

本机发布的留存材料为候选身份、签名指纹、deployment ID、公开文件摘要和验证结果；原始设备日志及本机操作辅助文件放在忽略目录。凭据不进入源码、日志或发布包。1.1.0 已完成这条流程，无需再次上传或正式发布。可选云端流程的 `action`、environment 和 secrets 要求不适用于上述 Portal 手动操作。

本机入口使用 GPG agent，不读取传统 `signing.keyId`、`signing.password`、`signing.secretKeyRingFile`，也不把 `signing.gnupg.passphrase` 当作口令来源。云端口令仅经 stdin 传入隔离签名进程，不写入命令行或日志。[Gradle 签名文档](https://docs.gradle.org/8.14.3/userguide/signing_plugin.html) 说明了标准 GPG 配置与 agent 的关系。

## 2.0.0 正式发布记录

2026-12-21，标签 [v2.0.0](https://github.com/logan0817/MultiUrlManager/tree/v2.0.0) 指向提交 `bb07d8e589d1d7e2ee889292ca16784643716ed0`。[main CI #33 第 2 次运行](https://github.com/logan0817/MultiUrlManager/actions/runs/50738020711/attempts/2) 的 quality、API 24、API 36 与 required 全部通过。首次运行在解析构建依赖时遇到 Maven Central HTTP 429，随后在同一提交上完整重跑。

- 云端候选包含 15 个套件、41 个 APK 和三个 Maven 制品。API 24 与 36 各通过 68 个功能用例、4 次生产验证和 54 个升级阶段，零跳过。
- 原始候选 `candidate-50738020711-2.zip` 的 SHA-256 为 `c831c1d96e2c49cc421c2a9b1ab00f703cc1ecd08a0419c30e72076d7f697c62`。直接签署该候选中的 15 个发布文件，签名包 SHA-256 为 `97e66318f45bcb4b517a46ed7d2ecc8ccdbd530dab4ac0aa1ee512a553354254`。
- 批次 `io.github.logan0817-MultiUrlManager-2.0.0` 使用 `USER_MANAGED`。部署 `ac47e5a5-b000-4390-8409-633a56a0e54e` 通过 `VALIDATED` 验收后发布，最终状态为 `PUBLISHED`。
- 公开[核心](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager/2.0.0/)、[管理页](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager-ui/2.0.0/)与 [OkHttp](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager-okhttp/2.0.0/) 共 150 个文件与签名包逐字节一致。15 份公开签名均使用指纹 `8BB25F160F45FD8919DC985A152B32281C3E9240` 验证通过。
- 发布后，独立宿主仅从 Maven Central 解析本项目依赖，三个 AAR 的 SHA-256 与公开文件一致。Debug 和 R8 构建、36 个 Kotlin 文档示例编译通过。API 24 与 36 模拟器各通过 1 项压缩版集成测试、4 次生产配置验证。首次 API 36 模拟器在安装前退出，重新启动后用同一批 APK 验证通过。
- 发布收尾追加独立体验包 [MultiUrlManager-Demo-2.0.0.apk](https://github.com/logan0817/MultiUrlManager/releases/download/v2.0.0/MultiUrlManager-Demo-2.0.0.apk)，包名为 `com.logan.multiurlmanager.demo`，SHA-256 为 `b48072c9382d458f158070aafbb3a374e56be4e600594e189fe1a0a80b172b77`。它使用独立签名、关闭调试但保留环境切换，并在 API 24 隔离模拟器上验证了安装、单业务切换、整套环境切换、重启和与原 Debug 包共存。签名材料不进入 Git。

## 1.3.1 上传与正式发布记录

2026-11-11，使用成功 main CI 的原始候选完成本机签名、Central 上传验收及正式发布，未重新构建替换受测 Maven 文件。

- tag `v1.3.1` 固定提交 `b2079375762c6dbfc8d83dfec0ea60e753461cb1`，对应 [main CI #31 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/43001113961)。quality、API 24/36 和 required 全部成功；每端 64 项测试、36 个升级阶段通过，零跳过。首轮 #30 的 API 24 输入可视性失败及修复见[开发记录](development.md#131-本地发布准备2026-11-11)。
- 原始候选 `candidate-43001113961-1` 的 ZIP SHA-256 为 `dab30a361ddba15ed2676f110c4c6383bba87482ff757fe7feb022a62a4de5d9`；本机核对 80 个文件摘要、10 套件、30 APK 和两个 1.3.1 Maven 制品通过。
- 复用完整签名指纹 `8BB25F160F45FD8919DC985A152B32281C3E9240`。签名包 `build/central/multiurlmanager-1.3.1.zip` 的 SHA-256 为 `bb23da9c4175161205b93fba79789e1b6ea2493c1af6e91dae26c8a4047c2737`；10 份签名验签通过，共 100 个条目。
- 批次为 `io.github.logan0817-MultiUrlManager-1.3.1`，采用 USER_MANAGED，原部署 ID 为 `fa460f2d-ea24-452b-8096-c6279fe07b61`。VALIDATED 阶段坐标与版本匹配，全部 100 个部署文件与签名包逐字节一致。
- 对同一部署执行一次正式 publish，最终状态 PUBLISHED。公开[核心](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager/1.3.1/)与 [OkHttp](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager-okhttp/1.3.1/) 的 100 个文件与原签名包逐字节一致，10 份公开签名验签通过。[GitHub v1.3.1 Release](https://github.com/logan0817/MultiUrlManager/releases/tag/v1.3.1) 已公开并标记 Latest。

PUBLISHED 查询返回空 purls 和 `Deployment components info not found`，延续历史发布后的元数据表现。结果依据原部署 ID、PUBLISHED 终态及完整公开文件与签名核验，未放宽 VALIDATED 阶段的坐标要求。原始记录在忽略目录 `build/verification/release-1.3.1/` 与 `build/verification/v1.3.1-release-candidate/`；恢复只查询原部署，不重复上传版本。

公开文件独立消费使用从官方 Maven Central 下载且逐字节核验的两个 1.3.1 AAR；核心 SHA-256 为 `01e95041f68a5e504bf3443dfb4c3317edb435ab572b87b9cdab88eb45b2c792`，OkHttp 为 `de6a423019da48c6bb0b2b8221627ad6b8da78f4ea82e3afc76c45d8c017da13`，与同轮候选一致。Debug、R8、测试 APK、14 份完整文档 Kotlin 示例及 Java 交换调用构建通过（113 项任务，111 执行、2 增量复用，1 分 48 秒）。Android 16 / API 36 真机完整消费 1 项通过、零跳过（2.937 秒），覆盖混淆后的持久化重读、空配置兼容、配置交换、实际路由及管理页启动；测试后停止专用消费包并返回桌面。

本轮直接 Gradle HTTPS 解析遭遇 CDN 限流（404 及 Retry-After），未作为联网解析成功记录。发布制品使用已核验的官方公开下载暂存目录，其他 Central 依赖经临时本机只读 curl 转发下载；远端 HTTPS 证书校验保持开启，未使用源码工程或本地构建 AAR 替代。转发仅用于本轮忽略目录中的验收工程，测试后已停止，不修改项目或全局仓库配置。

## 1.3.0 上传与正式发布记录

2026-11-11，使用成功 main CI 的原始候选完成本机签名、Central 上传验收及正式发布，未重新构建替换受测 Maven 文件。

- tag `v1.3.0` 固定提交 `1825626c1c711063b3edb49034ef1b0e4ecbefc1`，对应 [main CI #28 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/42978138859)。quality、API 24/36 和 required 首轮全部成功；每端 63 项测试、36 个升级阶段通过。
- 原始候选 `candidate-42978138859-1` 的 ZIP SHA-256 为 `74b90e3123c8801c7e606d2b7b00f6915faac161fa2bd8c3bc0a74775b5101c5`；本机核对 80 个文件摘要、10 套件、30 APK 和两个 1.3.0 Maven 制品通过。
- 复用发布密钥完整指纹 `8BB25F160F45FD8919DC985A152B32281C3E9240`，仅以单次进程参数选钥，未修改全局配置或导出私钥。签名包 `build/central/multiurlmanager-1.3.0.zip` 的 SHA-256 为 `c0a514695e434cc51f2c1c0765c0e73f7713c9c3842a72f58fc8970c6b2c80df`；10 份签名验签通过，共 100 个条目。
- 批次为 `io.github.logan0817-MultiUrlManager-1.3.0`，采用 USER_MANAGED。原部署 ID 为 `14ce98a2-a0c4-4792-a0d8-d818c84e999f`。VALIDATED 阶段两个坐标匹配、errors 和 warnings 均为空；下载核对全部 100 个部署文件与签名包一致。
- 后续对同一部署执行一次正式 publish，最终状态 PUBLISHED。公开 [核心](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager/1.3.0/) 与 [OkHttp](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager-okhttp/1.3.0/) 的 100 个文件与原签名包逐字节一致，10 份公开签名验签通过。

PUBLISHED 查询保留 `Deployment components info not found` 提示并返回空 purls，与 1.2.0 发布后元数据表现相同；发布成功依据原 deployment ID、PUBLISHED 状态和完整公开文件及签名核验，不放宽 VALIDATED 阶段的坐标校验。记录位于忽略目录 `build/verification/release-1.3.0/`，后续只查询原部署，不重复上传该版本。

公开依赖独立宿主仅从 Maven Central 解析两个 1.3.0 AAR，实际解析摘要与 CI 候选一致。Debug、R8、测试 APK、14 份完整文档示例及 Java 交换调用构建通过；红米 Android 16 / API 36 真机完整消费 1 项通过、零跳过（2.221 秒），覆盖混淆后的存储重读、空配置兼容、JSON 交换预览、真实路由及管理页启动。测试后停止两个专用包并返回桌面。本轮只安装消费验证包，不覆盖用户 Demo；完整 API 24/36 套件范围以原始 main CI #28 为准。

## 1.2.0 上传验收记录

2026-11-10，沿用 1.1.0 已验证的本机 Central token、GPG keyring 与 agent，对成功 main CI 的原始候选签名并上传；未导出私钥、未配置 GitHub 发布 secrets，未重新构建替换受测 Maven 文件。

- tag `v1.2.0` 固定 main 提交 `dd662cb64d787d76b3722a0f823db2cc70b79064`，对应 [CI #22 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/42779772691)。quality、API 24、API 36 和 required 全部成功；每端 42 项测试、24 个升级阶段通过，零跳过。
- 原始候选 `candidate-42779772691-1` 的 ZIP SHA-256 为 `82fd4dd1e8ed9496b551fc1ea34239e4c3ea8c73a57e9511ab6ee6e7a7e87650`，manifest 身份、72 个文件摘要、22 APK 与两个 Maven 制品均核验通过。
- 发布坐标为 `io.github.logan0817:multiurlmanager:1.2.0` 和 `io.github.logan0817:multiurlmanager-okhttp:1.2.0`，两个制品共 10 个 AAR/POM/JAR/module 文件，版本、依赖、许可证与 SCM 检查通过。
- 主签名指纹为 `8BB25F160F45FD8919DC985A152B32281C3E9240`，与 1.1.0 发布身份一致。签名包 `build/central/multiurlmanager-1.2.0.zip` 的 SHA-256 为 `5c7f400d41eb3adbb779a0cced93d3136fa8d825d024b55fbb0569a9aab31f86`，包含文件、签名及四种校验和共 100 条。
- 批次名为 `io.github.logan0817-MultiUrlManager-1.2.0`，采用 USER_MANAGED；deployment ID 为 `784636b0-1717-4fa0-a629-2d81d7de1c9a`，状态 VALIDATED，errors 为空对象、warnings 为空列表，两个坐标均匹配。
- 从原 deployment 下载的全部 100 个文件与固定候选签名包逐字节一致，10 份签名再次验证身份通过。上传验收阶段未调用 publish；随后在用户明确授权后对同一部署正式发布，公开核验结果见下文。

首次 Python HTTPS 上传在 TLS 握手时发生 EOF，堆栈确认连接尚未建立、HTTP 请求与上传内容未发出；失败记录保留。随后改用系统 curl、保持证书校验完成一次上传并立即保存 deployment ID。上传与核验的原始记录位于忽略目录 `build/verification/release-1.2.0/`。后续恢复只能查询和核验这个原部署，不能重复上传已发布版本。


2026-11-10，获授权后对原 deployment `784636b0-1717-4fa0-a629-2d81d7de1c9a` 执行一次正式 publish，最终返回 PUBLISHED。两个制品的公开 AAR/POM/JAR/module、签名和四种校验和共 100 个文件均与原签名包逐字节一致，10 份公开签名验签通过。公开目录：[核心](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager/1.2.0/) / [OkHttp](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager-okhttp/1.2.0/)。

PUBLISHING 后的查询曾返回空 purls 和 `Deployment components info not found`，最终 PUBLISHED 仍保留该元数据提示；本次以原部署 ID、完整公开文件和签名验证确认发布内容，未重复上传。此处理不放宽此前 VALIDATED 阶段的坐标核验。正式 publish 请求确认记录、公开文件及摘要保留在同一忽略目录，tag 与受测候选保持不变。


公开消费验证使用独立宿主，将 `io.github.logan0817` 限定从 Maven Central 解析，未配置本地 Maven 仓库或源码 project 替代。实际解析的核心 AAR SHA-256 为 `a17a749232ccdeab14c0b209493f10a2281409e8c2d219457d0b5d095a7335b5`，OkHttp AAR 为 `de6a423019da48c6bb0b2b8221627ad6b8da78f4ea82e3afc76c45d8c017da13`，均与原 CI 候选一致。Debug、R8 minified、仪器 APK 和中英文 10 份 README 示例编译通过（107 项任务，3 分钟）。一加 Android 13 / API 33 真机完整消费测试 1 项通过、零跳过（1.548 秒），覆盖混淆后的存储重读、真实路由和 RouteContext、管理页启动；安装与设备版本核验通过，测试后停止专用消费进程并返回桌面。发布后未重跑全部 API 24/36 套件，对应完整范围仍以原候选 CI #22 为准。

## 1.1.0 上传验收记录

2026-10-19，在用户授权范围内复用 FlowBus 最近发布使用的本机 Central token 与 GPG agent，上传本项目的固定 CI 候选；私钥未导出到 GitHub，凭据未写入仓库或发布包。

- tag `v1.1.0` 固定提交 `063c92cdeba2c513c40730f00dd7bf86963e8c01`，对应 [CI run 39211596505 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/39211596505)，quality、API 24、API 36、required 全部成功。
- 下载 artifact `candidate-39211596505-1`，ZIP SHA-256 为 `ba1d4e6c615b3e6476bdc3a9df0ba234c03592f3649ad56648a6c43863932b28`，manifest 身份和 43 个文件摘要全部通过。
- 主签名密钥指纹 `8BB25F160F45FD8919DC985A152B32281C3E9240`，已与本机保存的 FlowBus 1.2.0 公开 AAR 签名核对。
- 批次 `io.github.logan0817-MultiUrlManager-1.1.0`，deployment ID `6b499138-69fc-4180-a3bc-4832c9652ac3`，状态 VALIDATED，errors 与 warnings 均为空。
- 从该 deployment 下载的 5 份 Maven 文件、5 份签名及 40 份校验和共 50 个文件，与固定 CI 候选生成的签名包逐字节一致；签名身份再次验证通过。

上传仅执行一次，后续验证使用原 deployment ID 恢复查询；下载核验遇到一次 TLS EOF，查询重试后完成。实测发现并修复了 Central 返回基础与 AAR 两条 purl 时的过严断言，32 项本地脚本回归通过；后续脚本修复的云端结果以其对应提交的 CI 为准。原 tag 与受测 Maven 文件保持不变。

2026-10-19，发布脚本修复提交 `ac8cb24` 通过 [CI run 39217165952 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/39217165952) 的 quality、API 24/36 和 required 后，获授权对原 deployment 执行一次正式 publish，最终返回 PUBLISHED。从 [Maven Central 公开目录](https://repo.maven.apache.org/maven2/io/github/logan0817/multiurlmanager/1.1.0/) 下载的 50 个文件与原签名包逐字节一致，5 份公开签名验签通过。

本次 PUBLISHED 响应的 purls 为空，errors 中包含 `Deployment components info not found`；公开文件实际可下载且全部一致。因此发布后恢复路径允许已发布状态缺少组件列表，仍强制核对原 deployment ID 与全部公开 Maven 产物；新增接受元数据缺失、拒绝公开文件篡改两项回归，本地脚本共 34 项通过。此状态差异不用于放宽 VALIDATED 阶段或跳过公开下载验证。

公开依赖消费验证另建独立宿主，移除本地 Maven 仓库，并将 `io.github.logan0817` 限定从 `https://repo.maven.apache.org/maven2/` 解析。实际解析坐标为 `io.github.logan0817:multiurlmanager:1.1.0`，AAR SHA-256 为 `d4237ddba47f663b2c73f80f3a18e380fdea0b62d87ab5eda10813ca39a6e897`，与公开文件及受测候选一致。Debug、R8 minified、minified 仪器 APK 和中英文共 10 份 README 示例编译通过（107 个任务，1 分 11 秒）。连接原 Android 16 真机（API 36）后，安装上述公开依赖构建的 minified 应用及仪器 APK，持久化重读和管理页启动完整 1 项通过（2.273 秒），并通过严格终态解析。测试后已停止专用消费包并返回首页；此前完整页面与迁移结果见 [开发验证记录](development.md)。

2026-10-19 确认继续采用本机发布，不配置 GitHub 发布凭据。可选 `release.yml` 的环境保护、secrets 和签名上传链路尚未实测，不属于本次本机发布的未完成项。发布恢复修复提交 `800fdca` 的 [CI run 39221044260 / attempt 2](https://github.com/logan0817/MultiUrlManager/actions/runs/39221044260/attempts/2) 已通过 quality、API 24/36 和 required；首轮 API 36 的单击后出现长按菜单失败保留诊断，日志同期存在明显绘制延迟，代码与断言不变地完整重跑一次通过，暂态输入延迟为有证据支持的判断。

2026-10-19，[GitHub v1.1.0 Release](https://github.com/logan0817/MultiUrlManager/releases/tag/v1.1.0) 已正式公开并标记 Latest，说明包含功能、旧数据迁移、打包配置与验证边界。公开正文与审阅文案一致，tag 仍指向 `063c92c`，未上传 APK。后续 README 依赖说明修正提交 `7198ac3` 的 [CI run 39230266104 / attempt 1](https://github.com/logan0817/MultiUrlManager/actions/runs/39230266104) 已通过 quality、API 24/36 和 required；该文档修改不改变已发布 Maven 文件。

## 中断与恢复

本机 Portal 操作按上文保存并复用原 deployment ID；以下 `action` 参数与签名 secrets 指可选云端脚本。

上传不是可盲重试的幂等操作。已取得 ID 后保存于日志和 `release-status` artifact；上传验收中断后使用 `action=upload` 并填写原 `deployment_id` 继续查询，禁止重新上传同版本。正式发布或发布后核验中断，使用 `action=publish` 和原 ID 恢复；缺少 ID 会在任何上传前失败。若上传响应丢失而没有 ID，先在 Portal 查找部署并核对坐标；未查明前不留空重传。

Central 校验失败时保留 status.json 调查；PUBLISHED 但公开下载暂不可用时只能补查询/核验，不能覆盖已发布版本。已发布内容不可修改，修正使用新版本号。恢复流程会核验部署中的文件与所选 CI 候选相同，并下载 `.asc` 逐文件验证签名身份后才继续发布；恢复 upload/publish 仍需要 `SIGNING_KEY_BASE64` 和 `SIGNING_FINGERPRINT`。

流程不创建 tag、GitHub Release、公开演示 APK 或修改分支规则。演示 APK 签名和外部发布范围应单独明确。首次正式发布后应使用独立宿主仅依赖 Maven Central 解析正式坐标，保存依赖传递与设备消费证据；1.1.0 的公开解析与构建结果见上文，公开文件摘要一致不代替完整宿主集成。

## 云端验收清单

首次启用需实际核验冷/热缓存、故意失败、取消、fork PR、merge_group、required 跳过判定、API 24/36、artifact 下载与发布环境保护。远端触发、规则调整、凭据配置和正式发布按用户授权执行；本地实现不代表已执行这些操作。

没有可比云端运行数据前，不报告耗时或费用下降。后续分别记录排队、准备、构建、设备、传输、总耗时与任务分钟数。

设备矩阵额外执行专用升级夹具（`fixtures/upgrade`）：旧真实 1.0.6 AAR 与新版 AAR 的 Debug/Release 包使用相同夹具包名和测试证书，通过 `adb install -r` 保留数据。每种变体覆盖旧 JSON 默认、用户自定义、旧代码 provider 三种场景，每场景为旧版写入、新版迁移、新进程重读，共 18 个阶段。清理仅限专用夹具包名；旧新 APK 全部写入同轮 manifest 并校验摘要。
