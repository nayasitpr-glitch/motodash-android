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
import android.graphics.drawable.Drawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import dev.zanderp.opencfmoto.aa.AaInput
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
    val STYLES = listOf("analog", "vfd", "minimal", "cockpit", "led", "pit", "classic", "focus", "sport", "touring")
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

    /** MotoDash: what pops up over the dash ([RideInfo]): ringing calls, chat messages ([RideInfo.MSG_OFF] / SENDER / FULL), new songs. */
    fun infoCalls(ctx: Context): Boolean = sp(ctx).getBoolean("info_calls", true)
    fun setInfoCalls(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("info_calls", on).apply()
    fun infoMessages(ctx: Context): String = sp(ctx).getString("info_msgs", RideInfo.MSG_SENDER) ?: RideInfo.MSG_SENDER
    fun setInfoMessages(ctx: Context, mode: String) = sp(ctx).edit().putString("info_msgs", mode).apply()
    fun infoSongs(ctx: Context): Boolean = sp(ctx).getBoolean("info_songs", true)
    fun setInfoSongs(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("info_songs", on).apply()

    /** Tell every open dash view the background picture changed. */
    fun bumpBackground(ctx: Context) = sp(ctx).edit().putLong("bg_rev", SystemClock.elapsedRealtime()).apply()

    /** Button / label text of a built-in style (PLAN 8.3: ten of them). */
    fun styleName(id: String): Int = when (id) {
        "analog" -> R.string.mydash_style_analog
        "minimal" -> R.string.mydash_style_minimal
        "cockpit" -> R.string.mydash_style_cockpit
        "led" -> R.string.mydash_style_led
        "pit" -> R.string.mydash_style_pit
        "classic" -> R.string.mydash_style_classic
        "focus" -> R.string.mydash_style_focus
        "sport" -> R.string.mydash_style_sport
        "touring" -> R.string.mydash_style_touring
        else -> R.string.mydash_style_vfd
    }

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
    /** MotoDash: the last real fix while the dash is on ([MyDashNav] routes from it). */
    internal fun lastFix(): Location? = last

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
        MyDashNav.onLocation(l)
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
    private var shownBike: Float? = null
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
    /** PLAN 8.4: on the bike, the handlebar buttons change the style; its name shows briefly until this time. */
    private var nameUntil = 0L
    private var keySink: ((Int) -> Unit)? = null
    private var scrollSink: ((Int) -> Unit)? = null
    /** MotoDash: which pop-ups the rider wants over the dash ([MyDashPrefs.infoCalls] …). */
    private var infoCalls = true
    private var infoMsgs = RideInfo.MSG_SENDER
    private var infoSongs = true
    private var bannerShown: RideInfo.Banner? = null
    private var bannerFrom = 0L
    /** MotoDash: the design shows the turn itself (arrow, distance or road), so no turn card over it. */
    private var packNav = false
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val icons = HashMap<Int, Drawable?>()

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
        infoCalls = MyDashPrefs.infoCalls(context)
        infoMsgs = MyDashPrefs.infoMessages(context)
        infoSongs = MyDashPrefs.infoSongs(context)
        pack = if (style == MyDashPrefs.STYLE_PACK) MyDashPrefs.pack(context) else null
        if (pack == null) { packStill = null; packKey = "" }
        packNav = pack?.pack?.let { pk ->
            (pk.night + pk.day.orEmpty()).any { l ->
                l is DashPack.Layer.Maneuver ||
                    (l is DashPack.Layer.Text && (l.bind == DashPack.BIND_TURN_DIST || l.bind == DashPack.BIND_TURN_ROAD))
            }
        } ?: false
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
        if (onBike) armHandlebar()
    }

    /**
     * PLAN 8.4: while My dashboard is on the bike, the handlebar buttons ([MediaButtonBridge] → [ButtonMap], with
     * "Handlebar buttons drive Android Auto" on in Controls) step through the styles: knob forward / back
     * (◀ ▶ by default) and D-pad left / right (×2). Uses the same [MapInputBridge] the map screen uses.
     */
    private fun armHandlebar() {
        fun step(d: Int) = post {
            MyDashPrefs.cycleStyle(context, d)
            nameUntil = SystemClock.elapsedRealtime() + 1_500L
            LogBus.log("[MYDASH] handlebar → ${MyDashPrefs.style(context)}")
            invalidate()
        }
        val scroll: (Int) -> Unit = { delta -> if (delta != 0) step(if (delta > 0) 1 else -1) }
        val key: (Int) -> Unit = { code ->
            when (code) {
                AaInput.KEY_RIGHT, AaInput.KEY_DOWN -> step(1)
                AaInput.KEY_LEFT, AaInput.KEY_UP -> step(-1)
                else -> LogBus.log("[MYDASH] handlebar key $code unused")
            }
        }
        scrollSink = scroll; keySink = key
        MapInputBridge.scrollSink = scroll
        MapInputBridge.keySink = key
    }

    private fun disarmHandlebar() {
        // only ours: the map screen may have taken the buttons over since
        if (MapInputBridge.scrollSink === scrollSink) MapInputBridge.scrollSink = null
        if (MapInputBridge.keySink === keySink) MapInputBridge.keySink = null
        scrollSink = null; keySink = null
    }

    override fun onDetachedFromWindow() {
        attached = false
        if (onBike) disarmHandlebar()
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
            "led" -> if (night) 0xFFFF3B30 else 0xFFD0201A
            "pit" -> if (night) 0xFFFFD60A else 0xFF8F6F00
            "classic" -> if (night) 0xFFF2C46D else 0xFF7A1F12
            "focus" -> if (night) 0xFF9BE15D else 0xFF2F6B00
            "sport" -> if (night) 0xFFFF2E63 else 0xFFC4002F
            "touring" -> if (night) 0xFFA7B4FF else 0xFF3A47B5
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
        // MotoDash: the bike's own speed when an OBD adapter gives it (no GPS calibration on that one).
        val obd = ObdLink.speedNow()
        val v = if (obd != null) obd * k else MyDashGps.liveSpeedKmh() * k * speedK
        shown += (v - shown) * 0.35f
        if (abs(v - shown) < 0.05f) shown = v
        // "bike_speed" for dashes made in the editor: never GPS (demo mode feeds it so the preview moves).
        val bike = obd?.toFloat() ?: if (MyDashGps.demo) MyDashGps.speedKmh else null
        if (bike == null) shownBike = null
        else shownBike = (shownBike ?: bike).let { old -> if (abs(bike - old) < 0.05f) bike else old + (bike - old) * 0.35f }
        MyDashGps.heading?.let { h ->
            var d = h - compass
            while (d > 180) d -= 360
            while (d < -180) d += 360
            compass = (compass + d * 0.3f + 360f) % 360f
        }
        pack?.let {
            drawPack(c, it, s, k)
            if (!packNav) drawNav(c, s)
            drawRideInfo(c, s)
            drawStyleName(c, s)
            return
        }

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
            "led" -> drawLed(c, pal, k)
            "pit" -> drawPit(c, pal, k)
            "classic" -> drawClassic(c, pal, k)
            "focus" -> drawFocus(c, pal)
            "sport" -> drawSport(c, pal, k)
            "touring" -> drawTouring(c, pal, k)
            else -> drawVfd(c, pal, k)
        }
        if (!onBike) drawSafeStrip(c)
        c.restore()
        drawNav(c, s)
        drawRideInfo(c, s)
        drawStyleName(c, s)
    }

    // ── MotoDash: navigation on My dashboard ───────────────────────────────────────────────────

    private fun navUnits() = if (mph) MapUnits.IMPERIAL else MapUnits.METRIC

    /** The next turn ([MyDashNav]) in a card at the top left, for dashes that don't place it themselves. */
    private fun drawNav(c: Canvas, s: Float) {
        val q = MyDashNav.cueNow() ?: return
        c.save()
        c.translate((width - W * s) / 2f, (height - H * s) / 2f)
        c.scale(s, s)
        val gold = getColorCompat(R.color.brand_gold)
        card(c, 24f, 16f, 404f, 124f, gold, 1f)
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = gold
        c.drawCircle(78f, 70f, 40f, p)
        icon(c, GpxNav.iconResFor(q.dir), 78f, 70f, 54f, getColorCompat(R.color.on_brand), 1f)
        val road = q.road?.takeIf { it.isNotBlank() }
        line(c, MyDashNav.distText(q.distM, navUnits()), 134f, if (road == null) 84f else 70f, 40f, Color.WHITE, true, 254f, 1f)
        road?.let { line(c, it, 134f, 106f, 24f, 0xFFDDE3DF.toInt(), false, 254f, 1f) }
        c.restore()
    }

    // ── MotoDash: calls, messages and music over any dash ──────────────────────────────────────

    /** A ringing call, a new message or a new song ([RideInfo.banner]) across the top, clear of the bike's own strip. */
    private fun drawRideInfo(c: Canvas, s: Float) {
        val b = RideInfo.banner(System.currentTimeMillis(), infoCalls, infoMsgs, infoSongs)
        if (b == null) { bannerShown = null; return }
        if (b != bannerShown) { bannerShown = b; bannerFrom = SystemClock.elapsedRealtime() }
        val t = ((SystemClock.elapsedRealtime() - bannerFrom) / 220f).coerceIn(0f, 1f)
        val a = 1f - (1f - t) * (1f - t)   // slides down and fades in
        c.save()
        c.translate((width - W * s) / 2f, (height - H * s) / 2f)
        c.scale(s, s)
        c.translate(0f, -(1f - a) * 36f)
        when (b) {
            is RideInfo.Banner.Ring -> {
                card(c, 24f, 16f, 776f, 132f, 0xFF34C759.toInt(), a)
                // a green phone with a ring pulsing out of it
                val ph = (SystemClock.elapsedRealtime() % 1200L) / 1200f
                p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 4f
                p.color = 0xFF34C759.toInt(); p.alpha = ((1f - ph) * 200 * a).toInt()
                c.drawCircle(88f, 74f, 40f + ph * 22f, p)
                p.style = Paint.Style.FILL; p.color = 0xFF34C759.toInt(); p.alpha = (255 * a).toInt()
                c.drawCircle(88f, 74f, 40f, p)
                icon(c, R.drawable.ic_ln_phone, 88f, 74f, 44f, Color.WHITE, a)
                line(c, b.name, 150f, 78f, 42f, Color.WHITE, true, 600f, a)
                line(c, context.getString(R.string.ri_incoming), 150f, 116f, 24f, 0xFF9DDBAE.toInt(), false, 600f, a)
            }
            is RideInfo.Banner.Chat -> {
                val two = b.text != null
                val bottom = if (two) 128f else 100f
                val cy = (16f + bottom) / 2f
                card(c, 24f, 16f, 776f, bottom, getColorCompat(R.color.brand_gold), a)
                p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
                p.color = getColorCompat(R.color.brand_gold); p.alpha = (255 * a).toInt()
                c.drawCircle(84f, cy, 32f, p)
                icon(c, R.drawable.ic_ln_message, 84f, cy, 36f, getColorCompat(R.color.on_brand), a)
                val appW = if (b.app.isEmpty()) 0f else line(c, b.app, 752f, if (two) 58f else cy + 8f, 22f, 0xFF8F9A95.toInt(), false, 160f, a, Paint.Align.RIGHT)
                line(c, b.sender, 134f, if (two) 62f else cy + 12f, 34f, Color.WHITE, true, 600f - appW, a)
                b.text?.let { line(c, it, 134f, 106f, 28f, 0xFFDDE3DF.toInt(), false, 620f, a) }
            }
            is RideInfo.Banner.Song -> {
                // title in bold, artist in grey after it, in a pill in the middle; the artist gives way first
                tp.typeface = Typeface.DEFAULT_BOLD; tp.textSize = 28f
                val tw = tp.measureText(b.title)
                tp.typeface = Typeface.DEFAULT; tp.textSize = 24f
                val aw = if (b.artist.isEmpty()) 0f else tp.measureText(b.artist) + 16f
                val room = 600f
                val artistW = if (aw == 0f) 0f else min(aw, max(room - tw, room * 0.4f))
                val titleW = min(tw, room - artistW)
                val w = titleW + artistW + 96f
                val l = 400f - w / 2f
                card(c, l, 16f, l + w, 76f, 0x55FFFFFF, a, radius = 30f)
                icon(c, R.drawable.ic_ln_music, l + 40f, 46f, 30f, getColorCompat(R.color.brand_gold), a)
                line(c, b.title, l + 70f, 56f, 28f, Color.WHITE, true, titleW, a)
                if (artistW > 0f) line(c, b.artist, l + 70f + titleW + 16f, 55f, 24f, 0xFF8F9A95.toInt(), false, artistW - 16f, a)
            }
        }
        c.restore()
    }

    private fun getColorCompat(id: Int): Int = context.getColor(id)

    /** A dark card with a coloured edge and a soft shadow, faded by [a]. */
    private fun card(c: Canvas, l: Float, t: Float, r: Float, b: Float, edge: Int, a: Float, radius: Float = 26f) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
        p.color = 0xF2101412.toInt(); p.alpha = (0xF2 * a).toInt()
        p.setShadowLayer(16f, 0f, 6f, 0x99000000.toInt())
        c.drawRoundRect(l, t, r, b, radius, radius, p)
        p.clearShadowLayer()
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f
        p.color = edge; p.alpha = (Color.alpha(edge) * a).toInt()
        c.drawRoundRect(l, t, r, b, radius, radius, p)
    }

    /** A line icon centred on (cx, cy), [size] across. */
    private fun icon(c: Canvas, res: Int, cx: Float, cy: Float, size: Float, color: Int, a: Float) {
        val d = icons.getOrPut(res) { AppCompatResources.getDrawable(context, res)?.mutate() } ?: return
        d.setTint(color)
        d.alpha = (255 * a).toInt()
        val h = size / 2f
        d.setBounds((cx - h).roundToInt(), (cy - h).roundToInt(), (cx + h).roundToInt(), (cy + h).roundToInt())
        d.draw(c)
    }

    /** One line of text (any script) cut with "…" to [maxW]; returns the width drawn. */
    private fun line(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean, maxW: Float, a: Float,
        align: Paint.Align = Paint.Align.LEFT,
    ): Float {
        if (maxW <= 0f) return 0f
        tp.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        tp.textSize = size
        tp.color = color
        tp.alpha = (Color.alpha(color) * a).toInt()
        tp.textAlign = align
        val fit = TextUtils.ellipsize(s, tp, maxW, TextUtils.TruncateAt.END).toString()
        c.drawText(fit, x, y, tp)
        return tp.measureText(fit)
    }

    /** After a handlebar press: the new style's name in a pill over the middle of the dash for 1.5 s. */
    private fun drawStyleName(c: Canvas, s: Float) {
        if (SystemClock.elapsedRealtime() > nameUntil) return
        val name = pack?.let { DashPackUi.name(context, it) } ?: context.getString(MyDashPrefs.styleName(style))
        c.save()
        c.translate((width - W * s) / 2f, (height - H * s) / 2f)
        c.scale(s, s)
        p.reset(); p.isAntiAlias = true; p.typeface = labels; p.textSize = 34f
        val w = p.measureText(name) + 56f
        p.color = 0xE6000000.toInt()
        c.drawRoundRect(400f - w / 2f, 150f, 400f + w / 2f, 214f, 32f, 32f, p)
        text(c, name, 400f, 194f, 34f, Color.WHITE, labels, Paint.Align.CENTER)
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
        val nav = MyDashNav.cueNow()
        val d = DashPackRenderer.Data(
            speedKmh = (shown / k).toDouble(),          // km/h whatever the units setting: packs label their own units
            bikeSpeedKmh = shownBike?.toDouble(),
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
            trackText = RideInfo.trackText(),
            turnDir = nav?.dir,
            turnDist = nav?.let { MyDashNav.distText(it.distM, navUnits()) },
            turnRoad = nav?.road,
            nextTurnM = nav?.distM?.roundToInt(),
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

    // ── PLAN 8.3: LED, Pit, Classic, Focus, Sport, Touring ───────────────────────────────────────

    /** Engine revs as 0..1 of [RPM_TOP] when the OBD adapter has them, else speed as 0..1 of [topSpeed]. */
    private fun revOrSpeed(): Float {
        val r = if (obd) ObdLink.rpmNow() else null
        return if (r != null) min(r / RPM_TOP, 1f) else min(shown / topSpeed(), 1f)
    }

    private fun revMode(): Boolean = obd && ObdLink.rpmNow() != null

    /** A small label over a value, left-aligned at [x]; [y] is the top. */
    private fun cell(c: Canvas, pal: Pal, x: Float, y: Float, label: String, value: String, unit: String, labelColor: Int = pal.dim, size: Float = 26f) {
        text(c, label, x, y + 14f, 13f, labelColor, labels)
        val w = text(c, value, x, y + 16f + size, size, pal.ink, digits)
        if (unit.isNotEmpty()) text(c, unit, x + w + 5f, y + 16f + size, 13f, pal.dim, labels)
    }

    /**
     * Seven-segment readout: digits, '-', ' ', '.' and ':' with the unlit segments faintly visible, leaning a little
     * like a real LED display. [y] is the bottom of the digits. Returns its width.
     */
    private fun seg7(c: Canvas, s: String, x: Float, y: Float, h: Float, on: Int, off: Int, glow: Boolean): Float {
        val w = h * 0.5f; val t = h * 0.13f; val gap = h * 0.22f; val i = t * 0.9f; val hw = h / 2f
        c.save()
        c.translate(x, y)
        c.skew(-0.08f, 0f)
        p.reset(); p.isAntiAlias = true; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = t
        fun seg(lit: Boolean, x0: Float, y0: Float, x1: Float, y1: Float) {
            p.style = Paint.Style.STROKE
            p.color = if (lit) on else off
            if (lit && glow) p.setShadowLayer(t, 0f, 0f, on) else p.clearShadowLayer()
            c.drawLine(x0, y0, x1, y1, p)
        }
        fun dot(dx: Float, dy: Float) {
            p.style = Paint.Style.FILL; p.color = on
            if (glow) p.setShadowLayer(t, 0f, 0f, on) else p.clearShadowLayer()
            c.drawCircle(dx, dy, t * 0.62f, p)
        }
        var ox = 0f
        for (ch in s) {
            when (ch) {
                '.' -> dot(ox - gap / 2f, 0f)
                ':' -> { dot(ox + t, -h * 0.28f); dot(ox + t, -h * 0.72f); ox += 2f * t + gap }
                else -> {
                    val m = when (ch) { in '0'..'9' -> SEG7[ch - '0']; '-' -> 0x40; else -> 0 }
                    seg((m and 0x01) != 0, ox + i, -h, ox + w - i, -h)          // a
                    seg((m and 0x02) != 0, ox + w, -h + i, ox + w, -hw - i)     // b
                    seg((m and 0x04) != 0, ox + w, -hw + i, ox + w, -i)         // c
                    seg((m and 0x08) != 0, ox + i, 0f, ox + w - i, 0f)          // d
                    seg((m and 0x10) != 0, ox, -hw + i, ox, -i)                 // e
                    seg((m and 0x20) != 0, ox, -h + i, ox, -hw - i)             // f
                    seg((m and 0x40) != 0, ox + i, -hw, ox + w - i, -hw)        // g
                    ox += w + gap
                }
            }
        }
        p.clearShadowLayer()
        c.restore()
        return ox - gap
    }

    private fun seg7Width(s: String, h: Float): Float {
        val w = h * 0.5f; val t = h * 0.13f; val gap = h * 0.22f
        var ox = 0f
        for (ch in s) ox += when (ch) { '.' -> 0f; ':' -> 2f * t + gap; else -> w + gap }
        return ox - gap
    }

    /** LED: red seven-segment speed with its unlit "8"s, a green/amber/red lamp ladder, small segment readouts. */
    private fun drawLed(c: Canvas, pal: Pal, k: Float) {
        val night = isNight()
        val on = pal.acc
        val off = (pal.acc and 0x00FFFFFF) or (if (night) 0x22000000 else 0x2A000000)
        val n = 24
        val lit = (revOrSpeed() * n).roundToInt()
        p.reset(); p.isAntiAlias = true
        for (i in 0 until n) {
            val col = when { i < 14 -> 0xFF2BD96B.toInt(); i < 19 -> 0xFFFFB020.toInt(); else -> 0xFFFF3B30.toInt() }
            p.color = col
            p.alpha = if (i < lit) 255 else if (night) 38 else 60
            if (i < lit && night) p.setShadowLayer(9f, 0f, 0f, col) else p.clearShadowLayer()
            c.drawCircle(44f + i * (712f / (n - 1)), 70f, 10f, p)
        }
        p.clearShadowLayer()

        val v = shown.roundToInt().coerceIn(0, 999).toString().padStart(3, ' ')
        seg7(c, v, 40f, 290f, 176f, on, off, night)
        text(c, unitSpeed(), 40f, 318f, 18f, pal.dim, labels)

        val l = context
        val rows = if (obd) listOf(
            l.getString(R.string.mydash_trip) + "  " + unitDist() to trip(k),
            l.getString(R.string.mydash_rpm) to rpm(),
            l.getString(R.string.mydash_temp) + "  °C" to coolant(),
        ) else listOf(
            l.getString(R.string.mydash_trip) + "  " + unitDist() to trip(k),
            l.getString(R.string.mydash_time) to rideTime(),
            l.getString(R.string.mydash_max) + "  " + unitSpeed() to maxS(k),
        )
        rows.forEachIndexed { r, (lab, value) ->
            val base = 148f + r * 64f
            text(c, lab, 450f, base, 15f, pal.dim, labels)
            seg7(c, value, 766f - seg7Width(value, 40f), base, 40f, on, off, night)
            if (r < rows.size - 1) {
                p.reset(); p.color = pal.line; p.strokeWidth = 1f
                c.drawLine(450f, base + 18f, 770f, base + 18f, p)
            }
        }
    }

    /** Pit: race-wheel shift lights over a framed speed, readings either side. */
    private fun drawPit(c: Canvas, pal: Pal, k: Float) {
        val night = isNight()
        val n = 15
        val f = revOrSpeed()
        val lit = (f * n).roundToInt()
        val top = f >= 0.95f
        val flash = (SystemClock.elapsedRealtime() / 120L) % 2L == 0L
        p.reset(); p.isAntiAlias = true
        for (i in 0 until n) {
            val col = when { i < 5 -> 0xFF22D36B.toInt(); i < 10 -> 0xFFFF3B30.toInt(); else -> 0xFF3D7BFF.toInt() }
            val on = if (top) flash else i < lit
            p.color = col
            p.alpha = if (on) 255 else if (night) 40 else 64
            if (on && night) p.setShadowLayer(10f, 0f, 0f, col) else p.clearShadowLayer()
            c.drawCircle(400f + (i - (n - 1) / 2f) * 46f, 68f, 14f, p)
        }
        p.clearShadowLayer()

        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = pal.acc
        c.drawRoundRect(250f, 100f, 550f, 300f, 12f, 12f, p)
        text(c, shown.roundToInt().toString(), 400f, 248f, 132f, pal.ink, digits, Paint.Align.CENTER)
        text(c, unitSpeed(), 400f, 284f, 17f, pal.dim, labels, Paint.Align.CENTER)

        val l = context
        val left: List<Triple<String, String, String>>
        val right: List<Triple<String, String, String>>
        if (obd) {
            left = listOf(Triple(l.getString(R.string.mydash_rpm), rpm(), ""), Triple(l.getString(R.string.mydash_temp), coolant(), "°C"))
            right = listOf(Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()), Triple(l.getString(R.string.mydash_volt), volts(), "V"))
        } else {
            left = listOf(Triple(l.getString(R.string.mydash_max), maxS(k), unitSpeed()), Triple(l.getString(R.string.mydash_avg), avg(k), unitSpeed()))
            right = listOf(Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()), Triple(l.getString(R.string.mydash_time), rideTime(), ""))
        }
        for ((col, items) in listOf(36f to left, 572f to right)) {
            items.forEachIndexed { r, (lab, value, unit) ->
                val y = 106f + r * 96f
                text(c, lab, col, y + 16f, 15f, pal.acc, labels)
                p.reset(); p.color = pal.acc; p.strokeWidth = 2f
                c.drawLine(col, y + 24f, col + 26f, y + 24f, p)
                val w = text(c, value, col, y + 68f, 40f, pal.ink, digits)
                if (unit.isNotEmpty()) text(c, unit, col + w + 6f, y + 68f, 14f, pal.dim, labels)
            }
        }
    }

    /** Classic: two round instruments with a bezel, cream faces by day and warm-lit ones at night. */
    private fun drawClassic(c: Canvas, pal: Pal, k: Float) {
        val night = isNight()
        val face = if (night) 0xFF15120E.toInt() else 0xFFF4ECDA.toInt()
        val ink = if (night) 0xFFF2DDB0.toInt() else 0xFF1A1611.toInt()
        val needle = 0xFFE0482B.toInt()

        // speedometer, with a mechanical-looking trip counter
        val sx = 196f; val sy = 184f; val r = 132f
        bezel(c, sx, sy, r, face, night)
        val top = topSpeed()
        val major = if (mph) 10f else 20f
        dialScale(c, sx, sy, r, top, major / 4f, major, Float.MAX_VALUE, ink) { it.roundToInt().toString() }
        text(c, unitSpeed(), sx, sy - 42f, 15f, ink, labels, Paint.Align.CENTER)
        val km = MyDashGps.distM / 1000.0 * (if (mph) KMH_TO_MPH else 1f)
        val drum = "%06.1f".format(km.coerceIn(0.0, 99999.9))
        p.reset(); p.isAntiAlias = true; p.color = 0xFF0B0B0B.toInt()
        c.drawRoundRect(sx - 54f, sy + 40f, sx + 54f, sy + 70f, 4f, 4f, p)
        text(c, drum, sx, sy + 63f, 20f, 0xFFF1EDE4.toInt(), digits, Paint.Align.CENTER)
        dialNeedle(c, sx, sy, r - 14f, min(shown / top, 1f), needle, night)

        // right: revs with an OBD adapter, otherwise a clock
        val tx = 520f
        bezel(c, tx, sy, r, face, night)
        val rpmNow = if (obd) ObdLink.rpmNow() else null
        if (obd) {
            dialScale(c, tx, sy, r, 12f, 0.5f, 1f, 10f, ink) { it.roundToInt().toString() }
            text(c, "×1000 rpm", tx, sy - 42f, 14f, ink, labels, Paint.Align.CENTER)
            text(c, coolant() + " °C", tx, sy + 62f, 18f, ink, digits, Paint.Align.CENTER)
            dialNeedle(c, tx, sy, r - 14f, min((rpmNow ?: 0) / RPM_TOP, 1f), needle, night)
        } else {
            clockFace(c, tx, sy, r, ink, needle)
        }

        val l = context
        val items = listOf(
            l.getString(R.string.mydash_time) to rideTime(),
            l.getString(R.string.mydash_max) + " " + unitSpeed() to maxS(k),
            if (obd) l.getString(R.string.mydash_volt) + " V" to volts() else l.getString(R.string.mydash_alt) + " m" to alt(),
        )
        items.forEachIndexed { i, (lab, value) -> cell(c, pal, 684f, 70f + i * 70f, lab, value, "", size = 24f) }
    }

    private fun bezel(c: Canvas, cx: Float, cy: Float, r: Float, face: Int, night: Boolean) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = face
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 7f; p.color = if (night) 0xFF4A4339.toInt() else 0xFF9C958A.toInt()
        c.drawCircle(cx, cy, r + 3.5f, p)
        p.strokeWidth = 2f; p.color = if (night) 0xFF8C826F.toInt() else 0xFFD9D2C4.toInt()
        c.drawCircle(cx, cy, r + 8f, p)
    }

    /** Ticks and numbers over 240° starting at the lower left; ticks from [red] on are red. */
    private fun dialScale(c: Canvas, cx: Float, cy: Float, r: Float, max: Float, minor: Float, major: Float, red: Float, ink: Int, label: (Float) -> String) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.BUTT
        val steps = (max / minor).roundToInt()
        for (s in 0..steps) {
            val v = s * minor
            val isMajor = abs(v / major - (v / major).roundToInt()) < 1e-3
            val a = Math.toRadians((150 + 240 * v / max).toDouble())
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            val r1 = r - 6f; val r0 = if (isMajor) r - 22f else r - 14f
            p.color = if (v >= red) RED else ink
            p.strokeWidth = if (isMajor) 3.5f else 1.6f
            c.drawLine(cx + r1 * ca, cy + r1 * sa, cx + r0 * ca, cy + r0 * sa, p)
            if (isMajor) text(c, label(v), cx + (r - 40f) * ca, cy + (r - 40f) * sa + 6f, 17f, if (v >= red) RED else ink, labels, Paint.Align.CENTER)
        }
    }

    private fun dialNeedle(c: Canvas, cx: Float, cy: Float, len: Float, frac: Float, color: Int, night: Boolean) {
        val a = Math.toRadians((150 + 240 * frac).toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        val bx = cx - 24f * ca; val by = cy - 24f * sa
        path.reset()
        path.moveTo(cx + len * ca, cy + len * sa)
        path.lineTo(bx - 5f * sa, by + 5f * ca)
        path.lineTo(bx + 5f * sa, by - 5f * ca)
        path.close()
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = color
        if (night) p.setShadowLayer(6f, 0f, 0f, color)
        c.drawPath(path, p)
        p.clearShadowLayer()
        p.color = 0xFF26221D.toInt(); c.drawCircle(cx, cy, 13f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = 0xFF8C826F.toInt(); c.drawCircle(cx, cy, 13f, p)
    }

    private fun clockFace(c: Canvas, cx: Float, cy: Float, r: Float, ink: Int, hand: Int) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE
        for (m in 0 until 60) {
            val a = Math.toRadians(m * 6.0 - 90)
            val big = m % 5 == 0
            p.color = ink; p.strokeWidth = if (big) 3.5f else 1.4f
            val r1 = r - 6f; val r0 = if (big) r - 20f else r - 12f
            c.drawLine(cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(), cx + r0 * cos(a).toFloat(), cy + r0 * sin(a).toFloat(), p)
        }
        for ((n, deg) in listOf("12" to -90.0, "3" to 0.0, "6" to 90.0, "9" to 180.0)) {
            val a = Math.toRadians(deg)
            text(c, n, cx + (r - 40f) * cos(a).toFloat(), cy + (r - 40f) * sin(a).toFloat() + 8f, 22f, ink, labels, Paint.Align.CENTER)
        }
        val cal = Calendar.getInstance()
        val sec = cal.get(Calendar.SECOND) + cal.get(Calendar.MILLISECOND) / 1000f
        val mins = cal.get(Calendar.MINUTE) + sec / 60f
        val hr = cal.get(Calendar.HOUR) + mins / 60f
        fun handAt(deg: Float, len: Float, width: Float, color: Int) {
            val a = Math.toRadians(deg - 90.0)
            p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = width; p.color = color
            c.drawLine(cx - 14f * cos(a).toFloat(), cy - 14f * sin(a).toFloat(), cx + len * cos(a).toFloat(), cy + len * sin(a).toFloat(), p)
        }
        handAt(hr * 30f, r * 0.5f, 7f, ink)
        handAt(mins * 6f, r * 0.78f, 4.5f, ink)
        handAt(sec * 6f, r * 0.84f, 2f, hand)
        p.reset(); p.isAntiAlias = true; p.color = hand
        c.drawCircle(cx, cy, 6f, p)
    }

    /** Focus: the speed, as big as the panel allows, and a thin fill bar. Nothing else to read. */
    private fun drawFocus(c: Canvas, pal: Pal) {
        text(c, shown.roundToInt().toString(), 350f, 304f, 300f, pal.ink, digits, Paint.Align.CENTER)
        text(c, unitSpeed(), 712f, 90f, 20f, pal.dim, labels, Paint.Align.CENTER)
        val f = min(shown / topSpeed(), 1f)
        p.reset(); p.isAntiAlias = true; p.color = pal.line
        c.drawRoundRect(704f, 108f, 720f, 270f, 8f, 8f, p)
        if (f > 0f) {
            p.color = pal.acc
            c.drawRoundRect(704f, 270f - 162f * f, 720f, 270f, 8f, 8f, p)
        }
    }

    /** Sport: a tach band that rises to the right like a sport bike's TFT, leaning speed digits, four readings. */
    private fun drawSport(c: Canvas, pal: Pal, k: Float) {
        val rev = revMode()
        val n = 36
        val lit = (revOrSpeed() * n).roundToInt()
        val x0 = 30f; val segW = 740f / n
        fun topAt(t: Float) = 166f - 92f * Math.pow(t.toDouble(), 0.8).toFloat()   // its labels stay below the status row
        fun thick(t: Float) = 22f + 18f * t
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
        for (i in 0 until n) {
            val t0 = i / n.toFloat(); val t1 = (i + 1) / n.toFloat()
            val xa = x0 + i * segW + 1.5f; val xb = x0 + (i + 1) * segW - 1.5f
            path.reset()
            path.moveTo(xa, topAt(t0)); path.lineTo(xb, topAt(t1)); path.lineTo(xb, topAt(t1) + thick(t1)); path.lineTo(xa, topAt(t0) + thick(t0)); path.close()
            p.color = if (i < lit) (if (i >= n * 0.8f) RED else pal.acc) else pal.line
            c.drawPath(path, p)
        }
        val marks = if (rev) 6 else if (mph) 6 else 5
        val topV = if (rev) 12f else topSpeed()
        for (m in 0..marks) {
            val t = m / marks.toFloat()
            text(c, (topV * t).roundToInt().toString(), x0 + 740f * t, topAt(t) - 10f, 15f, pal.dim, labels, Paint.Align.CENTER)
        }
        text(c, if (rev) "×1000 rpm" else unitSpeed(), 36f, 214f, 14f, pal.dim, labels)

        c.save()
        c.translate(452f, 300f)
        c.skew(-0.12f, 0f)
        text(c, shown.roundToInt().toString(), 0f, 0f, 150f, pal.ink, digits, Paint.Align.RIGHT)
        c.restore()
        text(c, unitSpeed(), 462f, 300f, 18f, pal.acc, digits)

        val l = context
        val cells = if (obd) listOf(
            Triple(l.getString(R.string.mydash_rpm), rpm(), ""), Triple(l.getString(R.string.mydash_temp), coolant(), "°C"),
            Triple(l.getString(R.string.mydash_volt), volts(), "V"), Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()),
        ) else listOf(
            Triple(l.getString(R.string.mydash_max), maxS(k), unitSpeed()), Triple(l.getString(R.string.mydash_avg), avg(k), unitSpeed()),
            Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()), Triple(l.getString(R.string.mydash_time), rideTime(), ""),
        )
        cells.forEachIndexed { i, (lab, value, unit) ->
            cell(c, pal, 548f + (i % 2) * 120f, 176f + (i / 2) * 56f, lab, value, unit, pal.acc, 24f)
        }
    }

    /** Touring: a compass tape across the top, the speed, and a trip computer. */
    private fun drawTouring(c: Canvas, pal: Pal, k: Float) {
        val x0 = 40f; val x1 = 760f; val y0 = 50f; val y1 = 106f; val mid = 400f; val ppd = 6f
        p.reset(); p.isAntiAlias = true; p.color = pal.line
        c.drawRoundRect(x0, y0, x1, y1, 10f, 10f, p)
        val h = MyDashGps.heading?.let { compass }
        if (h != null) {
            c.save()
            c.clipRect(x0, y0, x1, y1)
            var d = (kotlin.math.floor((h - 64f) / 5f) * 5f)
            while (d <= h + 64f) {
                val x = mid + (d - h) * ppd
                val dn = ((d.roundToInt() % 360) + 360) % 360
                p.reset(); p.isAntiAlias = true; p.color = pal.ink; p.style = Paint.Style.STROKE
                when {
                    dn % 45 == 0 -> {
                        p.strokeWidth = 3f; c.drawLine(x, y0, x, y0 + 14f, p)
                        val name = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[dn / 45]
                        text(c, name, x, y1 - 10f, 20f, if (dn == 0) RED else pal.ink, digits, Paint.Align.CENTER)
                    }
                    dn % 15 == 0 -> {
                        p.strokeWidth = 2f; c.drawLine(x, y0, x, y0 + 10f, p)
                        text(c, dn.toString(), x, y1 - 12f, 13f, pal.dim, labels, Paint.Align.CENTER)
                    }
                    else -> { p.strokeWidth = 1.2f; c.drawLine(x, y0, x, y0 + 7f, p) }
                }
                d += 5f
            }
            c.restore()
        } else {
            text(c, "--", mid, y1 - 16f, 20f, pal.dim, digits, Paint.Align.CENTER)
        }
        p.reset(); p.isAntiAlias = true; p.color = pal.acc
        path.reset(); path.moveTo(mid, y1 - 2f); path.lineTo(mid - 8f, y1 + 10f); path.lineTo(mid + 8f, y1 + 10f); path.close()
        c.drawPath(path, p)
        if (h != null) text(c, "${h.roundToInt()}°", mid, y1 + 34f, 20f, pal.acc, digits, Paint.Align.CENTER)

        val w = text(c, shown.roundToInt().toString(), 40f, 280f, 124f, pal.ink, digits)
        text(c, unitSpeed(), 40f + w + 10f, 280f, 18f, pal.dim, labels)

        val l = context
        val cells = if (obd) listOf(
            Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()), Triple(l.getString(R.string.mydash_time), rideTime(), ""),
            Triple(l.getString(R.string.mydash_rpm), rpm(), ""), Triple(l.getString(R.string.mydash_avg), avg(k), unitSpeed()),
            Triple(l.getString(R.string.mydash_temp), coolant(), "°C"), Triple(l.getString(R.string.mydash_volt), volts(), "V"),
        ) else listOf(
            Triple(l.getString(R.string.mydash_trip), trip(k), unitDist()), Triple(l.getString(R.string.mydash_time), rideTime(), ""),
            Triple(l.getString(R.string.mydash_avg), avg(k), unitSpeed()), Triple(l.getString(R.string.mydash_max), maxS(k), unitSpeed()),
            Triple(l.getString(R.string.mydash_alt), alt(), "m"),
        )
        p.reset(); p.color = pal.line; p.strokeWidth = 1f
        c.drawLine(604f, 156f, 604f, 284f, p)
        c.drawLine(450f, 198f, 770f, 198f, p)
        c.drawLine(450f, 242f, 770f, 242f, p)
        cells.forEachIndexed { i, (lab, value, unit) ->
            cell(c, pal, 456f + (i % 2) * 160f, 154f + (i / 2) * 44f, lab, value, unit, size = 22f)
        }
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
        /** Full scale of the rev gauges (LED, Pit, Classic, Sport): the same 12 000 rpm. */
        private const val RPM_TOP = 12_000f
        /** Lit segments (bit 0 = a … bit 6 = g) of 0–9 on a seven-segment display. */
        private val SEG7 = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)
        private const val KMH_TO_MPH = 0.621371f
        private const val RED = 0xFFFF4D5E.toInt()
    }
}
