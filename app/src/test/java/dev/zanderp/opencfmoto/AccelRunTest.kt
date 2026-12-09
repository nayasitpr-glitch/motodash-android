// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccelRunTest {
    // MotoDash (PLAN 10.2). Constant acceleration of 100 km/h in 3.6 s, moving off at [goMs].
    private val a = 100.0 / 3_600.0 // km/h per ms
    private fun speedAt(t: Double, goMs: Double) = if (t <= goMs) 0f else (a * (t - goMs)).toFloat()

    private fun runAt(stepMs: Double, goMs: Double, target: Float = 100f, untilMs: Double = 20_000.0): AccelRun {
        val r = AccelRun(target)
        var t = 0.0
        while (t <= untilMs && r.phase != AccelRun.Phase.DONE && r.phase != AccelRun.Phase.FAILED) {
            r.feed(t, speedAt(t, goMs))
            t += stepMs
        }
        return r
    }

    @Test
    fun tenHertzBetweenSamples() {
        val r = runAt(100.0, goMs = 1_050.0)
        assertEquals(AccelRun.Phase.DONE, r.phase)
        assertEquals(3.6, r.resultSec!!, 0.01)
        assertEquals(50.0, r.distM, 1.0) // ½·v·t = ½ · 27.8 m/s · 3.6 s
    }

    @Test
    fun oneHertzOnASample() {
        val r = runAt(1_000.0, goMs = 1_000.0)
        assertEquals(AccelRun.Phase.DONE, r.phase)
        assertEquals(3.6, r.resultSec!!, 0.01)
    }

    @Test
    fun zeroToSixty() {
        val r = runAt(100.0, goMs = 500.0, target = 60f)
        assertEquals(2.16, r.resultSec!!, 0.01)
    }

    @Test
    fun alreadyMovingDoesNotStart() {
        val r = AccelRun(100f)
        r.feed(0.0, 20f)
        r.feed(100.0, 25f)
        assertEquals(AccelRun.Phase.WAIT_STILL, r.phase)
        r.feed(200.0, 0f)
        assertEquals(AccelRun.Phase.READY, r.phase)
    }

    @Test
    fun slowingDownFails() {
        val r = AccelRun(100f)
        r.feed(0.0, 0f)
        r.feed(100.0, 10f)
        r.feed(200.0, 30f)
        r.feed(300.0, 20f)
        assertEquals(AccelRun.Phase.FAILED, r.phase)
        assertEquals(AccelRun.Fail.SLOWED, r.fail)
        assertNull(r.resultSec)
    }

    @Test
    fun gpsGapFails() {
        val r = AccelRun(100f)
        r.feed(0.0, 0f)
        r.feed(100.0, 10f)
        r.tick(2_500.0)
        assertEquals(AccelRun.Fail.GPS_LOST, r.fail)
    }

    @Test
    fun timeRunsWhileRunning() {
        val r = AccelRun(100f)
        r.feed(0.0, 0f)
        r.feed(100.0, 10f) // line back to 0 km/h at t = 0
        assertEquals(AccelRun.Phase.RUNNING, r.phase)
        assertEquals(1.0, r.elapsedSec(1_000.0), 0.001)
    }
}
