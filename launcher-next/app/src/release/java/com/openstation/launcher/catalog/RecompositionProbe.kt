package com.openstation.launcher.catalog

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Release: no-op (plan §6). */
@Composable
@Suppress("UNUSED_PARAMETER")
fun RecompositionProbe(tag: String) = Unit

@Suppress("UNUSED_PARAMETER")
fun Modifier.drawProbe(tag: String): Modifier = this
