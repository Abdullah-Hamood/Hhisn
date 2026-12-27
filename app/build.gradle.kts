import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "om.hisn"
    compileSdk = 35

    defaultConfig {
        applicationId = "om.hisn"
        minSdk = 26          // أندرويد 8 فما فوق
        targetSdk = 35
        versionCode = 10
        versionName = "0.8.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // القائمة مضغوطة مسبقًا
    androidResources { noCompress += listOf("gz", "tflite", "onnx") }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    // تشغيل النموذج على الجهاز (LiteRT = TensorFlow Lite الجديد، رخصة Apache 2.0)
    implementation("com.google.ai.edge.litert:litert:1.0.1")
    // المرحلة 3: نموذج «المعنى» للنصوص (اختياري) بـ ONNX Runtime (Microsoft، رخصة MIT)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
}
