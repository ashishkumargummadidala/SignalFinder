plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.signalfinder"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.signalfinder"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// No runtime dependencies on purpose: plain Activity and Views, nothing from AndroidX.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
