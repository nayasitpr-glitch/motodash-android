// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10.2). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * 0–60 / 0–100 km/h timer on the phone: count down 3-2-1, wait for the bike to move, stop at the
 * target. Speed is the GPS Doppler speed ([Location.getSpeed]) at the fastest rate the phone
 * gives, times the speedometer correction from My dashboard. Timing logic: [AccelRun].
 */
class AccelTimerActivity : AppCompatActivity(), LocationListener {

    private enum class Ui { IDLE, COUNTDOWN, ARMED, DONE }

    private var ui = Ui.IDLE
    private var target = 100
    private var run: AccelRun? = null
    private var count = 0

    private var lm: LocationManager? = null
    private var lastFixMs = 0L
    private var lastKmh = 0f
    private var accuracy: Float? = null
    private var hz = 0.0
    private var tone: ToneGenerator? = null

    private lateinit var timeText: TextView
    private lateinit var statusText: TextView
    private lateinit var speedText: TextView
    private lateinit var gpsText: TextView
    private lateinit var mainBtn: Button
    private lateinit var bestText: TextView
    private lateinit var historyText: TextView
    private val targetBtns = mutableMapOf<Int, Button>()

    private val ticker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime().toDouble()
            run?.let { r ->
                r.tick(now)
                if (r.phase == AccelRun.Phase.FAILED && ui == Ui.ARMED) onRunEnded(r)
                if (r.phase == AccelRun.Phase.RUNNING) timeText.text = "%.2f".format(r.elapsedSec(now))
            }
            if (SystemClock.elapsedRealtime() - lastFixMs > FIX_STALE_MS) showGps()
            timeText.postDelayed(this, 33)
        }
    }

    private val countdown = object : Runnable {
        override fun run() {
            if (ui != Ui.COUNTDOWN) return
            if (count > 0) {
                timeText.text = count.toString()
                statusText.text = getString(R.string.accel_get_ready)
                beep(ToneGenerator.TONE_PROP_BEEP, 150)
                count--
                timeText.postDelayed(this, 1_000)
            } else {
                beep(ToneGenerator.TONE_PROP_BEEP2, 400)
                run = AccelRun(target.toFloat()).also { it.feed(lastFixMs.toDouble(), lastKmh) }
                ui = Ui.ARMED
                timeText.text = "0.00"
                statusText.text = getString(R.string.accel_go)
                refresh()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(col)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        val digits = try { resources.getFont(R.font.archivo_black) } catch (_: Exception) { Typeface.DEFAULT_BOLD }

        col.addView(TextView(this).apply {
            text = getString(R.string.accel_title)
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.text_primary))
        })
        // MotoDash: the safety note as a panel with a red edge and a warning icon (was a solid red box).
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pill(getColor(R.color.surface), getColor(R.color.status_error))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_ln_alert)
                setColorFilter(getColor(R.color.status_error))
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            addView(TextView(context).apply {
                text = getString(R.string.accel_warning).removePrefix("⚠️").removePrefix("⚠").trim()
                textSize = 14f
                setTextColor(getColor(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        col.addView(row(listOf(60, 100).map { t ->
            chip(getString(R.string.accel_target, t)) {
                if (ui == Ui.IDLE || ui == Ui.DONE) { target = t; refresh() }
            }.also { targetBtns[t] = it }
        }), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })

        timeText = TextView(this).apply {
            text = "0.00"
            textSize = 84f
            typeface = digits
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.brand_gold))
        }
        col.addView(timeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        statusText = centered(20f, R.color.text_primary)
        col.addView(statusText)
        speedText = centered(28f, R.color.text_primary).apply { typeface = digits }
        col.addView(speedText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        gpsText = centered(14f, R.color.text_secondary)
        col.addView(gpsText)

        mainBtn = Button(this).apply {
            textSize = 20f
            isAllCaps = false
            setTextColor(getColor(R.color.on_brand))
            background = pill(getColor(R.color.brand_gold), 0)
            minHeight = dp(64)
            setOnClickListener { onMain() }
        }
        col.addView(mainBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })

        section(col, R.string.accel_best)
        bestText = hint("")
        col.addView(bestText)
        section(col, R.string.accel_history)
        historyText = hint("")
        col.addView(historyText)
        col.addView(hint(getString(R.string.accel_accuracy_hint)))

        setContentView(scroll)
        statusText.text = getString(R.string.accel_idle)
        refresh()
        showGps()
        if (!AccelHistory.warned(this)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.accel_title)
                .setMessage(getString(R.string.accel_warning).removePrefix("⚠️").removePrefix("⚠").trim())
                .setCancelable(false)
                .setPositiveButton(R.string.accel_warning_ok) { _, _ -> AccelHistory.setWarned(this) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        startGps()
        timeText.post(ticker)
    }

    override fun onPause() {
        timeText.removeCallbacks(ticker)
        if (ui != Ui.DONE) cancel() // a run can't go on unseen
        stopGps()
        super.onPause()
    }

    override fun onDestroy() {
        try { tone?.release() } catch (_: Exception) {}
        tone = null
        super.onDestroy()
    }

    private fun onMain() {
        when (ui) {
            Ui.IDLE, Ui.DONE -> start()
            Ui.COUNTDOWN, Ui.ARMED -> { cancel(); statusText.text = getString(R.string.accel_idle) }
        }
    }

    private fun start() {
        if (!hasFix()) {
            Toast.makeText(this, getString(R.string.accel_need_gps), Toast.LENGTH_LONG).show()
            return
        }
        if (lastKmh > AccelRun.START_KMH) {
            Toast.makeText(this, getString(R.string.accel_need_still), Toast.LENGTH_LONG).show()
            return
        }
        ui = Ui.COUNTDOWN
        count = 3
        run = null
        refresh()
        timeText.post(countdown)
    }

    private fun cancel() {
        timeText.removeCallbacks(countdown)
        run = null
        ui = Ui.IDLE
        timeText.text = "0.00"
        refresh()
    }

    private fun onRunEnded(r: AccelRun) {
        ui = Ui.DONE
        if (r.phase == AccelRun.Phase.DONE) {
            val sec = r.resultSec ?: 0.0
            beep(ToneGenerator.TONE_PROP_ACK, 300)
            timeText.text = "%.2f".format(sec)
            val prevBest = AccelHistory.best(this, target)
            AccelHistory.add(this, AccelHistory.Entry(target, sec, System.currentTimeMillis(), hz.roundToInt(), MyDashPrefs.speedAdjustPct(this), r.distM.roundToInt()))
            statusText.text = if (prevBest == null || sec < prevBest.sec) getString(R.string.accel_new_best, target)
            else getString(R.string.accel_done, target, r.distM.roundToInt())
            LogBus.log("[ACCEL] 0-$target ${"%.2f".format(sec)} s, ${r.distM.roundToInt()} m, GPS ${hz.roundToInt()} Hz")
        } else {
            beep(ToneGenerator.TONE_PROP_NACK, 300)
            statusText.text = getString(
                when (r.fail) {
                    AccelRun.Fail.SLOWED -> R.string.accel_fail_slowed
                    AccelRun.Fail.GPS_LOST -> R.string.accel_fail_gps
                    else -> R.string.accel_fail_long
                },
            )
            timeText.text = "--"
            LogBus.log("[ACCEL] 0-$target failed: ${r.fail}")
        }
        run = null
        refresh()
    }

    private fun refresh() {
        targetBtns.forEach { (t, b) -> mark(b, t == target) }
        mainBtn.text = getString(
            when (ui) {
                Ui.IDLE -> R.string.accel_start
                Ui.DONE -> R.string.accel_again
                Ui.COUNTDOWN, Ui.ARMED -> R.string.accel_cancel
            },
        )
        val best = listOf(60, 100).joinToString("   ·   ") { t ->
            getString(R.string.accel_target, t) + ": " + (AccelHistory.best(this, t)?.let { "%.2f s".format(it.sec) } ?: "--")
        }
        bestText.text = best
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val runs = AccelHistory.list(this).take(10)
        historyText.text = if (runs.isEmpty()) getString(R.string.accel_no_history)
        else runs.joinToString("\n") { e ->
            getString(R.string.accel_target, e.target) + "   " + "%.2f s".format(e.sec) + "   " + df.format(Date(e.atMs)) + "   GPS ${e.hz} Hz"
        }
    }

    // ── GPS ─────────────────────────────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
            return
        }
        val m = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = m
        try {
            // as fast as the GPS chip goes (10 Hz on phones that support it)
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
            LogBus.log("[ACCEL] GPS failed: $e")
        }
    }

    private fun stopGps() {
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        lm = null
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startGps()
    }

    override fun onLocationChanged(l: Location) {
        val t = l.elapsedRealtimeNanos / 1_000_000L
        if (lastFixMs > 0 && t > lastFixMs) {
            val rate = 1000.0 / (t - lastFixMs)
            hz = if (hz == 0.0) rate else hz * 0.8 + rate * 0.2
        }
        lastFixMs = t
        accuracy = if (l.hasAccuracy()) l.accuracy else null
        val raw = if (l.hasSpeed()) l.speed * 3.6f else 0f
        lastKmh = raw * MyDashPrefs.speedFactor(this)
        speedText.text = getString(R.string.accel_speed, lastKmh.roundToInt())
        showGps()

        when (ui) {
            Ui.COUNTDOWN -> if (lastKmh > AccelRun.START_KMH) {
                cancel()
                statusText.text = getString(R.string.accel_moved_early)
            }
            Ui.ARMED -> run?.let { r ->
                r.feed(t.toDouble(), lastKmh)
                when (r.phase) {
                    AccelRun.Phase.RUNNING -> statusText.text = getString(R.string.accel_running)
                    AccelRun.Phase.DONE, AccelRun.Phase.FAILED -> onRunEnded(r)
                    else -> {}
                }
            }
            else -> {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun hasFix() = lastFixMs > 0 && SystemClock.elapsedRealtime() - lastFixMs < FIX_STALE_MS

    private fun showGps() {
        gpsText.text = if (!hasFix()) getString(R.string.accel_gps_wait)
        else getString(R.string.accel_gps, hz.roundToInt(), accuracy?.roundToInt()?.toString() ?: "?") +
            MyDashPrefs.speedAdjustPct(this).let { if (it != 0f) "   ·   " + getString(R.string.accel_adjusted, MyDashPrefs.fmtPct(it)) else "" }
    }

    private fun beep(kind: Int, ms: Int) {
        try {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tone = it }
            t.startTone(kind, ms)
        } catch (_: Exception) {}
    }

    // ── small view helpers, same look as My dashboard ──────────────────────────────────────

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun pill(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(fill)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun centered(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(getColor(color))
    }

    private fun hint(s: String) = TextView(this).apply {
        text = s
        textSize = 14f
        setTextColor(getColor(R.color.text_secondary))
        setPadding(0, dp(6), 0, 0)
    }

    private fun section(col: LinearLayout, title: Int) {
        col.addView(TextView(this).apply {
            text = getString(title)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.text_primary))
            setPadding(0, dp(18), 0, dp(6))
        })
    }

    private fun chip(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        minHeight = dp(48)
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private fun mark(b: Button, on: Boolean) {
        b.background = if (on) pill(getColor(R.color.brand_gold), 0) else pill(getColor(R.color.surface), getColor(R.color.outline))
        b.setTextColor(if (on) getColor(R.color.on_brand) else getColor(R.color.text_primary))
    }

    private fun row(views: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
    }

    companion object {
        private const val REQ_LOC = 7361
        private const val FIX_STALE_MS = 2_500L

        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, AccelTimerActivity::class.java))
        }
    }
}
