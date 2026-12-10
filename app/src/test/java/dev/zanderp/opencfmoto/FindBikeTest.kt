// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindBikeTest {
    // MotoDash (PLAN 10, parking arrow).

    @Test
    fun arrowIsBearingMinusHeading() {
        assertEquals(90.0, FindBike.arrowDeg(90.0, 0.0), 1e-9)
        assertEquals(-90.0, FindBike.arrowDeg(0.0, 90.0), 1e-9)
        // across north: bike at 10°, phone facing 350° → 20° to the right
        assertEquals(20.0, FindBike.arrowDeg(10.0, 350.0), 1e-9)
        assertEquals(-20.0, FindBike.arrowDeg(350.0, 10.0), 1e-9)
        assertEquals(-180.0, FindBike.arrowDeg(180.0, 0.0), 1e-9)
    }

    @Test
    fun smoothingTakesTheShortWayRound() {
        val s = FindBike.smooth(359.0, 1.0, 0.5)
        assertTrue("got $s", s < 0.5 || s > 359.5)
        assertEquals(45.0, FindBike.smooth(null, 45.0, 0.2), 1e-9)
        assertEquals(10.0, FindBike.smooth(0.0, 20.0, 0.5), 1e-6)
    }

    @Test
    fun clockHours() {
        assertEquals(12, FindBike.clockHour(0.0))
        assertEquals(3, FindBike.clockHour(90.0))
        assertEquals(9, FindBike.clockHour(-90.0))
        assertEquals(6, FindBike.clockHour(-180.0))
        assertEquals(1, FindBike.clockHour(40.0))
        assertEquals(12, FindBike.clockHour(-14.0))
    }

    @Test
    fun hereUsesGpsErrorUpToACap() {
        assertTrue(FindBike.isHere(10.0, null))
        assertFalse(FindBike.isHere(20.0, 5f))
        assertTrue(FindBike.isHere(20.0, 25f))
        assertFalse(FindBike.isHere(40.0, 80f))
    }
}
