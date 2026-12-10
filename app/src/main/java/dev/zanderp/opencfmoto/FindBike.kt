// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 10, parking arrow). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pure maths behind [FindBikeActivity]: where the arrow points and when we call it "here". */
object FindBike {
    /** Closer than this (or than the GPS error, up to [MAX_HERE_M]) counts as at the bike. */
    const val HERE_M = 12.0
    const val MAX_HERE_M = 30.0

    /** Any angle to [-180, 180). */
    fun normDeg(d: Double): Double {
        var a = (d + 180.0) % 360.0
        if (a < 0) a += 360.0
        return a - 180.0
    }

    /** Arrow angle on screen, clockwise from straight up: bearing to the bike minus where the phone faces. */
    fun arrowDeg(bearingToBikeDeg: Double, headingDeg: Double): Double = normDeg(bearingToBikeDeg - headingDeg)

    /**
     * Low-pass filter on the circle ([alpha] 0..1, share of the new reading), so 359° → 1° moves
     * 2° and not the long way round. Result in [0, 360).
     */
    fun smooth(prevDeg: Double?, nextDeg: Double, alpha: Double): Double {
        if (prevDeg == null) return (nextDeg % 360.0 + 360.0) % 360.0
        val p = Math.toRadians(prevDeg)
        val n = Math.toRadians(nextDeg)
        val x = (1 - alpha) * cos(p) + alpha * cos(n)
        val y = (1 - alpha) * sin(p) + alpha * sin(n)
        val out = Math.toDegrees(atan2(y, x))
        return (out + 360.0) % 360.0
    }

    /** "At N o'clock" for an arrow angle: 0° = 12, 90° = 3, −90° = 9. */
    fun clockHour(arrowDeg: Double): Int {
        val h = (Math.floorMod((arrowDeg / 30.0).roundToInt(), 12))
        return if (h == 0) 12 else h
    }

    fun isHere(distM: Double, gpsAccuracyM: Float?): Boolean =
        distM <= max(HERE_M, min((gpsAccuracyM ?: 0f).toDouble(), MAX_HERE_M))
}
