pluginManagement {
    val properties = java.util.Properties()
    file("local.properties").inputStream().use(properties::load)
    includeBuild("${properties.getProperty("flutter.sdk")}/packages/flutter_tools/gradle")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("dev.flutter.flutter-plugin-loader") version "1.0.0"
    id("com.android.application") version "9.3.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
}

rootProject.name = "andhub_interop_lab"
include(":app", ":client")
