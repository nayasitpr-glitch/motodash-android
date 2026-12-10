// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (clearer Home and first-run setup). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * What the bike's screen shows after Connect: chosen in the first-run setup and on Home's
 * "Bike screen" row. Stored on top of the existing switches, so every connect path keeps working:
 * [MyDashPrefs.dashOnConnect] (true = My dashboard, false = Android Auto) plus a "mirror" flag that
 * makes Connect run the screen-mirror path instead.
 */
object ConnectMode {
    enum class Mode(@StringRes val title: Int, @StringRes val sub: Int, @DrawableRes val icon: Int) {
        MY_DASH(R.string.cm_mydash, R.string.cm_mydash_sub, R.drawable.ic_ln_gauge),
        ANDROID_AUTO(R.string.cm_aa, R.string.cm_aa_sub, R.drawable.ic_ln_map),
        MIRROR(R.string.cm_mirror, R.string.cm_mirror_sub, R.drawable.ic_ln_cast),
    }

    private const val PREFS = "motodash_connect"
    private const val KEY_MIRROR = "mirror"

    fun get(ctx: Context): Mode = when {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MIRROR, false) -> Mode.MIRROR
        MyDashPrefs.dashOnConnect(ctx) -> Mode.MY_DASH
        else -> Mode.ANDROID_AUTO
    }

    fun set(ctx: Context, mode: Mode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_MIRROR, mode == Mode.MIRROR).apply()
        MyDashPrefs.setDashOnConnect(ctx, mode == Mode.MY_DASH)
    }

    /** Android Auto (and Play services) only matter when Connect starts Android Auto. */
    fun needsAndroidAuto(ctx: Context): Boolean = get(ctx) == Mode.ANDROID_AUTO

    /** One choice as a card: icon, title (+ "Recommended" on My dashboard), one line of what it needs. */
    fun card(ctx: Context, mode: Mode, selected: Boolean, onClick: () -> Unit): View {
        val dp = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val gold = ContextCompat.getColor(ctx, R.color.brand_gold)
        val dim = ContextCompat.getColor(ctx, R.color.text_secondary)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(14), px(12), px(14), px(12))
            background = GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(if (selected) (gold and 0x00FFFFFF) or 0x1F000000 else ContextCompat.getColor(ctx, R.color.surface))
                setStroke(if (selected) px(2) else px(1), if (selected) gold else ContextCompat.getColor(ctx, R.color.outline))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(ImageView(ctx).apply {
                setImageResource(mode.icon)
                setColorFilter(if (selected) gold else dim)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(14); topMargin = px(2) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(ctx).apply {
                    setText(mode.title)
                    textSize = 16f
                    setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                })
                if (mode == Mode.MY_DASH) addView(TextView(ctx).apply {
                    setText(R.string.cm_recommended)
                    textSize = 12f
                    setTextColor(gold)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = px(8)
                })
            })
            col.addView(TextView(ctx).apply {
                setText(mode.sub)
                textSize = 13f
                setTextColor(dim)
            })
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            contentDescription = ctx.getString(mode.title) + ". " + ctx.getString(mode.sub)
        }
    }

    /** Home's "Bike screen" row: the three cards in a dialog; [onPicked] runs after a change. */
    fun choose(ctx: Context, onPicked: (Mode) -> Unit) {
        val dp = ctx.resources.displayMetrics.density
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.cm_pick_title)
            .setView(list)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        val current = get(ctx)
        for (m in Mode.values()) {
            list.addView(card(ctx, m, m == current) {
                dialog.dismiss()
                if (m != current) {
                    set(ctx, m)
                    LogBus.log("→ Bike screen: ${m.name}")
                    onPicked(m)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (10 * dp).toInt()
            })
        }
        dialog.show()
    }
}
