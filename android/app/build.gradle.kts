plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

val readTrial = providers.gradleProperty("andhubReadTrial").map { it.toBooleanStrict() }.orElse(false).get()
val inboxQuery = providers.gradleProperty("andhubInboxQuery").map { it.toBooleanStrict() }.orElse(false).get()
val inboxBeta = providers.gradleProperty("andhubInboxBeta").map { it.toBooleanStrict() }.orElse(false).get()
val betaSigner = providers.gradleProperty("andhubInboxBetaClientSigner").orElse("").get()
val inboxRelease = inboxQuery || inboxBeta
val scopedLab = providers.gradleProperty("andhubScopedLab").map { it.toBooleanStrict() }.orElse(false).get()
require(listOf(readTrial, inboxQuery, inboxBeta).count { it } <= 1) { "Select one Android inbox release profile" }
require(if (inboxBeta) betaSigner.matches(Regex("[a-fA-F0-9]{64}")) else betaSigner.isEmpty()) {
    "The inbox beta requires one client signing certificate SHA-256 fingerprint"
}

android {
    namespace = "com.example.andhub_sms"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    buildFeatures { buildConfig = true }
    sourceSets.getByName("release").java.srcDir("src/loopbackDisabled/kotlin")
    sourceSets.maybeCreate("profile").java.srcDir("src/loopbackDisabled/kotlin")
    sourceSets.getByName("release").apply {
        java.srcDir(if (readTrial) "src/readTrial/kotlin" else "src/readTrialDisabled/kotlin")
        if (readTrial) manifest.srcFile("src/readTrial/AndroidManifest.xml")
        if (inboxRelease) {
            java.srcDir("src/queryIpc/kotlin")
            manifest.srcFile(if (inboxBeta) "src/inboxBeta/AndroidManifest.xml" else "src/inboxQuery/AndroidManifest.xml")
        }
    }
    sourceSets.getByName("debug").java.srcDirs("src/readTrialDisabled/kotlin", "src/queryIpc/kotlin")
    sourceSets.getByName("profile").java.srcDir("src/readTrialDisabled/kotlin")
    if (readTrial) buildTypes.getByName("release").applicationIdSuffix = ".readtrial"
    if (inboxRelease) buildTypes.getByName("release").apply {
        applicationIdSuffix = if (inboxBeta) ".inboxbeta" else ".inboxquery"
        buildConfigField("boolean", "INBOX_QUERY", "true")
        buildConfigField("boolean", "INBOX_BETA", inboxBeta.toString())
        buildConfigField("String", "INBOX_BETA_CLIENT_SIGNER", "\"$betaSigner\"")
    }
    buildTypes.getByName("debug").buildConfigField("boolean", "SCOPED_LAB", scopedLab.toString())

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
        versionCode = if (inboxRelease) providers.gradleProperty("andhubInboxQueryVersion").orElse("1").get().toInt()
            else flutter.versionCode
        versionName = flutter.versionName
        buildConfigField("boolean", "INBOX_QUERY", "false")
        buildConfigField("boolean", "INBOX_BETA", "false")
        buildConfigField("String", "INBOX_BETA_CLIENT_SIGNER", "\"\"")
        buildConfigField("boolean", "SCOPED_LAB", "false")
    }

}

dependencyLocking {
    // Flutter pins the engine revision and selects its artifacts by requested ABI.
    ignoredDependencies.add("io.flutter:*")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    debugImplementation(project(":ipc-contract"))
    if (inboxRelease) releaseImplementation(project(":ipc-contract"))
    debugImplementation("com.google.code.gson:gson:2.11.0") {
        // The streaming reader does not use Error Prone's build-time annotations.
        exclude(group = "com.google.errorprone", module = "error_prone_annotations")
    }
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
