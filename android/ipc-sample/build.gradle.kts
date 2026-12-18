plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val hostSigner = providers.gradleProperty("andhubPreviewHostSigner").orElse("").get()
val hostPackage = providers.gradleProperty("andhubPreviewHostPackage").orElse("com.example.andhub_sms").get()
require(hostSigner.isEmpty() || hostSigner.matches(Regex("[a-fA-F0-9]{64}"))) { "Invalid preview signer pin" }
require(hostPackage in setOf("com.example.andhub_sms", "com.example.andhub_sms.inboxquery", "com.example.andhub_sms.inboxbeta"))

android {
    namespace = "org.andhub.samples"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.andhub.samples"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("andhubPreviewSampleVersion").orElse("1").get().toInt()
        versionName = "1.0"
        buildConfigField("String", "HOST_SIGNER", "\"$hostSigner\"")
        buildConfigField("String", "HOST_PACKAGE", "\"$hostPackage\"")
        manifestPlaceholders["andhubHostPackage"] = hostPackage
    }
    buildFeatures { buildConfig = true }
    flavorDimensions += "fixture"
    productFlavors {
        create("expenses") { dimension = "fixture"; applicationIdSuffix = ".expenses" }
        create("reconciliation") { dimension = "fixture"; applicationIdSuffix = ".reconciliation" }
        create("unknown") { dimension = "fixture"; applicationIdSuffix = ".unknown" }
        create("shared") { dimension = "fixture"; applicationIdSuffix = ".expenses" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin.compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

dependencies {
    implementation(project(":ipc-sdk"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
