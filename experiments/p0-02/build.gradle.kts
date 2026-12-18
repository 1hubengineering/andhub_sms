plugins {
    id("com.android.application") version "9.3.1"
}

android {
    namespace = "org.andhub.feasibility.sms"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.andhub.feasibility.sms"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("probeVersionCode").orElse("1").get().toInt()
        versionName = "0.0.$versionCode-lab"
    }

    flavorDimensions += "capability"
    productFlavors {
        create("readProbe") {
            dimension = "capability"
            applicationIdSuffix = ".readprobe"
        }
        create("sendProbe") {
            dimension = "capability"
            applicationIdSuffix = ".sendprobe"
        }
        create("carrierProbe") {
            dimension = "capability"
            applicationIdSuffix = ".carrierprobe"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
