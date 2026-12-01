plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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

    signingConfigs {
        // Ключ форка вне репозитория (AC-102): имена переменных те же, что в launcher/. Запасной подписи
        // debug-ключом нет; без переменных assembleRelease падает в checkReleaseSigning (ниже).
        create("release") {
            System.getenv("OPENSTATION_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }?.let { storeFile = file(it) }
            storePassword = System.getenv("OPENSTATION_KEYSTORE_PASS")
            keyAlias = System.getenv("OPENSTATION_KEY_ALIAS")
            keyPassword = System.getenv("OPENSTATION_KEY_PASS")
        }
    }

    buildTypes {
        release {
            // R8 + сжатие ресурсов; Log.v/Log.d вырезаются правилами proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles("proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Политика маршрутов демона — источник списка диалогов подтверждения (ConfirmDialogPolicyTest).
            it.systemProperty(
                "openstation.routePolicy",
                rootProject.layout.projectDirectory.file("../docs/api/legacy-route-policy.json").asFile.absolutePath,
            )
        }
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

val checkReleaseSigning = tasks.register("checkReleaseSigning") {
    val required = listOf(
        "OPENSTATION_KEYSTORE_PATH", "OPENSTATION_KEYSTORE_PASS",
        "OPENSTATION_KEY_ALIAS", "OPENSTATION_KEY_PASS",
    )
    val values = required.associateWith { providers.environmentVariable(it).orNull }
    doLast {
        val missing = values.filterValues { it.isNullOrBlank() }.keys
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release launcher-next не подписывается debug-ключом. Не заданы переменные: " +
                    missing.joinToString() + ". Нужны все: " + required.joinToString() +
                    " (keystore вне репозитория, см. launcher-next/signing/README.md).",
            )
        }
        val ks = values.getValue("OPENSTATION_KEYSTORE_PATH")!!
        if (!File(ks).isFile) {
            throw GradleException("OPENSTATION_KEYSTORE_PATH указывает на несуществующий файл: $ks")
        }
    }
}

// validateSigningRelease запускается раньше упаковки; наш проверяющий шаг даёт понятное сообщение вместо AGP-шного.
tasks.configureEach {
    if (name == "validateSigningRelease") dependsOn(checkReleaseSigning)
}

dependencies {
    implementation(project(":design"))
    implementation(project(":daemon"))
    implementation(project(":player-api"))
    // Только во время выполнения: :app не видит классы :player на этапе компиляции (AC-103, check_modules.py).
    runtimeOnly(project(":player"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // Реализация org.json для JVM-тестов (в android.jar методы — заглушки); OD-5.
    testImplementation(libs.org.json)
}
