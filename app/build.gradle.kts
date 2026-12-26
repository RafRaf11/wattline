plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.rafael.chargeprobe"
    compileSdk = 37

    defaultConfig {
        applicationId = "de.rafael.chargeprobe"
        minSdk = 28
        targetSdk = 37
        versionCode = 12
        versionName = "0.12"
    }

    buildFeatures { compose = true }

    buildTypes {
        // The one to install: Android never optimises debuggable apps. Same key as before.
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
}
