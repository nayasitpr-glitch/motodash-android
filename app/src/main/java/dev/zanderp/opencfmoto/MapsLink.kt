// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN 10.x): read a place out of a Google Maps / Apple Maps link or a typed
// "lat, lon", for the share sheet ("Navigate with MotoDash") and for links pasted in a search box.
package dev.zanderp.opencfmoto

import java.net.URLDecoder
import java.util.Locale

/**
 * Turns what a maps app shares into a [MapPlace].
 *
 * Google Maps on Android shares text like `"Siam Paragon\nhttps://maps.app.goo.gl/xxxx"`. Long links
 * carry the coordinates (`!3d13.74!4d100.53`, `/@13.74,100.53,17z`, `?q=13.74,100.53`); short links
 * are followed (redirects only, no page is read) until one does. Some short links expand to just
 * `?q=Name, address&ftid=…` with no coordinates at all; then [Result.place] is null and
 * [Result.query] holds the name and address so the caller can run its normal place search.
 */
object MapsLink {

    /** [place] when coordinates were found; [query] is the best text to search with otherwise. */
    data class Result(val place: MapPlace?, val query: String)

    /** What [parse] gets from the text alone, without the network. */
    data class Parsed(
        val lat: Double?,
        val lon: Double?,
        val name: String,
        val subtitle: String,
        val query: String,
        /** A short link that has to be followed before it shows any coordinates. */
        val followUrl: String?,
    ) {
        val hasCoords: Boolean get() = lat != null && lon != null
    }

    private val URL_RE = Regex("""(?:https?://|geo:)[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private const val NUM = """-?\d{1,3}\.\d+"""
    private val PAIR_RE = Regex("""^\s*($NUM)\s*[,\s]\s*\+?\s*($NUM)""")
    private val PAIR_ONLY_RE = Regex("""^\s*\(?\s*($NUM)\s*[,\s]\s*($NUM)\s*\)?\s*$""")
    private val PIN_RE = Regex("""!3d($NUM)!4d($NUM)""")
    private val AT_RE = Regex("""/@($NUM),($NUM)""")
    private val SHORT_HOSTS = setOf("maps.app.goo.gl", "goo.gl", "g.co", "maps.apple", "share.google")
    private val COORD_KEYS = listOf("q", "query", "destination", "daddr", "ll", "coordinate", "sll", "center", "cbll")
    private val NAME_KEYS = listOf("q", "query", "destination", "daddr", "name", "address")

    /** True when [text] is (or contains) a maps link, or is just a "lat, lon" pair. */
    fun looksLike(text: String): Boolean {
        if (PAIR_ONLY_RE.matches(text.trim())) return true
        val url = URL_RE.find(text)?.value ?: return false
        if (url.startsWith("geo:", ignoreCase = true)) return true
        val host = host(url)
        val path = url.substringAfter(host, "").lowercase(Locale.ROOT)
        return host == "maps.app.goo.gl" || host == "maps.apple" || host == "maps.apple.com" ||
            host.startsWith("maps.google.") ||
            (host == "goo.gl" && path.startsWith("/maps")) ||
            (Regex("""^(www\.)?google\.[a-z.]+$""").matches(host) && path.startsWith("/maps"))
    }

    /** Read [text] (plus the share sheet's [subject], if any) without touching the network. */
    fun parse(text: String, subject: String? = null): Parsed {
        val trimmed = text.trim()
        PAIR_ONLY_RE.matchEntire(trimmed)?.let { m ->
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            if (valid(lat, lon)) return Parsed(lat, lon, coordLabel(lat, lon), "", trimmed, null)
        }
        val url = URL_RE.find(trimmed)?.value?.let(::trimTail)
        // Lines around the link: Google Maps puts the place name first, sometimes the address next.
        val lines = trimmed.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !URL_RE.containsMatchIn(it) }
        val sharedName = lines.firstOrNull() ?: subject?.trim()?.takeIf { it.isNotEmpty() }
        val sharedSub = if (lines.size > 1) lines.drop(1).joinToString(", ") else ""
        if (url == null) {
            return Parsed(null, null, sharedName.orEmpty(), sharedSub, trimmed, null)
        }
        val fromUrl = parseUrl(url)
        val name = sharedName ?: fromUrl.name
        val subtitle = if (sharedName != null) sharedSub.ifEmpty { fromUrl.subtitle } else fromUrl.subtitle
        val query = when {
            fromUrl.query.isNotEmpty() -> fromUrl.query
            name.isNotEmpty() -> listOf(name, subtitle).filter { it.isNotEmpty() }.joinToString(", ")
            else -> ""
        }
        val follow = if (!fromUrl.hasCoords && host(url) in SHORT_HOSTS) url else null
        return Parsed(fromUrl.lat, fromUrl.lon, name, subtitle, query, follow)
    }

    private fun parseUrl(url: String): Parsed {
        val decoded = decode(url)
        val params = queryParams(url)
        var lat: Double? = null
        var lon: Double? = null
        fun take(m: MatchResult?): Boolean {
            if (m == null) return false
            val a = m.groupValues[1].toDouble()
            val b = m.groupValues[2].toDouble()
            if (!valid(a, b)) return false
            lat = a; lon = b
            return true
        }
        // The place's own pin beats any query text, which beats the map view's centre (@).
        take(PIN_RE.find(decoded)) ||
            COORD_KEYS.any { k -> params[k]?.let { take(PAIR_RE.find(it)) } == true } ||
            take(Regex("""/(?:search|place|dir/[^/]*)/($NUM)\s*,\s*\+?\s*($NUM)""").find(decoded)) ||
            take(Regex("""^geo:($NUM),($NUM)""", RegexOption.IGNORE_CASE).find(decoded)) ||
            take(AT_RE.find(decoded))

        // Name: /place/<name>/…, geo:…?q=lat,lon(Label), or the q / name / address text.
        var name = ""
        var subtitle = ""
        var query = ""
        Regex("""/maps/place/([^/@?]+)""").find(url)?.let { m ->
            val n = decodePart(m.groupValues[1])
            if (!PAIR_RE.containsMatchIn(n)) name = n
        }
        val labelInParens = params["q"]?.let { Regex("""\(([^)]+)\)\s*$""").find(it)?.groupValues?.get(1) }
        if (name.isEmpty() && labelInParens != null) name = labelInParens.trim()
        for (k in NAME_KEYS) {
            val v = params[k]?.trim().orEmpty()
            if (v.isEmpty() || PAIR_RE.containsMatchIn(v)) continue
            query = v
            if (name.isEmpty()) {
                name = v.substringBefore(',').trim()
                subtitle = v.substringAfter(',', "").trim()
            }
            break
        }
        if (query.isEmpty() && name.isNotEmpty()) query = name
        return Parsed(lat, lon, name, subtitle, query, null)
    }

    /**
     * Blocking: [parse], then follow a short link's redirects (at most 5, no page bodies read) until a
     * URL with coordinates shows up. Run off the main thread.
     */
    fun resolve(text: String, subject: String? = null, log: (String) -> Unit = {}): Result {
        var p = parse(text, subject)
        var next = p.followUrl
        var hops = 0
        while (!p.hasCoords && next != null && hops < 5) {
            val loc = try { redirectOf(next) } catch (e: Exception) {
                log("[MAPSLINK] could not open short link: $e")
                null
            } ?: break
            hops++
            val q = parseUrl(loc)
            p = Parsed(
                q.lat, q.lon,
                p.name.ifEmpty { q.name },
                p.subtitle.ifEmpty { q.subtitle },
                q.query.ifEmpty { p.query },
                null,
            )
            next = if (q.hasCoords) null else loc.takeIf { isGoogleOrApple(host(it)) || host(it) in SHORT_HOSTS }
        }
        val lat = p.lat
        val lon = p.lon
        log("[MAPSLINK] ${if (lat != null) "→ $lat,$lon" else "no coordinates"} \"${p.name}\" ($hops hops)")
        if (lat == null || lon == null) return Result(null, p.query.ifEmpty { p.name })
        val name = p.name.ifEmpty { coordLabel(lat, lon) }
        val sub = p.subtitle.ifEmpty { if (p.name.isEmpty()) "" else coordLabel(lat, lon) }
        return Result(MapPlace(name, lat, lon, category = "Maps link", subtitle = sub), p.query.ifEmpty { name })
    }

    /** [resolve] on a worker thread; [done] is called on that thread. */
    fun resolveAsync(text: String, subject: String? = null, log: (String) -> Unit = {}, done: (Result) -> Unit) {
        Thread({ done(resolve(text, subject, log)) }, "MapsLink").start()
    }

    /** A short label for toasts: the shared name, else "lat, lon", else the text cut short. */
    fun label(text: String, subject: String? = null): String {
        val p = parse(text, subject)
        val lat = p.lat
        val lon = p.lon
        return when {
            p.name.isNotEmpty() -> p.name
            lat != null && lon != null -> coordLabel(lat, lon)
            else -> text.trim().take(40)
        }
    }

    /** One redirect step; null when the server answers without one. */
    private fun redirectOf(url: String): String? {
        AppHttp.ensureCellularUplink()
        val conn = AppHttp.openUrl(url)
        return try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", AppHttp.USER_AGENT)
            val code = conn.responseCode
            if (code !in 300..399) return null
            val loc = conn.getHeaderField("Location") ?: return null
            java.net.URL(java.net.URL(url), loc).toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun isGoogleOrApple(host: String) =
        host.startsWith("maps.google.") || host == "maps.apple.com" ||
            Regex("""^(www\.)?google\.[a-z.]+$""").matches(host)

    private fun host(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').lowercase(Locale.ROOT)

    private fun queryParams(url: String): Map<String, String> {
        val qs = url.substringAfter('?', "").substringBefore('#')
        if (qs.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in qs.split('&')) {
            val k = decodePart(part.substringBefore('=')).lowercase(Locale.ROOT)
            if (k.isNotEmpty() && k !in out) out[k] = decodePart(part.substringAfter('=', ""))
        }
        return out
    }

    /** Drop sentence punctuation stuck to a link, but keep a closing ')' that the link itself opened. */
    private fun trimTail(url: String): String {
        var u = url.trimEnd('.', ',', ';', '!')
        while (u.endsWith(')') && u.count { it == ')' } > u.count { it == '(' }) u = u.dropLast(1)
        while (u.endsWith(']') && u.count { it == ']' } > u.count { it == '[' }) u = u.dropLast(1)
        return u
    }

    /** URL-decode ('+' → space); a stray '%' is kept as is. */
    private fun decodePart(s: String): String = decode(s)

    private fun decode(s: String): String = try {
        URLDecoder.decode(s.replace(STRAY_PERCENT, "%25"), "UTF-8")
    } catch (_: Exception) {
        s.replace('+', ' ')
    }

    private val STRAY_PERCENT = Regex("%(?![0-9A-Fa-f]{2})")

    private fun valid(lat: Double, lon: Double) =
        lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    private fun coordLabel(lat: Double, lon: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lon)
}
