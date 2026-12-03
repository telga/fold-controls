plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "fold.controls"
    compileSdk = 36
    defaultConfig {
        applicationId = "fold.controls"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    buildFeatures { aidl = true; buildConfig = true }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":input-core"))
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
