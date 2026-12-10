// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

/**
 * MotoDash: reads incoming calls, chat messages and the playing song for the dash ([RideInfo]).
 * Android binds it once the rider turns on notification access for MotoDash. Only what the dash
 * shows is kept, in memory; nothing is written to the log, stored or sent.
 */
class RideInfoListener : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private var sessions: MediaSessionManager? = null
    private val watched = mutableListOf<MediaController>()

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list.orEmpty()) }
    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = pushTrack()
        override fun onPlaybackStateChanged(state: PlaybackState?) = pushTrack()
        override fun onSessionDestroyed() = refreshSessions()
    }

    override fun onListenerConnected() {
        LogBus.log("[RIDEINFO] notification access on")
        val m = getSystemService(MediaSessionManager::class.java)
        sessions = m
        try {
            m?.addOnActiveSessionsChangedListener(sessionsChanged, component(this), main)
        } catch (e: SecurityException) {
            LogBus.log("[RIDEINFO] media sessions: ${e.message}")
        }
        refreshSessions()
        // a call may already be ringing
        try { activeNotifications?.forEach { posted(it) } } catch (_: Exception) {}
    }

    override fun onListenerDisconnected() {
        try { sessions?.removeOnActiveSessionsChangedListener(sessionsChanged) } catch (_: Exception) {}
        watch(emptyList())
        RideInfo.clear()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = posted(sbn)

    override fun onNotificationRemoved(sbn: StatusBarNotification) = RideInfo.removed(sbn.key)

    private fun posted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        val x = n.extras ?: Bundle.EMPTY
        val now = System.currentTimeMillis()
        if (n.category == Notification.CATEGORY_CALL) {
            val type = x.getInt(EXTRA_CALL_TYPE, RideInfo.CALL_TYPE_UNKNOWN)
            if (RideInfo.isRinging(type, n.fullScreenIntent != null)) {
                val person = when {
                    Build.VERSION.SDK_INT >= 33 -> x.getParcelable(EXTRA_CALL_PERSON, Person::class.java)
                    else -> @Suppress("DEPRECATION") (x.getParcelable<Person>(EXTRA_CALL_PERSON))
                }
                val name = person?.name?.toString() ?: x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                RideInfo.ringing(sbn.key, name, now)
                LogBus.log("[RIDEINFO] incoming call (${sbn.packageName})")
            } else RideInfo.removed(sbn.key)   // answered or ongoing: the banner goes
            return
        }
        val summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
        if (!RideInfo.isChat(n.category, sbn.packageName, summary, ongoing)) return
        // MessagingStyle: the newest message and who sent it; else the plain title / text
        var sender = ""
        var text = ""
        var stamp = 0L
        @Suppress("DEPRECATION")
        val msgs = x.getParcelableArray(Notification.EXTRA_MESSAGES)
        (msgs?.lastOrNull() as? Bundle)?.let { b ->
            text = b.getCharSequence("text")?.toString().orEmpty()
            stamp = b.getLong("time")
            sender = b.getCharSequence("sender")?.toString()
                ?: (if (Build.VERSION.SDK_INT >= 33) b.getParcelable("sender_person", Person::class.java) else null)?.name?.toString()
                ?: ""
        }
        val title = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        if (sender.isEmpty()) sender = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        else if (!title.isNullOrBlank() && title != sender) sender = "$title · $sender"   // a group chat
        if (text.isEmpty()) text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (RideInfo.onMessage(sbn.key, appName(sbn.packageName, x), sender, text.replace('\n', ' '), now, stamp)) {
            LogBus.log("[RIDEINFO] message (${sbn.packageName})")
        }
    }

    /** The app's name as the phone shows it; known chat apps by name if Android won't tell us. */
    private fun appName(pkg: String, x: Bundle): String {
        val info = try {
            if (Build.VERSION.SDK_INT >= 33) x.getParcelable(EXTRA_APP_INFO, ApplicationInfo::class.java)
            else @Suppress("DEPRECATION") x.getParcelable(EXTRA_APP_INFO)
        } catch (_: Exception) { null }
        return info?.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() }
            ?: RideInfo.CHAT_APPS[pkg]
            ?: try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { "" }
    }

    private fun refreshSessions() {
        val list = try { sessions?.getActiveSessions(component(this)) } catch (_: SecurityException) { null }
        watch(list.orEmpty())
    }

    private fun watch(list: List<MediaController>) {
        watched.forEach { try { it.unregisterCallback(mediaCallback) } catch (_: Exception) {} }
        watched.clear()
        // our own "now playing" session (MediaButtonBridge) is not a song
        list.filter { it.packageName != packageName }.forEach { c ->
            try { c.registerCallback(mediaCallback, main); watched += c } catch (_: Exception) {}
        }
        pushTrack()
    }

    private fun pushTrack() {
        val playing = watched.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val c = playing ?: watched.firstOrNull()
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        RideInfo.onTrack(title, artist, playing != null, System.currentTimeMillis())
    }

    companion object {
        /** Notification.EXTRA_CALL_TYPE (Android 12+), by name so older SDK checks stay quiet. */
        private const val EXTRA_CALL_TYPE = "android.callType"
        /** Notification.EXTRA_CALL_PERSON (Android 12+): who is calling. */
        private const val EXTRA_CALL_PERSON = "android.callPerson"
        /** The posting app's ApplicationInfo, which Android puts in every notification. */
        private const val EXTRA_APP_INFO = "android.appInfo"

        fun component(ctx: Context) = ComponentName(ctx, RideInfoListener::class.java)

        /** Has the rider turned on notification access for MotoDash? */
        fun allowed(ctx: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

        /** Android's notification-access switch for MotoDash (the list of apps on older phones). */
        fun openSettings(ctx: Context) {
            val detail = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(ctx).flattenToString()) else null
            val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            for (i in listOfNotNull(detail, list)) {
                try { ctx.startActivity(i); return } catch (_: Exception) {}
            }
        }

        /**
         * App info for MotoDash: on Android 13+ an app installed from a file (not a store) needs
         * ⋮ → "Allow restricted settings" there before its notification-access switch can be turned on.
         */
        fun openAppInfo(ctx: Context) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            } catch (_: Exception) {}
        }
    }
}
