package com.openstation.launcher.app.apps

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.openstation.launcher.R
import com.openstation.launcher.app.TvPill
import com.openstation.launcher.app.home.HomeIcon
import com.openstation.launcher.app.home.HomeIconView
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.catalog.RecompositionProbe
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.LocalFocusMemory
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/**
 * Экран «Приложения» (AC-111, кадры ТВ 07): шапка с «Назад» вне состояний (Back достижим всегда), сетка 6 колонок,
 * скелетон / «Приложений нет» / ошибка с «Повторить», подсказки внизу. Начальный фокус: первая плитка, а пока её нет —
 * «Назад» (загрузка), «Обновить список» (пусто), «Повторить» (ошибка). Долгое OK — меню ([AppMenu]); режим перемещения
 * перехватывает стрелки, OK и Back.
 */
@Composable
fun AppsScreen(holder: AppsStateHolder, stack: ScreenStack) {
    RecompositionProbe("apps.root")
    val t = PaperSignalTheme
    val state by holder.state.collectAsState()
    val move by holder.move.collectAsState()
    val memory = LocalFocusMemory.current
    var rootHasFocus by remember { mutableStateOf(false) }
    val kind = when (state) {
        AppsState.Loading -> 0
        AppsState.Empty -> 1
        AppsState.Error -> 2
        is AppsState.Content -> 3
    }
    val firstPkg = (state as? AppsState.Content)?.apps?.firstOrNull()?.pkg
    // Начальный фокус по состоянию. При первой композиции не трогаем уже восстановленный фокус; при смене вида
    // (загрузка → список) переносим фокус на новый «первый» элемент.
    var composedBefore by remember { mutableStateOf(false) }
    LaunchedEffect(kind) {
        val first = !composedBefore
        composedBefore = true
        if (first && rootHasFocus && kind != 0) return@LaunchedEffect
        val key = when (kind) {
            0 -> AppsKeys.BACK
            1 -> AppsKeys.REFRESH
            2 -> AppsKeys.RETRY
            else -> AppsKeys.tile(firstPkg ?: return@LaunchedEffect)
        }
        memory?.requestFocus(key)
    }
    BackHandler(enabled = move != null) { holder.cancelMove() }

    Column(
        Modifier.fillMaxSize().testTag(Screen.APPS.tag)
            .onFocusChanged { rootHasFocus = it.hasFocus }
            .onPreviewKeyEvent { e -> if (move != null) handleMoveKey(holder, e.key, e.type) else false }
            .padding(horizontal = Tokens.MarginX.fpx, vertical = Tokens.MarginY.fpx),
        verticalArrangement = Arrangement.spacedBy(Tokens.Gap28.fpx),
    ) {
        Header(subtitle = when (val s = state) {
            AppsState.Loading -> stringResource(R.string.apps_loading_sub)
            AppsState.Empty -> stringResource(R.string.apps_empty_sub)
            AppsState.Error -> stringResource(R.string.apps_error_sub)
            is AppsState.Content -> stringResource(R.string.apps_count, s.apps.size)
        }) { stack.back() }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                AppsState.Loading -> SkeletonGrid()
                AppsState.Empty -> Message(
                    title = stringResource(R.string.apps_empty_title), detail = stringResource(R.string.apps_empty_hint),
                    action = stringResource(R.string.apps_refresh), actionKey = AppsKeys.REFRESH, accent = false,
                ) { holder.retry() }
                AppsState.Error -> Message(
                    title = stringResource(R.string.apps_error_title), detail = stringResource(R.string.apps_error_detail),
                    action = stringResource(R.string.action_retry), actionKey = AppsKeys.RETRY, accent = true,
                ) { holder.retry() }
                is AppsState.Content -> AppsGrid(holder, stack, s, move)
            }
        }
        Hints(moving = move != null)
    }
}

private fun handleMoveKey(holder: AppsStateHolder, key: Key, type: KeyEventType): Boolean {
    val dir = when (key) {
        Key.DirectionLeft -> MoveDir.Left
        Key.DirectionRight -> MoveDir.Right
        Key.DirectionUp -> MoveDir.Up
        Key.DirectionDown -> MoveDir.Down
        else -> null
    }
    if (dir != null) {
        if (type == KeyEventType.KeyDown) holder.moveKey(dir)
        return true
    }
    if (key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter) {
        if (type == KeyEventType.KeyUp) holder.commitMove()
        return true
    }
    return false
}

@Composable
private fun Header(subtitle: String, onBack: () -> Unit) {
    val t = PaperSignalTheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column {
            BasicText(stringResource(R.string.screen_apps), style = t.typography.screenTitle.copy(color = t.colors.text))
            BasicText(subtitle.uppercase(), style = t.typography.label.copy(color = t.colors.textSecondary), modifier = Modifier.padding(top = Tokens.Gap12.fpx))
        }
        TvPill(stringResource(R.string.action_back), AppsKeys.BACK, onClick = onBack)
    }
}

@Composable
private fun AppsGrid(holder: AppsStateHolder, stack: ScreenStack, content: AppsState.Content, move: MoveMode?) {
    val gridState = rememberLazyGridState()
    // В режиме перемещения показываем порядок режима; плитки ищем по пакету, лишнего пересчёта на плитку нет.
    val shown = remember(content, move?.order) {
        if (move == null) content.apps
        else {
            val byPkg = content.apps.associateBy { it.pkg }
            move.order.mapNotNull { byPkg[it] }
        }
    }
    LaunchedEffect(move?.index) {
        val idx = move?.index ?: return@LaunchedEffect
        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == idx }) gridState.scrollToItem(idx)
    }
    val onOpen = remember(holder) { { pkg: String -> holder.open(pkg) } }
    val onMenu = remember(holder, stack) {
        { pkg: String -> holder.openMenu(pkg); stack.pushLayer(Layer.Menu(AppsKeys.MENU_LAYER)) }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(MoveMode.GRID_COLUMNS),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag(AppsKeys.GRID),
        // Поля под обводку фокуса и масштаб 1,04: иначе край сетки их обрезает.
        contentPadding = PaddingValues(Tokens.Gap16.fpx),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
        verticalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx),
    ) {
        items(shown, key = { it.pkg }, contentType = { "app" }) { app ->
            AppTile(app, moving = move?.pkg == app.pkg, holder = holder, onOpen = onOpen, onMenu = onMenu)
        }
    }
}

@Composable
private fun AppTile(app: AppEntry, moving: Boolean, holder: AppsStateHolder, onOpen: (String) -> Unit, onMenu: (String) -> Unit) {
    RecompositionProbe("apps.tile")
    val t = PaperSignalTheme
    val pinnedText = stringResource(R.string.apps_pinned_mark)
    Box(
        Modifier.height(196.fpx).fillMaxWidth()
            .tvFocusable(t.shapes.card, { onOpen(app.pkg) }, { onMenu(app.pkg) }, AppsKeys.tile(app.pkg))
            .background(t.colors.card, t.shapes.card)
            .then(if (moving) Modifier.border(Tokens.FocusStroke.fpx, t.colors.accent, t.shapes.card) else Modifier)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (app.pinned) contentDescription = app.label + ", " + pinnedText
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = Tokens.Gap12.fpx),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.fpx),
        ) {
            TileIcon(app, holder)
            BasicText(
                app.label,
                style = t.typography.caption.copy(color = t.colors.text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (app.pinned) {
            Box(Modifier.align(Alignment.TopEnd).padding(Tokens.Gap16.fpx)) { HomeIconView(HomeIcon.Heart, 28.fpx, t.colors.accent) }
        }
    }
}

/** Значок: из кэша сразу, иначе загрузка на фоновом диспетчере; нет значка — первая буква на плашке. */
@Composable
private fun TileIcon(app: AppEntry, holder: AppsStateHolder) {
    val t = PaperSignalTheme
    var bmp by remember(app.pkg) { mutableStateOf(holder.peekIcon(app.pkg)) }
    LaunchedEffect(app.pkg) { if (bmp == null) bmp = holder.icon(app.pkg) }
    val b = bmp
    if (b != null) {
        val image = remember(b) { b.asImageBitmap() }
        Image(image, contentDescription = null, modifier = Modifier.size(88.fpx))
    } else {
        Box(Modifier.size(88.fpx).background(t.colors.cardInset, t.shapes.cover), contentAlignment = Alignment.Center) {
            BasicText(app.label.firstOrNull()?.uppercaseChar()?.toString() ?: "", style = t.typography.titleMedium.copy(color = t.colors.text))
        }
    }
}

@Composable
private fun SkeletonGrid() {
    val t = PaperSignalTheme
    // Статичный скелетон: без бесконечной анимации (экономия кадров на Mi Box).
    Column(Modifier.fillMaxSize().padding(Tokens.Gap16.fpx).testTag("apps.skeleton"), verticalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
        repeat(3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Gap24.fpx)) {
                repeat(MoveMode.GRID_COLUMNS) {
                    Column(
                        Modifier.weight(1f).height(196.fpx).background(t.colors.card, t.shapes.card),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Box(Modifier.size(88.fpx).background(t.colors.cardInset, t.shapes.cover))
                        Spacer(Modifier.height(14.fpx))
                        Box(Modifier.fillMaxWidth(0.6f).height(24.fpx).background(t.colors.cardInset, t.shapes.thumb))
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(title: String, detail: String, action: String, actionKey: String, accent: Boolean, onAction: () -> Unit) {
    val t = PaperSignalTheme
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        BasicText(title, style = t.typography.titleLarge.copy(color = t.colors.text, textAlign = TextAlign.Center))
        BasicText(detail, style = t.typography.body.copy(color = t.colors.textSecondary, textAlign = TextAlign.Center), modifier = Modifier.padding(top = Tokens.Gap12.fpx))
        Box(
            Modifier.padding(top = Tokens.Gap32.fpx).height(Tokens.PillHeight.fpx).defaultMinSize(minWidth = 240.fpx)
                .tvFocusable(t.shapes.pill, onAction, focusKey = actionKey)
                .background(if (accent) t.colors.accent else t.colors.button, t.shapes.pill)
                .padding(horizontal = Tokens.PillPadX.fpx)
                .semantics(mergeDescendants = true) { role = Role.Button },
            contentAlignment = Alignment.Center,
        ) { BasicText(action, style = t.typography.bodyStrong.copy(color = if (accent) t.colors.onAccent else t.colors.text)) }
    }
}

@Composable
private fun Hints(moving: Boolean) {
    val t = PaperSignalTheme
    if (moving) {
        BasicText(stringResource(R.string.apps_move_hint), style = t.typography.caption.copy(color = t.colors.textSecondary), modifier = Modifier.testTag("apps.move.hint"))
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Gap32.fpx)) {
        Hint(R.string.apps_hint_ok_key, R.string.apps_hint_ok)
        Hint(R.string.apps_hint_long_key, R.string.apps_hint_long)
        Hint(R.string.apps_hint_back_key, R.string.apps_hint_back)
    }
}

@Composable
private fun Hint(keyRes: Int, textRes: Int) {
    val t = PaperSignalTheme
    Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Gap12.fpx)) {
        BasicText(stringResource(keyRes), style = t.typography.label.copy(color = t.colors.text))
        BasicText(stringResource(textRes), style = t.typography.caption.copy(color = t.colors.textSecondary))
    }
}
