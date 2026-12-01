package com.openstation.launcher.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowModelTest {
    private fun app(id: String, pinned: Boolean = false, used: Long = 0) = HomeApp(id, id, pinned, used)
    private val chips = HomeRowModel.Chips("favorites", "Избранное", listOf(ChipItem("a", "A")))

    @Test fun defaultRowsInOrder() {
        val rows = HomeRowModel.build(HomeState())
        assertEquals(listOf("hero", "apps", "quick"), rows.map { it.key })
        assertTrue(rows.filterIsInstance<HomeRowModel.Hero>().single().aliceAvailable)
    }

    @Test fun extraRowsGoBetweenAppsAndQuickAndKeepOtherRowsEqual() {
        val base = HomeRowModel.build(HomeState())
        val withExtra = HomeRowModel.build(HomeState(extraRows = listOf(chips)))
        assertEquals(listOf("hero", "apps", "favorites", "quick"), withExtra.map { it.key })
        // Добавление ряда не меняет описание остальных (кроме плотности раскладки).
        assertEquals(base.last(), withExtra.last())
        assertTrue((withExtra[0] as HomeRowModel.Hero).compact)
        assertEquals((base[0] as HomeRowModel.Hero).copy(compact = true), withExtra[0])
    }

    @Test fun rowKeysAreUnique() {
        val rows = HomeRowModel.build(HomeState(extraRows = listOf(chips, chips.copy(key = "scenes"))))
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun offlineDisablesAlice() {
        val hero = HomeRowModel.build(HomeState(connection = Connection.Offline)).first() as HomeRowModel.Hero
        assertEquals(false, hero.aliceAvailable)
    }

    @Test fun pinnedThenRecentUpToSix() {
        val all = listOf(app("old", used = 1), app("p2", pinned = true), app("new", used = 9), app("p1", pinned = true),
            app("mid", used = 5), app("a", used = 3), app("b", used = 2), app("c", used = 4))
        assertEquals(listOf("p2", "p1", "new", "mid", "c", "a"), selectHomeApps(all).map { it.id })
    }

    @Test fun moreThanSixPinnedAreCut() {
        assertEquals(6, selectHomeApps((1..9).map { app("p$it", pinned = true) }).size)
    }

    @Test fun noAppsGivesEmptyList() = assertEquals(emptyList<HomeApp>(), selectHomeApps(emptyList()))
}
