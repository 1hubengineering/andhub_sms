plugins {
    id("com.android.application") version "9.3.1"
    id("org.jetbrains.kotlin.android") version "2.4.20"
}

android {
    namespace = "org.andhub.feasibility.transport"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.andhub.feasibility.transport"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-minified-lab"
    }

    buildTypes.create("lab") {
        isDebuggable = false
        isMinifyEnabled = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "fixture-rules.pro")
        matchingFallbacks.add("release")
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

dependencies {
    implementation(enforcedPlatform("io.ktor:ktor-bom:3.6.2"))
    implementation("io.ktor:ktor-server-cio-jvm")
    implementation("io.modelcontextprotocol:kotlin-sdk-server-jvm:0.16.0")
}

dependencyLocking {
    lockAllConfigurations()
}
