// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.View
import java.io.File
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * "My dashboard": our own speedometer drawn on the bike's TFT instead of Android Auto.
 *
 * It rides the existing own-content path (GpxSession + VideoPipeline Presentation), so the
 * connection, PXC handshake and H.264 encoder are the app's, untouched. See
 * [VideoPipeline.setupMyDashPresentation] and [GpxSession.prepareMyDash].
 */
object MyDashPrefs {
    val STYLES = listOf("analog", "vfd", "minimal", "cockpit")
    /** PLAN 8.1: the imported design ([packId], a .rsdash file) instead of a built-in style. */
    const val STYLE_PACK = "pack"
    const val MODE_AUTO = "auto"
    const val MODE_DAY = "day"
    const val MODE_NIGHT = "night"

    fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("my_dash", Context.MODE_PRIVATE)

    fun style(ctx: Context): String {
        val s = sp(ctx).getString("style", "vfd") ?: "vfd"
        return if (s in STYLES || s == STYLE_PACK) s else "vfd"
    }
    fun setStyle(ctx: Context, s: String) = sp(ctx).edit().putString("style", s).apply()
    fun packId(ctx: Context): String? = sp(ctx).getString("pack_id", null)
    /** Shows imported design [id] (null = none). The bump also reaches open views when the same pack is re-imported. */
    fun setPack(ctx: Context, id: String?) {
        val e = sp(ctx).edit().putString("pack_id", id).putLong("pack_rev", SystemClock.elapsedRealtime())
        if (id != null) e.putString("style", STYLE_PACK) else if (style(ctx) == STYLE_PACK) e.putString("style", "vfd")
        e.apply()
    }
    /** The selected imported design when it is installed and inside its dates today; null otherwise. */
    fun pack(ctx: Context): DashPackStore.Installed? =
        packId(ctx)?.let { DashPackStore.get(ctx, it) }?.takeIf { DashPackUi.availableToday(it) }
    fun mode(ctx: Context): String = sp(ctx).getString("mode", MODE_AUTO) ?: MODE_AUTO
    fun setMode(ctx: Context, m: String) = sp(ctx).edit().putString("mode", m).apply()
    fun mph(ctx: Context): Boolean = sp(ctx).getBoolean("mph", false)
    fun setMph(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("mph", on).apply()
    fun dim(ctx: Context): Float = sp(ctx).getFloat("dim", 0.55f)
    fun setDim(ctx: Context, v: Float) = sp(ctx).edit().putFloat("dim", v.coerceIn(0f, 0.9f)).apply()
    /** Every connect (button, widget, auto-connect, bike back on) opens My dashboard instead of Android Auto. */
    fun dashOnConnect(ctx: Context): Boolean = sp(ctx).getBoolean("dash_on_connect", true)
    fun setDashOnConnect(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("dash_on_connect", on).apply()
    fun bgFile(ctx: Context): File = File(ctx.applicationContext.filesDir, "my_dash_bg.jpg")
    /**
     * Speedometer correction in % (−10…+15): GPS gives true speed, a bike's speedometer reads a
     * little high, so riders can make our numbers match theirs. Speeds only, not distance.
     */
    fun speedAdjustPct(ctx: Context): Float = sp(ctx).getFloat("speed_adjust_pct", 0f)
    fun setSpeedAdjustPct(ctx: Context, pct: Float) =
        sp(ctx).edit().putFloat("speed_adjust_pct", pct.coerceIn(-10f, 15f)).apply()
    fun speedFactor(ctx: Context): Float = 1f + speedAdjustPct(ctx) / 100f
    fun fmtPct(pct: Float): String = (if (pct > 0) "+" else "") + pct.roundToInt() + "%"
    /** Paired ELM327 adapter (PLAN 8.2), or null = no OBD. */
    fun obdMac(ctx: Context): String? = sp(ctx).getString("obd_mac", null)?.takeIf { it.isNotBlank() }
    fun obdName(ctx: Context): String? = sp(ctx).getString("obd_name", null)
    fun setObd(ctx: Context, mac: String?, name: String?) =
        sp(ctx).edit().putString("obd_mac", mac).putString("obd_name", name).apply()

    /** Tell every open dash view the background picture changed. */
    fun bumpBackground(ctx: Context) = sp(ctx).edit().putLong("bg_rev", SystemClock.elapsedRealtime()).apply()

    fun cycleStyle(ctx: Context, step: Int) {
        val all = if (pack(ctx) != null) STYLES + STYLE_PACK else STYLES
        val i = all.indexOf(style(ctx)).coerceAtLeast(0)
        setStyle(ctx, all[(i + step + all.size) % all.size])
    }
}

/** GPS speed / trip numbers shared by the phone preview and the bike view. */
object MyDashGps : LocationListener {
    @Volatile var speedKmh = 0f
        private set
    @Volatile var maxKmh = 0f
        private set
    @Volatile var distM = 0.0
        private set
    @Volatile var movingSec = 0.0
        private set
    @Volatile var heading: Float? = null
        private set
    @Volatile var altitude: Double? = null
        private set
    @Volatile var accuracy: Float? = null
        private set
    @Volatile private var lastFixMs = 0L

    /** Fake ride for testing at home. */
    @Volatile var demo = false
    private var demoLastMs = 0L

    private var last: Location? = null
    private var users = 0
    private var lm: LocationManager? = null

    fun liveSpeedKmh(): Float =
        if (demo) speedKmh else if (SystemClock.elapsedRealtime() - lastFixMs > STALE_MS) 0f else speedKmh

    fun hasFix(): Boolean = demo || (lastFixMs > 0 && SystemClock.elapsedRealtime() - lastFixMs < 5_000)

    fun avgKmh(): Float = if (movingSec > 5) (distM / movingSec * 3.6).toFloat() else 0f

    fun resetTrip() {
        distM = 0.0; movingSec = 0.0; maxKmh = 0f
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun acquire(ctx: Context) {
        users++
        if (users > 1) return
        ObdLink.attach(ctx)
        val m = ctx.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = m
        try {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 250L, 0f, this, Looper.getMainLooper())
            LogBus.log("[MYDASH] GPS on")
        } catch (e: SecurityException) {
            LogBus.log("[MYDASH] no location permission: $e")
        } catch (e: Exception) {
            LogBus.log("[MYDASH] GPS failed: $e")
        }
    }

    @Synchronized
    fun release() {
        users = max(0, users - 1)
        if (users > 0) return
        ObdLink.detach()
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        lm = null
        last = null
        LogBus.log("[MYDASH] GPS off")
    }

    override fun onLocationChanged(l: Location) {
        if (demo) return
        accuracy = if (l.hasAccuracy()) l.accuracy else null
        if (l.hasAltitude()) altitude = l.altitude
        val good = (accuracy ?: 99f) < GOOD_ACCURACY_M
        var kmh: Float? = if (l.hasSpeed()) l.speed * 3.6f else null
        val prev = last
        if (prev != null) {
            val dt = (l.time - prev.time) / 1000.0
            val d = prev.distanceTo(l)
            if (kmh == null && dt > 0) kmh = (d / dt * 3.6).toFloat()
            val moving = (kmh ?: 0f) > 3f
            if (good && moving && dt > 0 && dt < 10) { distM += d; movingSec += dt }
            if (l.hasBearing() && moving) heading = l.bearing
            else if (d > 8f) heading = (prev.bearingTo(l) + 360f) % 360f
        }
        var k = kmh ?: 0f
        if (k < 2f) k = 0f
        speedKmh = if (k == 0f) 0f else speedKmh * 0.35f + k * 0.65f
        if (good) maxKmh = max(maxKmh, speedKmh)
        last = l
        lastFixMs = SystemClock.elapsedRealtime()
    }

    /** Called by the views every frame; only does something in demo mode. */
    fun stepDemo() {
        if (!demo) { demoLastMs = 0L; return }
        val now = SystemClock.elapsedRealtime()
        val dt = if (demoLastMs == 0L) 0.0 else (now - demoLastMs) / 1000.0
        demoLastMs = now
        if (dt <= 0 || dt > 1) return
        val t = now / 1000.0
        val s = max(0.0, 62 + 48 * sin(t / 6) + 14 * sin(t / 1.7)).toFloat()
        speedKmh = s
        maxKmh = max(maxKmh, s)
        if (s > 3) { distM += s / 3.6 * dt; movingSec += dt }
        heading = (((heading ?: 40f) + (sin(t / 4) * 25 * dt).toFloat()) + 360f) % 360f
        altitude = (altitude ?: 12.0) + sin(t / 9) * dt
        accuracy = 5f
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private const val STALE_MS = 3_000L
    private const val GOOD_ACCURACY_M = 35f
}

/**
 * Draws the dashboard in an 800×416 design space (the Zontes 125X / 150X panel), scaled to fit.
 *
 * The dash paints its own status strip over the bottom (y > 326) and the bottom-right corner
 * (x > 676, y > 284) — same numbers as RideScreen's dash-pack editor — so nothing readable goes
 * there. [onBike] = false is the phone preview, which outlines that strip.
 */
class MyDashView(context: Context, private val onBike: Boolean) : View(context) {

    private val prefs = MyDashPrefs.sp(context)
    private var style = MyDashPrefs.style(context)
    private var mode = MyDashPrefs.mode(context)
    private var mph = MyDashPrefs.mph(context)
    private var dim = MyDashPrefs.dim(context)
    private var bg: Bitmap? = null
    private var attached = false
    private var shown = 0f
    private var compass = 0f
    private var batteryPct = -1
    /** An OBD adapter is set: engine readings take the place of some GPS ones. */
    private var obd = false
    /** [MyDashPrefs.speedFactor]: applied to speeds (live, max, average), not to distance. */
    private var speedK = 1f
    /** PLAN 8.1: imported design drawn instead of [style]; its still part is cached in [packStill]. */
    private var pack: DashPackStore.Installed? = null
    private var packStill: Bitmap? = null
    private var packKey = ""

    /** Phone preview: called when the rider swipes sideways. */
    var onSwipe: ((Int) -> Unit)? = null
    private var downX = 0f
    private var downY = 0f

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        loadPrefs(reloadBg = key == "bg_rev")
        invalidate()
    }

    private val digits: Typeface = font(R.font.archivo_black, Typeface.DEFAULT_BOLD)
    private val labels: Typeface = font(R.font.archivo_semibold, Typeface.DEFAULT)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    private val tick = object : Runnable {
        override fun run() {
            if (!attached) return
            MyDashGps.stepDemo()
            invalidate()
            postDelayed(this, FRAME_MS)
        }
    }

    init {
        loadPrefs(reloadBg = true)
        isClickable = !onBike
    }

    private fun font(id: Int, fallback: Typeface): Typeface =
        try { resources.getFont(id) } catch (_: Exception) { fallback }

    private fun loadPrefs(reloadBg: Boolean) {
        style = MyDashPrefs.style(context)
        mode = MyDashPrefs.mode(context)
        mph = MyDashPrefs.mph(context)
        dim = MyDashPrefs.dim(context)
        obd = MyDashPrefs.obdMac(context) != null
        speedK = MyDashPrefs.speedFactor(context)
        pack = if (style == MyDashPrefs.STYLE_PACK) MyDashPrefs.pack(context) else null
        if (pack == null) { packStill = null; packKey = "" }
        if (reloadBg) {
            bg = try {
                val f = MyDashPrefs.bgFile(context)
                if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
            } catch (_: Throwable) { null }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        MyDashGps.acquire(context)
        post(tick)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(tick)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        MyDashGps.release()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (onBike) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * H / W).roundToInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (onBike) return false
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            android.view.MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                if (abs(dx) > width * 0.12f && abs(dx) > abs(e.y - downY)) onSwipe?.invoke(if (dx < 0) 1 else -1)
                else performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    // ── palette ────────────────────────────────────────────────────────────────────────────────

    private class Pal(val bg: Int, val ink: Int, val dim: Int, val line: Int, val acc: Int)

    private fun isNight(): Boolean = when (mode) {
        MyDashPrefs.MODE_DAY -> false
        MyDashPrefs.MODE_NIGHT -> true
        else -> Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 18 || it < 6 }
    }

    private fun palette(night: Boolean): Pal {
        val acc = when (style) {
            "analog" -> if (night) 0xFFFF8A1F else 0xFFB94F00
            "vfd" -> if (night) 0xFF38F2C8 else 0xFF00806A
            "cockpit" -> if (night) 0xFF7CC4FF else 0xFF0B5FA8
            else -> if (night) 0xFFEAF2EE else 0xFF0B0F0D
        }.toInt()
        return if (night) Pal(0xFF05080A.toInt(), 0xFFEAF2EE.toInt(), 0xFF8B9892.toInt(), 0x2EFFFFFF, acc)
        else Pal(0xFFEEF1EE.toInt(), 0xFF0B0F0D.toInt(), 0xFF47524D.toInt(), 0x2E000000, acc)
    }

    // ── drawing ────────────────────────────────────────────────────────────────────────────────

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val s = min(width / W, height / H)
        if (s <= 0f) return
        c.drawColor(Color.BLACK)
        val k = if (mph) KMH_TO_MPH else 1f
        val v = MyDashGps.liveSpeedKmh() * k * speedK
        shown += (v - shown) * 0.35f
        if (abs(v - shown) < 0.05f) shown = v
        MyDashGps.heading?.let { h ->
            var d = h - compass
            while (d > 180) d -= 360
            while (d < -180) d += 360
            compass = (compass + d * 0.3f + 360f) % 360f
        }
        pack?.let { drawPack(c, it, s, k); return }

        c.save()
        c.translate((width - W * s) / 2f, (height - H * s) / 2f)
        c.scale(s, s)
        val pal = palette(isNight())
        drawBackground(c, pal)

        drawStatus(c, pal)
        when (style) {
            "analog" -> drawAnalog(c, pal, k)
            "minimal" -> drawMinimal(c, pal, k)
            "cockpit" -> drawCockpit(c, pal, k)
            else -> drawVfd(c, pal, k)
        }
        if (!onBike) drawSafeStrip(c)
        c.restore()
    }

    // ── imported design (PLAN 8.1) ─────────────────────────────────────────────────────────────

    /**
     * Draws [inst] with [DashPackRenderer]: pictures, fixed text and gauge tracks once into [packStill]
     * (redone when the pack, day/night or size changes), the live values on top every frame.
     * Readings the app doesn't have (no OBD adapter, outside temperature, next turn) show the pack's "--".
     */
    private fun drawPack(c: Canvas, inst: DashPackStore.Installed, s: Float, k: Float) {
        val day = !isNight()
        if (SystemClock.elapsedRealtime() % 30_000L < FRAME_MS * 2 || batteryPct < 0) readBattery()
        val d = DashPackRenderer.Data(
            speedKmh = (shown / k).toDouble(),          // km/h whatever the units setting: packs label their own units
            rpm = ObdLink.rpmNow()?.toDouble(),
            coolant = ObdLink.coolantNow()?.toDouble(),
            volt = ObdLink.voltsNow()?.toDouble(),
            clockMs = System.currentTimeMillis(),
            tripKm = MyDashGps.distM / 1000.0,
            avgKmh = (MyDashGps.avgKmh() * speedK).toDouble(),
            maxKmh = (MyDashGps.maxKmh * speedK).toDouble(),
            phoneBatteryPct = batteryPct.takeIf { it >= 0 },
            altitudeM = MyDashGps.altitude,
            headingDeg = MyDashGps.heading?.let { compass.toDouble() },
        )
        val ox = (width - W * s) / 2f
        val oy = (height - H * s) / 2f
        val key = "${inst.stamp}|$day|$width|$height"
        if (packKey != key) {
            packKey = key
            packStill = try {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { b ->
                    val bc = Canvas(b)
                    bc.drawColor(Color.BLACK)
                    DashPackRenderer.bleed(bc, inst, width, height, day)
                    bc.translate(ox, oy)
                    bc.scale(s, s)
                    DashPackRenderer.draw(context, bc, inst, d, day, still = true, speedMax = PACK_SPEED_MAX, rpmMax = PACK_RPM_MAX)
                }
            } catch (_: Throwable) { null }
        }
        val still = packStill
        if (still != null) c.drawBitmap(still, 0f, 0f, null) else DashPackRenderer.bleed(c, inst, width, height, day)
        c.save()
        c.translate(ox, oy)
        c.scale(s, s)
        if (still == null) DashPackRenderer.draw(context, c, inst, d, day, still = true, speedMax = PACK_SPEED_MAX, rpmMax = PACK_RPM_MAX)
        DashPackRenderer.draw(context, c, inst, d, day, still = false, speedMax = PACK_SPEED_MAX, rpmMax = PACK_RPM_MAX)
        if (!onBike) drawSafeStrip(c)
        c.restore()
    }

    private fun drawBackground(c: Canvas, pal: Pal) {
        p.reset(); p.isAntiAlias = true
        p.color = pal.bg
        c.drawRect(0f, 0f, W, H, p)
        val b = bg ?: return
        // centre-crop the picture into the panel, then shade it so numbers stay readable
        val sc = max(W / b.width, H / b.height)
        val dw = b.width * sc; val dh = b.height * sc
        rect.set((W - dw) / 2f, (H - dh) / 2f, (W + dw) / 2f, (H + dh) / 2f)
        p.isFilterBitmap = true
        c.drawBitmap(b, null, rect, p)
        p.color = pal.bg
        p.alpha = (dim * 255).roundToInt()
        c.drawRect(0f, 0f, W, H, p)
        p.alpha = 255
    }

    private fun drawStatus(c: Canvas, pal: Pal) {
        val cal = Calendar.getInstance()
        text(c, "%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)), 20f, 34f, 24f, pal.ink, digits)
        val fix = MyDashGps.hasFix()
        p.reset(); p.isAntiAlias = true
        p.color = if (MyDashGps.demo) 0xFFF5B72E.toInt() else if (fix) 0xFF30C46C.toInt() else 0xFFE5484D.toInt()
        c.drawCircle(122f, 26f, 6f, p)
        val gps = if (MyDashGps.demo) "DEMO" else if (fix) "GPS" else context.getString(R.string.mydash_no_gps)
        text(c, gps, 134f, 32f, 17f, pal.dim, labels)
        if (SystemClock.elapsedRealtime() % 30_000L < FRAME_MS * 2 || batteryPct < 0) readBattery()
        if (batteryPct >= 0) text(c, "$batteryPct%", 780f, 32f, 17f, pal.dim, labels, Paint.Align.RIGHT)
        if (obd) {
            p.reset(); p.isAntiAlias = true
            p.color = when (ObdLink.state) {
                ObdLink.State.ON -> 0xFF30C46C.toInt()
                ObdLink.State.CONNECTING -> 0xFFF5B72E.toInt()
                ObdLink.State.OFF -> 0xFFE5484D.toInt()
            }
            c.drawCircle(668f, 26f, 6f, p)
            text(c, "OBD", 680f, 32f, 17f, pal.dim, labels)
        }
    }

    private fun readBattery() {
        batteryPct = try {
            val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (l >= 0 && sc > 0) l * 100 / sc else -1
        } catch (_: Exception) { -1 }
    }

    private fun unitSpeed() = if (mph) "mph" else "km/h"
    private fun unitDist() = if (mph) "mi" else "km"
    private fun topSpeed() = if (mph) 120f else 200f

    private fun trip(k: Float) = "%.1f".format(MyDashGps.distM / 1000.0 * k)
    private fun maxS(k: Float) = (MyDashGps.maxKmh * k * speedK).roundToInt().toString()
    private fun avg(k: Float) = (MyDashGps.avgKmh() * k * speedK).roundToInt().toString()
    private fun rideTime(): String {
        val s = MyDashGps.movingSec.toLong()
        val h = s / 3600; val m = s % 3600 / 60
        return if (h > 0) "%d:%02d".format(h, m) else "%d:%02d".format(m, s % 60)
    }
    private fun headingText(): String {
        val h = MyDashGps.heading ?: return "--"
        val n = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((h + 22.5f) / 45f).toInt() % 8]
        return "${h.roundToInt()}° $n"
    }
    private fun alt(): String = MyDashGps.altitude?.roundToInt()?.toString() ?: "--"
    private fun rpm(): String = ObdLink.rpmNow()?.toString() ?: "--"
    private fun coolant(): String = ObdLink.coolantNow()?.toString() ?: "--"
    private fun volts(): String = ObdLink.voltsNow()?.let { "%.1f".format(it) } ?: "--"

    /** One labelled reading: small label, big value, small unit. */
    private fun stat(c: Canvas, pal: Pal, x: Float, y: Float, label: String, value: String, unit: String, vColor: Int = pal.ink) {
        text(c, label, x, y + 18f, 15f, pal.dim, labels)
        val w = text(c, value, x, y + 54f, 32f, vColor, digits)
        if (unit.isNotEmpty()) text(c, unit, x + w + 6f, y + 54f, 15f, pal.dim, labels)
    }

    private fun drawAnalog(c: Canvas, pal: Pal, k: Float) {
        val cx = 180f; val cy = 178f; val r = 136f
        val top = topSpeed()
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE
        p.color = pal.line; p.strokeWidth = 2f
        c.drawCircle(cx, cy, r + 6f, p)
        val step = 10f
        var v = 0f
        while (v <= top + 0.1f) {
            val a = Math.toRadians((150 + 240 * v / top).toDouble())
            val big = (v / step).roundToInt() % 2 == 0
            val r1 = if (big) r - 16f else r - 9f
            p.color = if (v >= top * 0.75f) RED else pal.ink
            p.strokeWidth = if (big) 3f else 1.5f
            c.drawLine(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat(), cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), p)
            if (big && (v / step).roundToInt() % 4 == 0) {
                text(c, v.roundToInt().toString(), cx + (r - 36f) * cos(a).toFloat(), cy + (r - 36f) * sin(a).toFloat() + 6f, 15f, pal.ink, digits, Paint.Align.CENTER)
            }
            v += step
        }
        // needle
        val na = Math.toRadians((150 + 240 * min(shown, top) / top).toDouble())
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 6f; p.color = pal.acc
        c.drawLine(cx, cy, cx + (r - 8f) * cos(na).toFloat(), cy + (r - 8f) * sin(na).toFloat(), p)
        p.style = Paint.Style.FILL
        c.drawCircle(cx, cy, 11f, p)
        text(c, shown.roundToInt().toString(), cx, cy + 74f, 60f, pal.ink, digits, Paint.Align.CENTER)
        text(c, unitSpeed(), cx, cy + 98f, 16f, pal.dim, labels, Paint.Align.CENTER)

        val l = context
        val x1 = 380f; val x2 = 580f
        stat(c, pal, x1, 56f, l.getString(R.string.mydash_trip), trip(k), unitDist())
        stat(c, pal, x2, 56f, l.getString(R.string.mydash_max), maxS(k), unitSpeed())
        if (obd) stat(c, pal, x1, 134f, l.getString(R.string.mydash_rpm), rpm(), "rpm")
        else stat(c, pal, x1, 134f, l.getString(R.string.mydash_avg), avg(k), unitSpeed())
        stat(c, pal, x2, 134f, l.getString(R.string.mydash_time), rideTime(), "")
        if (obd) {
            stat(c, pal, x1, 212f, l.getString(R.string.mydash_temp), coolant(), "°C")
            stat(c, pal, x2, 212f, l.getString(R.string.mydash_volt), volts(), "V")
        } else {
            stat(c, pal, x1, 212f, l.getString(R.string.mydash_heading), headingText(), "")
            stat(c, pal, x2, 212f, l.getString(R.string.mydash_alt), alt(), "m")
        }
        p.reset(); p.color = pal.line; p.strokeWidth = 1f
        for (y in floatArrayOf(56f, 134f, 212f)) c.drawLine(x1, y, 780f, y, p)
    }

    private fun drawVfd(c: Canvas, pal: Pal, k: Float) {
        val n = 30
        val gap = 4f
        val segW = (760f - gap * (n - 1)) / n
        val on = (min(shown / topSpeed(), 1f) * n).roundToInt()
        p.reset(); p.isAntiAlias = true
        for (i in 0 until n) {
            val x = 20f + i * (segW + gap)
            val hot = i >= 22
            p.color = if (hot) RED else pal.acc
            p.alpha = if (i < on) 255 else 34
            if (i < on && isNight()) p.setShadowLayer(8f, 0f, 0f, p.color) else p.clearShadowLayer()
            c.drawRoundRect(x, 56f, x + segW, 104f, 2f, 2f, p)
        }
        p.clearShadowLayer(); p.alpha = 255

        val glow = isNight()
        val w = text(c, shown.roundToInt().toString(), 20f, 262f, 150f, pal.acc, digits, glow = glow)
        text(c, unitSpeed(), 20f + w + 10f, 262f, 22f, pal.acc, digits)

        // 2 × 3 readings on the right, kept clear of the dash's bottom-right corner
        val l = context
        val cells = if (obd) listOf(
            l.getString(R.string.mydash_trip) to (trip(k) + " " + unitDist()),
            l.getString(R.string.mydash_max) to (maxS(k) + " " + unitSpeed()),
            l.getString(R.string.mydash_rpm) to (rpm() + " rpm"),
            l.getString(R.string.mydash_time) to rideTime(),
            l.getString(R.string.mydash_temp) to (coolant() + " °C"),
            l.getString(R.string.mydash_volt) to (volts() + " V"),
        ) else listOf(
            l.getString(R.string.mydash_trip) to (trip(k) + " " + unitDist()),
            l.getString(R.string.mydash_max) to (maxS(k) + " " + unitSpeed()),
            l.getString(R.string.mydash_avg) to (avg(k) + " " + unitSpeed()),
            l.getString(R.string.mydash_time) to rideTime(),
            l.getString(R.string.mydash_heading) to headingText(),
            l.getString(R.string.mydash_alt) to (alt() + " m"),
        )
        val cw = 168f; val ch = 50f
        cells.forEachIndexed { i, (lab, value) ->
            val x = 440f + (i % 2) * (cw + 8f)
            val y = 124f + (i / 2) * (ch + 4f)
            p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f
            p.color = pal.acc; p.alpha = 90
            c.drawRoundRect(x, y, x + cw, y + ch, 7f, 7f, p)
            text(c, lab, x + 9f, y + 17f, 13f, pal.dim, labels)
            text(c, value, x + 9f, y + 42f, 21f, pal.acc, digits)
        }
    }

    private fun drawMinimal(c: Canvas, pal: Pal, k: Float) {
        text(c, shown.roundToInt().toString(), 400f, 238f, 190f, pal.ink, digits, Paint.Align.CENTER)
        text(c, unitSpeed(), 400f, 266f, 18f, pal.dim, labels, Paint.Align.CENTER)
        val l = context
        val row = if (obd) listOf(
            l.getString(R.string.mydash_trip) to (trip(k) + " " + unitDist()),
            l.getString(R.string.mydash_rpm) to rpm(),
            l.getString(R.string.mydash_temp) to (coolant() + " °C"),
            l.getString(R.string.mydash_volt) to (volts() + " V"),
        ) else listOf(
            l.getString(R.string.mydash_trip) to (trip(k) + " " + unitDist()),
            l.getString(R.string.mydash_time) to rideTime(),
            l.getString(R.string.mydash_heading) to headingText(),
        )
        // centred on x = 400 whether there are 3 or 4 readings
        val x0 = 400f - (row.size - 1) * 85f
        row.forEachIndexed { i, (lab, value) ->
            val x = x0 + i * 170f
            text(c, lab, x, 290f, 13f, pal.dim, labels, Paint.Align.CENTER)
            text(c, value, x, 316f, 22f, pal.ink, digits, Paint.Align.CENTER)
        }
    }

    private fun drawCockpit(c: Canvas, pal: Pal, k: Float) {
        // compass rose turns so the heading is always at the top marker
        val cx = 140f; val cy = 184f; val r = 108f
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = pal.line
        c.drawCircle(cx, cy, r, p)
        c.save()
        c.rotate(-compass, cx, cy)
        p.color = pal.ink
        for (i in 0 until 36) {
            val a = i * 10.0 * PI / 180
            val len = if (i % 9 == 0) 16f else 7f
            p.strokeWidth = if (i % 9 == 0) 3f else 1.2f
            val sx = sin(a).toFloat(); val cy0 = -cos(a).toFloat()
            c.drawLine(cx + (r - 3f) * sx, cy + (r - 3f) * cy0, cx + (r - 3f - len) * sx, cy + (r - 3f - len) * cy0, p)
        }
        val ring = r - 36f
        text(c, "N", cx, cy - ring + 8f, 20f, RED, digits, Paint.Align.CENTER)
        text(c, "E", cx + ring, cy + 8f, 20f, pal.ink, digits, Paint.Align.CENTER)
        text(c, "S", cx, cy + ring + 8f, 20f, pal.ink, digits, Paint.Align.CENTER)
        text(c, "W", cx - ring, cy + 8f, 20f, pal.ink, digits, Paint.Align.CENTER)
        c.restore()
        path.reset()
        path.moveTo(cx, cy - r - 2f); path.lineTo(cx - 9f, cy - r - 18f); path.lineTo(cx + 9f, cy - r - 18f); path.close()
        p.style = Paint.Style.FILL; p.color = pal.acc
        c.drawPath(path, p)
        text(c, headingText(), cx, cy + 8f, 20f, pal.acc, digits, Paint.Align.CENTER)

        text(c, shown.roundToInt().toString(), 410f, 214f, 128f, pal.ink, digits, Paint.Align.CENTER)
        text(c, unitSpeed(), 410f, 244f, 17f, pal.dim, labels, Paint.Align.CENTER)
        val frac = min(shown / topSpeed(), 1f)
        p.reset(); p.isAntiAlias = true; p.color = pal.line
        c.drawRoundRect(290f, 264f, 530f, 278f, 7f, 7f, p)
        p.color = pal.acc
        if (frac > 0f) c.drawRoundRect(290f, 264f, 290f + 240f * frac, 278f, 7f, 7f, p)

        val l = context
        if (obd) {
            // four rows, the last ending at y = 284, above the dash's bottom-right corner
            stat(c, pal, 590f, 44f, l.getString(R.string.mydash_trip), trip(k), unitDist())
            stat(c, pal, 590f, 106f, l.getString(R.string.mydash_rpm), rpm(), "rpm")
            stat(c, pal, 590f, 168f, l.getString(R.string.mydash_temp), coolant(), "°C")
            stat(c, pal, 590f, 230f, l.getString(R.string.mydash_volt), volts(), "V")
            return
        }
        stat(c, pal, 590f, 50f, l.getString(R.string.mydash_trip), trip(k), unitDist())
        stat(c, pal, 590f, 120f, l.getString(R.string.mydash_max), maxS(k), unitSpeed())
        stat(c, pal, 590f, 190f, l.getString(R.string.mydash_time), rideTime(), "")
    }

    /** Phone preview only: shade where the bike draws its own status strip. */
    private fun drawSafeStrip(c: Canvas) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = 0x55FF3355
        c.drawRect(0f, SAFE_BOTTOM, W, H, p)
        c.drawRect(SAFE_RIGHT_X, SAFE_RIGHT_BOTTOM, W, SAFE_BOTTOM, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = 0xCCFF3355.toInt()
        p.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        path.reset()
        path.moveTo(0f, SAFE_BOTTOM); path.lineTo(SAFE_RIGHT_X, SAFE_BOTTOM); path.lineTo(SAFE_RIGHT_X, SAFE_RIGHT_BOTTOM); path.lineTo(W, SAFE_RIGHT_BOTTOM)
        c.drawPath(path, p)
        p.pathEffect = null
        text(c, context.getString(R.string.mydash_strip_hint), W / 2f, 378f, 18f, Color.WHITE, labels, Paint.Align.CENTER)
    }

    /** Draws text with its baseline at [y]; returns its width. */
    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, tf: Typeface,
        align: Paint.Align = Paint.Align.LEFT, glow: Boolean = false,
    ): Float {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
        p.typeface = tf; p.textSize = size; p.color = color; p.textAlign = align
        if (glow) p.setShadowLayer(size * 0.12f, 0f, 0f, color)
        c.drawText(s, x, y, p)
        val w = p.measureText(s)
        p.clearShadowLayer()
        return w
    }

    companion object {
        const val W = 800f
        const val H = 416f
        const val SAFE_BOTTOM = 326f
        const val SAFE_RIGHT_X = 676f
        const val SAFE_RIGHT_BOTTOM = 284f
        private const val FRAME_MS = 66L
        /** Full scale for pack gauges that follow the bike ("scale": "speed" / "rpm"): our analog dial's 200 km/h, 12 000 rpm. */
        private const val PACK_SPEED_MAX = 200
        private const val PACK_RPM_MAX = 12_000
        private const val KMH_TO_MPH = 0.621371f
        private const val RED = 0xFFFF4D5E.toInt()
    }
}
