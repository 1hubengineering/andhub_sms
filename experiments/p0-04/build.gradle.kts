plugins {
    id("com.android.application") version "9.3.1"
    id("org.jetbrains.kotlin.android") version "2.4.20"
}

android {
    namespace = "org.andhub.feasibility.provider"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.andhub.feasibility.provider"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-lab"
    }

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
