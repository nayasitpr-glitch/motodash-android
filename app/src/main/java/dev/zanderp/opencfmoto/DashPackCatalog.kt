// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (ready-made dash designs). Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Ready-made dash designs: RideScreen AA's designs from site/dashpacks, listed in
 * assets/dashpacks/catalog.json (built by scripts/dashpack_catalog.py) with a bundled preview each.
 * The .rsdash itself is downloaded only when the rider picks it, from MotoDash's own GitHub repo at a
 * pinned commit, checked against its SHA-256 and installed like an imported file ([DashPackStore]).
 */
object DashPackCatalog {

    data class Entry(
        val id: String, val file: String, val size: Long, val sha256: String, val version: Int,
        val names: Map<String, String>, val preview: String, val window: DashPack.Window?,
    ) {
        fun name(lang: String): String = names[lang] ?: names["en"] ?: id
    }

    class Catalog(val base: String, val packs: List<Entry>)

    class Failed(val kind: Kind) : Exception(kind.name)
    enum class Kind { NETWORK, MISMATCH }

    private const val ASSET = "dashpacks/catalog.json"
    @Volatile private var cached: Catalog? = null

    fun parse(json: String): Catalog {
        val o = JSONObject(json)
        val arr = o.getJSONArray("packs")
        val packs = (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            val n = p.getJSONObject("names")
            Entry(
                id = p.getString("id"),
                file = p.getString("file"),
                size = p.getLong("size"),
                sha256 = p.getString("sha256").lowercase(Locale.US),
                version = p.optInt("version", 1),
                names = n.keys().asSequence().associateWith { n.getString(it) },
                preview = p.getString("preview"),
                window = if (p.has("from") && p.has("until")) window(p.getString("from"), p.getString("until")) else null,
            )
        }
        return Catalog(o.getString("base"), packs)
    }

    /** "MM-DD" pair, as in a design's "available". */
    fun window(from: String, until: String): DashPack.Window {
        fun md(s: String) = s.split("-").map { it.toInt() }.let { it[0] to it[1] }
        val (fm, fd) = md(from); val (um, ud) = md(until)
        return DashPack.Window(fm, fd, um, ud)
    }

    fun load(ctx: Context): Catalog =
        cached ?: ctx.assets.open(ASSET).use { parse(String(it.readBytes(), Charsets.UTF_8)) }.also { cached = it }

    /** The catalogue's name for an installed design in [lang], when the design itself has none. */
    fun localName(ctx: Context, id: String, lang: String): String? =
        try { load(ctx).packs.firstOrNull { it.id == id }?.names?.get(lang) } catch (_: Exception) { null }

    fun sizeText(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)

    fun sha256Hex(inp: InputStream, onChunk: (Long) -> Unit = {}): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
            total += n
            onChunk(total)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Downloads [e], checks it and installs it. Blocking: call off the UI thread. [progress] gets 0–100.
     * Throws [Failed] for a network error or a file that isn't the catalogued one.
     */
    fun install(ctx: Context, e: Entry, progress: (Int) -> Unit): DashPackStore.Result {
        val cat = load(ctx)
        val tmp = File(ctx.cacheDir, "dashpack-dl-${e.id}-${System.nanoTime()}.zip")
        try {
            val conn = try {
                (URL(cat.base + e.file).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "MotoDash")
                }
            } catch (x: Exception) { throw Failed(Kind.NETWORK) }
            val hash = try {
                if (conn.responseCode != 200) throw Failed(Kind.NETWORK)
                conn.inputStream.use { inp ->
                    tmp.outputStream().use { out ->
                        // Hash while writing; stop at once if the server sends more than the catalogue says.
                        val tee = object : InputStream() {
                            override fun read(): Int = throw UnsupportedOperationException()
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                val n = inp.read(b, off, len)
                                if (n > 0) out.write(b, off, n)
                                return n
                            }
                        }
                        var last = -1
                        sha256Hex(tee) { got ->
                            if (got > e.size) throw Failed(Kind.MISMATCH)
                            val pct = (got * 100 / e.size).toInt()
                            if (pct != last) { last = pct; progress(pct) }
                        }
                    }
                }
            } catch (x: Failed) { throw x } catch (x: Exception) { throw Failed(Kind.NETWORK) } finally { conn.disconnect() }
            if (hash != e.sha256 || tmp.length() != e.size) {
                LogBus.log("[DASHPACK] ${e.id}: download does not match the catalogue (${tmp.length()} B)")
                throw Failed(Kind.MISMATCH)
            }
            LogBus.log("[DASHPACK] downloaded ${e.id} (${sizeText(e.size)})")
            return DashPackStore.importFile(ctx, tmp)
        } finally {
            tmp.delete()
        }
    }
}
