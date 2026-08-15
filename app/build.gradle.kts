// 应用模块构建文件
// AGP 9.3.0 内置 Kotlin 支持：.kt 源码自动编译，无需 org.jetbrains.kotlin.android 插件
plugins {
    id("com.android.application")
}

android {
    namespace = "com.fifthspinfun"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fifthspinfun"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}
