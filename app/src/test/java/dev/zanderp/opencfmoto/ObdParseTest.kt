// SPDX-License-Identifier: AGPL-3.0-or-later
package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObdParseTest {
    // MotoDash (PLAN 8.2): answers as an ELM327 prints them, after the trailing '>' is cut off.
    @Test
    fun rpmSpacesOffOrOn() {
        assertEquals(1726, ObdParse.rpm("410C1AF8"))
        assertEquals(1726, ObdParse.rpm("41 0C 1A F8"))
        assertEquals(0, ObdParse.rpm("410C0000"))
    }

    @Test
    fun rpmAfterSearchingAndWithHeaders() {
        assertEquals(1726, ObdParse.rpm("SEARCHING...\n410C1AF8"))
        // CAN with headers on: 7E8 = engine ECU, 04 = byte count
        assertEquals(1726, ObdParse.rpm("7E8 04 41 0C 1A F8"))
        // K-line with headers on: format, target, source bytes, then the data
        assertEquals(1726, ObdParse.rpm("83 F1 11 41 0C 1A F8 2B"))
    }

    @Test
    fun noReading() {
        assertNull(ObdParse.rpm("NO DATA"))
        assertNull(ObdParse.rpm("SEARCHING...\nUNABLE TO CONNECT"))
        assertNull(ObdParse.rpm("?"))
        assertNull(ObdParse.rpm("BUS INIT: ...ERROR"))
        assertNull(ObdParse.rpm("410C1A")) // one byte short
        assertNull(ObdParse.coolantC("STOPPED"))
        assertNull(ObdParse.volts("?"))
    }

    @Test
    fun coolant() {
        assertEquals(85, ObdParse.coolantC("41057D"))
        assertEquals(-40, ObdParse.coolantC("41 05 00"))
    }

    @Test
    fun volts() {
        assertEquals(12.6f, ObdParse.volts("12.6V")!!, 0.001f)
        assertEquals(14.2f, ObdParse.volts("14.2 V")!!, 0.001f)
        assertEquals(12.0f, ObdParse.volts("12V")!!, 0.001f)
    }
}
