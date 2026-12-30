plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.dev.consumoev"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.dev.consumoev"
        minSdk = 26
        targetSdk = 34
        versionCode = 5
        versionName = "1.3"
    }

    // Chave fixa (uso pessoal, repositório privado): permite instalar cada APK novo por cima do anterior.
    signingConfigs {
        create("fixa") {
            storeFile = file("consumoev.keystore")
            storePassword = "consumoev"
            keyAlias = "consumoev"
            keyPassword = "consumoev"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fixa")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixa")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-common:2.8.7")
    implementation("androidx.lifecycle:lifecycle-livedata-core:2.8.7")
    // Android for Cars App Library (Android Auto)
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
}
