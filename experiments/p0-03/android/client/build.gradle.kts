plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.andhub.feasibility.interop.client"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.andhub.feasibility.interop.client"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-lab"
    }

    flavorDimensions += "identity"
    productFlavors {
        create("authentic") { dimension = "identity" }
        create("unknown") {
            dimension = "identity"
            applicationIdSuffix = ".unknown"
        }
        create("shared") { dimension = "identity" }
    }

    buildFeatures.aidl = true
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
