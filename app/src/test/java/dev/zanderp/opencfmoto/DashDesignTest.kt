// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashDesignTest {
    // MotoDash: a design from the dash editor must always become a pack the app accepts.

    private fun all(): DashDesign.Design = DashDesign.starter("t1", "ทดสอบ").apply {
        DashDesign.Kind.entries.forEach { k -> pieces += DashDesign.newPiece(k).also { if (k == DashDesign.Kind.IMAGE) it.src = "img-1.png" } }
        bgImage = "bg.jpg"
    }

    @Test
    fun everyKindParsesAsAPack() {
        val pack = DashPack.parse(DashDesign.toPackJson(all()).toString())
        assertEquals("mine-t1", pack.id)
        assertEquals("ทดสอบ", pack.name)
        // background colour tile + background picture first, so it also fills a wider dash's sides
        val bg = pack.layers(false)[0] as DashPack.Layer.Image
        assertEquals(DashDesign.bgTile(0xFF101312.toInt()), bg.src)
        assertTrue(pack.images.containsAll(listOf("bg.jpg", "img-1.png")))
        assertNull(pack.day)
    }

    @Test
    fun speedIsTheBikesNeverGps() {
        val binds = DashDesign.READINGS.map { it.id }
        assertTrue("bike_speed" in binds)
        assertTrue("speed" !in binds && "avg_kmh" !in binds && "max_kmh" !in binds)
        binds.forEach { assertTrue(it, it in DashPack.BINDS) }
        val layers = DashDesign.pieceLayers(DashDesign.newPiece(DashDesign.Kind.NUMBER))
        assertEquals("bike_speed", layers[0].getString("bind"))
    }

    @Test
    fun anyAngleStaysInRange() {
        for (deg in listOf(-725f, -360f, -181f, 0f, 90f, 359f, 540f, 1000f)) {
            val d = DashDesign.Design("r", "r")
            DashDesign.Kind.entries.forEach { k -> d.pieces += DashDesign.newPiece(k).also { it.rot = deg; it.src = "a.png" } }
            DashPack.parse(DashDesign.toPackJson(d).toString())  // throws if any angle is out of range
            assertTrue(DashDesign.norm(deg) in -180f..180f)
        }
    }

    @Test
    fun tinyAndOddPiecesStillParse() {
        val d = DashDesign.Design("s", "s")
        DashDesign.Kind.entries.forEach { k ->
            d.pieces += DashDesign.newPiece(k).also { it.w = 4f; it.h = 4f; it.thick = 1f; it.sweep = 360f; it.src = "a.png"; it.glow = 99f; it.stroke = 50f }
        }
        d.pieces += DashDesign.newPiece(DashDesign.Kind.TEXT).also { it.text = "" }
        d.pieces += DashDesign.newPiece(DashDesign.Kind.TEXT).also { it.text = "x".repeat(80) }
        d.pieces += DashDesign.newPiece(DashDesign.Kind.NUMBER).also { it.bind = "clock"; it.color2 = 0xFF00FF00.toInt() }
        DashPack.parse(DashDesign.toPackJson(d).toString())
    }

    @Test
    fun saveAndReadBack() {
        val d = all().apply { pieces[0].rot = 33f; pieces[0].color2 = 0x80FF0000.toInt(); bgAlpha = 0.4f }
        val back = DashDesign.parse(d.toJson().toString())
        assertEquals(d.pieces.size, back.pieces.size)
        assertEquals(33f, back.pieces[0].rot, 0.001f)
        assertEquals(0x80FF0000.toInt(), back.pieces[0].color2)
        assertEquals("bg.jpg", back.bgImage)
        assertEquals(0.4f, back.bgAlpha, 0.001f)
        assertEquals(0.4f, (DashPack.parse(DashDesign.toPackJson(back).toString()).layers(false)[1] as DashPack.Layer.Image).alpha, 0.001f)
        assertEquals(d.pieces.map { it.kind }, back.pieces.map { it.kind })
        assertEquals(DashDesign.toPackJson(d).toString(), DashDesign.toPackJson(back).toString())
    }

    @Test
    fun obdRoadSpeed() {
        assertEquals(72, ObdParse.speedKmh("410D48"))
        assertEquals(0, ObdParse.speedKmh("41 0D 00"))
        assertEquals(255, ObdParse.speedKmh("7E8 03 41 0D FF"))
        assertNull(ObdParse.speedKmh("NO DATA"))
        assertNull(ObdParse.speedKmh("410C1AF8"))
    }
}
