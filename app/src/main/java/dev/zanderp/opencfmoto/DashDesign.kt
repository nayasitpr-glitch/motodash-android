// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash: a dash the rider builds in the editor (DashEditorActivity). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * The rider's own dash: a background and pieces (numbers, text, needle dials, rings, bars, pictures) placed
 * freely on the 800 × 416 design space, each with its own size, angle and colours.
 *
 * It is kept as [Design] (design.json, what the editor reads back) and turned into an ordinary dash pack
 * ([toPackJson] → dash.json) when saved, so the bike draws it with the same [DashPackRenderer] as imported packs.
 * Pure JSON: no Android types, so it is unit-tested on the JVM.
 */
object DashDesign {
    const val FORMAT = 1
    const val FILE = "design.json"
    const val ID_PREFIX = "mine-"
    const val MAX_PIECES = 60

    enum class Kind(val id: String) {
        NUMBER("number"), TEXT("text"), NEEDLE("needle"), RING("ring"), BAR("bar"), IMAGE("image"), LAMP("lamp"),
        /** The song playing on the phone ("title · artist"), empty when nothing plays. */
        SONG("song"),
        /** Navigating on My dashboard ([MyDashNav]): the turn arrow, the distance to it and the road; empty otherwise. */
        TURN("turn"), TURN_DIST("turn_dist"), TURN_ROAD("turn_road"),
    }

    /** Pieces that show words, not a number, through a [DashPack.WORD_BINDS] bind. */
    val WORD_KINDS = setOf(Kind.SONG, Kind.TURN_DIST, Kind.TURN_ROAD)

    /** Warning-lamp icons; the app draws them as pictures ([lampPic]) in the lamp's lit / unlit colour. */
    val LAMP_ICONS = listOf("temp", "battery", "bolt", "alert", "gauge", "flag")

    /** Starting points offered for a new dash ([template]). */
    val TEMPLATES = listOf("classic", "sport", "twin", "minimal", "blank")

    /** A reading a piece can show. [scale] = follows the bike's speed / rpm scale instead of [max]. */
    data class Reading(val id: String, val unit: String, val decimals: Int, val max: Double, val scale: String? = null, val gauge: Boolean = true)

    /**
     * What the editor offers. Speed is the bike's own (OBD), never GPS: the rider asked for that, so "speed",
     * "avg_kmh" and "max_kmh" (GPS) are left out.
     */
    val READINGS = listOf(
        Reading("bike_speed", "km/h", 0, 240.0, scale = "speed"),
        Reading("rpm", "", 0, 14_000.0, scale = "rpm"),
        Reading("coolant", "°C", 0, 130.0),
        Reading("volt", "V", 1, 16.0),
        Reading("clock", "", 0, 1440.0, gauge = false),
        Reading("trip_km", "km", 1, 500.0),
        Reading("phone_battery", "%", 0, 100.0),
        Reading("altitude", "m", 0, 3000.0),
        Reading("heading", "°", 0, 360.0),
    )

    fun reading(id: String): Reading = READINGS.firstOrNull { it.id == id } ?: READINGS[0]

    class Piece(
        var kind: Kind,
        /** Box in design units; the angle turns it round its centre. */
        var x: Float, var y: Float, var w: Float, var h: Float,
        var rot: Float = 0f,
        var bind: String = "bike_speed",
        var text: String = "",
        /** Main colour: digits / text, the lit part of a ring or bar, the needle dial's arc. */
        var color: Int = 0xFFE9EEEB.toInt(),
        /** Second colour of a top-to-bottom gradient (numbers, text) or along a ring / dial; null = none. */
        var color2: Int? = null,
        /** The unlit track of a ring, bar or dial. */
        var track: Int = 0x33FFFFFF,
        var needle: Int = 0xFFE24B4A.toInt(),
        /** Dial numbers and marks. */
        var ink: Int = 0xFFE9EEEB.toInt(),
        var font: String = "archivo-black",
        /** Glow radius in design units (0 = off), in [color]. */
        var glow: Float = 0f,
        var stroke: Float = 0f,
        var strokeColor: Int = 0xFF000000.toInt(),
        var alpha: Float = 1f,
        /** Picture file in the design folder (pictures only). */
        var src: String? = null,
        var showUnit: Boolean = true,
        /** Ring and dial: how far round they go, degrees. */
        var sweep: Float = 270f,
        /** Ring, dial and bar: thickness as a share of the radius (ring, dial) or of the height (bar). */
        var thick: Float = 0.12f,
        /** Bar: segments (0 = smooth) and corner roundness 0..1. */
        var steps: Int = 0,
        var round: Float = 1f,
        /** Locked pieces can't be tapped or dragged on the preview (pick them in the layer list). */
        var locked: Boolean = false,
        /** Warning lamp: icon ([LAMP_ICONS]), and it lights when the reading reaches [threshold] (or falls to it, [below]). */
        var icon: String = "temp",
        var threshold: Float = 105f,
        var below: Boolean = false,
    ) {
        val cx get() = x + w / 2f
        val cy get() = y + h / 2f
        fun copy(): Piece = fromJson(toJson())
        fun toJson(): JSONObject = JSONObject().apply {
            put("kind", kind.id); put("x", x.toDouble()); put("y", y.toDouble()); put("w", w.toDouble()); put("h", h.toDouble())
            put("rot", rot.toDouble()); put("bind", bind); put("text", text)
            put("color", hex(color)); color2?.let { put("color2", hex(it)) }
            put("track", hex(track)); put("needle", hex(needle)); put("ink", hex(ink))
            put("font", font); put("glow", glow.toDouble()); put("stroke", stroke.toDouble()); put("strokeColor", hex(strokeColor))
            put("alpha", alpha.toDouble()); src?.let { put("src", it) }; put("showUnit", showUnit)
            put("sweep", sweep.toDouble()); put("thick", thick.toDouble()); put("steps", steps); put("round", round.toDouble())
            put("locked", locked)
            if (kind == Kind.LAMP) { put("icon", icon); put("threshold", threshold.toDouble()); put("below", below) }
        }
    }

    class Design(
        var id: String,
        var name: String,
        var bg: Int = 0xFF101312.toInt(),
        /** Background picture (cropped to 800:416 when picked); drawn over [bg]. */
        var bgImage: String? = null,
        /** How strongly the picture shows over the colour (lower = darker / tinted, so readings stand out). */
        var bgAlpha: Float = 1f,
        val pieces: MutableList<Piece> = ArrayList(),
    ) {
        val packId get() = ID_PREFIX + id
        fun toJson(): JSONObject = JSONObject().apply {
            put("format", FORMAT); put("id", id); put("name", name); put("bg", hex(bg)); bgImage?.let { put("bgImage", it) }
            put("bgAlpha", bgAlpha.toDouble())
            put("pieces", JSONArray().apply { pieces.forEach { put(it.toJson()) } })
        }
        /** Every picture the design uses (the background colour's tile included). */
        fun pictures(): Set<String> = buildSet {
            add(bgTile(bg)); bgImage?.let { add(it) }
            pieces.forEach { p ->
                if (p.kind == Kind.IMAGE) p.src?.let { add(it) }
                if (p.kind == Kind.LAMP) { add(lampOn(p)); lampOff(p)?.let { add(it) } }
            }
        }
    }

    // ── starting points ───────────────────────────────────────────────────────────────────────

    /** A new piece of [kind] in the middle of the design, at a sensible size. */
    fun newPiece(kind: Kind): Piece = when (kind) {
        Kind.NUMBER -> Piece(kind, 300f, 140f, 200f, 110f)
        Kind.TEXT -> Piece(kind, 300f, 180f, 200f, 50f, text = "MotoDash", font = "archivo-extrabold")
        Kind.NEEDLE -> Piece(kind, 260f, 68f, 280f, 280f, color = 0xFFD9B25C.toInt())
        Kind.RING -> Piece(kind, 280f, 88f, 240f, 240f, color = 0xFF5DCAA5.toInt(), thick = 0.14f)
        Kind.BAR -> Piece(kind, 250f, 300f, 300f, 34f, bind = "rpm", color = 0xFF5DCAA5.toInt(), thick = 1f)
        Kind.IMAGE -> Piece(kind, 320f, 128f, 160f, 160f)
        Kind.LAMP -> Piece(kind, 370f, 178f, 60f, 60f, bind = "coolant", color = 0xFFFF4D4D.toInt(), glow = 12f).also { lampDefaults(it) }
        Kind.SONG -> Piece(kind, 200f, 252f, 400f, 36f, font = "archivo-semibold", color = 0xFFE9EEEB.toInt())
        Kind.TURN -> Piece(kind, 340f, 98f, 120f, 120f, color = 0xFFD9B25C.toInt())
        Kind.TURN_DIST -> Piece(kind, 300f, 130f, 200f, 64f, font = "archivo-extrabold", color = 0xFFFFFFFF.toInt())
        Kind.TURN_ROAD -> Piece(kind, 200f, 204f, 400f, 34f, font = "archivo-semibold", color = 0xFFE9EEEB.toInt())
    }

    /** All three navigation pieces together at the top left: the arrow, the distance beside it, the road under that. */
    fun navSet(): List<Piece> = listOf(
        Piece(Kind.TURN, 32f, 24f, 112f, 112f, color = 0xFFD9B25C.toInt()),
        Piece(Kind.TURN_DIST, 156f, 30f, 240f, 64f, font = "archivo-extrabold", color = 0xFFFFFFFF.toInt()),
        Piece(Kind.TURN_ROAD, 156f, 100f, 320f, 32f, font = "archivo-semibold", color = 0xFFE9EEEB.toInt()),
    )

    /** A sensible warning level for the lamp's reading (engine hot, battery low, shift light…). */
    fun lampDefaults(p: Piece) {
        val (t, low, icon) = when (p.bind) {
            "coolant" -> Triple(105f, false, "temp")
            "volt" -> Triple(12f, true, "battery")
            "rpm" -> Triple(9000f, false, "bolt")
            "bike_speed" -> Triple(120f, false, "alert")
            "phone_battery" -> Triple(20f, true, "battery")
            "trip_km" -> Triple(300f, false, "flag")
            "altitude" -> Triple(2000f, false, "gauge")
            else -> Triple(180f, false, "alert")
        }
        p.threshold = t; p.below = low; p.icon = icon
    }

    /** What a brand-new design starts with: a dial with the speed in it and the clock. */
    fun starter(id: String, name: String): Design = template("classic", id, name)

    private fun lamp(x: Float, y: Float, size: Float, bind: String, color: Int) =
        Piece(Kind.LAMP, x, y, size, size, bind = bind, color = color, glow = 12f).also { lampDefaults(it) }

    /** One of [TEMPLATES] as a new design. */
    fun template(t: String, id: String, name: String): Design = when (t) {
        "sport" -> Design(id, name, bg = 0xFF07090B.toInt()).apply {
            pieces += Piece(Kind.BAR, 40f, 24f, 720f, 36f, bind = "rpm", color = 0xFFE24B4A.toInt(), track = 0x22FFFFFF, thick = 1f, steps = 30, round = 0.15f)
            pieces += Piece(Kind.NUMBER, 170f, 72f, 440f, 180f, color = 0xFFFFFFFF.toInt(), color2 = 0xFF8F9A95.toInt())
            pieces += Piece(Kind.NUMBER, 40f, 262f, 180f, 52f, bind = "coolant", font = "barlow-bold", color = 0xFF8F9A95.toInt())
            pieces += Piece(Kind.NUMBER, 250f, 262f, 180f, 52f, bind = "volt", font = "barlow-bold", color = 0xFF8F9A95.toInt())
            pieces += Piece(Kind.NUMBER, 460f, 262f, 180f, 52f, bind = "clock", font = "barlow-bold", showUnit = false)
            pieces += lamp(698f, 84f, 52f, "rpm", 0xFFFFC53D.toInt())
            pieces += lamp(698f, 148f, 52f, "coolant", 0xFFFF4D4D.toInt())
            pieces += lamp(698f, 212f, 52f, "volt", 0xFFFF8A3D.toInt())
        }
        "twin" -> Design(id, name, bg = 0xFF0E1116.toInt()).apply {
            pieces += Piece(Kind.RING, 40f, 24f, 300f, 300f, color = 0xFF2EE6D6.toInt(), color2 = 0xFF6C8CFF.toInt(), thick = 0.12f)
            pieces += Piece(Kind.NUMBER, 105f, 126f, 170f, 92f)
            pieces += Piece(Kind.RING, 460f, 24f, 300f, 300f, bind = "rpm", color = 0xFFD9B25C.toInt(), color2 = 0xFFE24B4A.toInt(), thick = 0.12f)
            pieces += Piece(Kind.NUMBER, 525f, 132f, 170f, 80f, bind = "rpm")
            pieces += Piece(Kind.TEXT, 570f, 216f, 80f, 26f, text = "RPM", font = "archivo-semibold", color = 0xFF8F9A95.toInt())
            pieces += Piece(Kind.NUMBER, 340f, 10f, 120f, 40f, bind = "clock", font = "archivo-extrabold", showUnit = false)
            pieces += lamp(375f, 252f, 50f, "coolant", 0xFFFF4D4D.toInt())
        }
        "minimal" -> Design(id, name, bg = 0xFF000000.toInt()).apply {
            pieces += Piece(Kind.NUMBER, 150f, 66f, 500f, 210f, font = "barlow-bold", color = 0xFFFFFFFF.toInt())
            pieces += Piece(Kind.NUMBER, 330f, 14f, 140f, 44f, bind = "clock", font = "archivo-medium", color = 0xFF8F9A95.toInt(), showUnit = false)
            pieces += Piece(Kind.BAR, 150f, 294f, 500f, 10f, bind = "rpm", color = 0xFFFFFFFF.toInt(), track = 0x22FFFFFF, thick = 1f)
        }
        "blank" -> Design(id, name)
        else -> Design(id, name).apply {
            pieces += Piece(Kind.NEEDLE, 40f, 8f, 320f, 320f, color = 0xFFD9B25C.toInt())
            pieces += Piece(Kind.NUMBER, 152f, 200f, 96f, 50f)
            pieces += Piece(Kind.BAR, 420f, 70f, 320f, 34f, bind = "rpm", color = 0xFF5DCAA5.toInt(), thick = 1f, steps = 12, round = 0.3f)
            pieces += Piece(Kind.NUMBER, 440f, 140f, 220f, 110f, bind = "clock", showUnit = false)
        }
    }

    // ── storage ───────────────────────────────────────────────────────────────────────────────

    fun parse(json: String): Design {
        val o = JSONObject(json)
        val d = Design(
            o.optString("id").ifEmpty { "x" }, o.optString("name").take(DashPack.MAX_TEXT).ifEmpty { "MotoDash" },
            color(o.optString("bg"), 0xFF101312.toInt()), o.optString("bgImage").takeIf { it.isNotEmpty() },
            o.optDouble("bgAlpha", 1.0).toFloat().takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 1f,
        )
        val arr = o.optJSONArray("pieces") ?: JSONArray()
        for (i in 0 until min(arr.length(), MAX_PIECES)) arr.optJSONObject(i)?.let { d.pieces += fromJson(it) }
        return d
    }

    fun fromJson(o: JSONObject): Piece {
        val kind = Kind.entries.firstOrNull { it.id == o.optString("kind") } ?: Kind.TEXT
        fun f(k: String, def: Float) = o.optDouble(k, def.toDouble()).toFloat().takeIf { !it.isNaN() } ?: def
        return Piece(
            kind, f("x", 300f), f("y", 150f), max(4f, f("w", 100f)), max(4f, f("h", 60f)), f("rot", 0f),
            o.optString("bind", "bike_speed").takeIf { b -> READINGS.any { it.id == b } } ?: "bike_speed",
            o.optString("text").take(DashPack.MAX_TEXT),
            color(o.optString("color"), 0xFFE9EEEB.toInt()),
            o.optString("color2").takeIf { it.isNotEmpty() }?.let { color(it, 0xFFFFFFFF.toInt()) },
            color(o.optString("track"), 0x33FFFFFF), color(o.optString("needle"), 0xFFE24B4A.toInt()),
            color(o.optString("ink"), 0xFFE9EEEB.toInt()),
            o.optString("font", "archivo-black").takeIf { it in DashPack.FONTS } ?: "archivo-black",
            f("glow", 0f).coerceIn(0f, 60f), f("stroke", 0f).coerceIn(0f, 30f), color(o.optString("strokeColor"), 0xFF000000.toInt()),
            f("alpha", 1f).coerceIn(0f, 1f), o.optString("src").takeIf { it.isNotEmpty() }, o.optBoolean("showUnit", true),
            f("sweep", 270f).coerceIn(10f, 360f), f("thick", 0.12f).coerceIn(0.02f, 1f), o.optInt("steps", 0).coerceIn(0, 40),
            f("round", 1f).coerceIn(0f, 1f),
            o.optBoolean("locked", false),
            o.optString("icon").takeIf { it in LAMP_ICONS } ?: "temp",
            f("threshold", 105f).coerceIn(-10_000f, 100_000f),
            o.optBoolean("below", false),
        )
    }

    // ── to a dash pack ────────────────────────────────────────────────────────────────────────

    /** Name of the tiny one-colour picture that paints the background colour (the editor writes it). */
    fun bgTile(color: Int): String = "bg-" + String.format(java.util.Locale.ROOT, "%08x", color) + ".png"

    /** The colour a [bgTile] name stands for; null for any other name. */
    fun bgTileColor(name: String): Int? =
        Regex("^bg-([0-9a-f]{8})\\.png$").find(name)?.groupValues?.get(1)?.toLong(16)?.toInt()

    /** Name of a lamp icon picture the app draws: icon, colour and whether it glows. */
    fun lampPic(icon: String, color: Int, glow: Boolean): String =
        "lamp-$icon-" + String.format(java.util.Locale.ROOT, "%08x", color) + (if (glow) "-g" else "") + ".png"

    /** (icon, colour, glow) of a [lampPic] name; null for any other name. */
    fun lampPicParts(name: String): Triple<String, Int, Boolean>? {
        val m = Regex("^lamp-([a-z]+)-([0-9a-f]{8})(-g)?\\.png$").find(name) ?: return null
        val icon = m.groupValues[1].takeIf { it in LAMP_ICONS } ?: return null
        return Triple(icon, m.groupValues[2].toLong(16).toInt(), m.groupValues[3].isNotEmpty())
    }

    fun lampOn(p: Piece): String = lampPic(p.icon, p.color, p.glow > 0f)
    /** Null when the unlit colour is see-through: the lamp disappears when off. */
    fun lampOff(p: Piece): String? = if ((p.track ushr 24) == 0) null else lampPic(p.icon, p.track, false)

    /**
     * dash.json for [d]: one variant used day and night. Every value in it is inside what [DashPack.parse] accepts
     * (sizes > 0, sweeps 1..360, angles -360..360, text ≤ 40), so a saved design always imports.
     */
    fun toPackJson(d: Design): JSONObject {
        val layers = JSONArray()
        layers.put(image(bgTile(d.bg), 0f, 0f, DashPack.W, DashPack.H, 1f, 0f))
        d.bgImage?.let { layers.put(image(it, 0f, 0f, DashPack.W, DashPack.H, d.bgAlpha, 0f)) }
        for (p in d.pieces.take(MAX_PIECES)) pieceLayers(p).forEach { layers.put(it) }
        return JSONObject().apply {
            put("format", DashPack.FORMAT)
            put("id", d.packId)
            put("name", d.name.take(DashPack.MAX_TEXT).ifBlank { "MotoDash" })
            put("author", "MotoDash")
            put("version", 1)
            put("night", JSONObject().put("layers", layers))
        }
    }

    fun pieceLayers(p: Piece): List<JSONObject> {
        val r = reading(p.bind)
        val rot = norm(p.rot)
        return when (p.kind) {
            Kind.IMAGE -> p.src?.let { listOf(image(it, p.x, p.y, p.w, p.h, p.alpha, rot, p.cx, p.cy)) } ?: emptyList()
            Kind.TURN -> listOf(JSONObject().apply {
                put("type", "maneuver"); put("x", p.x.toDouble()); put("y", p.y.toDouble())
                put("w", max(1f, p.w).toDouble()); put("h", max(1f, p.h).toDouble())
                put("color", hex(p.color)); put("alpha", p.alpha.toDouble())
                if (p.glow > 0f) put("glow", glow(p.color, p.glow))
                turn(this, rot, p.cx, p.cy)
            })
            Kind.NUMBER, Kind.TEXT, Kind.SONG, Kind.TURN_DIST, Kind.TURN_ROAD -> {
                val size = max(4f, p.h).coerceAtMost(400f)
                listOf(JSONObject().apply {
                    put("type", "text")
                    put("x", p.cx.toDouble()); put("y", (p.y + p.h * 0.86f).toDouble())
                    if (p.kind in WORD_KINDS) {
                        // nothing playing / not navigating: nothing shown
                        put("bind", when (p.kind) {
                            Kind.TURN_DIST -> DashPack.BIND_TURN_DIST
                            Kind.TURN_ROAD -> DashPack.BIND_TURN_ROAD
                            else -> DashPack.BIND_TRACK
                        })
                        put("missing", "")
                    } else if (p.kind == Kind.NUMBER) {
                        put("bind", r.id); put("decimals", r.decimals); put("missing", "--")
                        if (p.showUnit && r.unit.isNotEmpty()) { put("unit", r.unit); put("unitSize", (size * 0.32f).coerceAtLeast(4f).toDouble()) }
                    } else put("text", p.text.take(DashPack.MAX_TEXT).ifEmpty { " " })
                    put("size", size.toDouble()); put("font", p.font); put("align", "center")
                    put("maxWidth", max(4f, p.w).toDouble())
                    paint(this, p.color, p.color2)
                    if (p.stroke > 0f) put("stroke", JSONObject().put("color", hex(p.strokeColor)).put("width", p.stroke.toDouble()))
                    if (p.glow > 0f) put("glow", glow(p.color, p.glow))
                    put("alpha", p.alpha.toDouble())
                    turn(this, rot, p.cx, p.cy)
                })
            }
            Kind.RING -> {
                val rr = min(p.w, p.h) / 2f
                val width = max(1f, rr * p.thick)
                listOf(arc(p, r, p.cx, p.cy, max(1f, rr - width / 2f), width, rot))
            }
            Kind.NEEDLE -> {
                val rr = min(p.w, p.h) / 2f
                val width = max(1f, rr * p.thick * 0.5f)
                val start = norm(135f + rot)
                buildList {
                    add(arc(p, r, p.cx, p.cy, max(1f, rr - width / 2f), width, rot))
                    if (r.scale != null) add(JSONObject().apply {
                        put("type", "ticks"); put("scale", r.scale)
                        put("cx", p.cx.toDouble()); put("cy", p.cy.toDouble()); put("r", max(1f, rr * 0.68f).toDouble())
                        put("start", start.toDouble()); put("sweep", sweep(p).toDouble())
                        if (r.scale == "rpm") put("div", 1000.0)
                        put("size", max(4f, rr * 0.13f).toDouble()); put("font", "archivo-extrabold"); put("color", hex(p.ink))
                        put("tick", JSONObject().put("r1", (rr * 0.80f).toDouble()).put("r2", (rr * 0.90f).toDouble())
                            .put("width", max(1f, rr * 0.018f).toDouble()).put("color", hex(p.ink)))
                        put("minor", JSONObject().put("r1", (rr * 0.85f).toDouble()).put("r2", (rr * 0.90f).toDouble())
                            .put("width", max(1f, rr * 0.009f).toDouble()).put("color", hex(withAlpha(p.ink, 0.6f))))
                        put("minorPer", 4)
                    })
                    add(JSONObject().apply {
                        put("type", "needle"); put("cx", p.cx.toDouble()); put("cy", p.cy.toDouble())
                        range(this, r)
                        put("start", start.toDouble()); put("sweep", sweep(p).toDouble())
                        put("length", max(1f, rr * 0.82f).toDouble()); put("tail", (rr * 0.14f).toDouble())
                        put("width", max(1f, rr * 0.035f).toDouble()); put("color", hex(p.needle))
                        if (p.glow > 0f) put("glow", glow(p.needle, p.glow))
                    })
                }
            }
            Kind.LAMP -> listOf(JSONObject().apply {
                // one lamp, lit once the value reaches max; with min above max it lights when the value falls to max
                put("type", "lamps"); put("bind", r.id)
                put("min", (if (p.below) p.threshold + 1f else p.threshold - 1f).toDouble())
                put("max", p.threshold.toDouble())
                put("items", JSONArray().put(JSONObject().apply {
                    put("x", p.x.toDouble()); put("y", p.y.toDouble()); put("w", max(1f, p.w).toDouble()); put("h", max(1f, p.h).toDouble())
                    put("rot", rot.toDouble()); put("on", lampOn(p)); lampOff(p)?.let { put("off", it) }
                }))
            })
            Kind.BAR -> listOf(JSONObject().apply {
                put("type", "bar"); put("x", p.x.toDouble()); put("y", p.y.toDouble()); put("w", p.w.toDouble()); put("h", p.h.toDouble())
                range(this, r)
                put("dir", if (p.h > p.w) "up" else "right")
                put("color", hex(p.color)); put("track", hex(p.track))
                put("radius", (min(p.w, p.h) / 2f * p.round).coerceIn(0f, 200f).toDouble())
                put("steps", p.steps)
                if (p.glow > 0f) put("glow", glow(p.color, p.glow))
                turn(this, rot, p.cx, p.cy)
            })
        }
    }

    private fun arc(p: Piece, r: Reading, cx: Float, cy: Float, radius: Float, width: Float, rot: Float) = JSONObject().apply {
        put("type", "arc"); put("cx", cx.toDouble()); put("cy", cy.toDouble()); put("r", radius.toDouble()); put("width", width.toDouble())
        put("start", norm(135f + rot).toDouble()); put("sweep", sweep(p).toDouble())
        range(this, r)
        put("colors", JSONArray().apply { put(hex(p.color)); p.color2?.let { put(hex(it)) } })
        put("track", hex(p.track)); put("cap", "round")
        if (p.glow > 0f) put("glow", glow(p.color, p.glow))
    }

    private fun range(o: JSONObject, r: Reading) {
        o.put("bind", r.id); o.put("min", 0.0)
        if (r.scale != null) o.put("scale", r.scale) else o.put("max", r.max)
    }

    private fun sweep(p: Piece) = p.sweep.coerceIn(10f, 360f)

    private fun image(src: String, x: Float, y: Float, w: Float, h: Float, alpha: Float, rot: Float, rx: Float = 0f, ry: Float = 0f) =
        JSONObject().apply {
            put("type", "image"); put("src", src)
            put("x", x.toDouble()); put("y", y.toDouble()); put("w", max(1f, w).toDouble()); put("h", max(1f, h).toDouble())
            put("alpha", alpha.toDouble())
            turn(this, rot, rx, ry)
        }

    private fun paint(o: JSONObject, color: Int, color2: Int?) {
        if (color2 == null) o.put("color", hex(color))
        else o.put("gradient", JSONArray().put(hex(color)).put(hex(color2)))
    }

    private fun glow(color: Int, radius: Float) =
        JSONObject().put("color", hex(color)).put("radius", radius.coerceIn(1f, 60f).toDouble())

    private fun turn(o: JSONObject, rot: Float, rx: Float, ry: Float) {
        if (rot != 0f) { o.put("rot", rot.toDouble()); o.put("rx", rx.toDouble()); o.put("ry", ry.toDouble()) }
    }

    /** -180..180, so it always passes the pack's ±360 check. */
    fun norm(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun withAlpha(color: Int, a: Float): Int = (color and 0x00FFFFFF) or (((((color ushr 24) and 0xFF) * a).toInt().coerceIn(0, 255)) shl 24)

    fun hex(c: Int): String = "#" + String.format(java.util.Locale.ROOT, "%08X", c)

    private fun color(s: String, def: Int): Int = try { DashPack.color(s) } catch (_: Exception) { def }
}
