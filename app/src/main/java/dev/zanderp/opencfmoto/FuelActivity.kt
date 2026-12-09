// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
// MotoDash: stations from OpenStreetMap (no prices) instead of RideScreen AA's Spanish price server.
package dev.zanderp.opencfmoto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import java.util.Locale
import java.util.concurrent.Executors

/** ⛽ Nearby petrol stations from OpenStreetMap, nearest first. Tap one → navigation, shown on the dash. */
class FuelActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var sub: TextView
    private lateinit var progress: ProgressBar
    private var result: FuelStations.Result? = null
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scroll = ScrollView(this).apply { setBackgroundColor(ContextCompat.getColor(context, R.color.bg)) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(24)) }
        scroll.addView(root)
        root.addView(TextView(this).apply {
            setText(R.string.fuel_title)
            textSize = 24f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            typeface = ResourcesCompat.getFont(context, R.font.archivo_black)
        })
        sub = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(sub)
        progress = ProgressBar(this)
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(30)
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        load()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun load() {
        sub.setText(R.string.fuel_locating)
        progress.visibility = View.VISIBLE
        val recent = RideExtras.lastLocation(this, 5 * 60_000L)
        if (recent != null) { fetch(recent); return }
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) { fail(getString(R.string.fuel_no_location)); return }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, android.os.CancellationSignal(), ContextCompat.getMainExecutor(this)) { loc: Location? ->
                val l = loc ?: RideExtras.lastLocation(this, 60 * 60_000L)
                if (l == null) fail(getString(R.string.fuel_no_location)) else fetch(l)
            }
        } catch (e: Exception) {
            val l = RideExtras.lastLocation(this, 60 * 60_000L)
            if (l == null) fail(getString(R.string.fuel_no_location)) else fetch(l)
        }
    }

    private fun fetch(here: Location) {
        // The location answer can arrive after the screen was closed (io already shut down).
        if (isFinishing || isDestroyed || io.isShutdown) return
        sub.setText(R.string.fuel_osm_loading)
        try { io.execute {
            val r = try { FuelStations.near(here) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (r == null) { fail(getString(R.string.fuel_osm_offline)); return@runOnUiThread }
                result = r
                LogBus.log("[FUEL] ${r.stations.size} stations within ${r.radiusKm} km (OpenStreetMap)")
                render()
            }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun fail(msg: String) {
        progress.visibility = View.GONE
        sub.text = msg
    }

    private fun render() {
        val r = result ?: return
        progress.visibility = View.GONE
        list.removeAllViews()
        if (r.stations.isEmpty()) { sub.text = getString(R.string.fuel_osm_none, r.radiusKm); return }
        val shown = r.stations.take(15)
        val shownKm = kotlin.math.ceil(shown.last().distanceM / 1000f).toInt().coerceAtLeast(1)
        sub.text = getString(R.string.fuel_osm_subtitle, shown.size, shownKm)
        shown.forEach { list.addView(card(it)) }
    }

    private fun card(s: FuelStations.Station): View {
        val gold = ContextCompat.getColor(this, R.color.brand_gold)
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            radius = dp(18).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.surface))
            setContentPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { navigate(s) }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = s.name.ifBlank { "—" }
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        if (s.details.isNotBlank()) col.addView(TextView(this).apply {
            text = s.details
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = if (s.distanceM < 1000) "${(s.distanceM / 10).toInt() * 10} m" else String.format(Locale.getDefault(), "%.1f km", s.distanceM / 1000f)
            textSize = 18f
            gravity = Gravity.END
            setTextColor(gold)
            typeface = ResourcesCompat.getFont(context, R.font.archivo_black)
        })
        card.addView(row)
        return card
    }

    /** Google Maps turn-by-turn → Android Auto shows it on the dash. */
    private fun navigate(s: FuelStations.Station) {
        val intents = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${s.lat},${s.lon}")).setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:${s.lat},${s.lon}?q=${s.lat},${s.lon}(${Uri.encode(s.name)})")),
        )
        for (i in intents) {
            try { startActivity(i); return } catch (_: Exception) {}
        }
        Toast.makeText(this, R.string.open_failed, Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, FuelActivity::class.java))
    }
}
