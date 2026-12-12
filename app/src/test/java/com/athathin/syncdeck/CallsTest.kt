package com.athathin.syncdeck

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
}
