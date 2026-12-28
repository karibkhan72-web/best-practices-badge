plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.bestpractices.assistant.preview"
    compileSdk = 35

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "org.bestpractices.assistant.preview"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1-preview"
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
