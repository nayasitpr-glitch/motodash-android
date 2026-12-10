// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of MotoDash, a fork of RideScreen AA / OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * MotoDash: fills the empty LinearLayouts that the tabs and the settings index declare with style
 * TabRow (icon, title, detail line, chevron) or HomeGridTile (gold icon, title, detail line).
 * Shared by MainActivity and SettingsIndex so every list in the app looks the same.
 */
object TabViews {
    class Parts(val title: TextView, val sub: TextView)

    fun row(box: LinearLayout, icon: Int, title: String, sub: String = ""): Parts {
        val ctx = box.context
        box.removeAllViews()
        val dp = ctx.resources.displayMetrics.density
        val dim = ContextCompat.getColor(ctx, R.color.text_secondary)
        box.addView(ImageView(ctx).apply {
            setImageResource(icon)
            setColorFilter(dim)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt()).apply { marginEnd = (16 * dp).toInt() })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val t = TextView(ctx).apply {
            text = title
            textSize = 15f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            maxLines = 2
        }
        col.addView(t)
        val st = TextView(ctx).apply {
            textSize = 12.5f
            setTextColor(dim)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(st)
        setSub(st, sub)
        box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_ln_chevron)
            setColorFilter(dim)
            alpha = 0.55f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply { marginStart = (8 * dp).toInt() })
        return Parts(t, st)
    }

    fun tile(box: LinearLayout, icon: Int, title: String): Parts {
        val ctx = box.context
        box.removeAllViews()
        val dp = ctx.resources.displayMetrics.density
        box.addView(ImageView(ctx).apply {
            setImageResource(icon)
            setColorFilter(ContextCompat.getColor(ctx, R.color.brand_gold))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()))
        val t = TextView(ctx).apply {
            text = title
            textSize = 15f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            maxLines = 2
        }
        box.addView(t, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = (10 * dp).toInt() })
        val st = TextView(ctx).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        box.addView(st)
        return Parts(t, st)
    }

    fun setSub(sub: TextView, text: String?) {
        sub.text = text.orEmpty()
        sub.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }
}
