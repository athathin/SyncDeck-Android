package com.athathin.syncdeck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsTest {
    @Test
    fun numbersAreToldFromNames() {
        assertTrue(Calls.looksLikeNumber("+30 690 123 4567"))
        assertTrue(Calls.looksLikeNumber("(210) 555-0000"))
        assertFalse(Calls.looksLikeNumber("12"))
        assertFalse(Calls.looksLikeNumber("Anna"))
        assertFalse(Calls.looksLikeNumber("Unknown caller 123"))
    }

    @Test
    fun aMissedCallIsToldByItsCategoryOrBecauseItJustRang() {
        assertTrue(Calls.missed("missed_call", fromPhoneApp = false, quiet = null))
        assertTrue(Calls.missed(null, fromPhoneApp = true, quiet = 900))
        assertFalse(Calls.missed(null, fromPhoneApp = true, quiet = null))      // a voicemail, say
        assertFalse(Calls.missed(null, fromPhoneApp = true, quiet = 60_000))
        assertFalse(Calls.missed("msg", fromPhoneApp = false, quiet = 900))     // a message right after a call
    }

    @Test
    fun aCallIsToldByItsTypeOrItsCategory() {
        assertEquals(Calls.Kind.RINGING, Calls.kind("call", 1, fullScreen = true, ongoing = true))
        // Google's phone app while its full-screen page rings
        assertEquals(Calls.Kind.RINGING, Calls.kind(null, 1, fullScreen = false, ongoing = true))
        assertEquals(Calls.Kind.ONGOING, Calls.kind("call", 2, fullScreen = false, ongoing = true))
        assertEquals(Calls.Kind.OTHER, Calls.kind("call", 3, fullScreen = false, ongoing = true))
        assertEquals(Calls.Kind.RINGING, Calls.kind("call", 0, fullScreen = true, ongoing = false))
        assertEquals(Calls.Kind.ONGOING, Calls.kind("call", 0, fullScreen = false, ongoing = true))
        assertEquals(Calls.Kind.OTHER, Calls.kind("call", 0, fullScreen = false, ongoing = false))
        assertEquals(null, Calls.kind("msg", 0, fullScreen = false, ongoing = false))
    }

    @Test
    fun onlyRealCallsAreInTheList() {
        assertEquals(listOf("in", "out", "missed", null, "declined", null, "in"), (1..7).map(Calls::past))
    }
}
