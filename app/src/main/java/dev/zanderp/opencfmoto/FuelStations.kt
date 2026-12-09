// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.location.Location
import kotlin.math.ceil

/**
 * Petrol stations near the rider, from OpenStreetMap.
 *
 * MotoDash: RideScreen AA read Spanish SP95 prices from its own server (ridescreen.app/fuel/),
 * which isn't ours to call. Instead this asks the public Overpass API for `amenity=fuel` around
 * the rider, through the same [OverpassClient] the map's "Fuel" chip already uses (MotoDash
 * User-Agent, one request per screen open, results cached for a few minutes). OSM has no
 * prices and Thailand has no free price feed, so there are none.
 */
object FuelStations {
    private const val START_RADIUS_M = 5_000
    private const val MAX_RESULTS = 25
    private const val CACHE_MS = 10 * 60_000L
    private const val CACHE_MOVE_M = 500f

    data class Station(
        val lat: Double, val lon: Double,
        /** Name, or the brand / operator when the station has no name in OSM. */
        val name: String,
        /** Brand (when different from the name) and street, " · "-joined; may be empty. */
        val details: String,
        val distanceM: Float,
    )

    /** Nearest first. [radiusKm] is how far the search had to go (it widens when nothing is close). */
    class Result(val stations: List<Station>, val radiusKm: Int)

    private class Cached(val at: Long, val lat: Double, val lon: Double, val result: Result)

    @Volatile private var last: Cached? = null

    /** Blocking (network). Throws when Overpass can't be reached. */
    fun near(here: Location): Result {
        last?.let { c ->
            val moved = FloatArray(1)
            Location.distanceBetween(c.lat, c.lon, here.latitude, here.longitude, moved)
            if (System.currentTimeMillis() - c.at < CACHE_MS && moved[0] < CACHE_MOVE_M) return c.result
        }
        val places = OverpassClient.nearbyByTag(
            "amenity=fuel", here.latitude, here.longitude, START_RADIUS_M, MAX_RESULTS,
        )
        val stations = places.map { p ->
            val d = FloatArray(1)
            Location.distanceBetween(here.latitude, here.longitude, p.lat, p.lon, d)
            Station(p.lat, p.lon, p.name, p.subtitle, d[0])
        }.sortedBy { it.distanceM }
        // OverpassClient widens 5 → 15 → 40 km before giving up, so "none" means none within 40 km.
        val radiusKm = if (stations.isEmpty()) START_RADIUS_M * 8 / 1000
        else ceil(stations.last().distanceM / 1000f).toInt().coerceAtLeast(START_RADIUS_M / 1000)
        val result = Result(stations, radiusKm)
        last = Cached(System.currentTimeMillis(), here.latitude, here.longitude, result)
        return result
    }
}
