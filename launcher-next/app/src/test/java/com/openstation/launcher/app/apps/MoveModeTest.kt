package com.openstation.launcher.app.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MoveModeTest {
    private fun mode(pkg: String, n: Int = 14) = (1..n).map { "p$it" }.let { MoveMode(pkg, it, it) }

    @Test fun rightAndLeftMoveByOne() {
        val m = mode("p2").move(MoveDir.Right)
        assertEquals(2, m.index)
        assertEquals(listOf("p1", "p3", "p2"), m.order.take(3))
        assertEquals(1, m.move(MoveDir.Left).index)
    }

    @Test fun rowEdgesStayInPlace() {
        assertSame(mode("p1").let { it.move(MoveDir.Left) }.index, 0) // первая колонка
        assertEquals(5, mode("p6").move(MoveDir.Right).index)          // последняя колонка
        assertEquals(0, mode("p1").move(MoveDir.Up).index)
    }

    @Test fun downMovesByRowAndUpBack() {
        val m = mode("p2").move(MoveDir.Down)
        assertEquals(7, m.index)
        assertEquals(1, m.move(MoveDir.Up).index)
    }

    @Test fun downOnIncompleteLastRowGoesToEnd() {
        assertEquals(13, mode("p9").move(MoveDir.Down).index) // 14 плиток: строка 1 -> последняя неполная
        assertEquals(13, mode("p14").move(MoveDir.Down).index)
    }

    @Test fun lastTileCannotMoveRight() {
        assertEquals(12, mode("p13", 13).move(MoveDir.Right).index)
    }

    @Test fun commitReturnsNewOrderAndCancelTheOriginal() {
        val m = mode("p1").move(MoveDir.Right)
        assertEquals(listOf("p2", "p1"), m.commit().take(2))
        assertEquals((1..14).map { "p$it" }, m.cancel())
    }
}
