// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of MotoDash, a fork of RideScreen AA / OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView

/**
 * MotoDash: the settings screen (RideScreen AA's activity_setup, eleven cards on one long page that
 * opened with Android Auto steps) becomes an index: the bike-screen choice on top, then grouped
 * rows; a row shows just its card, and Back (or "‹ All settings") returns to the index. The cards
 * and SetupActivity's wiring are untouched. If the layout ever has a different number of cards,
 * [attach] leaves the long page as it was.
 */
class SettingsIndex(private val a: AppCompatActivity) {
    private class Section(@IdRes val row: Int, @DrawableRes val icon: Int, @StringRes val title: Int, @StringRes val sub: Int)

    /** In the order of the cards in activity_setup.xml. */
    private val sections = listOf(
        Section(R.id.si_perms, R.drawable.ic_ln_shield, R.string.si_perms, R.string.si_perms_ok),
        Section(R.id.si_screen, R.drawable.ic_ln_screen, R.string.si_screen, R.string.si_screen_sub),
        Section(R.id.si_battery, R.drawable.ic_ln_battery, R.string.si_battery, R.string.si_battery_sub),
        Section(R.id.si_profile, R.drawable.ic_ln_motorbike, R.string.si_profile, R.string.si_profile_sub),
        Section(R.id.si_handlebar, R.drawable.ic_ln_remote, R.string.si_handlebar, R.string.si_handlebar_sub),
        Section(R.id.si_bt, R.drawable.ic_ln_bluetooth, R.string.si_bt, R.string.si_bt_sub),
        Section(R.id.si_startup, R.drawable.ic_ln_refresh, R.string.si_startup, R.string.si_startup_sub),
        Section(R.id.si_clock, R.drawable.ic_ln_clock, R.string.si_clock, R.string.si_clock_sub),
        Section(R.id.si_extras, R.drawable.ic_ln_sparkles, R.string.si_extras, R.string.si_extras_sub),
        Section(R.id.si_wifi, R.drawable.ic_ln_wifi, R.string.si_wifi, R.string.si_wifi_sub),
        Section(R.id.si_bikes, R.drawable.ic_ln_list, R.string.si_bikes, R.string.si_bikes_sub),
    )

    private lateinit var root: ScrollView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var back: TextView
    private lateinit var index: View
    private var done: View? = null
    private var footer: View? = null
    private var permsSub: TextView? = null
    private val cards = ArrayList<View>()

    private val backCb = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { showIndex() }
    }

    /** @return false when the layout isn't the one this index was made for (nothing changed then). */
    fun attach(): Boolean {
        root = a.findViewById(R.id.setup_root) ?: return false
        val body = root.getChildAt(0) as? LinearLayout ?: return false
        for (i in 0 until body.childCount) body.getChildAt(i).let { if (it is MaterialCardView) cards += it }
        val t = body.getChildAt(0) as? TextView
        val st = body.getChildAt(1) as? TextView
        if (cards.size != sections.size || t == null || st == null) { cards.clear(); return false }
        title = t
        subtitle = st
        done = a.findViewById(R.id.setup_done_btn)
        footer = body.getChildAt(body.childCount - 1).takeIf { it is TextView }
        val dp = a.resources.displayMetrics.density

        back = TextView(a).apply {
            setText(R.string.si_back)
            setTextColor(ContextCompat.getColor(a, R.color.brand_gold))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, (12 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { showIndex() }
        }
        body.addView(back, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        index = LayoutInflater.from(a).inflate(R.layout.settings_index, body, false)
        body.addView(index, 3) // back, title, subtitle, index, cards…

        sections.forEachIndexed { i, s ->
            val box = index.findViewById<LinearLayout>(s.row)
            val p = TabViews.row(box, s.icon, a.getString(s.title), a.getString(s.sub))
            if (s.row == R.id.si_perms) permsSub = p.sub
            box.setOnClickListener { show(i) }
        }
        index.findViewById<View>(R.id.si_mode_row).setOnClickListener {
            val ph = ConnectionState.phase
            if (ph.busy || ph == Phase.STREAMING || ph == Phase.MIRRORING) {
                Toast.makeText(a, R.string.cm_busy, Toast.LENGTH_SHORT).show()
            } else {
                ConnectMode.choose(a) { refresh() }
            }
        }
        a.onBackPressedDispatcher.addCallback(a, backCb)
        showIndex()
        refresh()
        return true
    }

    /** Bike-screen choice and the permissions line; call from onResume. */
    fun refresh() {
        if (!::index.isInitialized) return
        val m = ConnectMode.get(a)
        index.findViewById<TextView>(R.id.si_mode_value).setText(m.title)
        index.findViewById<ImageView>(R.id.si_mode_icon).setImageResource(m.icon)
        val ok = SetupHelper.permissionsGranted(a)
        permsSub?.let {
            TabViews.setSub(it, a.getString(if (ok) R.string.si_perms_ok else R.string.si_perms_missing))
            it.setTextColor(ContextCompat.getColor(a, if (ok) R.color.text_secondary else R.color.status_error))
        }
    }

    private fun show(i: Int) {
        index.visibility = View.GONE
        cards.forEachIndexed { j, c -> c.visibility = if (j == i) View.VISIBLE else View.GONE }
        title.setText(sections[i].title)
        subtitle.visibility = View.GONE
        back.visibility = View.VISIBLE
        done?.visibility = View.GONE
        footer?.visibility = View.GONE
        backCb.isEnabled = true
        root.post { root.scrollTo(0, 0) }
    }

    private fun showIndex() {
        index.visibility = View.VISIBLE
        cards.forEach { it.visibility = View.GONE }
        title.setText(R.string.si_title)
        subtitle.setText(R.string.si_sub)
        subtitle.visibility = View.VISIBLE
        back.visibility = View.GONE
        done?.visibility = View.VISIBLE
        footer?.visibility = View.VISIBLE
        backCb.isEnabled = false
        refresh()
        root.post { root.scrollTo(0, 0) }
    }
}
