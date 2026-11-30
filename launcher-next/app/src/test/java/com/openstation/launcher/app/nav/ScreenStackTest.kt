package com.openstation.launcher.app.nav

import com.openstation.launcher.app.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStackTest {
    private val stack = ScreenStack()
    private val screens get() = stack.state.value.entries.map { it.screen }

    @Test fun startsAtHome() {
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun pushAndPop() {
        stack.push(Screen.APPS)
        stack.push(Screen.SETTINGS)
        assertEquals(listOf(Screen.HOME, Screen.APPS, Screen.SETTINGS), screens)
        assertTrue(stack.pop())
        assertEquals(Screen.APPS, stack.state.value.top.screen)
    }

    @Test fun pushSameScreenIsIgnored() {
        stack.push(Screen.APPS)
        stack.push(Screen.APPS)
        assertEquals(2, screens.size)
    }

    @Test fun popAtRootDoesNothing() {
        assertFalse(stack.pop())
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun homeClearsStackAndLayers() {
        stack.push(Screen.APPS); stack.push(Screen.MUSIC); stack.pushLayer(Layer.Menu("m"))
        stack.home()
        assertEquals(listOf(Screen.HOME), screens)
        assertTrue(stack.state.value.layers.isEmpty())
    }

    @Test fun homeKeepsRememberedFocusOfRoot() {
        stack.rememberFocus(stack.state.value.top.id, "tile.apps")
        stack.push(Screen.APPS)
        stack.home()
        assertEquals("tile.apps", stack.state.value.top.focusKey)
    }

    @Test fun focusIsRestoredAfterPop() {
        val homeId = stack.state.value.top.id
        stack.rememberFocus(homeId, "tile.timers")
        stack.push(Screen.TIMERS)
        val timersId = stack.state.value.top.id
        stack.rememberFocus(timersId, "row.3")
        stack.pop()
        assertEquals("tile.timers", stack.focusKeyOf(homeId))
        assertNull(stack.focusKeyOf(timersId))
    }

    @Test fun newEntryHasNoRememberedFocus() {
        stack.push(Screen.APPS)
        assertNull(stack.state.value.top.focusKey)
    }

    @Test fun rememberFocusIgnoresUnknownEntry() {
        val before = stack.state.value
        stack.rememberFocus(999, "x")
        assertEquals(before, stack.state.value)
    }

    @Test fun openByAliasBuildsHomeThenScreen() {
        stack.openByAlias(Destination.YANDEX_MUSIC)
        assertEquals(listOf(Screen.HOME, Screen.YANDEX_MUSIC), screens)
        stack.openByAlias(Destination.REMOTE_SETUP)
        assertEquals(listOf(Screen.HOME, Screen.REMOTE_SETUP), screens)
        stack.openByAlias(Destination.HOME)
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun openByAliasTwiceDoesNotGrowStack() {
        stack.openByAlias(Destination.YANDEX_MUSIC)
        val before = stack.state.value
        stack.openByAlias(Destination.YANDEX_MUSIC)
        assertEquals(before, stack.state.value)
    }

    @Test fun backOrderDialogMenuScreen() {
        stack.push(Screen.APPS)
        stack.pushLayer(Layer.Menu("app-menu"))
        stack.pushLayer(Layer.Dialog("confirm"))
        assertEquals(BackResult.LAYER_CLOSED, stack.back())
        assertEquals(Layer.Menu("app-menu"), stack.state.value.topLayer)
        assertEquals(BackResult.LAYER_CLOSED, stack.back())
        assertNull(stack.state.value.topLayer)
        assertEquals(BackResult.SCREEN_POPPED, stack.back())
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun backOnHomeDoesNothing() {
        assertEquals(BackResult.IGNORED, stack.back())
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun menuCannotOpenUnderDialogAndOnlyOneDialog() {
        stack.pushLayer(Layer.Dialog("a"))
        stack.pushLayer(Layer.Menu("m"))
        stack.pushLayer(Layer.Dialog("b"))
        assertEquals(listOf<Layer>(Layer.Dialog("a")), stack.state.value.layers)
    }

    @Test fun pushUnderLayerIsIgnored() {
        stack.pushLayer(Layer.Menu("m"))
        stack.push(Screen.APPS)
        assertEquals(listOf(Screen.HOME), screens)
    }

    @Test fun entryIdsAreUnique() {
        stack.push(Screen.APPS); stack.pop(); stack.push(Screen.APPS)
        val ids = mutableSetOf<Int>()
        repeat(3) { stack.push(Screen.entries[it + 2]) }
        stack.state.value.entries.forEach { assertTrue(ids.add(it.id)) }
    }
}
