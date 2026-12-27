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
        versionCode = 26
        versionName = "7.11.0"
        // Phones only: the x86 copies of the native libraries (ML Kit, MediaPipe, Porcupine) were half the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // The object detector is memory-mapped straight from the APK, so it must stay uncompressed.
    androidResources { noCompress += "tflite" }

    packaging {
        jniLibs {
            // Compressed in the APK (a smaller download); Android unpacks them once at install.
            useLegacyPackaging = true
            // The on-device wake word needs only sherpa-onnx's JNI library and ONNX Runtime.
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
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
    implementation("androidx.browser:browser:1.8.0")

    // Paints the drawings of a lesson (SVG); Apache 2.0
    implementation("com.caverock:androidsvg-aar:1.4")

    // Camera mode
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // On-device eyes: OCR words (like Windows OCR in Nus / TutorialOverlay) and named objects
    // (DeepCamera's local detection: EfficientDet-Lite2 on MediaPipe, the 80 COCO classes).
    // 1.0.0 is the newest MediaPipe that does not pull in its on-device LLM runtime (~20 MB more).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mediapipe:tasks-vision:1.0.0")

    // Agent: Shizuku (ADB-level switches without root) and the on-device "Jarvis" wake word
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("ai.picovoice:porcupine-android:4.0.2")
    // On-device wake word without a key: sherpa-onnx keyword spotting (Apache 2.0), the ARM
    // libraries of the v2.0.4 release AAR only (see libs/README.md).
    implementation(files("libs/sherpa-onnx-2.0.4-slim.aar"))

    // Unpacks the phone's own ear (tar.bz2) after its one download
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Gemini Live over WebSocket
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // HUD previews rendered on the JVM (scripts: ./gradlew :app:testDebugUnitTest --tests '*HudPreview*')
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
