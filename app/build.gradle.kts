plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kovich.baul"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kovich.baulfamiliar"
        minSdk = 29
        targetSdk = 34
        versionCode = 3
        versionName = "2.1"
    }

    // Firma fija: todas las compilaciones quedan firmadas igual y se pueden
    // instalar encima de la anterior sin desinstalar (y sin perder las llaves).
    signingConfigs {
        create("baul") {
            storeFile = file("baul.jks")
            storePassword = "kovichbaul"
            keyAlias = "baul"
            keyPassword = "kovichbaul"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("baul") }
        getByName("release") {
            signingConfig = signingConfigs.getByName("baul")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
