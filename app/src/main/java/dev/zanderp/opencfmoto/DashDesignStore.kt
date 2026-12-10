// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash: where the rider's own dashes (DashDesign) live. Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * `filesDir/dash_designs/<id>/` holds `design.json` and the design's pictures. Saving also installs it as an
 * ordinary dash pack ("mine-<id>", [DashPackStore]) so the bike shows it like any imported design, and "Share"
 * sends that pack's .rsdash file. Call everything except [list] / [load] off the UI thread.
 */
object DashDesignStore {
    private const val DIR = "dash_designs"
    /** Pictures placed on the dash; the background photo is cropped to the dash's shape instead. */
    private const val PIECE_SIDE = 1024
    private const val BG_W = 1600
    private const val BG_H = 832

    fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, DIR)
    fun folder(ctx: Context, id: String): File = File(dir(ctx), id)

    /** Short, unique, and valid inside a pack id ("mine-" + this ≤ 40 chars of a-z 0-9). */
    fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36)

    /** Newest first. */
    fun list(ctx: Context): List<DashDesign.Design> =
        (dir(ctx).listFiles() ?: emptyArray())
            .filter { it.isDirectory && File(it, DashDesign.FILE).isFile }
            .sortedByDescending { File(it, DashDesign.FILE).lastModified() }
            .mapNotNull { load(ctx, it.name) }

    fun load(ctx: Context, id: String): DashDesign.Design? = try {
        DashDesign.parse(File(folder(ctx, id), DashDesign.FILE).readText()).also { it.id = id }
    } catch (_: Exception) { null }

    /**
     * Writes design.json and the background colour's tile. [prune] also drops pictures nothing uses any more; the
     * editor passes false (its undo steps may still need them) and calls [prune] when it closes.
     */
    fun save(ctx: Context, d: DashDesign.Design, prune: Boolean = true) {
        val f = folder(ctx, d.id).apply { mkdirs() }
        // the pictures the app draws itself (background colour, lamp icons) are written once per name
        for (name in d.pictures()) {
            val out = File(f, name)
            if (out.isFile) continue
            val b = generated(ctx, name) ?: continue
            out.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val tmp = File(f, DashDesign.FILE + ".tmp")
        tmp.writeText(d.toJson().toString())
        if (!tmp.renameTo(File(f, DashDesign.FILE))) {
            File(f, DashDesign.FILE).writeText(d.toJson().toString()); tmp.delete()
        }
        if (prune) prune(ctx, d)
    }

    /** Deletes the files in the design's folder that [d] doesn't use. */
    fun prune(ctx: Context, d: DashDesign.Design) {
        val keep = d.pictures() + DashDesign.FILE
        folder(ctx, d.id).listFiles()?.forEach { if (it.isFile && it.name !in keep) it.delete() }
    }

    /** The editor closed: tidy the saved design's folder, or remove it when the design was never saved. */
    fun closed(ctx: Context, id: String) {
        val f = folder(ctx, id)
        if (!File(f, DashDesign.FILE).isFile) {
            if (f.isDirectory && f.parentFile?.canonicalPath == dir(ctx).canonicalPath) f.deleteRecursively()
            return
        }
        load(ctx, id)?.let { prune(ctx, it) }
    }

    /** Saves [d], turns it into a pack and installs it (replacing the previous save). */
    fun install(ctx: Context, d: DashDesign.Design, prune: Boolean = true): DashPackStore.Result {
        save(ctx, d, prune)
        val f = folder(ctx, d.id)
        val zip = File(ctx.cacheDir, "design-${d.id}-${System.nanoTime()}.${DashPack.FILE_EXT}")
        return try {
            ZipOutputStream(zip.outputStream()).use { z ->
                z.putNextEntry(ZipEntry(DashPack.MANIFEST))
                z.write(DashDesign.toPackJson(d).toString().toByteArray(Charsets.UTF_8))
                z.closeEntry()
                for (name in d.pictures()) {
                    val pic = File(f, name)
                    if (!pic.isFile) continue
                    z.putNextEntry(ZipEntry(name))
                    pic.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
            DashPackStore.importFile(ctx, zip)
        } catch (e: Exception) {
            DashPackStore.Result.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            zip.delete()
        }
    }

    // ── pictures the app draws itself ───────────────────────────────────────────────────────

    /** The background colour's tile or a warning-lamp icon, drawn from its name; null for the rider's own pictures. */
    fun generated(ctx: Context, name: String): Bitmap? {
        DashDesign.bgTileColor(name)?.let { c -> return Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(c) } }
        val (icon, color, glow) = DashDesign.lampPicParts(name) ?: return null
        val d = androidx.appcompat.content.res.AppCompatResources.getDrawable(ctx, lampIconRes(icon))?.mutate() ?: return null
        val size = LAMP_PX
        val pad = (size * 0.16f).roundToInt()
        val shape = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setTint(color)
        d.setBounds(pad, pad, size - pad, size - pad)
        d.draw(Canvas(shape))
        if (!glow) return shape
        // a soft halo in the lamp's colour behind the icon
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val off = IntArray(2)
        val halo = shape.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(size * 0.07f, BlurMaskFilter.Blur.NORMAL) }, off)
        c.drawBitmap(halo, off[0].toFloat(), off[1].toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        c.drawBitmap(shape, 0f, 0f, null)
        halo.recycle(); shape.recycle()
        return out
    }

    fun lampIconRes(icon: String): Int = when (icon) {
        "battery" -> R.drawable.ic_ln_battery
        "bolt" -> R.drawable.ic_ln_bolt
        "alert" -> R.drawable.ic_ln_alert
        "gauge" -> R.drawable.ic_ln_gauge
        "flag" -> R.drawable.ic_ln_flag
        else -> R.drawable.ic_ln_temp
    }

    /** Readings for previews: still values, or a ride that speeds up and slows down ([t] seconds into it). */
    internal fun sample(t: Double?, song: String? = null, road: String? = null): DashPackRenderer.Data {
        val demo = t != null
        val s = t ?: 0.0
        val speed = if (demo) 95 + 88 * sin(s * 0.55) else 88.0
        return DashPackRenderer.Data(
            speedKmh = speed, bikeSpeedKmh = speed,
            rpm = if (demo) 1400 + speed * 52 + 900 * sin(s * 2.1) else 6200.0,
            coolant = if (demo) 80 + 12 * sin(s * 0.2) else 86.0,
            volt = if (demo) 13.6 + 0.4 * sin(s * 0.3) else 13.8,
            clockMs = System.currentTimeMillis(),
            tripKm = 128.4 + s * 0.03,
            phoneBatteryPct = 76, altitudeM = 142.0, headingDeg = if (demo) (s * 12) % 360 else 48.0,
            trackText = song,
            // a right turn coming up, counting down on "Test run"
            turnDir = road?.let { GpxNav.TurnDir.RIGHT },
            turnDist = road?.let { MyDashNav.distText(if (demo) 300.0 - (s * 25.0) % 290.0 else 250.0, MapUnits.METRIC) },
            turnRoad = road,
        )
    }

    /** [d] with reading [bind] set to [v] (to show a lamp lit in the editor). */
    internal fun withValue(d: DashPackRenderer.Data, bind: String, v: Double): DashPackRenderer.Data = when (bind) {
        "bike_speed" -> d.copy(bikeSpeedKmh = v, speedKmh = v)
        "rpm" -> d.copy(rpm = v)
        "coolant" -> d.copy(coolant = v)
        "volt" -> d.copy(volt = v)
        "trip_km" -> d.copy(tripKm = v)
        "phone_battery" -> d.copy(phoneBatteryPct = v.roundToInt())
        "altitude" -> d.copy(altitudeM = v)
        "heading" -> d.copy(headingDeg = v)
        else -> d
    }

    /** A still picture of [d] [width] px wide (template previews). Call on the UI thread, like every dash drawing. */
    fun preview(ctx: Context, d: DashDesign.Design, width: Int): Bitmap? = try {
        val pack = DashPack.parse(DashDesign.toPackJson(d).toString())
        val inst = DashPackStore.Installed(pack, folder(ctx, d.id))
        val h = (width * DashPack.H / DashPack.W).roundToInt()
        val pics = HashMap<String, Bitmap?>()
        val source = { n: String ->
            pics.getOrPut(n) { generated(ctx, n) ?: BitmapFactory.decodeFile(File(folder(ctx, d.id), n).path) }
        }
        Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            c.scale(width / DashPack.W, width / DashPack.W)
            val data = sample(null)
            DashPackRenderer.draw(ctx, c, inst, data, false, still = true, speedMax = 200, rpmMax = 12_000, pictures = source)
            DashPackRenderer.draw(ctx, c, inst, data, false, still = false, speedMax = 200, rpmMax = 12_000, pictures = source)
        }
    } catch (e: Exception) {
        LogBus.log("[DASHEDIT] preview: ${e.message}")
        null
    }

    private const val LAMP_PX = 160

    /** Removes the design and its installed pack (the dash goes back to a built-in style if it was in use). */
    fun delete(ctx: Context, id: String) {
        val packId = DashDesign.ID_PREFIX + id
        if (MyDashPrefs.packId(ctx) == packId) MyDashPrefs.setPack(ctx, null)
        DashPackStore.delete(ctx, packId)
        val f = folder(ctx, id)
        if (f.isDirectory && f.parentFile?.canonicalPath == dir(ctx).canonicalPath) f.deleteRecursively()
    }

    /** A copy of [d] under a new id, pictures included. */
    fun duplicate(ctx: Context, d: DashDesign.Design, name: String): DashDesign.Design {
        val copy = DashDesign.parse(d.toJson().toString()).also { it.id = newId(); it.name = name.take(DashPack.MAX_TEXT) }
        val from = folder(ctx, d.id)
        val to = folder(ctx, copy.id).apply { mkdirs() }
        from.listFiles()?.forEach { if (it.isFile && it.name != DashDesign.FILE) it.copyTo(File(to, it.name), overwrite = true) }
        save(ctx, copy)
        return copy
    }

    /**
     * Copies a picture from the gallery into the design, made small enough for a pack ([DashPack.MAX_IMAGE_SIDE],
     * [DashPack.MAX_IMAGE_BYTES]). [background] = cropped to the dash's 800:416 shape. Returns the file name and the
     * picture's width / height, or null when it can't be read.
     */
    fun addPicture(ctx: Context, id: String, uri: Uri, background: Boolean): Pair<String, Float>? {
        val src = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                val limit = if (background) BG_W.toFloat() / max(1, w) else PIECE_SIDE.toFloat() / max(w, h)
                val k = if (background) max(limit, BG_H.toFloat() / max(1, h)) else limit
                if (k < 1f) dec.setTargetSize(max(1, (w * k).roundToInt()), max(1, (h * k).roundToInt()))
            }
        } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null }
        val out: Bitmap = if (background) {
            // centre-crop to the dash's shape
            val want = DashPack.W / DashPack.H
            val cw: Int; val ch: Int
            if (src.width.toFloat() / src.height > want) { ch = src.height; cw = (ch * want).roundToInt() } else { cw = src.width; ch = (cw / want).roundToInt() }
            val ow = min(BG_W, cw); val oh = max(1, (ow / want).roundToInt())
            Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).also { b ->
                val l = (src.width - cw) / 2; val t = (src.height - ch) / 2
                Canvas(b).drawBitmap(src, Rect(l, t, l + cw, t + ch), Rect(0, 0, ow, oh), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
        } else src
        val alpha = !background && out.hasAlpha() && hasTransparency(out)
        val name = (if (background) "bgimg-" else "img-") + newId() + (if (alpha) ".png" else ".jpg")
        val f = folder(ctx, id).apply { mkdirs() }
        File(f, name).outputStream().use { o ->
            if (alpha) out.compress(Bitmap.CompressFormat.PNG, 100, o) else out.compress(Bitmap.CompressFormat.JPEG, 90, o)
        }
        val ratio = out.width.toFloat() / max(1, out.height)
        if (out !== src) out.recycle()
        src.recycle()
        return name to ratio
    }

    /** True when some pixel isn't fully opaque (sampled, so a big picture stays quick). */
    private fun hasTransparency(b: Bitmap): Boolean {
        val step = max(1, max(b.width, b.height) / 200)
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                if ((b.getPixel(x, y) ushr 24) < 250) return true
                x += step
            }
            y += step
        }
        return false
    }
}
