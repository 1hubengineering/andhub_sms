plugins { id("com.android.library") }

android {
    namespace = "org.andhub.sms.ipc"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    buildFeatures { aidl = true }
}
