// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsLinkTest {
    // MotoDash (PLAN 10.x): links shared from Google / Apple Maps or pasted in a search box.

    private fun coords(p: MapsLink.Parsed) = p.lat!! to p.lon!!

    @Test
    fun placeLinkPrefersThePinOverTheMapCentre() {
        val p = MapsLink.parse(
            "https://www.google.com/maps/place/Siam+Paragon/@13.7462,100.5320,17z/" +
                "data=!3m1!4b1!4m6!3m5!1s0x30e29ecf:0x1!8m2!3d13.7465982!4d100.5347841!16s%2Fg%2F1",
        )
        assertEquals(13.7465982 to 100.5347841, coords(p))
        assertEquals("Siam Paragon", p.name)
        assertNull(p.followUrl)
    }

    @Test
    fun mapCentreWhenThereIsNoPin() {
        val p = MapsLink.parse("https://www.google.com/maps/@18.7883,98.9853,15z")
        assertEquals(18.7883 to 98.9853, coords(p))
    }

    @Test
    fun droppedPinQueryAndSearchPath() {
        assertEquals(13.746557 to 100.539311, coords(MapsLink.parse("https://maps.google.com/?q=13.746557,100.539311&entry=gps")))
        assertEquals(13.746557 to 100.539311, coords(MapsLink.parse("https://www.google.com/maps/search/13.746557,+100.539311?entry=tts")))
        assertEquals(13.7 to 100.5, coords(MapsLink.parse("https://www.google.com/maps/dir/?api=1&destination=13.7%2C100.5")))
    }

    @Test
    fun shareTextWithShortLinkKeepsTheNameAndMustBeFollowed() {
        val p = MapsLink.parse("สยามพารากอน\n991 ถนนพระรามที่ 1 ปทุมวัน\nhttps://maps.app.goo.gl/AbCdEf123")
        assertFalse(p.hasCoords)
        assertEquals("สยามพารากอน", p.name)
        assertEquals("991 ถนนพระรามที่ 1 ปทุมวัน", p.subtitle)
        assertEquals("https://maps.app.goo.gl/AbCdEf123", p.followUrl)
        assertTrue(MapsLink.looksLike("สยามพารากอน\nhttps://maps.app.goo.gl/AbCdEf123"))
    }

    @Test
    fun ftidLinkWithoutCoordinatesFallsBackToNameAndAddress() {
        val p = MapsLink.parse("https://maps.google.com?q=Siam+Paragon,+991+Rama+I+Rd,+Bangkok&ftid=0x30e29ecf:0x1&entry=gps")
        assertFalse(p.hasCoords)
        assertNull(p.followUrl)
        assertEquals("Siam Paragon", p.name)
        assertEquals("Siam Paragon, 991 Rama I Rd, Bangkok", p.query)
    }

    @Test
    fun appleMapsAndGeoUris() {
        val a = MapsLink.parse("https://maps.apple.com/?ll=13.7563,100.5018&q=Grand%20Palace")
        assertEquals(13.7563 to 100.5018, coords(a))
        assertEquals("Grand Palace", a.name)
        val b = MapsLink.parse("https://maps.apple.com/place?coordinate=7.8804,98.3923&name=Phuket")
        assertEquals(7.8804 to 98.3923, coords(b))
        assertEquals("Phuket", b.name)
        val g = MapsLink.parse("geo:0,0?q=13.75,100.49(Wat+Arun)")
        assertEquals(13.75 to 100.49, coords(g))
        assertEquals("Wat Arun", g.name)
        assertFalse(MapsLink.parse("geo:0,0?q=Wat+Arun").hasCoords)
    }

    @Test
    fun typedCoordinatePairs() {
        assertEquals(13.746557 to 100.539311, coords(MapsLink.parse("13.746557, 100.539311")))
        assertEquals(-33.8568 to 151.2153, coords(MapsLink.parse("-33.8568 151.2153")))
        assertTrue(MapsLink.looksLike(" 13.7, 100.5 "))
        assertFalse(MapsLink.parse("99.5, 100.5").hasCoords) // latitude out of range
    }

    @Test
    fun ordinaryTextIsNotALink() {
        assertFalse(MapsLink.looksLike("Siam Paragon"))
        assertFalse(MapsLink.looksLike("7-Eleven 24"))
        assertFalse(MapsLink.looksLike("https://example.com/maps/place/x"))
        assertTrue(MapsLink.looksLike("https://www.google.co.th/maps/place/Wat+Pho"))
        assertTrue(MapsLink.looksLike("https://goo.gl/maps/xyz"))
    }

    @Test
    fun labelForToasts() {
        assertEquals("สยามพารากอน", MapsLink.label("สยามพารากอน\nhttps://maps.app.goo.gl/x"))
        assertEquals("13.70000, 100.50000", MapsLink.label("13.7,100.5"))
    }
}
