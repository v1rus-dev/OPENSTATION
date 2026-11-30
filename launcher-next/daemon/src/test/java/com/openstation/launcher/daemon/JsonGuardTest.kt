package com.openstation.launcher.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonGuardTest {
    @Test fun depthLimit() {
        assertFalse(JsonGuard.exceedsDepth("[".repeat(64)))
        assertTrue(JsonGuard.exceedsDepth("[".repeat(65)))
        assertFalse(JsonGuard.exceedsDepth("[[]]".repeat(1000)))
    }

    @Test fun bracketsInsideStringsAreIgnored() {
        assertFalse(JsonGuard.exceedsDepth("""{"a":"${"[".repeat(500)}"}"""))
        assertFalse(JsonGuard.exceedsDepth("""{"a":"\"${"[".repeat(500)}\""}"""))
        assertTrue(JsonGuard.exceedsDepth("""{"a":"x\\"}${"[".repeat(70)}"""))
    }
}
