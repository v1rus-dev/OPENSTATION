package com.openstation.launcher

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/**
 * Заглушка L0 (T-4): пустой экран. Compose и ComponentActivity подключаются в T-10 (OD-2: не раньше 2026-12-03);
 * здесь — платформенная Activity, чтобы не тянуть неодобренных зависимостей.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { setText(R.string.stub_title) })
    }
}
