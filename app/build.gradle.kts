plugins {
    id("com.android.application")
    kotlin("android")
}

val appVersion = "0.1.0"

android {
    namespace = "com.horace.yaboard"
    compileSdk = 34

    base {
        // Output APKs as yaboard-<version>-<variant>.apk
        archivesName = "yaboard-$appVersion"
    }

    defaultConfig {
        applicationId = "com.horace.yaboard"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = appVersion
        ndk {
            // YaBoard ships the two ABIs actually used: arm64 phones and x86_64 emulator.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloading convenience: sign release with the debug keystore like
            // pagelet does. Swap for a real keystore before any store upload.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Per-ABI APKs keep phone installs at one set of native libs; universal
    // stays for the emulator and one-file installs.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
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
    testImplementation("junit:junit:4.13.2")
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")
}
