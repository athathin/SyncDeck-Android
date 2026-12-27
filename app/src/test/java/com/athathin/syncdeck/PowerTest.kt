package com.athathin.syncdeck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PowerTest {
    @Test
    fun pluggedInIsCharging() {
        assertEquals(46 to true, Power.read(46, 100, 2)?.let { it.percent to it.charging })    // a computer's USB port
        assertEquals(50 to false, Power.read(100, 200, 0)?.let { it.percent to it.charging })
        assertNull(Power.read(-1, 100, 0))
    }
}
