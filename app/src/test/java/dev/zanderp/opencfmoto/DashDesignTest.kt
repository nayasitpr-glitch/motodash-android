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
    fun everyTemplateParses() {
        for (t in DashDesign.TEMPLATES) {
            val d = DashDesign.template(t, "t-$t", t)
            val pack = DashPack.parse(DashDesign.toPackJson(d).toString())
            // every picture the app has to draw is one it knows how to draw
            for (name in pack.images) assertTrue(name, DashDesign.bgTileColor(name) != null || DashDesign.lampPicParts(name) != null)
        }
    }

    private fun lit(p: DashDesign.Piece, v: Double): Boolean {
        val l = DashPack.parse(DashDesign.toPackJson(DashDesign.Design("l", "l").apply { pieces += p }).toString())
            .layers(false).filterIsInstance<DashPack.Layer.Lamps>().single()
        return DashPack.litCount(DashPack.fraction(v, l.min, l.max), l.items.size) == 1
    }

    @Test
    fun lampLightsAtItsLevel() {
        val hot = DashDesign.newPiece(DashDesign.Kind.LAMP)   // coolant, 105 °C and above
        assertEquals("coolant", hot.bind)
        assertTrue(lit(hot, 105.0)); assertTrue(lit(hot, 118.0))
        assertTrue(!lit(hot, 104.0)); assertTrue(!lit(hot, 20.0))
        val low = DashDesign.newPiece(DashDesign.Kind.LAMP).apply { bind = "volt"; DashDesign.lampDefaults(this) }   // 12 V and below
        assertTrue(low.below)
        assertTrue(lit(low, 12.0)); assertTrue(lit(low, 11.2))
        assertTrue(!lit(low, 12.4)); assertTrue(!lit(low, 14.1))
        assertTrue(!lit(hot.apply { threshold = 50f }, Double.NaN))
    }

    @Test
    fun lampPictures() {
        val p = DashDesign.newPiece(DashDesign.Kind.LAMP).apply { color = 0xFFFF4D4D.toInt(); track = 0x33FFFFFF; glow = 12f }
        assertEquals(Triple("temp", 0xFFFF4D4D.toInt(), true), DashDesign.lampPicParts(DashDesign.lampOn(p)))
        assertEquals(Triple("temp", 0x33FFFFFF, false), DashDesign.lampPicParts(DashDesign.lampOff(p)!!))
        p.track = 0   // see-through when off: no unlit picture at all
        assertNull(DashDesign.lampOff(p))
        assertEquals(0xFF101312.toInt(), DashDesign.bgTileColor(DashDesign.bgTile(0xFF101312.toInt())))
        assertNull(DashDesign.lampPicParts("lamp-rocket-ffffffff.png"))
        assertNull(DashDesign.bgTileColor("img-abc.png"))
    }

    @Test
    fun lockAndLampSurviveSaving() {
        val d = DashDesign.Design("k", "k")
        d.pieces += DashDesign.newPiece(DashDesign.Kind.LAMP).apply { locked = true; icon = "bolt"; threshold = 9500f; below = false }
        val back = DashDesign.parse(d.toJson().toString()).pieces.single()
        assertTrue(back.locked)
        assertEquals("bolt", back.icon)
        assertEquals(9500f, back.threshold, 0.01f)
    }

    @Test
    fun songPieceShowsThePlayingSong() {
        val d = DashDesign.Design("s", "s").apply { pieces += DashDesign.newPiece(DashDesign.Kind.SONG) }
        val back = DashDesign.parse(d.toJson().toString())
        assertEquals(DashDesign.Kind.SONG, back.pieces.single().kind)
        val t = DashPack.parse(DashDesign.toPackJson(back).toString()).layers(false).filterIsInstance<DashPack.Layer.Text>().single()
        assertEquals(DashPack.BIND_TRACK, t.bind)
        assertEquals("", t.missing)   // nothing playing: nothing drawn
    }

    @Test
    fun navPiecesShowTheTurn() {
        val d = DashDesign.Design("n", "n").apply { pieces += DashDesign.navSet() }
        val back = DashDesign.parse(d.toJson().toString())
        assertEquals(listOf(DashDesign.Kind.TURN, DashDesign.Kind.TURN_DIST, DashDesign.Kind.TURN_ROAD), back.pieces.map { it.kind })
        val layers = DashPack.parse(DashDesign.toPackJson(back).toString()).layers(false)
        val arrow = layers.filterIsInstance<DashPack.Layer.Maneuver>().single()
        assertEquals(0xFFD9B25C.toInt(), arrow.color)
        val words = layers.filterIsInstance<DashPack.Layer.Text>().filter { it.bind != null }
        assertEquals(listOf(DashPack.BIND_TURN_DIST, DashPack.BIND_TURN_ROAD), words.map { it.bind })
        assertTrue(words.all { it.missing == "" && it.unit.isEmpty() })   // not navigating: nothing drawn
        // the set sits clear of the bike's strip, like the templates
        for (p in DashDesign.navSet()) assertTrue("${p.kind}", p.y + p.h <= 284f)
        // a pack's arrow needs no colour (white) and no pictures
        val pack = """{"format":1,"id":"a","name":"a","author":"a","version":1,"night":{"layers":[{"type":"maneuver","x":10,"y":10,"w":80,"h":80}]}}"""
        assertEquals(0xFFFFFFFF.toInt(), DashPack.parse(pack).layers(false).filterIsInstance<DashPack.Layer.Maneuver>().single().color)
    }

    @Test
    fun templatesStayClearOfTheBikesStrip() {
        // the bike paints its own status strip over y > 326, and x > 676 below y 284 (MyDashView.SAFE_*)
        for (t in DashDesign.TEMPLATES) for (p in DashDesign.template(t, "t", t).pieces) {
            val (bottom, right) = when (p.kind) {
                // the open bottom of a dial: its arc ends at 45° below the centre
                DashDesign.Kind.RING, DashDesign.Kind.NEEDLE -> (p.cy + p.w / 2f * 0.71f) to (p.cx + p.w / 2f * 0.71f)
                else -> (p.y + p.h) to (p.x + p.w)
            }
            assertTrue("$t ${p.kind} bottom $bottom", bottom <= 326f)
            assertTrue("$t ${p.kind} in the corner", bottom <= 284f || right <= 676f)
        }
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
