plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("dev.flutter.flutter-gradle-plugin")
}

val clientDigest = providers.gradleProperty("p003ClientSha256").orElse("").get()
require(clientDigest.isEmpty() || clientDigest.matches(Regex("[0-9A-Fa-f]{64}"))) {
    "p003ClientSha256 must be a hexadecimal SHA-256 certificate digest"
}

android {
    namespace = "org.andhub.feasibility.interop"
    compileSdk = 36
    ndkVersion = flutter.ndkVersion

    defaultConfig {
        applicationId = "org.andhub.feasibility.interop"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-lab"
        buildConfigField("String", "CLIENT_SHA256", "\"$clientDigest\"")
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    sourceSets.getByName("main").aidl.srcDir(rootProject.file("aidl"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
