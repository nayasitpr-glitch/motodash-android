// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * MotoDash: turn-by-turn on "My dashboard", so the rider keeps their own dash on the bike while navigating.
 * It uses what the map already has: the same route search ([OfflineRouter]: same offline graph and servers),
 * guidance maths ([GpxNav]), voice ([GpxVoice]) and the map's reroute rule, fed by the dash's GPS ([MyDashGps]).
 * The destination goes into the map's history like any trip; nothing else is stored.
 *
 * The rules ([cueFor], [arrival], [Reroute], [distText], [demoCue]) take no Android types and are unit-tested.
 */
object MyDashNav {
    /** What the dash shows: which way, how far to it, and the road you turn onto (the destination at the end). */
    data class Cue(val dir: GpxNav.TurnDir, val distM: Double, val road: String?)

    /** Where we are going; null = not navigating. */
    @Volatile var dest: MapPlace? = null
        private set
    @Volatile private var cue: Cue? = null
    @Volatile private var demoFrom = 0L
    @Volatile private var demoNames: List<String> = emptyList()

    val active: Boolean get() = dest != null

    private var app: Context? = null
    private var nav: GpxNav? = null
    private var voice: GpxVoice? = null
    private var routing = false
    private var routeFailed = false
    private var waitingFix = false
    private var startM: Double? = null
    private var arrived = false
    private val reroute = Reroute()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val end = Runnable { stop() }

    /** Navigate to [place] on the dash: routes from the last fix (or the first one that comes). */
    fun start(ctx: Context, place: MapPlace) {
        stop()
        val c = ctx.applicationContext
        app = c
        NavText.init(c)
        dest = place
        MapPlaces.pushHistory(c, place)
        if (MapPrefs.voicePrompts(c)) voice = GpxVoice(c)
        LogBus.log("[MYNAV] start")
        val here = MyDashGps.lastFix() ?: RideExtras.lastLocation(c, 10 * 60_000L)
        if (here != null) route(here, "start") else waitingFix = true
    }

    fun stop() {
        main.removeCallbacks(end)
        if (dest != null) LogBus.log("[MYNAV] stop")
        dest = null
        cue = null
        nav = null
        voice?.shutdown()
        voice = null
        routing = false
        routeFailed = false
        waitingFix = false
        startM = null
        arrived = false
        reroute.reset()
    }

    /** The cue to draw now: the scripted one while "Show on the preview" runs, else the ride's. */
    fun cueNow(): Cue? {
        val from = demoFrom
        if (from != 0L) {
            val c = demoCue((SystemClock.elapsedRealtime() - from) / 1000.0, demoNames)
            if (c == null) demoFrom = 0L
            return c
        }
        return cue
    }

    /** "Show on the preview": [names] = first road, second road, destination. */
    fun demo(names: List<String>) {
        demoNames = names
        demoFrom = SystemClock.elapsedRealtime()
    }

    fun demoEnd() {
        demoFrom = 0L
    }

    /** Distance units follow the dash's km/h / mph setting. */
    fun units(ctx: Context): MapUnits = if (MyDashPrefs.mph(ctx)) MapUnits.IMPERIAL else MapUnits.METRIC

    /** Each GPS fix from [MyDashGps] (main thread). */
    fun onLocation(l: Location) {
        val d = dest ?: return
        val c = app ?: return
        if (arrived) return
        if (waitingFix) { waitingFix = false; route(l, "start") }
        val units = units(c)
        val heading = MyDashGps.heading ?: if (l.hasBearing()) l.bearing else null
        val n = nav
        if (n == null) {
            // no road route yet (or none found): straight at the pin, like the map
            val dM = GpxNav.haversineM(l.latitude, l.longitude, d.lat, d.lon)
            val dir = if (heading == null) GpxNav.TurnDir.STRAIGHT
            else GpxNav.dirToFace(heading, GpxNav.bearingDeg(l.latitude, l.longitude, d.lat, d.lon))
            cue = Cue(dir, dM, d.name)
            if (routeFailed && dM > GpxNav.OFF_ROUTE_GUIDE_M) voice?.onJoinRoute(dir, dM, units)
            if (arrival(dM, startM ?: dM.also { startM = it }, PIN_NEAR_M)) arrive(c)
            return
        }
        val prog = n.progress(l.latitude, l.longitude, l.speed, null, units) ?: return
        val toRoute = GpxNav.bearingDeg(l.latitude, l.longitude, prog.snapLat, prog.snapLon)
        val next = cueFor(prog, heading, toRoute, d.name)
        cue = next
        if (prog.offTrackM > GpxNav.OFF_ROUTE_GUIDE_M) voice?.onJoinRoute(next.dir, prog.offTrackM, units)
        else voice?.onProgress(prog, units, l.speed)
        if (arrival(prog.remainM, startM ?: prog.remainM.also { startM = it }, ROUTE_NEAR_M)) { arrive(c); return }
        if (reroute.due(prog.offTrackM, if (l.hasAccuracy()) l.accuracy else null, System.currentTimeMillis())) {
            LogBus.log("[MYNAV] reroute (off ${prog.offTrackM.toInt()} m)")
            voice?.speak(c.getString(R.string.gx_rerouting))
            route(l, "recalc")
        }
    }

    private fun arrive(c: Context) {
        arrived = true
        cue = Cue(GpxNav.TurnDir.ARRIVE, 0.0, dest?.name)
        voice?.speak(c.getString(R.string.gx_dest_reached))
        LogBus.log("[MYNAV] arrived")
        main.postDelayed(end, ARRIVED_MS)
    }

    private fun route(from: Location, reason: String) {
        val d = dest ?: return
        val c = app ?: return
        if (routing) return
        routing = true
        OfflineRouter.routeAsync(
            c, from.latitude, from.longitude, d.lat, d.lon,
            onResult = { r ->
                main.post {
                    if (dest !== d) return@post
                    routing = false
                    if (r.points.size < 2) { routeFailed = true; return@post }
                    routeFailed = false
                    nav = GpxNav(OsrmRouter.toTrack(d.name, r), r.steps)
                    LogBus.log("[MYNAV] route $reason ${r.points.size} pts ${r.distanceM.toInt()} m")
                    if (r.distanceM >= 150.0) {
                        voice?.speak(c.getString(if (reason == "recalc") R.string.gx_route_updated else R.string.gx_route_ready))
                    }
                }
            },
            onError = { e ->
                main.post {
                    if (dest !== d) return@post
                    routing = false
                    routeFailed = true
                    LogBus.log("[MYNAV] route failed ($reason): $e")
                }
            },
        )
    }

    // ── rules ─────────────────────────────────────────────────────────────────────────────────

    /** On the route: back to the road when off it, else the next turn, else the run-in to the destination. */
    internal fun cueFor(p: GpxNav.Progress, headingDeg: Float?, bearingToRoute: Float, destName: String?): Cue {
        val turn = p.upcomingTurn
        return when {
            p.offTrackM > GpxNav.OFF_ROUTE_GUIDE_M -> {
                val dir = if (headingDeg == null) GpxNav.TurnDir.STRAIGHT else GpxNav.dirToFace(headingDeg, bearingToRoute)
                Cue(dir, p.offTrackM, GpxNav.joinRouteWord(dir).ifEmpty { null })
            }
            turn != null -> Cue(turn.dir, turn.distanceFromRiderM, turn.roadName?.takeIf { it.isNotBlank() } ?: word(turn.dir))
            else -> Cue(GpxNav.TurnDir.ARRIVE, p.remainM, destName)
        }
    }

    /** Arrived: closer than [nearM], or we started that close already (then there is nothing to guide). */
    internal fun arrival(remainM: Double, startM: Double, nearM: Double): Boolean =
        remainM < nearM || startM < START_NEAR_M

    /** "250 m" / "1.2 km" (or ft / mi); whole tens above 100 m so the number doesn't flicker. */
    fun distText(m: Double, units: MapUnits): String =
        GpxNav.formatDistance(if (m >= 100.0) (m / 10.0).roundToInt() * 10.0 else max(0.0, m), units)

    /** "Show on the preview": a right turn, a left turn, then the arrival, 24 s in all; null when it is over. */
    internal fun demoCue(t: Double, names: List<String>): Cue? = when {
        t < 0.0 -> null
        t < 9.0 -> Cue(GpxNav.TurnDir.RIGHT, 320.0 - t * 33.0, names.getOrNull(0))
        t < 17.0 -> Cue(GpxNav.TurnDir.LEFT, 480.0 - (t - 9.0) * 55.0, names.getOrNull(1))
        t < 24.0 -> Cue(GpxNav.TurnDir.ARRIVE, max(0.0, 210.0 - (t - 17.0) * 35.0), names.getOrNull(2))
        else -> null
    }

    /** The map's rule: over 80 m off the route for 8 s, with a fix better than 60 m, at most every 15 s. */
    internal class Reroute {
        private var offSince = 0L
        private var last = 0L

        fun reset() {
            offSince = 0L
            last = 0L
        }

        fun due(offM: Double, accuracyM: Float?, now: Long): Boolean {
            if (offM <= OFF_M) { offSince = 0L; return false }
            if (offSince == 0L) offSince = now
            if (now - offSince > HOLD_MS && now - last > COOL_MS && accuracyM != null && accuracyM < 60f) {
                last = now
                offSince = 0L
                return true
            }
            return false
        }

        private companion object {
            const val OFF_M = 80.0
            const val HOLD_MS = 8_000L
            const val COOL_MS = 15_000L
        }
    }

    /** The turn in words when the route has no road name ("Turn right"). */
    private fun word(dir: GpxNav.TurnDir): String? = NavText.t(when (dir) {
        GpxNav.TurnDir.LEFT -> R.string.gx_m_left
        GpxNav.TurnDir.RIGHT -> R.string.gx_m_right
        GpxNav.TurnDir.SHARP_LEFT -> R.string.gx_m_sharp_left
        GpxNav.TurnDir.SHARP_RIGHT -> R.string.gx_m_sharp_right
        GpxNav.TurnDir.SLIGHT_LEFT -> R.string.gx_m_slight_left
        GpxNav.TurnDir.SLIGHT_RIGHT -> R.string.gx_m_slight_right
        GpxNav.TurnDir.UTURN -> R.string.gx_m_uturn
        GpxNav.TurnDir.ROUNDABOUT -> R.string.gx_m_roundabout
        GpxNav.TurnDir.MERGE_LEFT, GpxNav.TurnDir.MERGE_RIGHT -> R.string.gx_m_merge
        GpxNav.TurnDir.FORK_LEFT -> R.string.gx_m_keep_left
        GpxNav.TurnDir.FORK_RIGHT -> R.string.gx_m_keep_right
        GpxNav.TurnDir.STRAIGHT, GpxNav.TurnDir.CONTINUE -> R.string.gx_m_continue
        GpxNav.TurnDir.ARRIVE -> R.string.gx_m_arrive
    }).ifEmpty { null }

    private const val START_NEAR_M = 150.0
    private const val ROUTE_NEAR_M = 40.0
    private const val PIN_NEAR_M = 80.0
    private const val ARRIVED_MS = 10_000L
}
