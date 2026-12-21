# 2.0 本地 Maven 仓库

使用已发布的 2.0.0 时，直接按[快速接入](../README.md#快速接入)使用 `mavenCentral()`。本页适用于在外部项目验证尚未发布的本地改动。仓库内 Demo 直接依赖源码。

在框架根目录用 JDK 17 和 Android SDK 36 构建三个制品。修改框架源码后重新执行。

```bash
bash ./gradlew publishReleasePublicationToCiRepository
```

宿主 `settings.gradle.kts` 添加文件仓库。示例假设两个仓库同级，路径相对于宿主项目根目录。

```kotlin
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri("../MultiUrlManager/build/ci/maven")
            content { includeGroup("io.github.logan0817") }
        }
        google()
        mavenCentral()
    }
}
```

按[快速接入](../README.md#1-添加核心依赖)选择模块，所有模块使用同一版本。可对照[独立消费工程](../fixtures/consumer/settings.gradle.kts)。
