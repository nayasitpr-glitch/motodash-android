// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash: the dash editor's colour picker. Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Any colour: a saturation / brightness square, a hue bar and an opacity bar, the #AARRGGBB code to type,
 * ready-made colours and the last ones used.
 */
object ColorPicker {
    private const val PREFS = "dash_editor"
    private const val RECENT = "recent_colors"
    private const val MAX_RECENT = 8

    private val PRESETS = longArrayOf(
        0xFFFFFFFF, 0xFFE9EEEB, 0xFF8F9A95, 0xFF000000, 0xFFD9B25C, 0xFFFFC53D, 0xFFFF8A3D, 0xFFE24B4A,
        0xFFFF4D8D, 0xFFB16CFF, 0xFF6C8CFF, 0xFF3DB8FF, 0xFF2EE6D6, 0xFF5DCAA5, 0xFF7BE36B, 0xFFC6FF3D,
    ).map { it.toInt() }

    /** [onNone] adds a "None" button (e.g. no gradient). */
    fun show(ctx: Context, title: String, initial: Int, onNone: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        val dp = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).roundToInt()
        var color = initial
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(8), px(20), 0) }
        val hsv = HsvView(ctx, initial)
        col.addView(hsv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val swatch = View(ctx)
        val hex = EditText(ctx).apply {
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(9))
            textSize = 16f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(ctx.getColor(R.color.text_primary))
        }
        var typing = false
        fun show(c: Int, fromHex: Boolean = false) {
            color = c
            swatch.background = dot(ctx, c, px(1))
            if (!fromHex) { typing = true; hex.setText(DashDesign.hex(c)); typing = false }
        }
        hsv.onChange = { show(it) }
        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (typing) return
                val t = s.toString().trim().let { if (it.startsWith("#")) it else "#$it" }
                val c = try { DashPack.color(t) } catch (_: Exception) { null }
                hex.error = if (c == null && t.length >= 7) ctx.getString(R.string.de_c_bad_hex) else null
                if (c != null) { hsv.set(c); show(c, fromHex = true) }
            }
        })
        col.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(12), 0, px(4))
            addView(swatch, LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(12) })
            addView(hex, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })

        fun swatches(colors: List<Int>) = LinearLayout(ctx).apply {
            setPadding(0, px(6), 0, 0)
            for (c in colors) addView(View(ctx).apply {
                background = dot(ctx, c, px(1))
                contentDescription = DashDesign.hex(c)
                setOnClickListener { hsv.set(c); show(c) }
            }, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(6) })
            for (i in colors.size until 8) addView(View(ctx), LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(6) })
        }
        PRESETS.chunked(8).forEach { col.addView(swatches(it)) }
        val recent = recent(ctx)
        if (recent.isNotEmpty()) {
            col.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.de_c_recent)
                textSize = 12f
                setTextColor(ctx.getColor(R.color.text_secondary))
                setPadding(0, px(10), 0, 0)
            })
            col.addView(swatches(recent))
        }
        show(initial)

        val b = MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(android.widget.ScrollView(ctx).apply { addView(col) })
            .setPositiveButton(android.R.string.ok) { _, _ -> remember(ctx, color); onPick(color) }
            .setNegativeButton(android.R.string.cancel, null)
        if (onNone != null) b.setNeutralButton(R.string.de_p_none) { _, _ -> onNone() }
        b.show()
    }

    /** A round colour sample (a checkerboard shows through see-through colours). */
    fun dot(ctx: Context, c: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(stroke, ctx.getColor(R.color.outline))
    }

    private fun recent(ctx: Context): List<Int> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(RECENT, "").orEmpty()
            .split(',').mapNotNull { it.toLongOrNull(16)?.toInt() }.take(MAX_RECENT)

    private fun remember(ctx: Context, c: Int) {
        val list = (listOf(c) + recent(ctx).filter { it != c }).take(MAX_RECENT)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(RECENT, list.joinToString(",") { Integer.toHexString(it) }).apply()
    }

    /** Saturation / brightness square, hue bar, opacity bar. */
    @SuppressLint("ViewConstructor")
    private class HsvView(ctx: Context, initial: Int) : View(ctx) {
        var onChange: ((Int) -> Unit)? = null
        private val hsv = FloatArray(3)
        private var alpha = 1f
        private val d = ctx.resources.displayMetrics.density
        private val barH = 26 * d
        private val gap = 14 * d
        private val sq = RectF(); private val hueR = RectF(); private val alphaR = RectF()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Color.WHITE }
        private val ringDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4.5f * d; color = 0x66000000 }
        private var drag = 0
        private val checker: BitmapShader = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).run {
            setPixel(0, 0, 0xFF8A8A8A.toInt()); setPixel(1, 1, 0xFF8A8A8A.toInt())
            setPixel(1, 0, 0xFFD0D0D0.toInt()); setPixel(0, 1, 0xFFD0D0D0.toInt())
            BitmapShader(Bitmap.createScaledBitmap(this, (16 * d).roundToInt(), (16 * d).roundToInt(), false), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }

        init { set(initial) }

        fun set(c: Int) {
            Color.colorToHSV(c, hsv)
            alpha = Color.alpha(c) / 255f
            invalidate()
        }

        private fun color() = Color.HSVToColor((alpha * 255).roundToInt(), hsv)

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            setMeasuredDimension(width, (width * 0.55f + 2 * (gap + barH) + 6 * d).roundToInt())
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val m = 3 * d
            sq.set(m, m, w - m, w * 0.55f)
            hueR.set(m, sq.bottom + gap, w - m, sq.bottom + gap + barH)
            alphaR.set(m, hueR.bottom + gap, w - m, hueR.bottom + gap + barH)
        }

        override fun onDraw(c: Canvas) {
            val r = 10 * d
            // square: the hue, whitened to the left and darkened downwards
            val pure = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
            p.shader = ComposeShader(
                LinearGradient(sq.left, 0f, sq.right, 0f, Color.WHITE, pure, Shader.TileMode.CLAMP),
                LinearGradient(0f, sq.top, 0f, sq.bottom, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP),
                PorterDuff.Mode.MULTIPLY,
            )
            c.drawRoundRect(sq, r, r, p)
            // hue bar
            p.shader = LinearGradient(hueR.left, 0f, hueR.right, 0f,
                intArrayOf(0xFFFF0000.toInt(), 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(), 0xFF00FFFF.toInt(), 0xFF0000FF.toInt(), 0xFFFF00FF.toInt(), 0xFFFF0000.toInt()),
                null, Shader.TileMode.CLAMP)
            c.drawRoundRect(hueR, barH / 2, barH / 2, p)
            // opacity bar over a checkerboard
            p.shader = checker
            c.drawRoundRect(alphaR, barH / 2, barH / 2, p)
            val solid = Color.HSVToColor(hsv)
            p.shader = LinearGradient(alphaR.left, 0f, alphaR.right, 0f, solid and 0x00FFFFFF, solid, Shader.TileMode.CLAMP)
            c.drawRoundRect(alphaR, barH / 2, barH / 2, p)
            p.shader = null
            // markers
            marker(c, sq.left + hsv[1] * sq.width(), sq.top + (1 - hsv[2]) * sq.height(), 9 * d)
            marker(c, hueR.left + hsv[0] / 360f * hueR.width(), hueR.centerY(), barH / 2 - 1 * d)
            marker(c, alphaR.left + alpha * alphaR.width(), alphaR.centerY(), barH / 2 - 1 * d)
        }

        private fun marker(c: Canvas, x: Float, y: Float, r: Float) {
            c.drawCircle(x, y, r, ringDark)
            c.drawCircle(x, y, r, ring)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                drag = when {
                    e.y <= sq.bottom + gap / 2 -> 1
                    e.y <= hueR.bottom + gap / 2 -> 2
                    else -> 3
                }
            }
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                fun frac(v: Float, a: Float, b: Float) = ((v - a) / (b - a)).coerceIn(0f, 1f)
                when (drag) {
                    1 -> { hsv[1] = frac(e.x, sq.left, sq.right); hsv[2] = 1f - frac(e.y, sq.top, sq.bottom) }
                    2 -> hsv[0] = min(359.9f, max(0f, frac(e.x, hueR.left, hueR.right) * 360f))
                    3 -> alpha = frac(e.x, alphaR.left, alphaR.right)
                }
                invalidate()
                onChange?.invoke(color())
            }
            return true
        }
    }
}
