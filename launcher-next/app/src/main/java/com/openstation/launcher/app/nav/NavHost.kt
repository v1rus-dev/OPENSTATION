package com.openstation.launcher.app.nav

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.focus.FocusMemory
import com.openstation.launcher.design.focus.LocalFocusMemory
import com.openstation.launcher.design.focus.Motion
import com.openstation.launcher.design.focus.motionDurationMs

/**
 * Хост навигации (AC-109): рисует верхний экран [ScreenStack] с кроссфейдом 150 мс и слои поверх него
 * (прозрачность и масштаб 0,96 → 1 за 150 мс). Back — [BackHandler] (на главном ничего не делает), фокус
 * восстанавливается на запомненном элементе записи, а при его отсутствии — на начальном элементе экрана.
 * Пока открыт слой, фокус не выходит за его пределы.
 */
@Composable
fun NavHost(
    stack: ScreenStack,
    screenContent: @Composable (Screen) -> Unit,
    layerContent: @Composable (Layer) -> Unit = {},
) {
    val state by stack.state.collectAsState()
    BackHandler { stack.back() }
    val transitionMs = motionDurationMs(Motion.TransitionMs)
    val top = state.top

    // testTagsAsResourceId: `uiautomator dump` показывает testTag как resource-id (walk.py проверяет экран и фокус по нему).
    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.background(PaperSignalTheme.colors.background)) {
        Crossfade(targetState = top.id to top.screen, animationSpec = tween(transitionMs)) { (entryId, screen) ->
            val memory = remember(entryId) { FocusMemory { key -> stack.rememberFocus(entryId, key) } }
            CompositionLocalProvider(LocalFocusMemory provides memory) {
                // Начальный фокус: только у верхней записи и когда слоя нет (иначе фокус у слоя).
                if (entryId == top.id && state.layers.isEmpty()) {
                    LaunchedEffect(entryId, state.layers.isEmpty()) {
                        val key = stack.focusKeyOf(entryId)
                        if (key == null || !memory.requestFocus(key)) memory.requestFocus(screen.initialFocusKey)
                    }
                }
                Box(Modifier.fillMaxSize()) { screenContent(screen) }
            }
        }
        val layer = state.topLayer
        AnimatedVisibility(
            visible = layer != null,
            enter = fadeIn(tween(transitionMs)) + scaleIn(tween(transitionMs), initialScale = 0.96f),
            exit = fadeOut(tween(transitionMs)) + scaleOut(tween(transitionMs), targetScale = 0.96f),
        ) {
            if (layer != null) LayerHost(layer, layerContent)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LayerHost(layer: Layer, content: @Composable (Layer) -> Unit) {
    val memory = remember(layer) { FocusMemory() }
    val entry = remember { FocusRequester() }
    Box(
        Modifier.fillMaxSize().background(PaperSignalTheme.colors.scrim)
            // Фокус не покидает слой, пока он открыт; начальный элемент слоя — первый с ключом `layer.initial`.
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
    ) {
        CompositionLocalProvider(LocalFocusMemory provides memory) { content(layer) }
    }
    LaunchedEffect(layer) { memory.requestFocus(LAYER_INITIAL_FOCUS) }
}

/** Ключ элемента слоя, получающего фокус при открытии. */
const val LAYER_INITIAL_FOCUS = "layer.initial"
