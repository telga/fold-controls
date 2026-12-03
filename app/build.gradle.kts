import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "foldkbm.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "foldkbm.app"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    buildFeatures { aidl = true; buildConfig = true }
    // Dogfood builds are signed with one local key (keystore.properties, never committed) so each new APK
    // installs over the last one and keeps settings. Without it, release falls back to the debug key.
    val keyProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (keyProps != null) create("dogfood") {
            storeFile = rootProject.file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false // ponytail: Binder/AIDL + Shizuku reflection; add R8 rules before shrinking
            signingConfig = signingConfigs.findByName("dogfood") ?: signingConfigs.getByName("debug")
        }
    }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":input-core"))
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
