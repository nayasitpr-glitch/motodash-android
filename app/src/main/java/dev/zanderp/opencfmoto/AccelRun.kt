// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10.2). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/**
 * One 0–[targetKmh] run, fed with GPS speed samples (time in ms on one clock, speed in km/h).
 * Pure logic: no Android, unit-tested in AccelRunTest.
 *
 * The run needs a still sample (≤ [START_KMH]) first. The first sample above [START_KMH] starts
 * it; the start time is where the straight line through that sample and the last still one
 * reaches 0 km/h, so the 0–3 km/h part is counted too. The finish time is interpolated between
 * the two samples either side of the target. Fails if speed drops [DROP_KMH] below the run's
 * peak, if fixes stop for [MAX_GAP_MS], or after [MAX_RUN_MS].
 */
class AccelRun(val targetKmh: Float) {
    enum class Phase { WAIT_STILL, READY, RUNNING, DONE, FAILED }
    enum class Fail { SLOWED, GPS_LOST, TOO_LONG }

    var phase = Phase.WAIT_STILL
        private set
    var fail: Fail? = null
        private set
    var resultSec: Double? = null
        private set
    /** Metres covered from the start to now / to the target. */
    var distM = 0.0
        private set

    private var startMs = 0.0
    private var prevT = Double.NaN
    private var prevV = 0f
    private var peak = 0f

    fun elapsedSec(nowMs: Double): Double = when (phase) {
        Phase.RUNNING -> max(0.0, (nowMs - startMs) / 1000.0)
        Phase.DONE -> resultSec ?: 0.0
        else -> 0.0
    }

    fun feed(tMs: Double, kmh: Float) {
        val v = max(0f, kmh)
        when (phase) {
            Phase.WAIT_STILL, Phase.READY -> {
                val dt = tMs - prevT
                when {
                    v <= START_KMH -> phase = Phase.READY
                    // READY means the previous sample was still
                    phase == Phase.READY && dt > 0 && dt <= MAX_GAP_MS -> {
                        val slope = (v - prevV) / dt
                        // the last still sample may already be a little above 0 km/h, so the line
                        // can reach 0 before it: allow up to one sample interval earlier
                        startMs = if (slope > 0) max(prevT - dt, tMs - v / slope) else prevT
                        distM = v / 3.6 * (tMs - startMs) / 1000.0 / 2.0
                        peak = v
                        phase = Phase.RUNNING
                        if (v >= targetKmh) { distM = 0.0; finish(tMs, v) } // only with a very slow GPS
                    }
                    else -> phase = Phase.WAIT_STILL
                }
            }
            Phase.RUNNING -> {
                val dt = tMs - prevT
                when {
                    dt > MAX_GAP_MS -> failWith(Fail.GPS_LOST)
                    v >= targetKmh -> finish(tMs, v)
                    v < peak - DROP_KMH -> failWith(Fail.SLOWED)
                    tMs - startMs > MAX_RUN_MS -> failWith(Fail.TOO_LONG)
                    else -> {
                        distM += (prevV + v) / 2.0 / 3.6 * dt / 1000.0
                        peak = max(peak, v)
                    }
                }
            }
            Phase.DONE, Phase.FAILED -> {}
        }
        prevT = tMs
        prevV = v
    }

    /** Called between fixes: a run with no fix for [MAX_GAP_MS] has lost GPS. */
    fun tick(nowMs: Double) {
        if (phase == Phase.RUNNING && nowMs - prevT > MAX_GAP_MS) failWith(Fail.GPS_LOST)
    }

    private fun finish(tMs: Double, v: Float) {
        val fromT = if (prevT >= startMs) prevT else startMs
        val fromV = if (prevT >= startMs) prevV else 0f
        val f = if (v > fromV) ((targetKmh - fromV) / (v - fromV)).toDouble().coerceIn(0.0, 1.0) else 1.0
        val tEnd = fromT + (tMs - fromT) * f
        distM += (fromV + targetKmh) / 2.0 / 3.6 * (tEnd - fromT) / 1000.0
        resultSec = (tEnd - startMs) / 1000.0
        phase = Phase.DONE
    }

    private fun failWith(f: Fail) {
        fail = f
        phase = Phase.FAILED
    }

    companion object {
        const val START_KMH = 3f
        const val DROP_KMH = 8f
        const val MAX_GAP_MS = 2_000.0
        const val MAX_RUN_MS = 40_000.0
    }
}

/** Saved runs (newest first, at most [MAX]) in their own small prefs file. */
object AccelHistory {
    data class Entry(val target: Int, val sec: Double, val atMs: Long, val hz: Int, val adjustPct: Float, val distM: Int)

    private const val MAX = 50

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("accel_timer", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Entry> {
        val a = try { JSONArray(sp(ctx).getString("runs", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Entry(o.optInt("t"), o.optDouble("s"), o.optLong("at"), o.optInt("hz"), o.optDouble("adj", 0.0).toFloat(), o.optInt("d"))
        }
    }

    fun add(ctx: Context, e: Entry) {
        val a = JSONArray()
        (listOf(e) + list(ctx)).take(MAX).forEach {
            a.put(JSONObject().put("t", it.target).put("s", it.sec).put("at", it.atMs).put("hz", it.hz).put("adj", it.adjustPct.toDouble()).put("d", it.distM))
        }
        sp(ctx).edit().putString("runs", a.toString()).apply()
    }

    fun best(ctx: Context, target: Int): Entry? = list(ctx).filter { it.target == target }.minByOrNull { it.sec }

    fun warned(ctx: Context): Boolean = sp(ctx).getBoolean("warned", false)
    fun setWarned(ctx: Context) = sp(ctx).edit().putBoolean("warned", true).apply()
}
