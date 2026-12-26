plugins {
    id("com.android.application")
}

android {
    namespace = "com.dtou.hook"
    // 宿主（番茄/红果系）当前编译 SDK 为 35；保持一致，反射新框架方法时才不会出现 hidden 编译差异。
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dtou.hook"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // DexKit 的 libdexkit.so 只在宿主进程内使用；宿主只打 arm64-v8a，其它 ABI 用不上。
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        // 固定项目签名：密钥随项目保存，任何电脑 / Android Studio / CI 打出来的 APK
        // 签名一致，用户才能直接覆盖安装后续重新打包的版本。不要删除或重新生成此文件。
        create("project") {
            storeFile = rootProject.file("signing/dtou-jingyue.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("project")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 所有机器统一使用项目内的固定签名，保证跨电脑打出的 APK 可互相覆盖安装。
            signingConfig = signingConfigs.getByName("project")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // Modern libxposed API（LSPosed API 102）。运行时由框架提供，模块内不打包。
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("androidx.annotation:annotation:1.8.0")

    // DexKit：运行时解析宿主 APK 的 DEX，用于定位被混淆改名的接口实现类与字段 getter。
    implementation("org.luckypray:dexkit:2.0.4")
}
