// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
// MotoDash: What's new / telemetry notice no longer pop up on launch (see below).
package dev.zanderp.opencfmoto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** ❓ Help pill on the main screen: install guide, share logs, what's new, report a problem. */
object HelpMenu {
    // MotoDash: our own install guide on GitHub Pages (PLAN step 6), not ridescreen.app.
    const val GUIDE_URL = "https://nayasitpr-glitch.github.io/motodash-android/"

    fun show(activity: Activity, shareLogs: () -> Unit, reportProblem: () -> Unit, extras: List<Pair<String, () -> Unit>> = emptyList()) {
        val items = listOf(
            activity.getString(R.string.help_guide) to { openGuide(activity) },
            activity.getString(R.string.help_interfaces) to { showInterfacesTip(activity) },
            activity.getString(R.string.help_share_logs) to shareLogs,
            activity.getString(R.string.help_whats_new) to { WhatsNew.show(activity) },
            activity.getString(R.string.help_report) to reportProblem,
        ) + extras
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.help_title)
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    fun openGuide(ctx: Context) = openUrl(ctx, GUIDE_URL)

    /** v2.3 · Riders found the link survives switching the dash to screen 1/2 (19 Oct). */
    fun showInterfacesTip(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.help_interfaces_title)
            .setMessage(R.string.help_interfaces_body)
            .setPositiveButton(R.string.whats_new_ok, null)
            .show()
    }

    fun openUrl(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(ctx, R.string.open_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * "What's new" sheet, shown once after updating to a version with new [RELEASE] notes. A fresh
 * install doesn't get it (everything is new); it's always reachable from Help.
 */
object WhatsNew {
    /** Bump together with whats_new_body / whats_new_title for the next feature release. */
    private const val RELEASE = "2.3"
    private const val PREFS = "whats_new"
    private const val KEY_SEEN = "seen"

    /**
     * MotoDash: these are RideScreen AA's release notes (v2.3), not ours (ours are on GitHub
     * Releases), so the sheet no longer pops up on launch; it is still under Help. Returns false.
     */
    @Suppress("UNUSED_PARAMETER")
    fun maybeShow(activity: Activity): Boolean = false

    fun show(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.whats_new_title)
            .setMessage(R.string.whats_new_body)
            .setPositiveButton(R.string.whats_new_ok, null)
            .show()
    }
}

/**
 * v2.3 · One-time notice about the anonymous reports, with a one-tap way to turn them off (the
 * same switch as Setup → Privacy). Shown once, on a launch where nothing else popped up.
 */
object TelemetryNotice {
    private const val PREFS = "whats_new"
    private const val KEY = "telemetry_notice_seen"

    fun maybeShow(activity: Activity) {
        // MotoDash: builds without a telemetry server send no reports, so there is nothing to announce.
        if (!AnonymousTelemetry.enabledInBuild) return
        val p = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false) || activity.isFinishing || activity.isDestroyed) return
        p.edit().putBoolean(KEY, true).apply()
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.telemetry_notice_title)
            .setMessage(R.string.telemetry_notice_body)
            .setPositiveButton(R.string.telemetry_notice_ok, null)
            .setNegativeButton(R.string.telemetry_notice_off) { _, _ ->
                AppSettings.setAnonymousTelemetry(activity, false)
                android.widget.Toast.makeText(activity, R.string.telemetry_notice_off_done, android.widget.Toast.LENGTH_LONG).show()
            }
            .show()
    }
}
