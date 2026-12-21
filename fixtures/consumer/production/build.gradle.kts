import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 自带 instrumentation 的测试宿主，使用 Release 优化和本地测试证书。应用无管理页和联网权限。
android {
    namespace = "com.logan.multiurlmanager.productioncheck"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.logan.multiurlmanager.productioncheck"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "verification"
    }
    buildTypes {
        for (variant in listOf("minified", "invalid")) {
            create(variant) {
                initWith(getByName("release"))
                applicationIdSuffix = ".$variant"
                signingConfig = signingConfigs.getByName("debug")
                isMinifyEnabled = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            }
        }
    }
    sourceSets.getByName("minified").assets.srcDir("../../../app/src/release/assets")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

val libraryVersion = providers.gradleProperty("libraryVersion").getOrElse(
    Properties().apply {
        rootProject.file("../../gradle.properties").inputStream().use { load(it) }
    }.getProperty("APP_VERSION_NAME")
)

dependencies {
    implementation("io.github.logan0817:multiurlmanager:$libraryVersion")
    implementation("io.github.logan0817:multiurlmanager-okhttp:$libraryVersion")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
}
