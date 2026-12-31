plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

val readTrial = providers.gradleProperty("andhubReadTrial").map { it.toBooleanStrict() }.orElse(false).get()
val inboxQuery = providers.gradleProperty("andhubInboxQuery").map { it.toBooleanStrict() }.orElse(false).get()
val inboxBetaLab = providers.gradleProperty("andhubInboxBeta").map { it.toBooleanStrict() }.orElse(false).get()
val inboxPilot = providers.gradleProperty("andhubInboxPilot").map { it.toBooleanStrict() }.orElse(false).get()
val inboxBeta = inboxBetaLab || inboxPilot
val betaSigner = providers.gradleProperty("andhubInboxBetaClientSigner").orElse("").get()
val inboxVersion = providers.gradleProperty("andhubInboxQueryVersion")
val inboxRelease = inboxQuery || inboxBeta
val scopedLab = providers.gradleProperty("andhubScopedLab").map { it.toBooleanStrict() }.orElse(false).get()
val sendLab = providers.gradleProperty("andhubSendLab").map { it.toBooleanStrict() }.orElse(false).get()
val carrierLab = providers.gradleProperty("andhubCarrierLab").map { it.toBooleanStrict() }.orElse(false).get()
val ownerSms = providers.gradleProperty("andhubOwnerSms").map { it.toBooleanStrict() }.orElse(false).get()
val defaultSmsQualification = providers.gradleProperty("andhubDefaultSmsQualification")
    .map { it.toBooleanStrict() }.orElse(false).get()
val betaClientSend = providers.gradleProperty("andhubBetaClientSend").map { it.toBooleanStrict() }.orElse(false).get()
val androidClientSend = betaClientSend || providers.gradleProperty("andhubAndroidClientSend").map { it.toBooleanStrict() }.orElse(false).get()
require(listOf(readTrial, inboxQuery, inboxBetaLab, inboxPilot).count { it } <= 1) { "Select one Android inbox release profile" }
require(!ownerSms || (inboxPilot && !carrierLab)) { "Owner SMS requires the single-beta release profile" }
require(!defaultSmsQualification || ownerSms) { "Default SMS qualification requires the owner SMS profile" }
require(!betaClientSend || (defaultSmsQualification && inboxPilot && !scopedLab)) {
    "Direct Android client SMS requires the single-beta default SMS profile with release test hooks disabled"
}
require(!androidClientSend || defaultSmsQualification) {
    "Android client send requires the default SMS qualification profile"
}
require(if (inboxBeta) betaSigner.matches(Regex("[a-fA-F0-9]{64}")) else betaSigner.isEmpty()) {
    "The inbox beta requires one client signing certificate SHA-256 fingerprint"
}
require(!inboxPilot || inboxVersion.orNull?.toIntOrNull()?.let { it in 1..2_100_000_000 } == true) {
    "Set a positive andhubInboxQueryVersion for the pilot host"
}

android {
    namespace = "com.example.andhub_sms"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    buildFeatures { buildConfig = true }
    sourceSets.getByName("release").apply {
        java.srcDir(if (readTrial) "src/readTrial/kotlin" else "src/readTrialDisabled/kotlin")
        if (readTrial) manifest.srcFile("src/readTrial/AndroidManifest.xml")
        if (inboxRelease) {
            java.srcDir("src/queryIpc/kotlin")
            manifest.srcFile(when {
                defaultSmsQualification -> "src/defaultSmsQualification/AndroidManifest.xml"
                ownerSms -> "src/ownerSms/AndroidManifest.xml"
                inboxBeta -> "src/inboxBeta/AndroidManifest.xml"
                else -> "src/inboxQuery/AndroidManifest.xml"
            })
        }
    }
    sourceSets.getByName("debug").java.srcDirs("src/readTrialDisabled/kotlin", "src/queryIpc/kotlin")
    sourceSets.getByName("profile").java.srcDir("src/readTrialDisabled/kotlin")
    if (readTrial) buildTypes.getByName("release").applicationIdSuffix = ".readtrial"
    if (inboxRelease) buildTypes.getByName("release").apply {
        applicationIdSuffix = if (inboxBeta) ".inboxbeta" else ".inboxquery"
        buildConfigField("boolean", "INBOX_QUERY", "true")
        buildConfigField("boolean", "INBOX_BETA", inboxBeta.toString())
        buildConfigField("boolean", "INBOX_PILOT", inboxPilot.toString())
        buildConfigField("boolean", "OWNER_SMS", ownerSms.toString())
        buildConfigField("boolean", "DEFAULT_SMS_QUALIFICATION", defaultSmsQualification.toString())
        buildConfigField("boolean", "ANDROID_CLIENT_SEND", androidClientSend.toString())
        buildConfigField("boolean", "BETA_CLIENT_SEND", betaClientSend.toString())
        buildConfigField("String", "INBOX_BETA_CLIENT_SIGNER", "\"$betaSigner\"")
    }
    buildTypes.getByName("debug").buildConfigField("boolean", "SCOPED_LAB", scopedLab.toString())
    buildTypes.getByName("debug").buildConfigField("boolean", "SEND_LAB", sendLab.toString())
    if (carrierLab) {
        buildTypes.create("carrierLab") {
            applicationIdSuffix = ".carrierlab"
            matchingFallbacks += "release"
            buildConfigField("boolean", "SEND_LAB", "true")
            buildConfigField("boolean", "CARRIER_LAB", "true")
        }
        sourceSets.getByName("carrierLab").java.srcDir("src/readTrialDisabled/kotlin")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        // Development identity until the release owner selects a package name.
        applicationId = "com.example.andhub_sms"
        minSdk = 26
        targetSdk = 36
        // Uses the version code from pubspec.yaml. When using split APKs, 1000 * ABI_VERSION
        // is added automatically by Flutter. (https://developer.android.com/studio/build/configure-apk-splits#configure-APK-versions)
        // You can force using the value of versionCode by specifying the `-P force-version-code-ignoring-abi=true`
        // flag during build.
        versionCode = if (inboxRelease) inboxVersion.orElse("1").get().toInt()
            else flutter.versionCode
        versionName = flutter.versionName
        buildConfigField("boolean", "INBOX_QUERY", "false")
        buildConfigField("boolean", "INBOX_BETA", "false")
        buildConfigField("boolean", "INBOX_PILOT", "false")
        buildConfigField("String", "INBOX_BETA_CLIENT_SIGNER", "\"\"")
        buildConfigField("boolean", "SCOPED_LAB", "false")
        buildConfigField("boolean", "SEND_LAB", "false")
        buildConfigField("boolean", "CARRIER_LAB", "false")
        buildConfigField("boolean", "OWNER_SMS", "false")
        buildConfigField("boolean", "DEFAULT_SMS_QUALIFICATION", "false")
        buildConfigField("boolean", "ANDROID_CLIENT_SEND", "false")
        buildConfigField("boolean", "BETA_CLIENT_SEND", "false")
    }

}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        if (inboxPilot) variant.applicationId.set("org.andhub.sms.inboxbeta")
    }
}

dependencyLocking {
    // Flutter pins the engine revision and selects its artifacts by requested ABI.
    ignoredDependencies.add("io.flutter:*")
    if (betaClientSend) lockFile = file("gradle-beta-client-send.lockfile")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    debugImplementation(project(":ipc-contract"))
    if (inboxRelease) releaseImplementation(project(":ipc-contract"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}
