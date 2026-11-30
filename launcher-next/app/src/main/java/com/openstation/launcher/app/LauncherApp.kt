package com.openstation.launcher.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag

/** Корень приложения. В T-10 — пустой экран; тема и навигация подключаются в T-11/T-12. */
@Composable
fun LauncherApp(destination: Destination) {
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("launcher-root-${destination.name.lowercase()}"))
}
