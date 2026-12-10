// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10, parking arrow). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * "Where's my bike?": a big arrow that points at the parked bike as you turn the phone, with the
 * live distance. Heading comes from the phone's rotation-vector sensor (true north via the
 * magnetic declination); without one, the GPS course while walking; without that, the arrow is
 * drawn north-up. The spot is [Parking.get]; the maths is [FindBike].
 */
class FindBikeActivity : AppCompatActivity(), LocationListener, SensorEventListener {

    private var spot: Parking.Spot? = null
    private var here: Location? = null
    private var lm: LocationManager? = null
    private var sm: SensorManager? = null
    private var compass: Sensor? = null
    private var compassShaky = false
    private var headingDeg: Double? = null
    private var declination = 0f
    private val rot = FloatArray(9)
    private val ori = FloatArray(3)

    private lateinit var arrow: ArrowView
    private lateinit var distText: TextView
    private lateinit var clockText: TextView
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        spot = Parking.get(this)
        if (spot == null) {
            Toast.makeText(this, R.string.fb_no_spot, Toast.LENGTH_SHORT).show()
            finish(); return
        }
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
        val s = spot!!

        col.addView(TextView(this).apply {
            text = getString(R.string.fb_title)
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.text_primary))
        })
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(
            s.time, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
        )
        col.addView(TextView(this).apply {
            text = if (s.accuracyM > 0) getString(R.string.fb_parked, ago, s.accuracyM)
            else getString(R.string.fb_parked_noacc, ago)
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
        })

        arrow = ArrowView(this)
        val side = min(resources.displayMetrics.widthPixels - dp(32), dp(300))
        col.addView(arrow, LinearLayout.LayoutParams(side, side).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(18)
        })
        distText = centered(56f, R.color.brand_gold).apply { typeface = digits }
        col.addView(distText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        clockText = centered(20f, R.color.text_primary)
        col.addView(clockText)
        statusText = centered(14f, R.color.text_secondary)
        col.addView(statusText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        col.addView(button(getString(R.string.fb_walk_maps), primary = true) {
            try { startActivity(Parking.walkIntent(s)) } catch (_: Exception) {
                Toast.makeText(this, R.string.open_failed, Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20)
        })
        if (Parking.hasPhoto(this)) {
            col.addView(button(getString(R.string.parked_view_photo), primary = false) {
                ParkingPhotoActivity.start(this)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            })
        }
        setContentView(scroll)

        sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        compass = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        here = RideExtras.lastLocation(this, 2 * 60_000L)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (spot == null) return
        compass?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        startGps()
    }

    override fun onPause() {
        super.onPause()
        sm?.unregisterListener(this)
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        lm = null
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
            return
        }
        val m = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = m
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try { m.requestLocationUpdates(p, 1_000L, 0f, this, Looper.getMainLooper()) } catch (_: Exception) {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startGps()
        else statusText.text = getString(R.string.fb_need_location)
    }

    override fun onLocationChanged(l: Location) {
        val prev = here
        // A network fix must not replace a fresher, sharper GPS one.
        if (prev != null && l.provider == LocationManager.NETWORK_PROVIDER &&
            prev.provider == LocationManager.GPS_PROVIDER && l.time - prev.time < 10_000L
        ) return
        here = l
        declination = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), l.time).declination
        // No compass: walking direction from GPS.
        if (compass == null && l.hasBearing() && l.hasSpeed() && l.speed > 0.8f) {
            headingDeg = FindBike.smooth(headingDeg, l.bearing.toDouble(), 0.5)
        }
        render()
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, ori)
        val trueDeg = Math.toDegrees(ori[0].toDouble()) + declination
        headingDeg = FindBike.smooth(headingDeg, trueDeg, 0.15)
        // Pitch near ±90° = phone held upright: azimuth gets unreliable.
        val pitch = Math.toDegrees(ori[1].toDouble())
        flatHint = pitch < -60 || pitch > 60
        render()
    }

    private var flatHint = false

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        compassShaky = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
        render()
    }

    private fun render() {
        val s = spot ?: return
        val l = here
        if (l == null) {
            arrow.set(null, northUp = false, arrived = false)
            distText.text = "—"
            clockText.text = ""
            statusText.text = getString(R.string.fb_waiting_gps)
            return
        }
        val d = GpxNav.haversineM(l.latitude, l.longitude, s.lat, s.lon)
        val bearing = GpxNav.bearingDeg(l.latitude, l.longitude, s.lat, s.lon).toDouble()
        val acc = if (l.hasAccuracy()) l.accuracy else null
        val arrived = FindBike.isHere(d, acc)
        distText.text = if (d < 1000) getString(R.string.fb_m, d.roundToInt())
        else getString(R.string.fb_km, String.format(Locale.getDefault(), "%.1f", d / 1000.0))
        val h = headingDeg
        if (arrived) {
            arrow.set(null, northUp = false, arrived = true)
            clockText.text = getString(R.string.fb_here)
        } else if (h == null) {
            arrow.set(FindBike.normDeg(bearing), northUp = true, arrived = false)
            clockText.text = ""
        } else {
            val a = FindBike.arrowDeg(bearing, h)
            arrow.set(a, northUp = false, arrived = false)
            clockText.text = getString(R.string.fb_clock, FindBike.clockHour(a))
        }
        val notes = ArrayList<String>()
        acc?.let { notes += getString(R.string.fb_gps_acc, it.roundToInt()) }
        when {
            arrived -> {}
            compass == null && h == null -> notes += getString(R.string.fb_no_compass)
            compassShaky -> notes += getString(R.string.fb_calibrate)
            flatHint -> notes += getString(R.string.fb_flat)
        }
        statusText.text = notes.joinToString("\n")
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun centered(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(getColor(color))
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 17f
        minHeight = dp(56)
        setTextColor(getColor(if (primary) R.color.on_brand else R.color.text_primary))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(getColor(if (primary) R.color.brand_gold else R.color.surface))
            if (!primary) setStroke(dp(1), getColor(R.color.outline))
        }
        setOnClickListener { onClick() }
    }

    /** Ring with a gold arrow; north-up mode adds an N; at the bike it shows a tick. */
    private inner class ArrowView(ctx: Context) : View(ctx) {
        private var angle: Double? = null
        private var northUp = false
        private var arrived = false
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            color = getColor(R.color.outline)
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = getColor(R.color.brand_gold) }
        private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(10).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = getColor(R.color.brand_gold)
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = getColor(R.color.text_secondary)
            textAlign = Paint.Align.CENTER
            textSize = dp(18).toFloat()
            typeface = Typeface.DEFAULT_BOLD
        }
        private val path = Path()

        fun set(a: Double?, northUp: Boolean, arrived: Boolean) {
            angle = a; this.northUp = northUp; this.arrived = arrived
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy) - dp(4)
            c.drawCircle(cx, cy, r, ring)
            if (northUp) c.drawText("N", cx, cy - r + dp(26), label)
            if (arrived) {
                path.reset()
                path.moveTo(cx - r * 0.38f, cy + r * 0.02f)
                path.lineTo(cx - r * 0.1f, cy + r * 0.3f)
                path.lineTo(cx + r * 0.42f, cy - r * 0.28f)
                c.drawPath(path, tick)
                return
            }
            val a = angle ?: return
            c.save()
            c.rotate(a.toFloat(), cx, cy)
            path.reset()
            path.moveTo(cx, cy - r * 0.78f)
            path.lineTo(cx + r * 0.42f, cy + r * 0.5f)
            path.lineTo(cx, cy + r * 0.26f)
            path.lineTo(cx - r * 0.42f, cy + r * 0.5f)
            path.close()
            c.drawPath(path, fill)
            c.restore()
        }
    }

    companion object {
        private const val REQ_LOC = 7362

        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, FindBikeActivity::class.java))
        }
    }
}
