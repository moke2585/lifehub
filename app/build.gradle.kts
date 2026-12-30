import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 发布签名只从本机 Gradle 属性或环境变量读取，私钥与口令不得提交仓库。
val releaseStoreFile = providers.gradleProperty("lifehub.release.storeFile").orNull
    ?: System.getenv("LIFEHUB_RELEASE_STORE_FILE")
val releaseStorePassword = providers.gradleProperty("lifehub.release.storePassword").orNull
    ?: System.getenv("LIFEHUB_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = providers.gradleProperty("lifehub.release.keyAlias").orNull
    ?: System.getenv("LIFEHUB_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.gradleProperty("lifehub.release.keyPassword").orNull
    ?: System.getenv("LIFEHUB_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

val appVersionCode = 18
val appVersionName = "1.6.1"
val pluginIndexBaseUrl = providers.gradleProperty("lifehub.indexBaseUrl")
    .getOrElse("https://raw.githubusercontent.com/moke2585/lifehub-plugin-index/main")
val requireReleaseSigning = providers.gradleProperty("lifehubRequireReleaseSigning")
    .map { it.toBoolean() }
    .orElse(false)

android {
    namespace = "com.lifehub.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lifehub.app"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "PLUGIN_INDEX_URL", "\"$pluginIndexBaseUrl/registry.json\"")
        buildConfigField(
            "String",
            "PLUGIN_INDEX_SIGNATURE_URL",
            "\"$pluginIndexBaseUrl/registry.sig\"",
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    lint {
        // Release 只打包 arm64-v8a 是主动取舍（见 README 已知限制），不需要 ChromeOS x86_64 提示。
        disable += "ChromeOsAbiSupport"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // 本地调试额外提供 x86_64，便于在模拟器上运行；发布包只保留 arm64-v8a。
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            // 开启代码压缩与资源收缩以减小安装包体积；序列化等规则由依赖自带的消费者规则维护。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            isDebuggable = false
            ndk {
                abiFilters += "arm64-v8a"
            }
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            // Robolectric 需要读取合并后的资源与 manifest。
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2048m"
                it.jvmArgs("-XX:MaxMetaspaceSize=1024m")
                // Robolectric Native Graphics (Skia/ICU) 的 C++ 层在含非 ASCII 路径的 Temp 目录下会加载失败，
                // 检测到系统临时目录含非 ASCII 字符时自动切到纯 ASCII 临时目录，确保 Compose 截图与行为测试稳定。
                val sysTmp = System.getProperty("java.io.tmpdir").orEmpty()
                if (sysTmp.any { it.code > 127 }) {
                    val asciiTmp = file("${rootProject.projectDir.toPath().root}Temp/lifehub-robolectric-tmp")
                    asciiTmp.mkdirs()
                    it.systemProperty("java.io.tmpdir", asciiTmp.absolutePath)
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.register("checkReleasePrerequisites") {
    group = "verification"
    description = "检查发布版本号、签名配置与内置插件资产"
    doLast {
        require(appVersionCode > 0) { "versionCode 必须大于 0" }
        require(appVersionName.isNotBlank()) { "versionName 不能为空" }

        if (hasReleaseSigning) {
            println("Release signing: configured")
        } else if (requireReleaseSigning.get()) {
            error(
                "缺少 release 签名配置：请设置 lifehub.release.* Gradle 属性或 LIFEHUB_RELEASE_* 环境变量",
            )
        } else {
            logger.warn("WARN: 未配置 release 签名，生成的 APK 仅用于本地校验，不可发布")
        }

        // ADR-0016 起业务插件不再内置，发布只校验宿主自带的示例插件资产。
        val pluginRoot = file("src/main/assets/plugins")
        require(pluginRoot.isDirectory) { "缺少内置插件目录：${pluginRoot.absolutePath}" }
        val pluginCount = pluginRoot.listFiles()?.count { it.isDirectory } ?: 0
        require(pluginCount > 0) { "内置插件目录为空：${pluginRoot.absolutePath}" }
        println("Release prerequisites OK: version $appVersionName ($appVersionCode), plugins=$pluginCount")
    }
}

dependencies {
    implementation(project(":ai-harness"))
    implementation(project(":plugin-api"))
    implementation(project(":plugin-runtime"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // 本地生成房间二维码与扫码页解码；纯 Java 实现，不依赖 Google Play 服务。
    implementation("com.google.zxing:core:3.5.3")

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(project(":plugin-testing"))
}
