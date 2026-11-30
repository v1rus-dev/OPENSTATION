plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // Фиксирует KGP 2.4.21 в classpath (встроенный Kotlin AGP 9 берёт его оттуда).
    alias(libs.plugins.kotlin.android) apply false
    // Compose-компилятор не подключается до T-10 (OD-2).
    alias(libs.plugins.kotlin.compose) apply false
}
