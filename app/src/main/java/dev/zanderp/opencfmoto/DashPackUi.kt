// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
// MotoDash: ported from RideScreen AA's dash-pack branch (prerelease/dashpack-window, 295c3b96), PLAN 8.1.
// Trimmed: the style-sheet section, share and editor parts upstream has are left out (MyDashActivity lists the packs).
package dev.zanderp.opencfmoto

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** UI bits for imported designs ([DashPack]), shared by the dash settings and the import screen. */
object DashPackUi {

    /** Selects a freshly imported pack, unless it is outside its dates today. */
    fun useIfAvailable(ctx: Context, inst: DashPackStore.Installed) {
        if (availableToday(inst)) MyDashPrefs.setPack(ctx, inst.pack.id)
    }

    fun availableToday(inst: DashPackStore.Installed): Boolean {
        val cal = Calendar.getInstance()
        return inst.pack.availableOn(cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    fun name(ctx: Context, inst: DashPackStore.Installed): String {
        val lang = ctx.resources.configuration.locales[0].language
        // MotoDash: the ready-made catalogue has Thai names the designs themselves don't carry.
        return inst.pack.names[lang] ?: DashPackCatalog.localName(ctx, inst.pack.id, lang) ?: inst.pack.displayName(lang)
    }

    /** "1 dic – 6 ene" in the rider's language. */
    fun windowText(w: DashPack.Window): String {
        val loc = Locale.getDefault()
        val fmt = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, "dMMM"), loc)
        fun day(m: Int, d: Int) = fmt.format(Calendar.getInstance().apply { set(2024, m - 1, d) }.time)
        return "${day(w.fromMonth, w.fromDay)} – ${day(w.untilMonth, w.untilDay)}"
    }

    fun resultText(ctx: Context, r: DashPackStore.Result): String = when (r) {
        is DashPackStore.Result.Ok -> {
            val n = name(ctx, r.installed)
            val base = ctx.getString(if (r.replaced) R.string.dash_pack_updated else R.string.dash_pack_imported, n)
            val w = r.installed.pack.window
            if (w != null && !availableToday(r.installed)) base + "\n" + ctx.getString(R.string.dash_pack_unavailable, windowText(w)) else base
        }
        is DashPackStore.Result.Failed -> ctx.getString(R.string.dash_pack_failed, r.reason)
    }
}
