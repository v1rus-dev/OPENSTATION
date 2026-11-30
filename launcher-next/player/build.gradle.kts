plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.openstation.launcher.player"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Осознанно: targetSdk 28 у :app (stack-spike.md, находка 2); модули наследуют решение.
        disable += "ExpiredTargetSdkVersion"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":daemon"))
    implementation(project(":player-api"))

    testImplementation(libs.junit)
}
