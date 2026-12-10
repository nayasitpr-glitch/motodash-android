// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10, bike battery alert). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/**
 * Every ~12 h, read the bike battery from the keyless box (read only, same as the Home card) and
 * let [BatteryAlert] warn if it's low. Only while a PKE code is saved; it needs the phone within
 * Bluetooth range of the bike, so a miss is normal and just waits for the next run.
 */
class BatteryCheckJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        if (PkeBattery.code(app).length < 8) { ensure(app); return false }
        // Riding / connecting: the Home card and OBD cover it, and the radio is busy.
        if (ConnectionState.phase.busy) return false
        Thread({
            val res = try { PkeBattery.read(app) } catch (e: Exception) { LogBus.log("[BATT] check failed: $e"); null }
            val v = res?.reading?.volts
            LogBus.log("[BATT] 12 h check: ${v?.let { "%.1f V".format(it) } ?: (res?.failure ?: "no answer")}")
            if (v != null) BatteryAlert.onPke(app, v, null)
            jobFinished(params, false)
        }, "battery-check").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val JOB_ID = 7701
        private const val PERIOD_MS = 12 * 3_600_000L

        /** Schedule while a PKE code is set, cancel otherwise; a no-op when already as it should be. */
        fun ensure(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            val want = PkeBattery.code(ctx).length >= 8
            val have = js.getPendingJob(JOB_ID) != null
            if (want == have) return
            if (!want) { js.cancel(JOB_ID); return }
            val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, BatteryCheckJob::class.java))
                .setPeriodic(PERIOD_MS, 2 * 3_600_000L)
                .setPersisted(true)
                .build()
            val ok = js.schedule(job) == JobScheduler.RESULT_SUCCESS
            LogBus.log("[BATT] 12 h battery check ${if (ok) "scheduled" else "NOT scheduled"}")
        }
    }
}
