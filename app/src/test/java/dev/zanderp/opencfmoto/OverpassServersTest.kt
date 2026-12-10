// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassServersTest {
    // MotoDash: only servers whose policy allows apps, each region to its own dresel.systems address.

    @Test
    fun picksTheRegionForKnownPlaces() {
        assertEquals("api-as", OverpassClient.dreselRegion(13.7563, 100.5018))   // Bangkok
        assertEquals("api-as", OverpassClient.dreselRegion(18.79, 98.98))        // Chiang Mai
        assertEquals("api-as", OverpassClient.dreselRegion(35.68, 139.69))       // Tokyo
        assertEquals("api", OverpassClient.dreselRegion(52.52, 13.40))           // Berlin
        assertEquals("api", OverpassClient.dreselRegion(41.01, 28.98))           // Istanbul
        assertEquals("api-af", OverpassClient.dreselRegion(30.04, 31.24))        // Cairo
        assertEquals("api-oc", OverpassClient.dreselRegion(-33.87, 151.21))      // Sydney
        assertEquals("api-na", OverpassClient.dreselRegion(40.71, -74.01))       // New York
        assertEquals("api-ca", OverpassClient.dreselRegion(8.98, -79.52))        // Panama City
        assertEquals("api-sa", OverpassClient.dreselRegion(-23.55, -46.63))      // São Paulo
    }

    @Test
    fun neverCallsTheMainInstance() {
        val urls = OverpassClient.endpointsFor(13.7563, 100.5018)
        assertEquals("https://ovp.dresel.systems/api-as/interpreter", urls.first())
        assertTrue(urls.all { it.startsWith("https://") && it.endsWith("/interpreter") })
        assertFalse(urls.any { "overpass-api.de" in it || "kumi.systems" in it })
    }
}
