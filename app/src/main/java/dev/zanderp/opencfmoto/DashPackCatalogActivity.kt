// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (ready-made dash designs). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Ready-made designs: a preview of each, downloaded only when picked ([DashPackCatalog]). */
class DashPackCatalogActivity : AppCompatActivity() {

    private class Card(val entry: DashPackCatalog.Entry, val status: TextView, val action: Button)

    private val cards = ArrayList<Card>()
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var busyId: String? = null
    private var busyPct = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            text = getString(R.string.dpc_title)
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
        })
        col.addView(TextView(this).apply {
            text = getString(R.string.dpc_intro)
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(4), 0, dp(4))
        })

        val catalog = try { DashPackCatalog.load(this) } catch (e: Exception) {
            LogBus.log("[DASHPACK] catalogue unreadable: $e")
            null
        }
        val lang = resources.configuration.locales[0].language
        for (e in catalog?.packs.orEmpty()) col.addView(card(e, lang), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(14) })
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        cards.forEach { render(it) }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun card(e: DashPackCatalog.Entry, lang: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(getColor(R.color.surface))
                setStroke(dp(1), getColor(R.color.outline))
            }
        }
        val img = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
                }
            }
            clipToOutline = true
            try { assets.open(e.preview).use { setImageBitmap(BitmapFactory.decodeStream(it)) } } catch (_: Exception) {}
        }
        box.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(TextView(this).apply {
            text = e.name(lang)
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            setPadding(0, dp(10), 0, 0)
        })
        val status = TextView(this).apply {
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
        }
        box.addView(status)
        val action = Button(this).apply {
            isAllCaps = false
            textSize = 16f
            minHeight = dp(48)
            minimumHeight = dp(48)
        }
        box.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        val c = Card(e, status, action)
        action.setOnClickListener { onAction(c) }
        cards += c
        render(c)
        return box
    }

    private fun render(c: Card) {
        val e = c.entry
        val inst = DashPackStore.get(this, e.id)
        val season = e.window?.let { getString(R.string.dpc_season, DashPackUi.windowText(it)) }
        val outOfSeason = inst != null && !DashPackUi.availableToday(inst)
        val inUse = inst != null && MyDashPrefs.style(this) == MyDashPrefs.STYLE_PACK && MyDashPrefs.packId(this) == e.id
        val size = DashPackCatalog.sizeText(e.size)
        c.status.text = listOfNotNull(if (inst != null) getString(R.string.dpc_installed) else size, season).joinToString(" · ")
        val (label, primary, enabled) = when {
            busyId == e.id -> Triple(getString(R.string.dpc_downloading, busyPct), false, false)
            inst == null -> Triple(getString(R.string.dpc_download, size), true, true)
            inst.pack.version < e.version -> Triple(getString(R.string.dpc_update, size), true, true)
            inUse -> Triple(getString(R.string.dpc_in_use), false, false)
            outOfSeason -> Triple(season ?: "", false, false)
            else -> Triple(getString(R.string.dpc_use), true, true)
        }
        c.action.text = label
        c.action.isEnabled = enabled
        c.action.setTextColor(getColor(if (primary) R.color.on_brand else R.color.text_primary))
        c.action.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(getColor(if (primary) R.color.brand_gold else R.color.surface))
            if (!primary) setStroke(dp(1), getColor(R.color.outline))
        }
    }

    private fun onAction(c: Card) {
        val e = c.entry
        val inst = DashPackStore.get(this, e.id)
        if (inst != null && inst.pack.version >= e.version) {
            DashPackUi.useIfAvailable(this, inst)
            Toast.makeText(this, getString(R.string.dpc_now_using, DashPackUi.name(this, inst)), Toast.LENGTH_SHORT).show()
            cards.forEach { render(it) }
            return
        }
        if (busyId != null) { Toast.makeText(this, R.string.dpc_busy, Toast.LENGTH_SHORT).show(); return }
        busyId = e.id; busyPct = 0
        render(c)
        val app = applicationContext
        io.execute {
            val outcome: Any = try {
                DashPackCatalog.install(app, e) { pct -> runOnUiThread { if (busyId == e.id) { busyPct = pct; render(c) } } }
            } catch (x: DashPackCatalog.Failed) { x } catch (x: Exception) { DashPackCatalog.Failed(DashPackCatalog.Kind.NETWORK) }
            runOnUiThread {
                busyId = null
                when (outcome) {
                    is DashPackStore.Result.Ok -> {
                        DashPackUi.useIfAvailable(this, outcome.installed)
                        val msg = if (DashPackUi.availableToday(outcome.installed)) getString(R.string.dpc_now_using, DashPackUi.name(this, outcome.installed))
                        else DashPackUi.resultText(this, outcome)
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                    is DashPackStore.Result.Failed -> Toast.makeText(this, DashPackUi.resultText(this, outcome), Toast.LENGTH_LONG).show()
                    is DashPackCatalog.Failed -> Toast.makeText(
                        this,
                        if (outcome.kind == DashPackCatalog.Kind.MISMATCH) R.string.dpc_failed_check else R.string.dpc_failed_net,
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (!isFinishing && !isDestroyed) cards.forEach { render(it) }
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, DashPackCatalogActivity::class.java))
        }
    }
}
