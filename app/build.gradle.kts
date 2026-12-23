import java.util.Properties

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vast.safestride"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vast.safestride"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "2.0"

        // Talking assistant: put   llm.apiKey=YOUR_KEY   (and optionally llm.model=...) in local.properties. Never commit it.
        buildConfigField("String", "LLM_API_KEY", "\"${localProps.getProperty("llm.apiKey", "")}\"")
        buildConfigField("String", "LLM_MODEL", "\"${localProps.getProperty("llm.model", "gemini-2.5-flash")}\"")
    }

    buildFeatures { buildConfig = true
        mlModelBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    androidResources { noCompress += "tflite" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.tensorflow:tensorflow-lite-metadata:0.2.0")
    implementation("org.tensorflow:tensorflow-lite-support:0.5.0")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    implementation("com.google.ai.edge.litert:litert:1.0.1")
}
