// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

/**
 * MotoDash: what the dash shows over any design while riding: an incoming call, a new chat message
 * and the song that is playing. [RideInfoListener] fills it from the phone's notifications and media
 * sessions (notification access); it lives in memory only, nothing is stored or sent anywhere.
 *
 * Pure Kotlin (no Android types) so the rules are unit-tested.
 */
object RideInfo {
    data class Call(val key: String, val name: String, val sinceMs: Long)
    data class Message(val key: String, val app: String, val sender: String, val text: String, val atMs: Long)
    data class Track(val title: String, val artist: String, val playing: Boolean, val changedMs: Long)

    /** What goes on the dash right now. */
    sealed class Banner {
        data class Ring(val name: String) : Banner()
        /** [text] is null when the rider chose to see only who wrote. */
        data class Chat(val app: String, val sender: String, val text: String?) : Banner()
        data class Song(val title: String, val artist: String) : Banner()
    }

    /** How much of a chat message the dash shows. */
    const val MSG_OFF = "off"
    const val MSG_SENDER = "sender"
    const val MSG_FULL = "full"

    /** A new message stays this long; a new song this long; a call that never stops ringing is dropped after this. */
    const val MESSAGE_MS = 8_000L
    const val TRACK_MS = 4_000L
    const val CALL_MAX_MS = 90_000L

    /** Notification.EXTRA_CALL_TYPE values (Android 12+). */
    const val CALL_TYPE_UNKNOWN = -1
    const val CALL_TYPE_INCOMING = 1
    const val CALL_TYPE_ONGOING = 2
    const val CALL_TYPE_SCREENING = 3

    /** Chat apps whose messages count even when the app doesn't mark them as messages. */
    val CHAT_APPS = mapOf(
        "jp.naver.line.android" to "LINE",
        "com.facebook.orca" to "Messenger",
        "com.whatsapp" to "WhatsApp",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.apps.messaging" to "Messages",
        "com.samsung.android.messaging" to "Messages",
    )

    @Volatile var call: Call? = null
        private set
    @Volatile var message: Message? = null
        private set
    @Volatile var track: Track? = null
        private set

    /** The song is the one "Try it" made up. */
    private var demoTrack = false

    /** Last text seen per notification key: apps re-post the same message, which must not pop up again. */
    private val seen = LinkedHashMap<String, Int>()

    /**
     * Is this call notification a phone that is ringing? Android 12+ dialers (and LINE, Messenger…) say so
     * in [callType]; older ones put a full-screen "answer" screen only on a ringing call.
     */
    fun isRinging(callType: Int, hasFullScreen: Boolean): Boolean = when (callType) {
        CALL_TYPE_INCOMING -> true
        CALL_TYPE_UNKNOWN -> hasFullScreen
        else -> false
    }

    /** A message notification worth showing: a chat message (category or known chat app), not a summary or an ongoing one. */
    fun isChat(category: String?, pkg: String, summary: Boolean, ongoing: Boolean): Boolean =
        !summary && !ongoing && (category == "msg" || pkg in CHAT_APPS)

    @Synchronized fun ringing(key: String, name: String, now: Long) {
        val c = call
        if (c == null || c.key != key) call = Call(key, name.ifBlank { "?" }, now)
        else if (c.name != name && name.isNotBlank()) call = c.copy(name = name)
    }

    /** A notification went away (or a call was answered / ended). */
    @Synchronized fun removed(key: String) {
        if (call?.key == key) call = null
        if (message?.key == key) message = null
        seen.remove(key)
    }

    /**
     * A chat message came in; true if it is new (shown), false if it was the same one posted again.
     * [stamp] is the message's own time when the app gives it, so "ok" sent twice pops up twice.
     */
    @Synchronized fun onMessage(key: String, app: String, sender: String, text: String, now: Long, stamp: Long = 0L): Boolean {
        if (sender.isBlank() && text.isBlank()) return false
        val h = (sender + "\u0000" + text + "\u0000" + stamp).hashCode()
        if (seen[key] == h) return false
        seen.remove(key)
        seen[key] = h
        while (seen.size > 64) seen.remove(seen.keys.first())
        message = Message(key, app, sender.ifBlank { app }, text, now)
        return true
    }

    /** The playing song from the media sessions; a new song (or the same one starting again) pops up. */
    @Synchronized fun onTrack(title: String?, artist: String?, playing: Boolean, now: Long) {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) { track = track?.copy(playing = false); return }
        val a = artist?.trim().orEmpty()
        demoTrack = false
        val old = track
        val changed = old == null || old.title != t || old.artist != a || (playing && !old.playing)
        track = Track(t, a, playing, if (changed) now else old!!.changedMs)
    }

    @Synchronized fun clear() {
        call = null; message = null; track = null; demoTrack = false
        seen.clear()
    }

    /** What the dash shows now: a ringing call first, then a new message, then a new song; null = nothing. */
    fun banner(now: Long, calls: Boolean, msgMode: String, songs: Boolean): Banner? {
        call?.takeIf { calls && now - it.sinceMs in 0 until CALL_MAX_MS }?.let { return Banner.Ring(it.name) }
        message?.takeIf { msgMode != MSG_OFF && now - it.atMs in 0 until MESSAGE_MS }?.let {
            return Banner.Chat(it.app, it.sender, if (msgMode == MSG_FULL) it.text.ifBlank { null } else null)
        }
        track?.takeIf { songs && it.playing && now - it.changedMs in 0 until TRACK_MS }?.let { return Banner.Song(it.title, it.artist) }
        return null
    }

    /** The song for a dash's "track" text: "title · artist" while something plays, null otherwise. */
    fun trackText(): String? = track?.takeIf { it.playing }?.let { if (it.artist.isEmpty()) it.title else "${it.title} · ${it.artist}" }

    /** "Try it" in My dashboard: a call, then a message, then a song, on the phone's preview. */
    @Synchronized fun demoCall(name: String, now: Long) { call = Call("demo", name, now) }
    @Synchronized fun demoMessage(sender: String, text: String, now: Long) {
        if (call?.key == "demo") call = null
        message = Message("demo", "LINE", sender, text, now)
    }
    @Synchronized fun demoSong(title: String, artist: String, now: Long) {
        if (message?.key == "demo") message = null
        track = Track(title, artist, true, now)
        demoTrack = true
    }
    @Synchronized fun demoEnd() {
        if (call?.key == "demo") call = null
        if (message?.key == "demo") message = null
        if (demoTrack) { track = null; demoTrack = false }
    }
}
