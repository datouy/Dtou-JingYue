import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
}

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
    namespace = "com.dtou.nonroot"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dtou.nonroot"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.0.6"
        externalNativeBuild {
            ndkBuild {
                abiFilters("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
    }

    ndkVersion = "26.3.11579264"

    signingConfigs {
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
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasLocalKeystore) signingConfig = signingConfigs.getByName("project")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/cpp/Android.mk")
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
