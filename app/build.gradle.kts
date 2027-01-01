import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
}

// 签名密钥不随仓库发布。构建者可任选一种方式在本地提供：
//   1) 项目根目录 keystore.properties（已 gitignore）；
//   2) 环境变量 DTOU_KEYSTORE_PATH / DTOU_STORE_PASSWORD / DTOU_KEY_ALIAS / DTOU_KEY_PASSWORD。
val localSigningProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}
fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: localSigningProps.getProperty(propName)?.takeIf { it.isNotBlank() }

val localKeystoreFile = signingValue("DTOU_KEYSTORE_PATH", "storeFile")
    ?.let { rootProject.file(it) }
val hasLocalKeystore = localKeystoreFile != null && localKeystoreFile.exists()

android {
    namespace = "com.dtou.hook"
    // 宿主（番茄/红果系）当前编译 SDK 为 35；保持一致，反射新框架方法时才不会出现 hidden 编译差异。
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dtou.hook"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.0.6"

        // DexKit 的 libdexkit.so 只在宿主进程内使用；宿主只打 arm64-v8a，其它 ABI 用不上。
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        // 只有本机/CI 私密提供了密钥时才启用项目签名；仓库本身不含任何 keystore。
        if (hasLocalKeystore) {
            create("project") {
                storeFile = localKeystoreFile
                storePassword = signingValue("DTOU_STORE_PASSWORD", "storePassword")
                keyAlias = signingValue("DTOU_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("DTOU_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasLocalKeystore) signingConfig = signingConfigs.getByName("project")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 未提供密钥时不签名（产出 unsigned APK）；提供同一私钥即可打出同签名升级包。
            if (hasLocalKeystore) signingConfig = signingConfigs.getByName("project")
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
        abortOnError = true
        warningsAsErrors = true
        // The injected module intentionally targets only the four arm64-only host applications.
        disable += "ChromeOsAbiSupport"
    }
}

dependencies {
    // Modern libxposed API（LSPosed API 102）。运行时由框架提供，模块内不打包。
    compileOnly("io.github.libxposed:api:102.0.0")
    compileOnly("androidx.annotation:annotation:1.8.0")

    // DexKit：运行时解析宿主 APK 的 DEX，用于定位被混淆改名的接口实现类与字段 getter。
    implementation("org.luckypray:dexkit:2.0.4")
}
