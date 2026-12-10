// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash: the dash editor. Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The rider's own dash ([DashDesign]): pieces are added from the toolbar, then moved, resized and turned on the
 * preview (drag, corner dot, top dot, or two fingers); the panel below changes the selected piece (reading, colours,
 * font, angle, glow…) or, with nothing selected, the background. The preview is drawn by the same
 * [DashPackRenderer] as the bike, from the pack the design turns into, so what you see is what the bike shows.
 * "Save & use" installs it ([DashDesignStore.install]) and puts it on the bike at once.
 */
class DashEditorActivity : AppCompatActivity() {

    private lateinit var design: DashDesign.Design
    private var sel: DashDesign.Piece? = null
    private val undo = ArrayList<String>()
    /** The design as last saved (null = never saved): leaving asks to save only when it differs. */
    private var savedJson: String? = null
    private var isNew = false
    private var demo = false
    private var demoStart = 0L

    private lateinit var board: Board
    private lateinit var props: LinearLayout
    private lateinit var nameView: TextView
    private lateinit var undoBtn: ImageButton
    private lateinit var saveBtn: MaterialButton
    private lateinit var demoIcon: ImageView

    private var packCache: DashPackStore.Installed? = null
    private val pics = HashMap<String, Bitmap?>()
    /** What a song piece shows in the editor (the bike shows the real song). */
    private val songSample by lazy { getString(R.string.de_song_sample) }
    private val roadSample by lazy { getString(R.string.de_turn_road_sample) }
    /** Design as it was before the text box started changing it (one undo step per edit, not per letter). */
    private var typingFrom: String? = null
    /** Picture piece whose picture is being replaced (index), or -1 for a new picture piece. */
    private var replacing = -1

    private val pickPicture = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) addPicture(uri, background = false)
    }
    private val pickBackground = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) addPicture(uri, background = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        val saved = savedInstanceState?.getString(STATE_DESIGN)?.let { runCatching { DashDesign.parse(it) }.getOrNull() }
        val loaded = saved ?: id?.let { DashDesignStore.load(this, it) }
        design = loaded ?: DashDesign.template(
            intent.getStringExtra(EXTRA_TEMPLATE) ?: "classic",
            DashDesignStore.newId(), getString(R.string.de_new_name, DashDesignStore.list(this).size + 1),
        ).also { isNew = true }
        if (savedInstanceState != null) {
            savedJson = savedInstanceState.getString(STATE_SAVED)
            isNew = savedInstanceState.getBoolean(STATE_NEW)
            sel = design.pieces.getOrNull(savedInstanceState.getInt(STATE_SEL, -1))
        } else savedJson = if (isNew) null else json()
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        commitTyping()
        outState.putString(STATE_DESIGN, design.toJson().toString())
        outState.putString(STATE_SAVED, savedJson)
        outState.putBoolean(STATE_NEW, isNew)
        outState.putInt(STATE_SEL, sel?.let { design.pieces.indexOf(it) } ?: -1)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            val app = applicationContext
            val id = design.id
            thread(name = "dash-design-tidy") { DashDesignStore.closed(app, id) }
        }
    }

    // ── layout ─────────────────────────────────────────────────────────────────────────────────

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        // top bar: back · name (tap to rename) · undo · save
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(12), dp(6))
        }
        top.addView(iconButton(R.drawable.ic_ln_chevron_left, getString(android.R.string.cancel), tint = R.color.text_primary) { leave() })
        nameView = TextView(this).apply {
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.text_primary))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_ln_pencil, 0)
            compoundDrawablePadding = dp(6)
            compoundDrawableTintList = ColorStateList.valueOf(getColor(R.color.text_secondary))
            setPadding(dp(4), dp(8), dp(8), dp(8))
            setOnClickListener { rename() }
        }
        top.addView(nameView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        undoBtn = iconButton(R.drawable.ic_ln_undo, getString(R.string.de_undo), tint = R.color.text_primary) { undoOnce() }
        top.addView(undoBtn)
        saveBtn = MaterialButton(this).apply {
            text = getString(R.string.de_save)
            isAllCaps = false
            setIconResource(R.drawable.ic_ln_check)
            iconSize = dp(18)
            iconTint = ColorStateList.valueOf(getColor(R.color.on_brand))
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.brand_gold))
            setTextColor(getColor(R.color.on_brand))
            cornerRadius = dp(22)
            insetTop = 0; insetBottom = 0
            minHeight = dp(44)
            setPadding(dp(14), 0, dp(16), 0)
            iconPadding = dp(6)
            setOnClickListener { save() }
        }
        top.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(4) })
        root.addView(top)

        board = Board()
        root.addView(board, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(12), dp(2), dp(12), 0)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.de_hint)
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(16), dp(6), dp(16), 0)
        })

        // add pieces
        val tools = LinearLayout(this).apply { setPadding(dp(8), dp(10), dp(8), dp(6)) }
        tools.addView(tool(R.drawable.ic_ln_number, R.string.de_add_number) { add(DashDesign.Kind.NUMBER) })
        tools.addView(tool(R.drawable.ic_ln_gauge, R.string.de_add_needle) { add(DashDesign.Kind.NEEDLE) })
        tools.addView(tool(R.drawable.ic_ln_donut, R.string.de_add_ring) { add(DashDesign.Kind.RING) })
        tools.addView(tool(R.drawable.ic_ln_bar, R.string.de_add_bar) { add(DashDesign.Kind.BAR) })
        tools.addView(tool(R.drawable.ic_ln_bulb, R.string.de_add_lamp) { add(DashDesign.Kind.LAMP) })
        tools.addView(tool(R.drawable.ic_ln_text, R.string.de_add_text) { add(DashDesign.Kind.TEXT) })
        tools.addView(tool(R.drawable.ic_ln_music, R.string.de_add_song) { add(DashDesign.Kind.SONG) })
        tools.addView(tool(R.drawable.ic_ln_turn, R.string.de_add_nav) { addNav() })
        tools.addView(tool(R.drawable.ic_ln_photo, R.string.de_add_image) { add(DashDesign.Kind.IMAGE) })
        tools.addView(tool(R.drawable.ic_ln_bg, R.string.de_background) { select(null) })
        tools.addView(tool(R.drawable.ic_ln_list, R.string.de_layers) { showLayers() })
        tools.addView(tool(R.drawable.ic_ln_play, R.string.de_test_run) { toggleDemo() }.also { demoIcon = it.findViewWithTag("icon") })
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tools)
        })

        props = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(24))
        }
        root.addView(ScrollView(this).apply { addView(props) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        nameView.text = design.name
        updateUndo()
        refreshProps()
    }

    private fun tool(icon: Int, label: Int, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), 0, dp(4), 0)
        isClickable = true
        isFocusable = true
        contentDescription = getString(label)
        setOnClickListener { onClick() }
        addView(ImageView(context).apply {
            tag = "icon"
            setImageResource(icon)
            setColorFilter(getColor(R.color.brand_gold))
            setBackgroundResource(R.drawable.bg_conn_mode_row)
            scaleType = ImageView.ScaleType.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        addView(TextView(context).apply {
            text = getString(label)
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }, LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun iconButton(icon: Int, desc: String, tint: Int = R.color.brand_gold, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        setColorFilter(getColor(tint))
        background = null
        contentDescription = desc
        tooltipText = desc
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    // ── editing: undo, changes ─────────────────────────────────────────────────────────────────

    private fun json() = design.toJson().toString()

    /** One undoable change: [block] edits the design. */
    private fun edit(block: () -> Unit) {
        commitTyping()
        val before = json()
        block()
        if (json() != before) pushUndo(before)
        changed()
    }

    private fun pushUndo(before: String) {
        undo.add(before)
        if (undo.size > MAX_UNDO) undo.removeAt(0)
        updateUndo()
    }

    private fun commitTyping() {
        val from = typingFrom ?: return
        typingFrom = null
        if (json() != from) pushUndo(from)
    }

    private fun undoOnce() {
        commitTyping()
        val last = undo.removeLastOrNull() ?: return
        val idx = sel?.let { design.pieces.indexOf(it) } ?: -1
        design = DashDesign.parse(last)
        sel = design.pieces.getOrNull(idx)
        nameView.text = design.name
        updateUndo()
        changed()
        refreshProps()
    }

    private fun updateUndo() {
        undoBtn.isEnabled = undo.isNotEmpty()
        undoBtn.alpha = if (undo.isNotEmpty()) 1f else 0.35f
    }

    /** The design changed: rebuild the preview's pack on the next frame. */
    private fun changed() {
        packCache = null
        if (::board.isInitialized) board.invalidate()
    }

    private fun select(p: DashDesign.Piece?) {
        commitTyping()
        sel = p
        board.invalidate()
        refreshProps()
    }

    /** Navigation pieces: all three together, or one of them. */
    private fun addNav() {
        val kinds = listOf(DashDesign.Kind.TURN, DashDesign.Kind.TURN_DIST, DashDesign.Kind.TURN_ROAD)
        val names = arrayOf(getString(R.string.de_nav_set)) + kinds.map { getString(kindName(it)) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.de_add_nav)
            .setItems(names) { _, i ->
                if (i > 0) { add(kinds[i - 1]); return@setItems }
                val set = DashDesign.navSet()
                if (design.pieces.size + set.size > DashDesign.MAX_PIECES) {
                    toast(getString(R.string.de_too_many, DashDesign.MAX_PIECES)); return@setItems
                }
                edit { design.pieces += set }
                select(set.first())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun add(kind: DashDesign.Kind) {
        if (design.pieces.size >= DashDesign.MAX_PIECES) {
            toast(getString(R.string.de_too_many, DashDesign.MAX_PIECES)); return
        }
        if (kind == DashDesign.Kind.IMAGE) { replacing = -1; pickPicture.launch("image/*"); return }
        val p = DashDesign.newPiece(kind)
        // a little offset when the same kind is added again, so the new one doesn't hide exactly under the last
        val same = design.pieces.count { it.kind == kind }
        p.x += (same % 5) * 16f; p.y += (same % 5) * 12f
        edit { design.pieces += p }
        select(p)
    }

    private fun addPicture(uri: Uri, background: Boolean) {
        val app = applicationContext
        val id = design.id
        val target = replacing
        thread(name = "dash-design-picture") {
            val r = DashDesignStore.addPicture(app, id, uri, background)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (r == null) { toast(getString(R.string.de_pic_failed)); return@runOnUiThread }
                val (name, ratio) = r
                when {
                    background -> edit { design.bgImage = name }
                    target >= 0 && design.pieces.getOrNull(target)?.kind == DashDesign.Kind.IMAGE -> {
                        val p = design.pieces[target]
                        edit {
                            val cx = p.cx; val cy = p.cy
                            p.h = max(MIN_SIDE, p.w / ratio); p.src = name
                            p.x = cx - p.w / 2f; p.y = cy - p.h / 2f
                        }
                        select(p)
                    }
                    else -> {
                        if (design.pieces.size >= DashDesign.MAX_PIECES) return@runOnUiThread
                        val w = if (ratio >= 1f) 240f else 240f * ratio
                        val h = w / ratio
                        val p = DashDesign.Piece(DashDesign.Kind.IMAGE, (DashPack.W - w) / 2f, (DashPack.H - h) / 2f, w, h, src = name)
                        edit { design.pieces += p }
                        select(p)
                    }
                }
                if (background) refreshProps()
            }
        }
    }

    private fun rename() {
        val box = EditText(this).apply {
            setText(design.name)
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(DashPack.MAX_TEXT))
            setSelection(text.length)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.de_rename)
            .setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(box, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val n = box.text.toString().trim()
                if (n.isNotEmpty()) { edit { design.name = n }; nameView.text = n }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toggleDemo() {
        demo = !demo
        demoStart = SystemClock.elapsedRealtime()
        demoIcon.setImageResource(if (demo) R.drawable.ic_ln_pause else R.drawable.ic_ln_play)
        board.invalidate()
    }

    // ── save / leave ───────────────────────────────────────────────────────────────────────────

    private fun save(then: (() -> Unit)? = null) {
        commitTyping()
        saveBtn.isEnabled = false
        saveBtn.text = getString(R.string.de_saving)
        val app = applicationContext
        val copy = DashDesign.parse(json())
        thread(name = "dash-design-save") {
            val r = DashDesignStore.install(app, copy, prune = false)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                saveBtn.isEnabled = true
                saveBtn.text = getString(R.string.de_save)
                when (r) {
                    is DashPackStore.Result.Ok -> {
                        MyDashPrefs.setPack(app, copy.packId)
                        savedJson = copy.toJson().toString()
                        isNew = false
                        toast(getString(R.string.de_saved))
                        then?.invoke()
                    }
                    is DashPackStore.Result.Failed -> MaterialAlertDialogBuilder(this)
                        .setMessage(getString(R.string.de_save_failed, r.reason))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun leave() {
        commitTyping()
        if (json() == savedJson) { finish(); return }
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.de_unsaved)
            .setPositiveButton(R.string.de_save) { _, _ -> save { finish() } }
            .setNegativeButton(R.string.de_discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    // ── preview ────────────────────────────────────────────────────────────────────────────────

    private fun pack(): DashPackStore.Installed? {
        packCache?.let { return it }
        return try {
            val p = DashPack.parse(DashDesign.toPackJson(design).toString())
            DashPackStore.Installed(p, DashDesignStore.folder(this, design.id)).also { packCache = it }
        } catch (e: Exception) {
            LogBus.log("[DASHEDIT] preview: ${e.message}")
            null
        }
    }

    private fun picture(name: String): Bitmap? = pics.getOrPut(name) {
        DashDesignStore.generated(this, name) ?: try {
            BitmapFactory.decodeFile(File(DashDesignStore.folder(this, design.id), name).path)
        } catch (_: Throwable) { null }
    }

    /** Readings for the preview: still values, or a ride for "Test run"; a selected warning lamp is shown lit. */
    private fun sample(): DashPackRenderer.Data {
        val d = DashDesignStore.sample(if (demo) (SystemClock.elapsedRealtime() - demoStart) / 1000.0 else null, songSample, roadSample)
        val p = sel
        return if (!demo && p != null && p.kind == DashDesign.Kind.LAMP) DashDesignStore.withValue(d, p.bind, p.threshold.toDouble()) else d
    }

    /** The preview: the dash as the bike draws it, plus the selected piece's frame and dots. */
    @SuppressLint("ViewConstructor")
    private inner class Board : View(this@DashEditorActivity) {
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1.5f)
            color = getColor(R.color.brand_gold)
            pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1.5f); color = getColor(R.color.brand_gold) }
        private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = getColor(R.color.brand_gold) }
        private val dotRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f); color = Color.BLACK }
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1f); color = 0xFF2EE6D6.toInt() }
        private val strip = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stripPath = android.graphics.Path()
        private val stripText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); textAlign = Paint.Align.CENTER }
        private val lockedFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1.5f)
            color = getColor(R.color.text_secondary)
            pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
        }
        /** Where the dragged piece would be without snapping; the guide lines it snapped to. */
        private var rawX = 0f; private var rawY = 0f
        private var guideX: Float? = null; private var guideY: Float? = null

        private var mode = NONE
        private var startJson: String? = null
        private var downX = 0f; private var downY = 0f
        private var lastX = 0f; private var lastY = 0f
        private var moved = false
        private var w0 = 0f; private var h0 = 0f; private var rot0 = 0f; private var cx0 = 0f; private var cy0 = 0f
        private var d0 = 1f; private var a0 = 0f

        private val s get() = width / DashPack.W

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            setMeasuredDimension(w, (w * DashPack.H / DashPack.W).roundToInt())
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.BLACK)
            val inst = pack()
            if (inst != null && s > 0f) {
                c.save()
                c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
                c.scale(s, s)
                val d = sample()
                try {
                    DashPackRenderer.draw(context, c, inst, d, false, still = true, speedMax = SPEED_MAX, rpmMax = RPM_MAX, pictures = this@DashEditorActivity::picture)
                    DashPackRenderer.draw(context, c, inst, d, false, still = false, speedMax = SPEED_MAX, rpmMax = RPM_MAX, pictures = this@DashEditorActivity::picture)
                } catch (e: Exception) {
                    LogBus.log("[DASHEDIT] draw: ${e.message}")
                }
                c.restore()
            }
            drawStrip(c)
            guideX?.let { gx -> c.drawLine(gx * s, 0f, gx * s, height.toFloat(), guide) }
            guideY?.let { gy -> c.drawLine(0f, gy * s, width.toFloat(), gy * s, guide) }
            sel?.let { drawFrame(c, it) }
            if (demo) postInvalidateOnAnimation()
        }

        private fun drawFrame(c: Canvas, p: DashDesign.Piece) {
            val hw = p.w * s / 2f; val hh = p.h * s / 2f
            c.save()
            c.translate(p.cx * s, p.cy * s)
            c.rotate(p.rot)
            c.drawRect(-hw, -hh, hw, hh, if (p.locked) lockedFrame else frame)
            c.restore()
            if (p.locked) return   // no handles: it can't be moved here
            val (dot, base) = rotDot(p)
            c.drawLine(base.x * s, base.y * s, dot.x * s, dot.y * s, line)
            for (d in listOf(dot, sizeDot(p))) {
                c.drawCircle(d.x * s, d.y * s, dp(8f), dotRim)
                c.drawCircle(d.x * s, d.y * s, dp(8f), dotFill)
            }
        }

        /** Design-space point → the piece's own unturned frame, relative to its centre. */
        private fun local(p: DashDesign.Piece, x: Float, y: Float): PointF {
            val a = Math.toRadians(-p.rot.toDouble())
            val dx = x - p.cx; val dy = y - p.cy
            return PointF((dx * kotlin.math.cos(a) - dy * sin(a)).toFloat(), (dx * sin(a) + dy * kotlin.math.cos(a)).toFloat())
        }

        private fun world(p: DashDesign.Piece, lx: Float, ly: Float): PointF {
            val a = Math.toRadians(p.rot.toDouble())
            return PointF(
                (p.cx + lx * kotlin.math.cos(a) - ly * sin(a)).toFloat(),
                (p.cy + lx * sin(a) + ly * kotlin.math.cos(a)).toFloat(),
            )
        }

        /**
         * The turning dot (and where its stalk starts): above the piece, or below / beside it when that side is off
         * the preview, so it can always be reached.
         */
        private fun rotDot(p: DashDesign.Piece): Pair<PointF, PointF> {
            val g = dp(ROT_GAP) / s
            val sides = listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f).map { (ux, uy) ->
                world(p, ux * (p.w / 2f + g), uy * (p.h / 2f + g)) to world(p, ux * p.w / 2f, uy * p.h / 2f)
            }
            return sides.firstOrNull { reachable(it.first) } ?: (clampIn(sides[0].first) to sides[0].second)
        }

        /** The resize dot: bottom-right corner, or another corner when that one is off the preview. */
        private fun sizeDot(p: DashDesign.Piece): PointF {
            val corners = listOf(1f to 1f, -1f to 1f, 1f to -1f, -1f to -1f).map { (ux, uy) -> world(p, ux * p.w / 2f, uy * p.h / 2f) }
            return corners.firstOrNull { reachable(it) } ?: clampIn(corners[0])
        }

        private fun reachable(pt: PointF): Boolean {
            val m = dp(9f) / s
            return pt.x in m..(DashPack.W - m) && pt.y in m..(DashPack.H - m)
        }

        private fun clampIn(pt: PointF): PointF {
            val m = dp(9f) / s
            return PointF(pt.x.coerceIn(m, DashPack.W - m), pt.y.coerceIn(m, DashPack.H - m))
        }

        private fun angleTo(p: DashDesign.Piece, x: Float, y: Float) =
            Math.toDegrees(atan2((y - p.cy).toDouble(), (x - p.cx).toDouble())).toFloat()

        private fun hit(x: Float, y: Float): DashDesign.Piece? {
            val pad = dp(10f) / s
            for (p in design.pieces.asReversed()) {
                if (p.locked) continue   // taps go through a locked piece
                if (p.kind == DashDesign.Kind.RING || p.kind == DashDesign.Kind.NEEDLE) {
                    if (hypot(x - p.cx, y - p.cy) <= min(p.w, p.h) / 2f + pad) return p
                    continue
                }
                val l = local(p, x, y)
                if (abs(l.x) <= p.w / 2f + pad && abs(l.y) <= p.h / 2f + pad) return p
            }
            return null
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (s <= 0f) return false
            val x = e.x / s; val y = e.y / s
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    commitTyping()
                    startJson = json()
                    downX = e.x; downY = e.y; lastX = x; lastY = y; moved = false
                    val p = sel
                    val tol = dp(26f) / s
                    mode = when {
                        p != null && !p.locked && rotDot(p).first.let { hypot(it.x - x, it.y - y) } < tol -> ROTATE
                        p != null && !p.locked && sizeDot(p).let { hypot(it.x - x, it.y - y) } < tol -> RESIZE
                        else -> {
                            val h = hit(x, y)
                            if (h !== sel) select(h)
                            if (h != null) MOVE else NONE
                        }
                    }
                    sel?.let { w0 = it.w; h0 = it.h; rot0 = it.rot; cx0 = it.cx; cy0 = it.cy; a0 = angleTo(it, x, y); rawX = it.x; rawY = it.y }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val p = sel
                    if (p != null && !p.locked && e.pointerCount == 2) {
                        mode = PINCH
                        guideX = null; guideY = null
                        moved = true
                        d0 = max(1f, hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)))
                        a0 = Math.toDegrees(atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                        w0 = p.w; h0 = p.h; rot0 = p.rot; cx0 = p.cx; cy0 = p.cy
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val p = sel ?: return true
                    if (mode == NONE) return true
                    if (!moved && hypot(e.x - downX, e.y - downY) < slop) return true
                    moved = true
                    when (mode) {
                        MOVE -> {
                            rawX += x - lastX; rawY += y - lastY
                            var nx = rawX.coerceIn(-p.w / 2f, DashPack.W - p.w / 2f)
                            var ny = rawY.coerceIn(-p.h / 2f, DashPack.H - p.h / 2f)
                            // snap the piece's edges / centre to the dash's centre lines and to the other pieces
                            val thr = dp(7f) / s
                            val others = design.pieces.filter { it !== p }
                            val ax = if (p.rot == 0f) floatArrayOf(0f, p.w / 2f, p.w) else floatArrayOf(p.w / 2f)
                            val ay = if (p.rot == 0f) floatArrayOf(0f, p.h / 2f, p.h) else floatArrayOf(p.h / 2f)
                            val tx = listOf(DashPack.W / 2f) + others.flatMap { if (it.rot == 0f) listOf(it.x, it.cx, it.x + it.w) else listOf(it.cx) }
                            val ty = listOf(DashPack.H / 2f) + others.flatMap { if (it.rot == 0f) listOf(it.y, it.cy, it.y + it.h) else listOf(it.cy) }
                            val sx = snapLine(nx, ax, tx, thr)
                            val sy = snapLine(ny, ay, ty, thr)
                            if (sx != null) nx = sx.first - sx.second
                            if (sy != null) ny = sy.first - sy.second
                            guideX = sx?.first; guideY = sy?.first
                            p.x = nx; p.y = ny
                        }
                        RESIZE -> {
                            val l = local(p, x, y)
                            var nw = max(MIN_SIDE, abs(l.x) * 2f); var nh = max(MIN_SIDE, abs(l.y) * 2f)
                            when (p.kind) {
                                DashDesign.Kind.RING, DashDesign.Kind.NEEDLE, DashDesign.Kind.LAMP, DashDesign.Kind.TURN -> { val n = max(nw, nh); nw = n; nh = n }
                                DashDesign.Kind.IMAGE -> { val r = w0 / h0; if (nw / nh > r) nh = nw / r else nw = nh * r }
                                else -> {}
                            }
                            setSize(p, nw, nh, p.cx, p.cy)
                        }
                        // turns by however far the finger went round the centre, wherever the dot sits
                        ROTATE -> p.rot = snap(DashDesign.norm(rot0 + angleTo(p, x, y) - a0))
                        PINCH -> if (e.pointerCount >= 2) {
                            val d = max(1f, hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)))
                            val a = Math.toDegrees(atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                            val k = d / d0
                            setSize(p, w0 * k, h0 * k, cx0, cy0)
                            p.rot = snap(DashDesign.norm(rot0 + a - a0))
                        }
                    }
                    lastX = x; lastY = y
                    changed()
                }
                MotionEvent.ACTION_POINTER_UP -> if (mode == PINCH) mode = NONE
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val from = startJson
                    startJson = null
                    val wasEditing = mode != NONE && moved
                    mode = NONE
                    if (guideX != null || guideY != null) { guideX = null; guideY = null; invalidate() }
                    if (from != null && wasEditing && json() != from) { pushUndo(from); refreshProps() }
                }
            }
            return true
        }

        /** Where the bike paints its own status strip over the dash (as on My dashboard's preview): nothing readable there. */
        private fun drawStrip(c: Canvas) {
            val b = MyDashView.SAFE_BOTTOM * s
            val rx = MyDashView.SAFE_RIGHT_X * s
            val rb = MyDashView.SAFE_RIGHT_BOTTOM * s
            strip.style = Paint.Style.FILL; strip.color = 0x30FF3355; strip.pathEffect = null
            c.drawRect(0f, b, width.toFloat(), height.toFloat(), strip)
            c.drawRect(rx, rb, width.toFloat(), b, strip)
            strip.style = Paint.Style.STROKE; strip.strokeWidth = dp(1f); strip.color = 0x99FF3355.toInt()
            strip.pathEffect = DashPathEffect(floatArrayOf(dp(5f), dp(4f)), 0f)
            stripPath.reset()
            stripPath.moveTo(0f, b); stripPath.lineTo(rx, b); stripPath.lineTo(rx, rb); stripPath.lineTo(width.toFloat(), rb)
            c.drawPath(stripPath, strip)
            stripText.textSize = dp(10f)
            c.drawText(getString(R.string.mydash_strip_hint), width / 2f, (b + height) / 2f + dp(4f), stripText)
        }

        /** The closest target line within [thr] of any of the piece's anchors: (line, anchor offset). */
        private fun snapLine(pos: Float, anchors: FloatArray, targets: List<Float>, thr: Float): Pair<Float, Float>? {
            var best: Pair<Float, Float>? = null
            var bd = thr
            for (a in anchors) for (t in targets) {
                val d = abs(pos + a - t)
                if (d < bd) { bd = d; best = t to a }
            }
            return best
        }

        private fun setSize(p: DashDesign.Piece, w: Float, h: Float, cx: Float, cy: Float) {
            val k = min(1f, MAX_SIDE / max(w, h))
            p.w = max(MIN_SIDE, w * k); p.h = max(MIN_SIDE, h * k)
            p.x = cx - p.w / 2f; p.y = cy - p.h / 2f
        }
    }

    /** Clicks to straight angles when close. */
    private fun snap(a: Float): Float {
        for (t in floatArrayOf(-180f, -90f, 0f, 90f, 180f)) if (abs(a - t) < 3f) return if (t == -180f) 180f else t
        return a
    }

    // ── the panel under the preview ────────────────────────────────────────────────────────────

    private fun refreshProps() {
        commitTyping()
        props.removeAllViews()
        val p = sel
        if (p == null || p !in design.pieces) { sel = null; backgroundProps() } else pieceProps(p)
    }

    private fun panel(title: String, actions: List<View> = emptyList()): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(14), dp(6), dp(8), dp(14))
        }
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = title
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(getColor(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.forEach { addView(it) }
            minimumHeight = dp(44)
        })
        props.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        return card
    }

    private fun backgroundProps() {
        val card = panel(getString(R.string.de_background))
        card.addView(colorRow(R.string.de_bg_color, { design.bg }) { design.bg = it ?: design.bg })
        val buttons = LinearLayout(this).apply { setPadding(0, dp(8), dp(6), 0) }
        buttons.addView(outlined(getString(R.string.de_bg_photo), R.drawable.ic_ln_photo) { pickBackground.launch("image/*") },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (design.bgImage != null) {
            buttons.addView(outlined(getString(R.string.de_bg_photo_clear), R.drawable.ic_ln_trash) {
                edit { design.bgImage = null }; refreshProps()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        }
        card.addView(buttons)
        if (design.bgImage != null) {
            card.addView(slider(R.string.de_bg_photo_alpha, 0.05f, 1f, design.bgAlpha, this::pct) { v -> design.bgAlpha = v })
        }
        card.addView(note(getString(R.string.de_bg_hint)))
    }

    private fun pieceProps(p: DashDesign.Piece) {
        val title = getString(kindName(p.kind))
        val card = panel(title, listOf(
            iconButton(
                if (p.locked) R.drawable.ic_ln_lock else R.drawable.ic_ln_lock_open,
                getString(if (p.locked) R.string.de_unlock else R.string.de_lock),
                tint = if (p.locked) R.color.brand_gold else R.color.text_secondary,
            ) { edit { p.locked = !p.locked }; board.invalidate(); refreshProps() },
            iconButton(R.drawable.ic_ln_arrow_up, getString(R.string.de_front)) { move(p, +1) },
            iconButton(R.drawable.ic_ln_arrow_down, getString(R.string.de_back)) { move(p, -1) },
            iconButton(R.drawable.ic_ln_center, getString(R.string.de_center)) {
                edit { p.x = (DashPack.W - p.w) / 2f }
            },
            iconButton(R.drawable.ic_ln_copy, getString(R.string.de_duplicate)) { duplicate(p) },
            iconButton(R.drawable.ic_ln_trash, getString(R.string.de_delete), tint = R.color.status_error) {
                edit { design.pieces.remove(p) }; select(null)
            },
        ))
        if (p.locked) card.addView(note(getString(R.string.de_locked_hint)))
        val gauge = p.kind == DashDesign.Kind.NEEDLE || p.kind == DashDesign.Kind.RING || p.kind == DashDesign.Kind.BAR
        val lamp = p.kind == DashDesign.Kind.LAMP
        val text = p.kind == DashDesign.Kind.NUMBER || p.kind == DashDesign.Kind.TEXT || p.kind in DashDesign.WORD_KINDS

        if (p.kind == DashDesign.Kind.NUMBER || gauge || lamp) {
            val list = DashDesign.READINGS.filter { !(gauge || lamp) || it.gauge }
            card.addView(choice(R.string.de_p_reading, list.map { readingName(it.id) }, list.indexOfFirst { it.id == p.bind }) { i ->
                p.bind = list[i].id
                if (lamp) DashDesign.lampDefaults(p)   // a level that makes sense for the new reading
            })
        }
        if (lamp) {
            val icons = DashDesign.LAMP_ICONS
            card.addView(choice(R.string.de_p_icon, icons.map { iconName(it) }, icons.indexOf(p.icon), icons = icons.map { DashDesignStore.lampIconRes(it) }) { i ->
                p.icon = icons[i]
            })
            card.addView(choice(R.string.de_p_when, listOf(getString(R.string.de_p_above), getString(R.string.de_p_below)), if (p.below) 1 else 0) { i ->
                p.below = i == 1
            })
            val r = DashDesign.reading(p.bind)
            card.addView(slider(R.string.de_p_threshold, if (r.id == "volt") 9f else 0f, r.max.toFloat(), p.threshold, { v -> level(r, v) }) { v ->
                p.threshold = roundLevel(r, v)
            })
            card.addView(colorRow(R.string.de_p_lamp_on, { p.color }) { p.color = it ?: p.color })
            card.addView(colorRow(R.string.de_p_lamp_off, { p.track.takeIf { (it ushr 24) != 0 } }, allowNone = true) { p.track = it ?: 0 })
        }
        if (p.kind == DashDesign.Kind.TEXT) card.addView(textBox(p))
        if (p.kind == DashDesign.Kind.IMAGE) {
            card.addView(outlined(getString(R.string.de_change_pic), R.drawable.ic_ln_photo) {
                replacing = design.pieces.indexOf(p); pickPicture.launch("image/*")
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6); marginEnd = dp(6)
            })
        }
        if (p.kind == DashDesign.Kind.NUMBER && DashDesign.reading(p.bind).unit.isNotEmpty()) {
            card.addView(switch(R.string.de_p_unit, p.showUnit) { p.showUnit = it })
        }
        if (text) {
            val names = DashPack.FONTS.toList()
            card.addView(choice(R.string.de_p_font, names.map { fontName(it) }, names.indexOf(p.font), fonts = names) { i -> p.font = names[i] })
        }

        // colours
        if (p.kind != DashDesign.Kind.IMAGE && !lamp) {
            card.addView(colorRow(R.string.de_p_color, { p.color }) { p.color = it ?: p.color })
            if (p.kind != DashDesign.Kind.BAR && p.kind != DashDesign.Kind.TURN) {
                card.addView(colorRow(R.string.de_p_color2, { p.color2 }, allowNone = true) { p.color2 = it })
            }
            if (gauge) card.addView(colorRow(R.string.de_p_track, { p.track }) { p.track = it ?: p.track })
            if (p.kind == DashDesign.Kind.NEEDLE) {
                card.addView(colorRow(R.string.de_p_needle, { p.needle }) { p.needle = it ?: p.needle })
                card.addView(colorRow(R.string.de_p_ink, { p.ink }) { p.ink = it ?: p.ink })
            }
        }

        // size
        when (p.kind) {
            DashDesign.Kind.NEEDLE, DashDesign.Kind.RING ->
                card.addView(slider(R.string.de_p_size, 40f, 600f, p.w, this::px) { v -> setCentred(p, v, v) })
            DashDesign.Kind.LAMP ->
                card.addView(slider(R.string.de_p_size, 16f, 240f, p.w, this::px) { v -> setCentred(p, v, v) })
            DashDesign.Kind.TURN ->
                card.addView(slider(R.string.de_p_size, 24f, 320f, p.w, this::px) { v -> setCentred(p, v, v) })
            DashDesign.Kind.IMAGE -> {
                val r = p.w / max(1f, p.h)
                card.addView(slider(R.string.de_p_size, 16f, 1200f, p.w, this::px) { v -> setCentred(p, v, v / r) })
            }
            DashDesign.Kind.NUMBER, DashDesign.Kind.TEXT, DashDesign.Kind.SONG, DashDesign.Kind.TURN_DIST, DashDesign.Kind.TURN_ROAD -> {
                card.addView(slider(R.string.de_p_size, 12f, 400f, p.h, this::px) { v -> setCentred(p, p.w, v) })
                card.addView(slider(R.string.de_p_width, 20f, 800f, p.w, this::px) { v -> setCentred(p, v, p.h) })
            }
            DashDesign.Kind.BAR -> {
                card.addView(slider(R.string.de_p_width, 8f, 800f, p.w, this::px) { v -> setCentred(p, v, p.h) })
                card.addView(slider(R.string.de_p_height, 8f, 416f, p.h, this::px) { v -> setCentred(p, p.w, v) })
            }
        }
        card.addView(slider(R.string.de_p_angle, -180f, 180f, p.rot, { "${it.roundToInt()}°" }) { v -> p.rot = snap(v) })
        if (p.kind == DashDesign.Kind.NEEDLE || p.kind == DashDesign.Kind.RING) {
            card.addView(slider(R.string.de_p_sweep, 30f, 360f, p.sweep, { "${it.roundToInt()}°" }) { v -> p.sweep = v })
            card.addView(slider(R.string.de_p_thick, 0.03f, if (p.kind == DashDesign.Kind.RING) 0.9f else 0.4f, p.thick, this::pct) { v -> p.thick = v })
        }
        if (p.kind == DashDesign.Kind.BAR) {
            card.addView(slider(R.string.de_p_steps, 0f, 40f, p.steps.toFloat(), { v -> if (v.roundToInt() == 0) getString(R.string.de_p_off) else v.roundToInt().toString() }) { v -> p.steps = v.roundToInt() })
            card.addView(slider(R.string.de_p_round, 0f, 1f, p.round, this::pct) { v -> p.round = v })
        }
        if (p.kind != DashDesign.Kind.IMAGE) {
            card.addView(slider(R.string.de_p_glow, 0f, 40f, p.glow, this::offOrPx) { v -> p.glow = if (v < 0.5f) 0f else v })
        }
        if (text) {
            card.addView(slider(R.string.de_p_outline, 0f, 12f, p.stroke, this::offOrPx) { v -> p.stroke = if (v < 0.25f) 0f else v })
            if (p.stroke > 0f) card.addView(colorRow(R.string.de_p_outline_color, { p.strokeColor }) { p.strokeColor = it ?: p.strokeColor })
        }
        if (text || p.kind == DashDesign.Kind.IMAGE || p.kind == DashDesign.Kind.TURN) {
            card.addView(slider(R.string.de_p_opacity, 0.05f, 1f, p.alpha, this::pct) { v -> p.alpha = v })
        }
    }

    private fun move(p: DashDesign.Piece, step: Int) {
        val i = design.pieces.indexOf(p)
        val j = (i + step).coerceIn(0, design.pieces.size - 1)
        if (i < 0 || i == j) return
        edit { design.pieces.removeAt(i); design.pieces.add(j, p) }
    }

    private fun duplicate(p: DashDesign.Piece) {
        if (design.pieces.size >= DashDesign.MAX_PIECES) { toast(getString(R.string.de_too_many, DashDesign.MAX_PIECES)); return }
        val c = p.copy().apply { x += 18f; y += 14f }
        edit { design.pieces.add(design.pieces.indexOf(p) + 1, c) }
        select(c)
    }

    private fun setCentred(p: DashDesign.Piece, w: Float, h: Float) {
        val cx = p.cx; val cy = p.cy
        p.w = max(MIN_SIDE, w); p.h = max(MIN_SIDE, h)
        p.x = cx - p.w / 2f; p.y = cy - p.h / 2f
    }

    private fun kindName(k: DashDesign.Kind) = when (k) {
        DashDesign.Kind.NUMBER -> R.string.de_add_number
        DashDesign.Kind.TEXT -> R.string.de_add_text
        DashDesign.Kind.NEEDLE -> R.string.de_add_needle
        DashDesign.Kind.RING -> R.string.de_add_ring
        DashDesign.Kind.BAR -> R.string.de_add_bar
        DashDesign.Kind.IMAGE -> R.string.de_add_image
        DashDesign.Kind.LAMP -> R.string.de_add_lamp
        DashDesign.Kind.SONG -> R.string.de_add_song
        DashDesign.Kind.TURN -> R.string.de_add_turn
        DashDesign.Kind.TURN_DIST -> R.string.de_add_turn_dist
        DashDesign.Kind.TURN_ROAD -> R.string.de_add_turn_road
    }

    private fun kindIcon(k: DashDesign.Kind) = when (k) {
        DashDesign.Kind.NUMBER -> R.drawable.ic_ln_number
        DashDesign.Kind.TEXT -> R.drawable.ic_ln_text
        DashDesign.Kind.NEEDLE -> R.drawable.ic_ln_gauge
        DashDesign.Kind.RING -> R.drawable.ic_ln_donut
        DashDesign.Kind.BAR -> R.drawable.ic_ln_bar
        DashDesign.Kind.IMAGE -> R.drawable.ic_ln_photo
        DashDesign.Kind.LAMP -> R.drawable.ic_ln_bulb
        DashDesign.Kind.SONG -> R.drawable.ic_ln_music
        DashDesign.Kind.TURN, DashDesign.Kind.TURN_DIST, DashDesign.Kind.TURN_ROAD -> R.drawable.ic_ln_turn
    }

    private fun iconName(icon: String) = getString(when (icon) {
        "battery" -> R.string.de_i_battery
        "bolt" -> R.string.de_i_bolt
        "alert" -> R.string.de_i_alert
        "gauge" -> R.string.de_i_gauge
        "flag" -> R.string.de_i_flag
        else -> R.string.de_i_temp
    })

    /** A lamp's level as the reading shows it ("105 °C", "12.0 V", "9000"). */
    private fun level(r: DashDesign.Reading, v: Float): String =
        String.format(java.util.Locale.ROOT, "%.${r.decimals}f", roundLevel(r, v)) + if (r.unit.isNotEmpty()) " ${r.unit}" else ""

    private fun roundLevel(r: DashDesign.Reading, v: Float): Float = when {
        r.id == "rpm" -> (v / 100f).roundToInt() * 100f
        r.decimals > 0 -> (v * 10f).roundToInt() / 10f
        else -> v.roundToInt().toFloat()
    }

    /** Every piece, top first: tap one to select it (locked ones too), or lock / unlock it. */
    private fun showLayers() {
        commitTyping()
        if (design.pieces.isEmpty()) { select(null); return }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), 0) }
        var dialog: androidx.appcompat.app.AlertDialog? = null
        for (p in design.pieces.asReversed()) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(10), 0, 0, 0)
                if (p === sel) background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), getColor(R.color.brand_gold))
                } else setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { dialog?.dismiss(); select(p) }
            }
            row.addView(ImageView(this).apply {
                setImageResource(kindIcon(p.kind))
                setColorFilter(getColor(R.color.brand_gold))
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            val detail = when (p.kind) {
                DashDesign.Kind.TEXT -> p.text
                DashDesign.Kind.IMAGE, DashDesign.Kind.SONG,
                DashDesign.Kind.TURN, DashDesign.Kind.TURN_DIST, DashDesign.Kind.TURN_ROAD -> ""
                else -> readingName(p.bind)
            }
            row.addView(TextView(this).apply {
                text = getString(kindName(p.kind)) + if (detail.isNotEmpty()) " · $detail" else ""
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(getColor(if (p.locked) R.color.text_secondary else R.color.text_primary))
                setPadding(dp(12), 0, dp(4), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val lock = iconButton(R.drawable.ic_ln_lock_open, getString(R.string.de_lock)) {}
            fun showLock() {
                lock.setImageResource(if (p.locked) R.drawable.ic_ln_lock else R.drawable.ic_ln_lock_open)
                lock.setColorFilter(getColor(if (p.locked) R.color.brand_gold else R.color.text_secondary))
                lock.contentDescription = getString(if (p.locked) R.string.de_unlock else R.string.de_lock)
            }
            showLock()
            lock.setOnClickListener {
                edit { p.locked = !p.locked }
                showLock()
                if (p === sel) refreshProps()
            }
            row.addView(lock)
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }
        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.de_layers_title)
            .setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun readingName(id: String): String = getString(when (id) {
        "bike_speed" -> R.string.de_r_bike_speed
        "rpm" -> R.string.de_r_rpm
        "coolant" -> R.string.de_r_coolant
        "volt" -> R.string.de_r_volt
        "clock" -> R.string.de_r_clock
        "trip_km" -> R.string.de_r_trip_km
        "phone_battery" -> R.string.de_r_phone_battery
        "altitude" -> R.string.de_r_altitude
        else -> R.string.de_r_heading
    })

    private fun fontName(id: String) = id.split('-').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    private fun px(v: Float) = v.roundToInt().toString()
    private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    private fun offOrPx(v: Float) = if (v < 0.25f) getString(R.string.de_p_off) else String.format(java.util.Locale.ROOT, "%.1f", v)

    // ── panel controls ─────────────────────────────────────────────────────────────────────────

    private fun label(res: Int) = TextView(this).apply {
        text = getString(res)
        textSize = 14f
        setTextColor(getColor(R.color.text_primary))
    }

    private fun note(s: String) = TextView(this).apply {
        text = s
        textSize = 12f
        setTextColor(getColor(R.color.text_secondary))
        setPadding(0, dp(8), dp(6), 0)
    }

    private fun lineRow(): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(0, 0, dp(6), 0)
    }

    /** A slider; one undo step per drag. */
    private fun slider(res: Int, lo: Float, hi: Float, value: Float, fmt: (Float) -> String, set: (Float) -> Unit): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
        val value0 = value.coerceIn(lo, hi)
        val shown = TextView(this).apply {
            text = fmt(value0)
            textSize = 13f
            setTextColor(getColor(R.color.brand_gold))
        }
        col.addView(LinearLayout(this).apply {
            setPadding(0, 0, dp(10), 0)
            addView(label(res), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(shown)
        })
        var from: String? = null
        col.addView(SeekBar(this).apply {
            max = 1000
            progress = ((value0 - lo) / (hi - lo) * 1000).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(sb: SeekBar?) { commitTyping(); from = json() }
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val f = lo + (hi - lo) * v / 1000f
                    set(f)
                    shown.text = fmt(f)
                    changed()
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    val b = from ?: return
                    from = null
                    if (json() != b) pushUndo(b)
                }
            })
        })
        return col
    }

    private fun colorRow(res: Int, get: () -> Int?, allowNone: Boolean = false, set: (Int?) -> Unit): View {
        val row = lineRow()
        row.addView(label(res), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val c = get()
        row.addView(TextView(this).apply {
            text = c?.let { DashDesign.hex(it) } ?: getString(R.string.de_p_none)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 0, dp(10), 0)
        })
        row.addView(View(this).apply {
            background = if (c != null) ColorPicker.dot(context, c, dp(1)) else ColorPicker.dot(context, Color.TRANSPARENT, dp(1))
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        row.isClickable = true
        row.setBackgroundResource(android.R.drawable.list_selector_background)
        row.setOnClickListener {
            ColorPicker.show(
                this, getString(res), get() ?: Color.WHITE,
                onNone = if (allowNone) ({ edit { set(null) }; refreshProps() }) else null,
            ) { picked -> edit { set(picked) }; refreshProps() }
        }
        return row
    }

    private fun choice(res: Int, options: List<String>, current: Int, fonts: List<String>? = null, icons: List<Int>? = null, set: (Int) -> Unit): View {
        val row = lineRow()
        row.addView(label(res), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = options.getOrNull(current) ?: ""
            textSize = 14f
            setTextColor(getColor(R.color.brand_gold))
            if (fonts != null) fonts.getOrNull(current)?.let { typeface = DashPackRenderer.font(context, it) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_ln_chevron, 0)
            compoundDrawableTintList = ColorStateList.valueOf(getColor(R.color.text_secondary))
            compoundDrawablePadding = dp(4)
        })
        row.isClickable = true
        row.setBackgroundResource(android.R.drawable.list_selector_background)
        row.setOnClickListener {
            val adapter = object : ArrayAdapter<String>(this, android.R.layout.select_dialog_singlechoice, options) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    super.getView(position, convertView, parent).also { v ->
                        if (fonts != null && v is TextView) v.typeface = DashPackRenderer.font(context, fonts[position])
                        if (icons != null && v is TextView) {
                            v.setCompoundDrawablesRelativeWithIntrinsicBounds(icons[position], 0, 0, 0)
                            v.compoundDrawablePadding = dp(14)
                            v.compoundDrawableTintList = ColorStateList.valueOf(getColor(R.color.brand_gold))
                        }
                    }
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(res)
                .setSingleChoiceItems(adapter, current) { d, i -> d.dismiss(); edit { set(i) }; refreshProps() }
                .show()
        }
        return row
    }

    private fun switch(res: Int, on: Boolean, set: (Boolean) -> Unit): View {
        val row = lineRow()
        row.addView(label(res), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(MaterialSwitch(this).apply {
            isChecked = on
            setOnCheckedChangeListener { _, v -> edit { set(v) } }
        })
        return row
    }

    private fun textBox(p: DashDesign.Piece): View = EditText(this).apply {
        setText(p.text)
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(DashPack.MAX_TEXT))
        hint = getString(R.string.de_p_text)
        setTextColor(getColor(R.color.text_primary))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                if (typingFrom == null) typingFrom = json()
            }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                p.text = s.toString()
                changed()
            }
        })
    }

    private fun outlined(label: String, icon: Int, onClick: () -> Unit) = MaterialButton(
        this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle,
    ).apply {
        text = label
        isAllCaps = false
        setIconResource(icon)
        iconSize = dp(18)
        iconTint = ColorStateList.valueOf(getColor(R.color.brand_gold))
        setTextColor(getColor(R.color.text_primary))
        strokeColor = ColorStateList.valueOf(getColor(R.color.outline))
        cornerRadius = dp(22)
        setOnClickListener { onClick() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun dp(v: Float) = v * resources.displayMetrics.density

    companion object {
        private const val EXTRA_ID = "design_id"
        private const val EXTRA_TEMPLATE = "template"
        private const val STATE_DESIGN = "design"
        private const val STATE_SAVED = "saved"
        private const val STATE_NEW = "new"
        private const val STATE_SEL = "sel"
        private const val MAX_UNDO = 60
        private const val MIN_SIDE = 8f
        private const val MAX_SIDE = 1600f
        private const val ROT_GAP = 30f
        // the same scale ends as My dashboard uses for packs on the bike
        private const val SPEED_MAX = 200
        private const val RPM_MAX = 12_000
        private const val NONE = 0
        private const val MOVE = 1
        private const val RESIZE = 2
        private const val ROTATE = 3
        private const val PINCH = 4

        /** [id] null = a new design, started from [template] ([DashDesign.TEMPLATES]). */
        fun start(ctx: Context, id: String?, template: String? = null) {
            ctx.startActivity(Intent(ctx, DashEditorActivity::class.java).apply {
                if (id != null) putExtra(EXTRA_ID, id)
                if (template != null) putExtra(EXTRA_TEMPLATE, template)
            })
        }
    }
}
