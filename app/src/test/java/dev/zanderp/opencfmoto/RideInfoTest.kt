// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RideInfoTest {
    @Before fun start() = RideInfo.clear()
    @After fun end() = RideInfo.clear()

    private fun banner(now: Long, msgs: String = RideInfo.MSG_FULL) = RideInfo.banner(now, calls = true, msgMode = msgs, songs = true)

    @Test
    fun whichCallsRing() {
        assertTrue(RideInfo.isRinging(RideInfo.CALL_TYPE_INCOMING, hasFullScreen = false))
        assertFalse(RideInfo.isRinging(RideInfo.CALL_TYPE_ONGOING, hasFullScreen = true))      // answered
        assertFalse(RideInfo.isRinging(RideInfo.CALL_TYPE_SCREENING, hasFullScreen = true))
        assertTrue(RideInfo.isRinging(RideInfo.CALL_TYPE_UNKNOWN, hasFullScreen = true))       // older dialers
        assertFalse(RideInfo.isRinging(RideInfo.CALL_TYPE_UNKNOWN, hasFullScreen = false))
    }

    @Test
    fun whichNotificationsAreChats() {
        assertTrue(RideInfo.isChat("msg", "any.app", summary = false, ongoing = false))
        assertTrue(RideInfo.isChat(null, "jp.naver.line.android", summary = false, ongoing = false))
        assertFalse(RideInfo.isChat("msg", "any.app", summary = true, ongoing = false))
        assertFalse(RideInfo.isChat(null, "com.some.game", summary = false, ongoing = false))
        assertFalse(RideInfo.isChat("msg", "any.app", summary = false, ongoing = true))
    }

    @Test
    fun callComesFirstAndGoesWhenAnswered() {
        RideInfo.onMessage("m1", "LINE", "Ton", "hi", 1_000)
        RideInfo.ringing("c1", "Mum", 2_000)
        assertEquals(RideInfo.Banner.Ring("Mum"), banner(3_000))
        RideInfo.removed("c1")
        assertEquals(RideInfo.Banner.Chat("LINE", "Ton", "hi"), banner(3_000))
        // a call that never stops ringing doesn't stay forever
        RideInfo.ringing("c2", "Mum", 10_000)
        assertNull(banner(10_000 + RideInfo.CALL_MAX_MS).takeIf { it is RideInfo.Banner.Ring })
    }

    @Test
    fun messagesShowOnceForAWhile() {
        assertTrue(RideInfo.onMessage("k", "LINE", "Ton", "where are you", 1_000))
        assertFalse(RideInfo.onMessage("k", "LINE", "Ton", "where are you", 2_000))   // same one posted again
        assertEquals(1_000L, RideInfo.message!!.atMs)
        assertTrue(RideInfo.onMessage("k", "LINE", "Ton", "at the café", 3_000))     // a new line in the same chat
        assertEquals(RideInfo.Banner.Chat("LINE", "Ton", "at the café"), banner(3_000 + RideInfo.MESSAGE_MS - 1))
        assertNull(banner(3_000 + RideInfo.MESSAGE_MS))
        // the rider chose who only / nothing
        assertEquals(RideInfo.Banner.Chat("LINE", "Ton", null), banner(3_500, RideInfo.MSG_SENDER))
        assertNull(banner(3_500, RideInfo.MSG_OFF))
        assertFalse(RideInfo.onMessage("e", "LINE", " ", "", 4_000))
        // the same words sent again (a new message time) do pop up again
        assertTrue(RideInfo.onMessage("s", "LINE", "Ton", "ok", 5_000, stamp = 111))
        assertFalse(RideInfo.onMessage("s", "LINE", "Ton", "ok", 5_500, stamp = 111))
        assertTrue(RideInfo.onMessage("s", "LINE", "Ton", "ok", 6_000, stamp = 222))
    }

    @Test
    fun songPopsUpWhenItChanges() {
        RideInfo.onTrack("Night Ride", "Band", playing = true, now = 1_000)
        assertEquals(RideInfo.Banner.Song("Night Ride", "Band"), banner(1_500))
        assertNull(banner(1_000 + RideInfo.TRACK_MS))
        assertEquals("Night Ride · Band", RideInfo.trackText())
        // same song still playing: no new pop-up
        RideInfo.onTrack("Night Ride", "Band", playing = true, now = 20_000)
        assertNull(banner(20_000))
        // paused: nothing on the dash; playing again: it pops up again
        RideInfo.onTrack("Night Ride", "Band", playing = false, now = 30_000)
        assertNull(RideInfo.trackText())
        RideInfo.onTrack("Night Ride", "Band", playing = true, now = 40_000)
        assertEquals(RideInfo.Banner.Song("Night Ride", "Band"), banner(40_100))
        RideInfo.onTrack("Next", "", playing = true, now = 50_000)
        assertEquals("Next", RideInfo.trackText())
        assertEquals(RideInfo.Banner.Song("Next", ""), RideInfo.banner(50_100, calls = true, msgMode = RideInfo.MSG_OFF, songs = true))
        assertNull(RideInfo.banner(50_100, calls = true, msgMode = RideInfo.MSG_OFF, songs = false))
    }

    @Test
    fun tryItCleansUp() {
        RideInfo.demoCall("Mum", 1_000)
        RideInfo.demoMessage("Ton", "hi", 2_000)
        assertNull(RideInfo.call)
        RideInfo.demoSong("Night Ride", "Band", 3_000)
        assertNull(RideInfo.message)
        RideInfo.demoEnd()
        assertNull(RideInfo.track)
        // a real song is not touched by the end of "Try it"
        RideInfo.onTrack("Real", "Song", playing = true, now = 4_000)
        RideInfo.demoEnd()
        assertEquals("Real · Song", RideInfo.trackText())
    }
}
