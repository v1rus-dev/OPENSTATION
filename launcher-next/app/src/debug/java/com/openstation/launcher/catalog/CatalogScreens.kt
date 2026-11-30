package com.openstation.launcher.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.openstation.launcher.design.PaperSignalTheme

/** L0: пустой экран, точка проверки отрисовки Compose. */
@Composable
fun CatalogEmptyScreen() {
    Box(Modifier.fillMaxSize().background(PaperSignalTheme.colors.background))
}
