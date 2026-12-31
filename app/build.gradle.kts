import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// External model packs are optional and never part of this repository.
val pack = providers.gradleProperty("reviewPack").orNull?.let { file(it) }
val speech = pack?.resolve("sherpa-onnx.aar")?.isFile == true &&
    listOf("model.onnx", "tokens.txt").all { pack?.resolve("assets/meeting_asr/$it")?.isFile == true }
val fullVision = pack?.resolve("assets/vision/scene_model.bin")?.isFile == true &&
    providers.gradleProperty("fullVision").orNull == "true"

android {
    sourceSets.getByName("main") {
        if (speech && fullVision) manifest.srcFile("optional/speech/AndroidManifest.xml")
        if (pack != null) assets.srcDir(pack.resolve("assets"))
        java.srcDir(if (speech) "optional/speech" else "optional/text")
    }
    namespace = "com.gooseassist"
    compileSdk = 35

    buildFeatures { buildConfig = true }
    defaultConfig { resourceConfigurations += listOf("zh", "en") }
    defaultConfig {
        applicationId = "com.gooseassist.review.community"
        buildConfigField("boolean", "HAS_SPEECH", speech.toString())
        buildConfigField("boolean", "HAS_VISION", fullVision.toString())
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "2.2.0-community.1"

        // OCR 原生库只保留 arm64（真机/主流手机均为 arm64），避免 4 个 ABI 撑爆体积
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release { isDebuggable = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    if (speech) implementation(files(requireNotNull(pack).resolve("sherpa-onnx.aar")))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // 中文 OCR：从截屏里自动抓取玩家名，免去手动输入
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("org.opencv:opencv:4.13.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
