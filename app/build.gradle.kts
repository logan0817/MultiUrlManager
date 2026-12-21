import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("com.android.application")
    kotlin("android")
}

val APP_VERSION_NAME: String by project
val APP_VERSION_CODE: String by project
val APP_ID: String by project

android {
    compileSdk = libs.versions.compile.sdk.version.get().toInt()

    defaultConfig {
        minSdk = libs.versions.min.sdk.version.get().toInt()
        targetSdk = libs.versions.target.sdk.version.get().toInt()
        namespace = APP_ID

        applicationId = APP_ID
        versionCode = APP_VERSION_CODE.toInt()
        versionName = APP_VERSION_NAME
        // 宿主显式开关与 debuggable 分离，正式应用始终默认锁定。
        buildConfigField("boolean", "ALLOW_SWITCHING", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        getByName("debug") {
            buildConfigField("boolean", "ALLOW_SWITCHING", "true")
        }
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("demo") {
            // 体验包有独立的数据目录。CI 生成未签名包，分发前在本地使用专用证书签名。
            applicationIdSuffix = ".demo"
            isDebuggable = false
            matchingFallbacks += "release"
            buildConfigField("boolean", "ALLOW_SWITCHING", "true")
        }
    }
    sourceSets {
        // 共享页面入口与主题，不把 Debug 的验证代码或资源带入体验包。
        listOf("debug", "demo").forEach { variant ->
            getByName(variant) {
                manifest.srcFile("src/switchable/AndroidManifest.xml")
                java.srcDir("src/switchable/java")
                res.srcDir("src/switchable/res")
            }
        }
        getByName("demo").assets.srcDir("src/debug/assets")
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        disable.add("GradleDependency")
        // 工具链升级单独验证，不将新版本提示当成当前源码缺陷。
        disable.add("AndroidGradlePluginVersion")
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(projects.libraryAndroid)
    debugImplementation(projects.libraryUi)
    add("demoImplementation", projects.libraryUi)
    implementation(projects.libraryOkhttp)
    implementation(libs.retrofit)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.constraint.layout)
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.ext.junit.ktx)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.androidx.recyclerview)
}
