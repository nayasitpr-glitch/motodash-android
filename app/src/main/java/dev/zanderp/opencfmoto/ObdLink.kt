// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN step 8.2). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.min

/**
 * Engine data from a Bluetooth ELM327 OBD adapter (classic Bluetooth, serial port profile):
 * rpm (PID 010C), coolant temperature (PID 0105) and battery voltage (ATRV, measured by the
 * adapter on the diagnostic socket's power pin).
 *
 * Runs while a [MyDashView] is on screen ([MyDashGps] calls [attach]/[detach]) and the rider picked
 * an adapter in My dashboard. Reconnects by itself: an adapter powered from the bike drops when
 * the ignition goes off and comes back with it.
 *
 * Talks only to the paired adapter, never to the bike's dash link (PXC / EasyConn / Wi-Fi).
 */
object ObdLink {
    enum class State { OFF, CONNECTING, ON }

    @Volatile var state = State.OFF
        private set

    @Volatile private var rpm: Int? = null
    @Volatile private var rpmMs = 0L
    @Volatile private var coolant: Int? = null
    @Volatile private var coolantMs = 0L
    @Volatile private var volts: Float? = null
    @Volatile private var voltsMs = 0L
    // MotoDash: the bike's own road speed (PID 0D), for dashes that must not use GPS.
    @Volatile private var speed: Int? = null
    @Volatile private var speedMs = 0L

    /** Latest reading, or null when there is none from the last few seconds. */
    fun rpmNow(): Int? = rpm.takeIf { fresh(rpmMs) }
    fun coolantNow(): Int? = coolant.takeIf { fresh(coolantMs) }
    fun voltsNow(): Float? = volts.takeIf { fresh(voltsMs) }
    /** km/h from the bike (PID 0D); null without an adapter or when the bike doesn't give it. */
    fun speedNow(): Int? = speed.takeIf { fresh(speedMs) }

    private fun fresh(ms: Long) = ms > 0 && SystemClock.elapsedRealtime() - ms < STALE_MS

    private var wanted = false
    private var app: Context? = null
    private var worker: Thread? = null
    @Volatile private var runId = 0
    @Volatile private var socket: BluetoothSocket? = null

    /** A dash view came on screen. */
    @Synchronized fun attach(ctx: Context) {
        wanted = true
        app = ctx.applicationContext
        start()
    }

    /** The last dash view went away. */
    @Synchronized fun detach() {
        wanted = false
        stop()
    }

    /** The rider changed the adapter: drop the link and, if a dash is showing, start again. */
    @Synchronized fun refresh() {
        stop()
        if (wanted) start()
    }

    private fun start() {
        val ctx = app ?: return
        if (worker != null) return
        val mac = MyDashPrefs.obdMac(ctx) ?: return
        if (!BluetoothHelper.hasConnectPermission(ctx)) {
            LogBus.log("[OBD] no Bluetooth permission: adapter not used")
            return
        }
        val id = ++runId
        state = State.CONNECTING
        worker = thread(name = "obd-link", isDaemon = true) { loop(ctx, mac, id) }
    }

    private fun stop() {
        if (worker == null) return
        runId++
        worker = null
        closeSocket()
        state = State.OFF
        rpm = null; coolant = null; volts = null
        LogBus.log("[OBD] off")
    }

    private fun closeSocket() {
        val s = socket
        socket = null
        try { s?.close() } catch (_: Exception) {}
    }

    private fun loop(ctx: Context, mac: String, id: Int) {
        var waitMs = FIRST_RETRY_MS
        while (runId == id) {
            state = State.CONNECTING
            val gotData = try {
                session(ctx, mac, id)
            } catch (e: Exception) {
                if (runId == id) LogBus.log("[OBD] link lost: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
            closeSocket()
            if (runId != id) break
            if (gotData) waitMs = FIRST_RETRY_MS
            LogBus.log("[OBD] retry in ${waitMs / 1000} s")
            val until = SystemClock.elapsedRealtime() + waitMs
            while (runId == id && SystemClock.elapsedRealtime() < until) Thread.sleep(200)
            waitMs = min(waitMs * 2, MAX_RETRY_MS)
        }
    }

    /** One connection: set the adapter up, then poll until something breaks. True if any reading came back. */
    @SuppressLint("MissingPermission")
    private fun session(ctx: Context, mac: String, id: Int): Boolean {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: throw IOException("no Bluetooth on this phone")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        val dev = adapter.getRemoteDevice(mac)
        LogBus.log("[OBD] connecting to ${dev.name ?: "adapter"}")
        val s = connect(dev, id)
        val elm = Elm(s.inputStream, s.outputStream)

        // Reset, then: echo off, no linefeeds, no spaces, no headers, find the bike's protocol by itself.
        elm.cmd("ATZ", 4_000, log = true)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) elm.cmd(c, 2_000, log = true)

        var gotData = false
        var cycle = 0
        var lastSummaryMs = 0L
        // MotoDash: stop asking for road speed when the bike never answers it (keeps the poll fast).
        var speedSeen = false
        var speedMisses = 0
        while (runId == id) {
            val t0 = SystemClock.elapsedRealtime()
            // Every command and answer goes to the log for the first cycles; after that only answers
            // that aren't a reading (NO DATA, errors…) plus a summary every 15 s, so a long ride
            // doesn't push the bike-connection log out of the buffer.
            val verbose = cycle < VERBOSE_CYCLES
            // The first PID makes the adapter search the protocols: on K-line that can take ~10 s.
            val pidTimeout = if (cycle == 0) 15_000L else 2_000L

            val r1 = elm.cmd("010C", pidTimeout, verbose)
            val v1 = ObdParse.rpm(r1)
            if (v1 != null) { rpm = v1; rpmMs = SystemClock.elapsedRealtime(); gotData = true }
            else if (!verbose) logOdd("010C", r1)
            if (speedSeen || speedMisses < SPEED_GIVE_UP) {
                val r0 = elm.cmd("010D", 2_000, verbose)
                val v0 = ObdParse.speedKmh(r0)
                if (v0 != null) { speed = v0; speedMs = SystemClock.elapsedRealtime(); gotData = true; speedSeen = true }
                else {
                    if (!speedSeen && ++speedMisses == SPEED_GIVE_UP) LogBus.log("[OBD] no road speed from the bike (010D) — not asking again this connection")
                    if (!verbose) logOdd("010D", r0)
                }
            }
            val r2 = elm.cmd("0105", 2_000, verbose)
            val v2 = ObdParse.coolantC(r2)
            if (v2 != null) { coolant = v2; coolantMs = SystemClock.elapsedRealtime(); gotData = true }
            else if (!verbose) logOdd("0105", r2)
            val r3 = elm.cmd("ATRV", 2_000, verbose)
            val v3 = ObdParse.volts(r3)
            if (v3 != null) {
                volts = v3; voltsMs = SystemClock.elapsedRealtime(); gotData = true
                BatteryAlert.onObd(ctx, v3, rpmNow()) // PLAN 10: low-battery / charging warning
            }
            else if (!verbose) logOdd("ATRV", r3)

            if (gotData && runId == id) state = State.ON
            val now = SystemClock.elapsedRealtime()
            if (!verbose && now - lastSummaryMs > SUMMARY_MS) {
                lastSummaryMs = now
                LogBus.log("[OBD] rpm=${rpmNow() ?: "--"} speed=${speedNow() ?: "--"} coolant=${coolantNow() ?: "--"} volt=${voltsNow() ?: "--"}")
            }
            cycle++
            val rest = POLL_MS - (SystemClock.elapsedRealtime() - t0)
            if (rest > 0) Thread.sleep(rest)
        }
        return gotData
    }

    @SuppressLint("MissingPermission")
    private fun connect(dev: BluetoothDevice, id: Int): BluetoothSocket {
        var last: Exception? = null
        // Most adapters take the normal (secure) socket; some cheap clones only answer the insecure one.
        for (secure in listOf(true, false)) {
            if (runId != id) throw IOException("stopped")
            val s = try {
                if (secure) dev.createRfcommSocketToServiceRecord(SPP) else dev.createInsecureRfcommSocketToServiceRecord(SPP)
            } catch (e: Exception) { last = e; continue }
            socket = s // lets stop() abort a connect that hangs
            try {
                s.connect()
                LogBus.log("[OBD] connected (${if (secure) "secure" else "insecure"} socket)")
                return s
            } catch (e: Exception) {
                last = e
                LogBus.log("[OBD] ${if (secure) "secure" else "insecure"} connect failed: ${e.message}")
                try { s.close() } catch (_: Exception) {}
            }
        }
        throw IOException("could not connect: ${last?.message}")
    }

    /** An answer that wasn't a reading (NO DATA, an error…): logged at most every 5 s per command. */
    private fun logOdd(cmd: String, reply: String) =
        LogBus.logThrottled("obd-$cmd", "[OBD] > $cmd  < ${reply.replace('\n', '|').ifEmpty { "(empty)" }}", 5_000)

    /** ELM327 text protocol: send a command + CR, read until the '>' prompt. */
    private class Elm(private val inp: InputStream, private val out: OutputStream) {
        fun cmd(c: String, timeoutMs: Long, log: Boolean): String {
            while (inp.available() > 0) inp.read() // drop anything left over from a timed-out command
            out.write((c + "\r").toByteArray(Charsets.US_ASCII))
            out.flush()
            val sb = StringBuilder()
            val end = SystemClock.elapsedRealtime() + timeoutMs
            while (true) {
                if (inp.available() > 0) {
                    val b = inp.read()
                    if (b < 0) throw IOException("adapter closed the link")
                    if (b == '>'.code) break
                    if (b != 0) sb.append(b.toChar())
                } else {
                    if (SystemClock.elapsedRealtime() > end) {
                        if (log) LogBus.log("[OBD] > $c  < (no answer in ${timeoutMs / 1000.0} s)")
                        throw IOException("no answer to $c")
                    }
                    Thread.sleep(10)
                }
            }
            val r = sb.toString().split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            if (log) LogBus.log("[OBD] > $c  < ${r.replace('\n', '|').ifEmpty { "(empty)" }}")
            return r
        }
    }

    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private const val POLL_MS = 300L
    private const val SPEED_GIVE_UP = 10
    private const val STALE_MS = 3_000L
    private const val VERBOSE_CYCLES = 10
    private const val SUMMARY_MS = 15_000L
    private const val FIRST_RETRY_MS = 2_000L
    private const val MAX_RETRY_MS = 15_000L
}

/** Reads ELM327 answers. Pure functions, unit-tested in ObdParseTest. */
object ObdParse {
    /**
     * Data bytes after "41 <pid>" in a mode-01 answer: spaces on or off, headers on or off, extra
     * lines such as "SEARCHING..." or a second ECU are fine (the first matching line wins).
     * Null for NO DATA, errors, or anything else.
     */
    fun pidBytes(reply: String, pid: Int): IntArray? {
        val want = "41%02X".format(pid)
        for (raw in reply.split('\n', '\r')) {
            val line = raw.replace(" ", "").uppercase()
            val i = line.indexOf(want)
            if (i < 0) continue
            val hex = line.substring(i + want.length)
            val bytes = ArrayList<Int>()
            var j = 0
            while (j + 1 < hex.length) {
                val v = hex.substring(j, j + 2).toIntOrNull(16) ?: break
                bytes.add(v)
                j += 2
            }
            if (bytes.isNotEmpty()) return bytes.toIntArray()
        }
        return null
    }

    /** PID 0C: engine speed = (256·A + B) / 4 rpm. */
    fun rpm(reply: String): Int? =
        pidBytes(reply, 0x0C)?.takeIf { it.size >= 2 }?.let { (it[0] * 256 + it[1]) / 4 }?.takeIf { it in 0..20_000 }

    /** PID 0D: vehicle (road) speed = A km/h. */
    fun speedKmh(reply: String): Int? =
        pidBytes(reply, 0x0D)?.firstOrNull()?.takeIf { it in 0..255 }

    /** PID 05: coolant temperature = A − 40 °C. */
    fun coolantC(reply: String): Int? =
        pidBytes(reply, 0x05)?.firstOrNull()?.let { it - 40 }

    /** ATRV: the adapter's voltage reading, e.g. "12.6V". */
    fun volts(reply: String): Float? =
        Regex("""(\d{1,2}(?:\.\d{1,2})?)\s*V""", RegexOption.IGNORE_CASE).find(reply)
            ?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it in 3f..30f }
}
