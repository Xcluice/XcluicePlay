plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.xcluice.play"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.xcluice.play"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "1.5.3"
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = "xcluiceplaystore"
            keyAlias = "xcluiceplay"
            keyPassword = "xcluiceplaystore"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Pure native Android OS APIs — zero AndroidX/Material bloat
}
