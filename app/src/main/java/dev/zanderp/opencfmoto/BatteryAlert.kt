// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10, bike battery alert). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * Low bike battery → a notification. Readings come from the keyless box (Home card refresh and
 * [BatteryCheckJob] every 12 h while parked) and from the OBD adapter while riding ([ObdLink]).
 * The lines are the Home battery card's (upstream, tuned on a real bike); OBD readings must stay
 * low for [OBD_SUSTAIN_MS] so the starter's dip doesn't count.
 */
object BatteryAlert {
    enum class Level { OK, LOW, VERY_LOW }
    enum class Source { PKE, OBD }

    const val LOW_PARKED = 11.5f
    const val VERY_LOW_PARKED = 11.2f
    const val LOW_RUNNING = 12.1f
    const val VERY_LOW_RUNNING = 11.8f
    /** A charging voltage: the engine is running whatever else we know. */
    const val CHARGING_V = 13.2f
    const val OBD_SUSTAIN_MS = 30_000L
    const val REPEAT_MS = 12 * 3_600_000L

    private const val PREFS = "battery_alert"
    private const val CHANNEL = "bike_battery"
    private const val NOTIF_ID = 7702

    fun level(volts: Float, running: Boolean): Level = when {
        volts < (if (running) VERY_LOW_RUNNING else VERY_LOW_PARKED) -> Level.VERY_LOW
        volts < (if (running) LOW_RUNNING else LOW_PARKED) -> Level.LOW
        else -> Level.OK
    }

    /** Unknown engine state: running only if the voltage says it's charging. */
    fun running(volts: Float, known: Boolean?): Boolean = known ?: (volts >= CHARGING_V)

    /** Notify when it gets worse than what we last told, or again after [REPEAT_MS]. */
    fun shouldNotify(level: Level, lastTold: Level, lastToldMs: Long, nowMs: Long): Boolean =
        level != Level.OK && (level.ordinal > lastTold.ordinal || nowMs - lastToldMs >= REPEAT_MS)

    /** A level that has held for [OBD_SUSTAIN_MS] (the mildest one seen in that time), else null. */
    class Sustain(private val holdMs: Long = OBD_SUSTAIN_MS) {
        private var sinceMs = -1L
        private var mildest = Level.VERY_LOW

        fun feed(level: Level, nowMs: Long): Level? {
            if (level == Level.OK) { sinceMs = -1L; return Level.OK }
            if (sinceMs < 0) { sinceMs = nowMs; mildest = level }
            else if (level.ordinal < mildest.ordinal) mildest = level
            return if (nowMs - sinceMs >= holdMs) mildest else null
        }
    }

    private val obd = Sustain()

    /** Every ATRV answer from [ObdLink] (worker thread). */
    fun onObd(ctx: Context, volts: Float, rpm: Int?) {
        val running = running(volts, rpm?.let { it > 300 })
        val held = synchronized(obd) { obd.feed(level(volts, running), System.currentTimeMillis()) } ?: return
        decide(ctx, held, volts, running, Source.OBD)
    }

    /** A keyless-box reading; [running] from the Home card's engine detection when it knows. */
    fun onPke(ctx: Context, volts: Float, running: Boolean?) {
        val r = running(volts, running)
        decide(ctx, level(volts, r), volts, r, Source.PKE)
    }

    @Synchronized
    private fun decide(ctx: Context, level: Level, volts: Float, running: Boolean, source: Source) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val told = Level.entries.getOrElse(p.getInt("told", 0)) { Level.OK }
        if (level == Level.OK) {
            if (told != Level.OK) {
                p.edit().putInt("told", 0).apply()
                LogBus.log("[BATT] back to OK at ${"%.1f".format(Locale.US, volts)} V ($source)")
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!shouldNotify(level, told, p.getLong("at", 0L), now)) return
        p.edit().putInt("told", level.ordinal).putLong("at", now).apply()
        LogBus.log("[BATT] $level ${"%.1f".format(Locale.US, volts)} V, ${if (running) "running" else "parked"} ($source) → notify")
        notify(ctx, level, volts, running, source)
    }

    private fun notify(ctx: Context, level: Level, volts: Float, running: Boolean, source: Source) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.batt_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            ctx, NOTIF_ID,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val v = String.format(Locale.getDefault(), "%.1f", volts)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(ctx.getString(if (level == Level.VERY_LOW) R.string.batt_title_very_low else R.string.batt_title_low, v))
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                ctx.getString(if (running) R.string.batt_text_running else R.string.batt_text_parked),
            ))
            .setContentText(ctx.getString(if (running) R.string.batt_text_running else R.string.batt_text_parked))
            .setSubText(ctx.getString(if (source == Source.OBD) R.string.batt_source_obd else R.string.batt_source_pke))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (_: SecurityException) {}
    }
}
