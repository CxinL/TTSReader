plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.ttsreader"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.ttsreader"
        minSdk = 26
        targetSdk = 34
        versionCode = 100
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("my-release-key.jks")
            storePassword = "ttsreader123456"
            keyAlias = "ttsreader"
            keyPassword = "ttsreader123456"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
}