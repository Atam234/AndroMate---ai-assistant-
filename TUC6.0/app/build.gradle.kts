plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tuc6.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tuc6.app"
        // AccessibilityService.takeScreenshot (API 30) is how TUC sees the screen without MediaProjection prompts.
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "6.1.0"
    }

    // One fixed debug key for every build machine, so a new APK always installs over the old one.
    // (A different key forces an uninstall, which also turns TUC off in Accessibility.)
    // Debug-only key with Android's standard public password; not used for release builds.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // Camera mode
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // On-device eyes: OCR words (like Windows OCR in Nus / TutorialOverlay) and tracked objects (DeepCamera's local detection)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:object-detection:17.0.2")

    // Agent: Shizuku (ADB-level switches without root) and the on-device "Jarvis" wake word
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("ai.picovoice:porcupine-android:4.0.2")

    // Gemini Live over WebSocket
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // HUD previews rendered on the JVM (scripts: ./gradlew :app:testDebugUnitTest --tests '*HudPreview*')
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
