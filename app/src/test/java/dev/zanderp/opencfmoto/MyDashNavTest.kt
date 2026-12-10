// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyDashNavTest {
    private fun progress(offM: Double = 5.0, remainM: Double = 2_000.0, turn: GpxNav.TurnCue? = null) =
        GpxNav.Progress(
            nearestIndex = 3, doneM = 100.0, remainM = remainM, offTrackM = offM, snapLat = 13.75, snapLon = 100.5,
            nextWaypoint = null, nextWaypointM = null, trackBearingDeg = 0f, upcomingTurn = turn,
            altitudeM = null, remainAscentM = null, gradePct = null, etaSec = null,
        )

    private fun turn(dir: GpxNav.TurnDir, m: Double, road: String?) =
        GpxNav.TurnCue(index = 9, distanceAlongM = 400.0, distanceFromRiderM = m, dir = dir, speak = "", shortLabel = "", roadName = road)

    @Test
    fun cueFollowsTheRoute() {
        // the next turn, with the road you turn onto
        val left = MyDashNav.cueFor(progress(turn = turn(GpxNav.TurnDir.LEFT, 300.0, "Main St")), 0f, 0f, "Café")
        assertEquals(MyDashNav.Cue(GpxNav.TurnDir.LEFT, 300.0, "Main St"), left)
        // no road name: words for the turn (none outside the app), never a blank line
        assertNull(MyDashNav.cueFor(progress(turn = turn(GpxNav.TurnDir.RIGHT, 80.0, " ")), 0f, 0f, "Café").road)
        // no turn left: the run-in to the destination
        assertEquals(MyDashNav.Cue(GpxNav.TurnDir.ARRIVE, 650.0, "Café"), MyDashNav.cueFor(progress(remainM = 650.0), 0f, 0f, "Café"))
    }

    @Test
    fun offTheRoadPointsBackToIt() {
        val t = turn(GpxNav.TurnDir.LEFT, 300.0, "Main St")
        // heading north, the route is to the east: turn right, 120 m away
        val back = MyDashNav.cueFor(progress(offM = 120.0, turn = t), 0f, 90f, "Café")
        assertEquals(GpxNav.TurnDir.RIGHT, back.dir)
        assertEquals(120.0, back.distM, 0.0)
        // no heading yet (standing still): straight on rather than a guess
        assertEquals(GpxNav.TurnDir.STRAIGHT, MyDashNav.cueFor(progress(offM = 120.0, turn = t), null, 90f, "Café").dir)
        // a few metres off is still on the route
        assertEquals(GpxNav.TurnDir.LEFT, MyDashNav.cueFor(progress(offM = 30.0, turn = t), 0f, 90f, "Café").dir)
    }

    @Test
    fun arrivesOnlyAfterARide() {
        assertTrue(MyDashNav.arrival(30.0, 2_000.0, 40.0))
        assertFalse(MyDashNav.arrival(500.0, 2_000.0, 40.0))
        // started next to it: nothing to guide
        assertTrue(MyDashNav.arrival(120.0, 120.0, 40.0))
    }

    @Test
    fun reroutesLikeTheMap() {
        val r = MyDashNav.Reroute()
        assertFalse(r.due(50.0, 5f, 100_000))           // on the route
        assertFalse(r.due(120.0, 5f, 100_000))          // just left it
        assertFalse(r.due(120.0, 5f, 107_000))          // not 8 s yet
        assertTrue(r.due(120.0, 5f, 108_500))           // off for 8.5 s
        assertFalse(r.due(120.0, 5f, 109_000))          // just asked
        assertFalse(r.due(120.0, 5f, 118_000))          // off 9 s again, but only 9.5 s since the last one
        assertTrue(r.due(120.0, 5f, 124_000))
        // back on the route starts the wait again
        assertFalse(r.due(20.0, 5f, 125_000))
        assertFalse(r.due(120.0, 5f, 141_000))
        assertFalse(r.due(120.0, 5f, 148_000))
        assertTrue(r.due(120.0, 5f, 149_500))
        // a poor or missing fix never reroutes
        val poor = MyDashNav.Reroute()
        assertFalse(poor.due(120.0, 80f, 100_000)); assertFalse(poor.due(120.0, 80f, 120_000))
        assertFalse(poor.due(120.0, null, 140_000))
    }

    @Test
    fun distanceReadsCalmly() {
        assertEquals("250 m", MyDashNav.distText(253.0, MapUnits.METRIC))
        assertEquals("87 m", MyDashNav.distText(87.0, MapUnits.METRIC))
        assertEquals("0 m", MyDashNav.distText(-3.0, MapUnits.METRIC))
        assertTrue(MyDashNav.distText(1_234.0, MapUnits.METRIC).endsWith(" km"))
        assertTrue(MyDashNav.distText(500.0, MapUnits.IMPERIAL).endsWith(" mi"))
    }

    @Test
    fun previewShowsTwoTurnsThenTheEnd() {
        val names = listOf("Main St", "River Rd", "Café")
        assertEquals(MyDashNav.Cue(GpxNav.TurnDir.RIGHT, 320.0, "Main St"), MyDashNav.demoCue(0.0, names))
        assertEquals(GpxNav.TurnDir.LEFT, MyDashNav.demoCue(10.0, names)?.dir)
        assertEquals("River Rd", MyDashNav.demoCue(10.0, names)?.road)
        assertEquals(MyDashNav.Cue(GpxNav.TurnDir.ARRIVE, 105.0, "Café"), MyDashNav.demoCue(20.0, names))
        assertNull(MyDashNav.demoCue(24.0, names))
        var t = 0.0
        while (t < 24.0) { assertTrue(MyDashNav.demoCue(t, names)!!.distM >= 0.0); t += 0.25 }
    }
}
