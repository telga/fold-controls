plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "foldkbm.diag"
    compileSdk = 36
    defaultConfig {
        applicationId = "foldkbm.diag"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
}
kotlin { jvmToolchain(21) }
