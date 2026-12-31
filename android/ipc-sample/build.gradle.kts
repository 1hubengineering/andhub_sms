plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val hostSigner = providers.gradleProperty("andhubPreviewHostSigner").orElse("").get()
val hostPackage = providers.gradleProperty("andhubPreviewHostPackage").orElse("com.example.andhub_sms").get()
val pilotHost = hostPackage == "org.andhub.sms.inboxbeta"
val androidSendSamples = providers.gradleProperty("andhubAndroidClientSendSamples").map { it.toBooleanStrict() }.orElse(false).get()
val expensesAudit = providers.gradleProperty("andhubExpensesAudit").map { it.toBooleanStrict() }
    .orElse(pilotHost && !androidSendSamples).get()
val companionVersion = providers.gradleProperty("andhubPreviewSampleVersion")
require((!pilotHost && hostSigner.isEmpty()) || hostSigner.matches(Regex("[a-fA-F0-9]{64}"))) { "Invalid host signer pin" }
require(pilotHost || hostPackage in setOf("com.example.andhub_sms", "com.example.andhub_sms.inboxquery", "com.example.andhub_sms.inboxbeta"))
require(!pilotHost || companionVersion.orNull?.toIntOrNull()?.let { it in 1..2_100_000_000 } == true) {
    "Set a positive andhubPreviewSampleVersion for the pilot companion"
}
require(!expensesAudit || pilotHost) { "The Expenses audit requires the pinned single-beta host" }
require(!androidSendSamples || (pilotHost && !expensesAudit)) {
    "Android send fixtures require the pinned single-beta host and the fixture app profile"
}

android {
    namespace = "org.andhub.samples"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.andhub.samples"
        minSdk = 26
        targetSdk = 36
        versionCode = companionVersion.orElse("1").get().toInt()
        versionName = "1.0"
        buildConfigField("String", "HOST_SIGNER", "\"$hostSigner\"")
        buildConfigField("String", "HOST_PACKAGE", "\"$hostPackage\"")
        manifestPlaceholders["andhubHostPackage"] = hostPackage
        manifestPlaceholders["andhubClientActivity"] = when {
            androidSendSamples -> "org.andhub.samples.AndroidSendFixtureActivity"
            expensesAudit -> "org.andhub.samples.expenses.ExpensesActivity"
            else -> "org.andhub.samples.SampleActivity"
        }
        manifestPlaceholders["andhubClientLabel"] = if (expensesAudit) "Expenses" else "AndHub sample client"
    }
    buildFeatures { buildConfig = true }
    flavorDimensions += "fixture"
    productFlavors {
        create("expenses") {
            dimension = "fixture"
            applicationIdSuffix = ".expenses"
            if (androidSendSamples) manifestPlaceholders["andhubClientLabel"] = "Expenses"
        }
        create("unknown") { dimension = "fixture"; applicationIdSuffix = ".unknown" }
        create("shared") { dimension = "fixture"; applicationIdSuffix = ".expenses" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (androidSendSamples) sourceSets.getByName("main").java.srcDir("src/androidSendFixtures/kotlin")
}

androidComponents {
    beforeVariants { variant ->
        if (pilotHost) variant.enable = variant.buildType == "release" &&
            variant.productFlavors.contains("fixture" to "expenses")
    }
}

kotlin.compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

dependencies {
    add("expensesImplementation", project(":core"))
    implementation(project(":ipc-sdk"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
}
