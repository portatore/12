plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.weekendindex.nasdaqtv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.weekendindex.nasdaqtv"
        minSdk = 26
        targetSdk = 34
        versionCode = 20
        versionName = "1.13"
    }

    // Стабильная подпись: обновления ставятся поверх старой версии,
    // настройки и уведомления сохраняются.
    signingConfigs {
        create("stable") {
            storeFile = file("../nasdaqtv.p12")
            storeType = "PKCS12"
            storePassword = "nasdaqtv"
            keyAlias = "nasdaqtv"
            keyPassword = "nasdaqtv"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stable")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.leanback:leanback:1.0.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
