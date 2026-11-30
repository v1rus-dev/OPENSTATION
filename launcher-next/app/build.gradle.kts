plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.openstation.launcher"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.openstation.launcher"
        minSdk = 26
        targetSdk = 28
        // Всегда выше versionCode legacy (launcher/ — не выше 99), AC-102.
        versionCode = 100
        versionName = "2.0.0-dev"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Осознанно: targetSdk 28 — прошивка Mi Box 4 / станции на API 28 (stack-spike.md, находка 2).
        disable += "ExpiredTargetSdkVersion"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(libs.junit)
}
