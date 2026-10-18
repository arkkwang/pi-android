plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.voiceassist"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.voiceassist"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "0.5.13"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    androidResources {
        // Models are downloaded in settings. Exclude old local assets from every APK/AAB.
        ignoreAssetsPatterns += listOf("sherpa-onnx-*", "*.onnx", "*.onnx.data")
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
    implementation("androidx.webkit:webkit:1.12.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // JVM contract fixtures, not shipped in APK
    testImplementation("org.mockito:mockito-core:5.12.0") // Mock Context only; persistence tests use an in-memory preferences implementation
    // 汉字转拼音（含多音字）：个人词库纠错用（LGPL，无传递依赖）
    implementation("com.belerweb:pinyin4j:2.5.1")
}
