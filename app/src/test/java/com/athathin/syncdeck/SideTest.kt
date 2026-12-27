package com.athathin.syncdeck

import com.athathin.syncdeck.data.Names
import com.athathin.syncdeck.data.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** What keeps a sync from touching a phone file that changed after it was listed. */
class SideTest {
    private fun temp(text: String) = File.createTempFile("side", ".txt").apply { writeText(text); deleteOnExit() }

    @Test fun aFileAsListedMayBeReplaced() {
        val f = temp("one")
        assertTrue(Side("a.txt", f.length(), f.lastModified()).isStill(f))
    }

    @Test fun aFileEditedSinceMayNot() {
        val f = temp("one")
        val listed = Side("a.txt", f.length(), f.lastModified())
        f.writeText("longer now")
        assertFalse(listed.isStill(f))
    }

    @Test fun aFileSavedAgainWithTheSameSizeMayNot() {
        val f = temp("one")
        val listed = Side("a.txt", f.length(), f.lastModified() - 5000)
        assertFalse(listed.isStill(f))
    }

    @Test fun aSecondConflictInTheSameMinuteGetsItsOwnName() {
        val at = LocalDateTime.of(2026, 12, 27, 10, 5)
        val first = "a/b (phone copy 2026-12-27 1005).txt"
        assertEquals(first, Names.conflictName("a/b.txt", at) { false })
        assertEquals("a/b (phone copy 2026-12-27 1005 2).txt", Names.conflictName("a/b.txt", at) { it == first })
    }
}
