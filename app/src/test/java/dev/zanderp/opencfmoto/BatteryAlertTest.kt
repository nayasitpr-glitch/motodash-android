// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import dev.zanderp.opencfmoto.BatteryAlert.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAlertTest {
    // MotoDash (PLAN 10, bike battery alert).

    @Test
    fun levelsParkedAndRunning() {
        assertEquals(Level.OK, BatteryAlert.level(12.6f, running = false))
        assertEquals(Level.LOW, BatteryAlert.level(11.4f, running = false))
        assertEquals(Level.VERY_LOW, BatteryAlert.level(11.1f, running = false))
        assertEquals(Level.OK, BatteryAlert.level(14.1f, running = true))
        assertEquals(Level.LOW, BatteryAlert.level(12.0f, running = true))
        assertEquals(Level.VERY_LOW, BatteryAlert.level(11.7f, running = true))
    }

    @Test
    fun unknownEngineStateFromVoltage() {
        assertTrue(BatteryAlert.running(13.8f, null))
        assertFalse(BatteryAlert.running(12.4f, null))
        assertFalse(BatteryAlert.running(13.8f, false))
    }

    @Test
    fun notifyWhenWorseOrAfterTwelveHours() {
        val h = 3_600_000L
        assertTrue(BatteryAlert.shouldNotify(Level.LOW, Level.OK, 0, 1_000))
        assertFalse(BatteryAlert.shouldNotify(Level.LOW, Level.LOW, 0, 2 * h))
        assertTrue(BatteryAlert.shouldNotify(Level.VERY_LOW, Level.LOW, 0, 2 * h))
        assertFalse(BatteryAlert.shouldNotify(Level.LOW, Level.VERY_LOW, 0, 2 * h))
        assertTrue(BatteryAlert.shouldNotify(Level.LOW, Level.LOW, 0, 12 * h))
        assertFalse(BatteryAlert.shouldNotify(Level.OK, Level.OK, 0, 24 * h))
    }

    @Test
    fun starterDipIsIgnored() {
        val s = BatteryAlert.Sustain(30_000L)
        assertEquals(Level.OK, s.feed(Level.OK, 0))
        // cranking: 3 s very low, then charging again
        assertNull(s.feed(Level.VERY_LOW, 1_000))
        assertNull(s.feed(Level.VERY_LOW, 4_000))
        assertEquals(Level.OK, s.feed(Level.OK, 5_000))
        assertNull(s.feed(Level.LOW, 40_000))
    }

    @Test
    fun sustainedLowCountsAsTheMildestSeen() {
        val s = BatteryAlert.Sustain(30_000L)
        assertNull(s.feed(Level.VERY_LOW, 0))
        assertNull(s.feed(Level.LOW, 10_000))
        assertNull(s.feed(Level.VERY_LOW, 20_000))
        assertEquals(Level.LOW, s.feed(Level.VERY_LOW, 30_000))
    }
}
