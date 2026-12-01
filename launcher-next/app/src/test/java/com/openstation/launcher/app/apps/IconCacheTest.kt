package com.openstation.launcher.app.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconCacheTest {
    private val loads = mutableListOf<String>()
    private fun cache(max: Int) = IconCache<String>(max) { k -> loads.add(k); if (k == "none") null else "icon-$k" }

    @Test fun secondGetComesFromCache() {
        val c = cache(2)
        assertEquals("icon-a", c.get("a")); assertEquals("icon-a", c.get("a"))
        assertEquals(listOf("a"), loads)
    }

    @Test fun leastRecentlyUsedIsEvicted() {
        val c = cache(2)
        c.get("a"); c.get("b"); c.get("a") // b давнее
        c.get("c")
        assertEquals(2, c.size)
        assertEquals("icon-a", c.peek("a")); assertNull(c.peek("b")); assertEquals("icon-c", c.peek("c"))
        c.get("b")
        assertEquals(listOf("a", "b", "c", "b"), loads)
    }

    @Test fun missingIconIsNotCached() {
        val c = cache(2)
        assertNull(c.get("none")); assertNull(c.get("none"))
        assertEquals(2, loads.size); assertEquals(0, c.size)
    }

    @Test fun peekNeverLoads() {
        val c = cache(2)
        assertNull(c.peek("a")); assertTrue(loads.isEmpty())
    }
}
