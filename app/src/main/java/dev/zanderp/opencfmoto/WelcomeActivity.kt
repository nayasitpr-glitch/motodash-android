// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (clearer first run). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton

/**
 * First-run setup in three short steps, instead of opening the long Setup screen on every launch
 * until its last button was found: (1) the permissions the app needs, (2) what the bike screen shows
 * ([ConnectMode]), (3) add the bike (scan its QR, or later). Leaving it at any step counts as seen
 * ([SetupActivity.markSeen]); the long Setup screen stays under Bike → Settings for advanced options.
 * Returns [EXTRA_SCAN] = true when the rider chose to scan now; MainActivity then runs Connect.
 */
class WelcomeActivity : AppCompatActivity() {

    private var step = 1
    private lateinit var body: LinearLayout
    private lateinit var stepText: TextView
    private lateinit var primary: MaterialButton
    private lateinit var secondary: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdgeDark()
        setContentView(R.layout.activity_welcome)
        val root = findViewById<LinearLayout>(R.id.wl_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        body = findViewById(R.id.wl_body)
        stepText = findViewById(R.id.wl_step)
        primary = findViewById(R.id.wl_primary)
        secondary = findViewById(R.id.wl_secondary)
        step = savedInstanceState?.getInt("step", 1) ?: 1
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (step > 1) { step--; render() } else done(scan = false)
            }
        })
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("step", step)
    }

    override fun onResume() {
        super.onResume()
        if (step == 1) render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun render() {
        body.removeAllViews()
        stepText.text = getString(R.string.wl_step, step, STEPS)
        when (step) {
            1 -> renderPermissions()
            2 -> renderScreen()
            else -> renderBike()
        }
    }

    private fun title(res: Int) = body.addView(TextView(this).apply {
        setText(res)
        textSize = 24f
        setTextColor(getColor(R.color.text_primary))
        typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
    }, lp(top = 6))

    private fun text(s: String, color: Int = R.color.text_secondary, size: Float = 15f, top: Int = 8) =
        body.addView(TextView(this).apply {
            text = s
            textSize = size
            setTextColor(getColor(color))
            setLineSpacing(0f, 1.15f)
        }, lp(top = top))

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    // ── 1. permissions ──────────────────────────────────────────────────────────────────────────
    private fun renderPermissions() {
        title(R.string.wl_title1)
        text(getString(R.string.wl_body1))
        val rows = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION to R.string.wl_perm_location)
            add(Manifest.permission.CAMERA to R.string.wl_perm_camera)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS to R.string.wl_perm_notif)
            }
            // Same "Nearby devices" group MainActivity would otherwise ask for in a dialog later.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT to R.string.wl_perm_nearby)
            }
        }
        for ((perm, label) in rows) {
            val ok = ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
            text((if (ok) "✓  " else "•  ") + getString(label),
                color = if (ok) R.color.status_live else R.color.text_primary, size = 15f, top = 12)
        }
        val missing = missingPermissions()
        if (missing.isEmpty()) {
            text(getString(R.string.wl_all_set), color = R.color.status_live, top = 16)
            primary.setText(R.string.wl_next)
            primary.setOnClickListener { step = 2; render() }
            secondary.setText(R.string.wl_later)
            secondary.setOnClickListener { done(scan = false) }
        } else {
            primary.setText(R.string.wl_allow)
            primary.setOnClickListener {
                ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMS)
            }
            secondary.setText(R.string.wl_next)
            secondary.setOnClickListener { step = 2; render() }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS && step == 1) {
            if (missingPermissions().isEmpty()) step = 2
            render()
        }
    }

    private fun missingPermissions(): List<String> {
        val all = SetupHelper.missingPermissions(this).toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            all += listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) all += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        return all.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    // ── 2. what the bike screen shows ───────────────────────────────────────────────────────────
    private fun renderScreen() {
        title(R.string.cm_pick_title)
        text(getString(R.string.cm_pick_hint))
        val current = ConnectMode.get(this)
        for (m in ConnectMode.Mode.values()) {
            body.addView(ConnectMode.card(this, m, m == current) {
                ConnectMode.set(this, m)
                render()
            }, lp(top = 12))
        }
        primary.setText(R.string.wl_next)
        primary.setOnClickListener { step = 3; render() }
        secondary.setText(R.string.wl_back)
        secondary.setOnClickListener { step = 1; render() }
    }

    // ── 3. add the bike ─────────────────────────────────────────────────────────────────────────
    private fun renderBike() {
        title(R.string.wl_title3)
        val name = if (BikeMemory.hasSaved(this)) BikeMemory.lastBikeName(this) ?: "" else null
        if (name != null) {
            text(getString(R.string.wl_have_bike, name), color = R.color.text_primary)
            primary.setText(R.string.wl_done)
            primary.setOnClickListener { done(scan = false) }
        } else {
            text(getString(R.string.wl_body3))
            primary.setText(R.string.wl_scan)
            primary.setOnClickListener { done(scan = true) }
        }
        text(getString(R.string.wl_advanced), top = 24, size = 13f)
        secondary.setText(if (name != null) R.string.wl_back else R.string.wl_later)
        secondary.setOnClickListener { if (name != null) { step = 2; render() } else done(scan = false) }
    }

    private fun done(scan: Boolean) {
        SetupActivity.markSeen(this)
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_SCAN, scan))
        finish()
    }

    companion object {
        const val EXTRA_SCAN = "scan"
        private const val STEPS = 3
        private const val REQ_PERMS = 41
    }
}
