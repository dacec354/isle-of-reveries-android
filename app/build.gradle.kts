plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.isleofreveries.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.isleofreveries.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    sourceSets {
        getByName("main") {
            // The JS compatibility layer lives at the repository root (web-shim/) so it can
            // be reused by the desktop test harness; here it is bundled as APK assets.
            assets.srcDirs("src/main/assets", "../web-shim")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 故意不引入任何外部依赖：纯 Android framework + Kotlin stdlib（由 Kotlin 插件自动添加）。
    // 不要在这里加 AndroidX / Compose / 第三方库，除非明确评估过离线构建缓存。
}
