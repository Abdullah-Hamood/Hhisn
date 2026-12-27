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

    // توقيع الإصدارات بمفتاح ثابت: يُقرأ من متغيرات بيئة يعبيها جت هب من Secrets. المفتاح ما ينحفظ في المستودع أبد.
    val ksPath: String? = System.getenv("HISN_KEYSTORE_PATH")
    signingConfigs {
        create("release") {
            if (ksPath != null) {
                storeFile = file(ksPath)
                storePassword = System.getenv("HISN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HISN_KEY_ALIAS")
                keyPassword = System.getenv("HISN_KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            // بدون مفتاح يطلع APK غير موقّع (ما يتثبت)، والنشر يوقف
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
            // الجوالات arm بس: نشيل x86 و x86_64 من نسخة الإصدار (أصغر). نسخة debug تبقى فيها كلها للمحاكيات.
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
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
