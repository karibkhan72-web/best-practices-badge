plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.bestpractices.assistant.preview"
    compileSdk = 35

    val previewKeystore = System.getenv("ANDROID_PREVIEW_KEYSTORE")
    signingConfigs {
        if (!previewKeystore.isNullOrBlank()) {
            create("previewRelease") {
                storeFile = file(previewKeystore)
                storePassword = System.getenv("ANDROID_PREVIEW_STORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_PREVIEW_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_PREVIEW_KEY_PASSWORD")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "org.bestpractices.assistant.personal"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0-personal"
    }

    buildTypes {
        release {
            signingConfig = if (previewKeystore.isNullOrBlank()) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("previewRelease")
            }
        }
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
}
