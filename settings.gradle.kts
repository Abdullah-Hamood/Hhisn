// hisn.withApp=false: يبني ويختبر النواة بس (بدون Android SDK ولا مستودع جوجل)
val withApp = providers.gradleProperty("hisn.withApp").getOrElse("true") == "true"

pluginManagement {
    val withAppPm = providers.gradleProperty("hisn.withApp").getOrElse("true") == "true"
    repositories {
        if (withAppPm) google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.0.21"
        id("org.jetbrains.kotlin.jvm") version "2.0.21"
    }
}
dependencyResolutionManagement {
    repositories {
        if (withApp) google()
        mavenCentral()
    }
}
rootProject.name = "Hisn"
include(":core")
if (withApp) include(":app")
