plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// La llave de firma llega por secretos de GitHub. Sin ella se firma con la de pruebas.
val llavero = System.getenv("ANDROID_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.lalocf.wifidriver"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.lalocf.wifidriver"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "1.0.0-10"
        externalNativeBuild { cmake { cFlags += "-std=gnu11" } }
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    signingConfigs {
        if (llavero != null) create("lalocf") {
            storeFile = llavero
            storeType = "PKCS12"
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = "wifidriver"
            keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("lalocf") ?: signingConfigs.getByName("debug")
        }
        debug { externalNativeBuild { cmake { arguments += "-DSIMULADOR=ON" } } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Lee los códigos QR. Es Java puro (Apache 2.0) y no usa internet
    implementation("com.google.zxing:core:3.5.3")
}
