// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import java.io.FileOutputStream
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Phone screen for "My dashboard": live preview (swipe to change style), settings, and
 * "Show on the bike", which hands over to MainActivity's own-content Map path.
 */
class MyDashActivity : AppCompatActivity() {

    private lateinit var preview: MyDashView
    private val styleButtons = mutableMapOf<String, Button>()
    private val modeButtons = mutableMapOf<String, Button>()
    private lateinit var kmhBtn: Button
    private lateinit var mphBtn: Button
    private lateinit var adjustBtn: Button
    private lateinit var demoBtn: Button
    private lateinit var autoBtn: Button
    private lateinit var overlayWarn: TextView
    private lateinit var obdBtn: Button
    private lateinit var obdStatus: TextView
    private lateinit var packList: LinearLayout
    private lateinit var designList: LinearLayout
    private lateinit var packDeleteBtn: Button
    // MotoDash: calls, messages and music on the dash (RideInfo)
    private lateinit var riAccessBtn: Button
    private lateinit var riRestricted: TextView
    private lateinit var riAppInfoRow: View
    private lateinit var riCallsBtn: Button
    private lateinit var riSongsBtn: Button
    private val riMsgButtons = mutableMapOf<String, Button>()
    private lateinit var mnStatus: TextView
    private lateinit var mnStopBtn: Button
    private val riDemo = Handler(Looper.getMainLooper())
    private val obdTick = object : Runnable {
        override fun run() {
            showObdStatus()
            showNavStatus()   // MotoDash: the trip ends by itself on arrival
            obdStatus.postDelayed(this, 1_000)
        }
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) saveBackground(uri)
    }

    /** PLAN 8.1: a .rsdash file has no MIME type of its own, so any file is offered and the import checks it. */
    private val pickPack = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importPack(uri)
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

        col.addView(TextView(this).apply {
            text = getString(R.string.mydash_title)
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.text_primary))
        })
        col.addView(hint(getString(R.string.mydash_intro)))

        preview = MyDashView(this, onBike = false).apply {
            onSwipe = { step -> MyDashPrefs.cycleStyle(this@MyDashActivity, step); refreshButtons() }
        }
        col.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        col.addView(hint(getString(R.string.mydash_swipe_hint)))

        // big primary action first: that's what riders come here for
        col.addView(Button(this).apply {
            text = getString(R.string.mydash_send)
            textSize = 18f
            setTextColor(getColor(R.color.on_brand))
            background = pill(getColor(R.color.brand_gold), 0)
            minHeight = dp(56)
            setOnClickListener { sendToBike() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })

        // MotoDash: every section below sits in its own panel (cur), like the tabs.
        var cur: LinearLayout
        cur = section(col, R.string.mydash_connect_section)
        autoBtn = chip("") {
            val on = !(MyDashPrefs.dashOnConnect(this) && AppSettings.autoConnect(this))
            // MotoDash home redesign: on = the bike screen shows My dashboard (ConnectMode) and the
            // app connects by itself; off only stops connecting by itself (keeps the bike screen choice).
            if (on) ConnectMode.set(this, ConnectMode.Mode.MY_DASH) else AppSettings.setAutoConnect(this, false)
            if (on) {
                AppSettings.setAutoConnect(this, true)
                BikeWaitStarter.startLongWait(this, "auto-connect switched on")
                if (!Settings.canDrawOverlays(this)) askOverlay()
            }
            refreshButtons()
        }
        cur.addView(row(listOf(autoBtn)))
        // Without "display over other apps" Android won't let us open ourselves when the bike turns
        // on: the rider only gets a "tap to connect" notification.
        overlayWarn = hint(getString(R.string.mydash_overlay_missing)).apply {
            setTextColor(getColor(R.color.brand_gold))
            setOnClickListener { askOverlay() }
        }
        cur.addView(overlayWarn)
        cur.addView(hint(getString(R.string.mydash_auto_hint)))

        cur = section(col, R.string.mydash_obd_section)
        obdBtn = chip("") { pickObd() }
        cur.addView(row(listOf(obdBtn)))
        obdStatus = hint("")
        cur.addView(obdStatus)
        cur.addView(hint(getString(R.string.mydash_obd_hint)))

        // MotoDash: turn-by-turn on this dash instead of the map (MyDashNav)
        cur = section(col, R.string.mn_section)
        mnStatus = hint("").apply { setTextColor(getColor(R.color.text_primary)) }
        cur.addView(mnStatus)
        mnStopBtn = chip(getString(R.string.mn_stop)) { MyDashNav.stop(); refreshButtons() }.also { mark(it, false) }
        cur.addView(row(listOf(chip(getString(R.string.mn_pick)) { GpxActivity.pickForMyDash(this) }.also { mark(it, false) }, mnStopBtn))
            .apply { setPadding(0, dp(6), 0, 0) })
        cur.addView(row(listOf(chip(getString(R.string.mn_try)) { tryNav(scroll) }.also { mark(it, false) }))
            .apply { setPadding(0, dp(8), 0, 0) })
        cur.addView(hint(getString(R.string.mn_hint)))

        // MotoDash: incoming calls, chat messages and the playing song over the dash (RideInfoListener)
        cur = section(col, R.string.ri_section)
        riAccessBtn = chip("") { RideInfoListener.openSettings(this) }
        cur.addView(row(listOf(riAccessBtn)))
        riRestricted = hint(getString(R.string.ri_restricted)).apply { setTextColor(getColor(R.color.brand_gold)) }
        cur.addView(riRestricted)
        riAppInfoRow = row(listOf(chip(getString(R.string.ri_app_info)) { RideInfoListener.openAppInfo(this) }.also { mark(it, false) }))
            .apply { setPadding(0, dp(6), 0, 0) }
        cur.addView(riAppInfoRow)
        riCallsBtn = chip("") { MyDashPrefs.setInfoCalls(this, !MyDashPrefs.infoCalls(this)); refreshButtons() }
        cur.addView(row(listOf(riCallsBtn)).apply { setPadding(0, dp(10), 0, 0) })
        cur.addView(hint(getString(R.string.ri_msg_title)))
        cur.addView(row(listOf(
            RideInfo.MSG_OFF to R.string.ri_msg_off,
            RideInfo.MSG_SENDER to R.string.ri_msg_sender,
            RideInfo.MSG_FULL to R.string.ri_msg_full,
        ).map { (id, label) ->
            chip(getString(label)) { MyDashPrefs.setInfoMessages(this, id); refreshButtons() }.also { riMsgButtons[id] = it }
        }).apply { setPadding(0, dp(6), 0, 0) })
        riSongsBtn = chip("") { MyDashPrefs.setInfoSongs(this, !MyDashPrefs.infoSongs(this)); refreshButtons() }
        cur.addView(row(listOf(riSongsBtn)).apply { setPadding(0, dp(10), 0, 0) })
        cur.addView(row(listOf(chip(getString(R.string.ri_try)) { tryRideInfo(scroll) }.also { mark(it, false) }))
            .apply { setPadding(0, dp(8), 0, 0) })
        cur.addView(hint(getString(R.string.ri_hint)))

        cur = section(col, R.string.mydash_style)
        // 10 styles (PLAN 8.3) in rows of four; empty slots keep the last row's buttons the same width
        MyDashPrefs.STYLES.chunked(4).forEach { ids ->
            cur.addView(row(ids.map { id ->
                chip(getString(MyDashPrefs.styleName(id))) { MyDashPrefs.setStyle(this, id); refreshButtons() }
                    .also { styleButtons[id] = it }
            } + List(4 - ids.size) { View(this) }).apply { setPadding(0, 0, 0, dp(8)) })
        }
        cur.addView(hint(getString(R.string.mydash_handlebar_hint)))   // PLAN 8.4

        // MotoDash: dashes the rider made in the dash editor (DashEditorActivity)
        cur = section(col, R.string.de_section)
        designList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cur.addView(designList)
        cur.addView(row(listOf(chip("＋  " + getString(R.string.de_new)) { pickTemplate() }.also { mark(it, false) }))
            .apply { setPadding(0, dp(6), 0, 0) })
        cur.addView(hint(getString(R.string.de_section_hint)))

        // PLAN 8.1: imported designs (.rsdash) are the fifth style; each installed one gets its own button.
        cur = section(col, R.string.mydash_packs)
        packList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cur.addView(packList)
        packDeleteBtn = chip(getString(R.string.mydash_pack_delete)) { confirmDeletePack() }
        // MotoDash: ready-made designs, downloaded when picked
        cur.addView(row(listOf(chip(getString(R.string.dpc_open)) { DashPackCatalogActivity.start(this) }.also { mark(it, false) })))
        cur.addView(row(listOf(chip(getString(R.string.mydash_pack_import)) { pickPack.launch("*/*") }.also { mark(it, false) }, packDeleteBtn)))
        cur.addView(hint(getString(R.string.mydash_packs_hint)))

        cur = section(col, R.string.mydash_light)
        cur.addView(row(listOf(
            MyDashPrefs.MODE_AUTO to R.string.mydash_mode_auto,
            MyDashPrefs.MODE_DAY to R.string.mydash_mode_day,
            MyDashPrefs.MODE_NIGHT to R.string.mydash_mode_night,
        ).map { (id, label) ->
            chip(getString(label)) { MyDashPrefs.setMode(this, id); refreshButtons() }.also { modeButtons[id] = it }
        }))

        cur = section(col, R.string.mydash_units)
        kmhBtn = chip("km/h") { MyDashPrefs.setMph(this, false); refreshButtons() }
        mphBtn = chip("mph") { MyDashPrefs.setMph(this, true); refreshButtons() }
        cur.addView(row(listOf(kmhBtn, mphBtn)))

        cur = section(col, R.string.mydash_speed_adjust)
        adjustBtn = chip("") { MyDashPrefs.setSpeedAdjustPct(this, 0f); refreshButtons() }
        cur.addView(row(listOf(
            chip("−1%") { MyDashPrefs.setSpeedAdjustPct(this, MyDashPrefs.speedAdjustPct(this) - 1f); refreshButtons() },
            adjustBtn,
            chip("+1%") { MyDashPrefs.setSpeedAdjustPct(this, MyDashPrefs.speedAdjustPct(this) + 1f); refreshButtons() },
        )))
        cur.addView(hint(getString(R.string.mydash_speed_adjust_hint)))

        cur = section(col, R.string.mydash_background)
        cur.addView(row(listOf(
            chip(getString(R.string.mydash_bg_pick)) { pickImage.launch("image/*") },
            chip(getString(R.string.mydash_bg_clear)) {
                MyDashPrefs.bgFile(this).delete()
                MyDashPrefs.bumpBackground(this)
            },
        )))
        cur.addView(hint(getString(R.string.mydash_bg_dim)))
        cur.addView(SeekBar(this).apply {
            max = 90
            progress = (MyDashPrefs.dim(this@MyDashActivity) * 100).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    if (fromUser) MyDashPrefs.setDim(this@MyDashActivity, v / 100f)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })

        cur = section(col, R.string.mydash_trip_section)
        demoBtn = chip("") {
            MyDashGps.demo = !MyDashGps.demo
            refreshButtons()
        }
        cur.addView(row(listOf(
            chip(getString(R.string.mydash_reset)) { MyDashGps.resetTrip() },
            demoBtn,
        )))

        setContentView(scroll)
        refreshButtons()
        askLocation()
    }

    override fun onResume() {
        super.onResume()
        refreshButtons() // the rider may be back from the overlay permission screen
        obdStatus.post(obdTick)
    }

    override fun onPause() {
        obdStatus.removeCallbacks(obdTick)
        super.onPause()
    }

    override fun onDestroy() {
        // never leave a fake ride running on the bike
        if (isFinishing && MyDashGps.demo && !GpxSession.dashOnly) MyDashGps.demo = false
        riDemo.removeCallbacksAndMessages(null)
        RideInfo.demoEnd()
        MyDashNav.demoEnd()
        super.onDestroy()
    }

    private fun sendToBike() {
        if (BikeMemory.lastQr(this) == null) {
            Toast.makeText(this, getString(R.string.mydash_need_pairing), Toast.LENGTH_LONG).show()
            return
        }
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        GpxSession.prepareMyDash()
        LogBus.log("[MYDASH] send to bike (${MyDashPrefs.style(this)})")
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_START_GPX, true)
                putExtra(MainActivity.EXTRA_GPX_TO_BIKE, true)
            },
        )
        finish()
    }

    private fun askLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        }
    }

    private fun askOverlay() {
        AlertDialog.Builder(this)
            .setTitle(R.string.mydash_overlay_title)
            .setMessage(R.string.mydash_overlay_text)
            .setPositiveButton(R.string.mydash_overlay_open) { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } catch (_: Exception) {}
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Pick the paired ELM327 adapter (or none). The dash preview on this screen connects to it at once. */
    private fun pickObd() {
        if (!BluetoothHelper.hasConnectPermission(this)) {
            Toast.makeText(this, getString(R.string.mydash_obd_need_bt), Toast.LENGTH_LONG).show()
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
            return
        }
        val devices = BluetoothHelper.bondedDevices(this)
        val b = AlertDialog.Builder(this).setTitle(R.string.mydash_obd_pick_title)
        if (devices.isEmpty() && MyDashPrefs.obdMac(this) == null) {
            b.setMessage(R.string.mydash_obd_no_paired)
                .setPositiveButton(R.string.mydash_obd_open_bt) { _, _ -> BluetoothHelper.openBluetoothSettings(this) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val names = devices.map { it.second } + getString(R.string.mydash_obd_none)
        b.setItems(names.toTypedArray()) { _, i ->
            val d = devices.getOrNull(i)
            MyDashPrefs.setObd(this, d?.first, d?.second)
            LogBus.log("[OBD] adapter ${if (d == null) "cleared" else "chosen"}")
            ObdLink.refresh()
            refreshButtons()
            showObdStatus()
        }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showObdStatus() {
        obdStatus.text = if (MyDashPrefs.obdMac(this) == null) getString(R.string.mydash_obd_status_unset)
        else when (ObdLink.state) {
            ObdLink.State.ON -> getString(
                R.string.mydash_obd_status_on,
                ObdLink.rpmNow()?.toString() ?: "--",
                ObdLink.coolantNow()?.toString() ?: "--",
                ObdLink.voltsNow()?.let { "%.1f".format(it) } ?: "--",
            )
            ObdLink.State.CONNECTING -> getString(R.string.mydash_obd_status_connecting)
            ObdLink.State.OFF -> getString(R.string.mydash_obd_status_off)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            ObdLink.refresh()
            pickObd()
            return
        }
        if (requestCode == REQ_LOC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            // re-attach so the preview starts listening to GPS now that it's allowed
            MyDashGps.release(); MyDashGps.acquire(this)
        }
    }

    /** Copy the picked picture, shrunk to ≤1600 px, into app storage. */
    private fun saveBackground(uri: Uri) {
        val app = applicationContext
        thread(name = "mydash-bg") {
            val ok = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > 3200) sample *= 2
                val raw = app.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: throw IllegalStateException("cannot read image")
                val sc = minOf(1f, 1600f / max(raw.width, raw.height))
                val bmp = if (sc < 1f) Bitmap.createScaledBitmap(raw, (raw.width * sc).roundToInt(), (raw.height * sc).roundToInt(), true) else raw
                FileOutputStream(MyDashPrefs.bgFile(app)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                true
            } catch (e: Exception) {
                LogBus.log("[MYDASH] background failed: $e")
                false
            }
            runOnUiThread {
                if (ok) MyDashPrefs.bumpBackground(app)
                else Toast.makeText(this, getString(R.string.mydash_bg_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshButtons() {
        val style = MyDashPrefs.style(this).let {
            // a pack that is gone or out of its dates: the view draws the default style, so mark that one
            if (it == MyDashPrefs.STYLE_PACK && MyDashPrefs.pack(this) == null) "vfd" else it
        }
        styleButtons.forEach { (id, b) -> mark(b, id == style) }
        renderPacks(style)
        renderDesigns(style)
        val mode = MyDashPrefs.mode(this)
        modeButtons.forEach { (id, b) -> mark(b, id == mode) }
        val mph = MyDashPrefs.mph(this)
        mark(kmhBtn, !mph); mark(mphBtn, mph)
        val adj = MyDashPrefs.speedAdjustPct(this)
        adjustBtn.text = MyDashPrefs.fmtPct(adj)
        mark(adjustBtn, adj != 0f)
        demoBtn.text = getString(if (MyDashGps.demo) R.string.mydash_demo_on else R.string.mydash_demo_off)
        mark(demoBtn, MyDashGps.demo)
        val auto = MyDashPrefs.dashOnConnect(this) && AppSettings.autoConnect(this)
        autoBtn.text = getString(if (auto) R.string.mydash_auto_on else R.string.mydash_auto_off)
        mark(autoBtn, auto)
        overlayWarn.visibility = if (auto && !Settings.canDrawOverlays(this)) View.VISIBLE else View.GONE
        val obdName = MyDashPrefs.obdName(this)
        obdBtn.text = if (MyDashPrefs.obdMac(this) == null) getString(R.string.mydash_obd_pick)
        else getString(R.string.mydash_obd_device, obdName ?: "?")
        mark(obdBtn, MyDashPrefs.obdMac(this) != null)
        val allowed = RideInfoListener.allowed(this)
        riAccessBtn.text = getString(if (allowed) R.string.ri_allowed else R.string.ri_allow)
        mark(riAccessBtn, allowed)
        // Android 13+: an app installed from a file has to be let through "restricted settings" first
        val blocked = if (!allowed && Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
        riRestricted.visibility = blocked
        riAppInfoRow.visibility = blocked
        val calls = MyDashPrefs.infoCalls(this)
        riCallsBtn.text = getString(if (calls) R.string.ri_calls_on else R.string.ri_calls_off)
        mark(riCallsBtn, calls)
        val msgs = MyDashPrefs.infoMessages(this)
        riMsgButtons.forEach { (id, b) -> mark(b, id == msgs) }
        val songs = MyDashPrefs.infoSongs(this)
        riSongsBtn.text = getString(if (songs) R.string.ri_songs_on else R.string.ri_songs_off)
        mark(riSongsBtn, songs)
        showNavStatus()
    }

    private fun showNavStatus() {
        val going = MyDashNav.dest
        mnStatus.text = if (going == null) getString(R.string.mn_idle) else getString(R.string.mn_going, going.name)
        mnStopBtn.visibility = if (going == null) View.GONE else View.VISIBLE
    }

    /** "Show on the preview": a right turn, a left turn and the arrival on the dash above. */
    private fun tryNav(scroll: ScrollView) {
        scroll.smoothScrollTo(0, 0)
        MyDashNav.demo(listOf(getString(R.string.mn_demo_road1), getString(R.string.mn_demo_road2), getString(R.string.mn_demo_dest)))
    }

    /** "Try it": a made-up call, then a message, then a song on the preview, as the bike would show them. */
    private fun tryRideInfo(scroll: ScrollView) {
        scroll.smoothScrollTo(0, 0)
        riDemo.removeCallbacksAndMessages(null)
        RideInfo.demoEnd()
        RideInfo.demoCall(getString(R.string.ri_demo_caller), System.currentTimeMillis())
        riDemo.postDelayed({
            RideInfo.demoMessage(getString(R.string.ri_demo_sender), getString(R.string.ri_demo_text), System.currentTimeMillis())
        }, 4_000L)
        riDemo.postDelayed({
            RideInfo.demoSong(getString(R.string.ri_demo_song), getString(R.string.ri_demo_artist), System.currentTimeMillis())
        }, 9_000L)
        riDemo.postDelayed({ RideInfo.demoEnd() }, 9_000L + RideInfo.TRACK_MS)
    }

    // ── imported designs (PLAN 8.1) ───────────────────────────────────────────────────────────

    private fun renderPacks(style: String) {
        packList.removeAllViews()
        val active = MyDashPrefs.packId(this)
        // MotoDash: the rider's own dashes have their own section (renderDesigns)
        for (inst in DashPackStore.list(this).filterNot { it.pack.id.startsWith(DashDesign.ID_PREFIX) }) {
            val available = DashPackUi.availableToday(inst)
            val window = inst.pack.window?.takeIf { !available }?.let { DashPackUi.windowText(it) }
            val label = DashPackUi.name(this, inst) + (window?.let { "\n" + getString(R.string.dash_pack_unavailable, it) } ?: "")
            val b = chip(label) {
                if (window != null) Toast.makeText(this, getString(R.string.dash_pack_unavailable, window), Toast.LENGTH_SHORT).show()
                else { MyDashPrefs.setPack(this, inst.pack.id); refreshButtons() }
            }
            mark(b, style == MyDashPrefs.STYLE_PACK && active == inst.pack.id)
            packList.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        val canDelete = active != null && !active.startsWith(DashDesign.ID_PREFIX) && DashPackStore.get(this, active) != null
        packDeleteBtn.isEnabled = canDelete
        packDeleteBtn.alpha = if (canDelete) 1f else 0.4f
        mark(packDeleteBtn, false)
    }

    // ── MotoDash: own dashes (dash editor) ─────────────────────────────────────────────────────

    private fun renderDesigns(style: String) {
        designList.removeAllViews()
        val active = MyDashPrefs.packId(this)
        for (d in DashDesignStore.list(this)) {
            val installed = DashPackStore.get(this, d.packId) != null
            val name = chip(d.name) {
                if (installed) { MyDashPrefs.setPack(this, d.packId); refreshButtons() }
                else Toast.makeText(this, R.string.de_not_saved_yet, Toast.LENGTH_SHORT).show()
            }
            name.setOnLongClickListener { duplicateDesign(d); true }
            mark(name, style == MyDashPrefs.STYLE_PACK && active == d.packId)
            designList.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(lineIcon(R.drawable.ic_ln_pencil, R.string.de_edit) { DashEditorActivity.start(this@MyDashActivity, d.id) })
                addView(lineIcon(R.drawable.ic_ln_share, R.string.de_share) { shareDesign(d) })
                addView(lineIcon(R.drawable.ic_ln_trash, R.string.de_delete) { deleteDesign(d) })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
    }

    /** A new dash starts from one of the editor's templates, each shown as the bike would draw it. */
    private fun pickTemplate() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), 0) }
        var dialog: androidx.appcompat.app.AlertDialog? = null
        val names = mapOf(
            "classic" to R.string.de_t_classic, "sport" to R.string.de_t_sport, "twin" to R.string.de_t_twin,
            "minimal" to R.string.de_t_minimal, "blank" to R.string.de_t_blank,
        )
        val width = resources.displayMetrics.widthPixels - dp(120)
        for (t in DashDesign.TEMPLATES) {
            val pic = DashDesignStore.preview(this, DashDesign.template(t, "template-preview", ""), width)
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                isClickable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { dialog?.dismiss(); DashEditorActivity.start(this@MyDashActivity, null, t) }
                addView(android.widget.ImageView(context).apply {
                    setImageBitmap(pic)
                    adjustViewBounds = true
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(10).toFloat())
                    }
                    setBackgroundColor(Color.BLACK)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(TextView(context).apply {
                    text = getString(names.getValue(t))
                    textSize = 15f
                    setTextColor(getColor(R.color.text_primary))
                    setPadding(dp(2), dp(6), 0, 0)
                })
            })
        }
        dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.de_pick_template)
            .setView(ScrollView(this).apply { addView(col) })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun lineIcon(icon: Int, desc: Int, onClick: () -> Unit) = android.widget.ImageButton(this).apply {
        setImageResource(icon)
        setColorFilter(getColor(R.color.brand_gold))
        background = null
        contentDescription = getString(desc)
        tooltipText = getString(desc)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(2) }
    }

    private fun shareDesign(d: DashDesign.Design) {
        val f = DashPackStore.shareCopy(this, d.packId)
        if (f == null) { Toast.makeText(this, R.string.de_not_saved_yet, Toast.LENGTH_SHORT).show(); return }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, d.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, getString(R.string.de_share)))
    }

    private fun deleteDesign(d: DashDesign.Design) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.de_delete_confirm, d.name))
            .setPositiveButton(R.string.de_delete) { _, _ ->
                DashDesignStore.delete(this, d.id)
                refreshButtons()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun duplicateDesign(d: DashDesign.Design) {
        AlertDialog.Builder(this)
            .setTitle(d.name)
            .setItems(arrayOf(getString(R.string.de_duplicate))) { _, _ ->
                val app = applicationContext
                thread(name = "dash-design-copy") {
                    val copy = DashDesignStore.duplicate(app, d, getString(R.string.de_copy_name, d.name))
                    DashDesignStore.install(app, copy)
                    runOnUiThread { if (!isDestroyed) refreshButtons() }
                }
            }
            .show()
    }

    private fun importPack(uri: Uri) {
        val app = applicationContext
        thread(name = "dash-pack-import") {
            val r = DashPackStore.import(app, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (r is DashPackStore.Result.Ok) DashPackUi.useIfAvailable(this, r.installed)
                AlertDialog.Builder(this)
                    .setTitle(R.string.dash_pack_title)
                    .setMessage(DashPackUi.resultText(this, r))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                refreshButtons()
            }
        }
    }

    private fun confirmDeletePack() {
        val inst = MyDashPrefs.packId(this)?.let { DashPackStore.get(this, it) } ?: return
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.mydash_pack_delete_confirm, DashPackUi.name(this, inst)))
            .setPositiveButton(R.string.mydash_pack_delete) { _, _ ->
                MyDashPrefs.setPack(this, null)   // back to a built-in style first, then remove the files
                DashPackStore.delete(this, inst.pack.id)
                refreshButtons()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ── tiny view helpers (built in code: no new layouts to keep in sync with upstream) ─────────

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun pill(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(fill)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun hint(s: String) = TextView(this).apply {
        text = s
        textSize = 13f
        setTextColor(getColor(R.color.text_secondary))
        setPadding(0, dp(6), 0, 0)
    }

    /** MotoDash: a panel with the section's title on top; the section's views go inside it. */
    private fun section(col: LinearLayout, title: Int): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        card.addView(TextView(this).apply {
            text = getString(title)
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 0, 0, dp(10))
        })
        col.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        return card
    }

    private fun chip(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        minHeight = dp(48)
        minimumHeight = dp(48)
        stateListAnimator = null
        setOnClickListener { onClick() }
        // MotoDash: every chip starts as an outlined pill (some were the grey default button);
        // refreshButtons() then fills the selected ones gold.
        mark(this, false)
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
            if (v is Button && v.background == null) v.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    companion object {
        private const val REQ_LOC = 7351
        private const val REQ_BT = 7352

        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, MyDashActivity::class.java))
        }
    }
}
