// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Starts [BikeWatchService]'s low-power wait at the moments upstream didn't: after the phone
 * restarts or the app is updated (this receiver), and when the app is opened before the bike is on
 * ([MainActivity.maybeAutoConnect]). Upstream only started it 20 min after a ride that had
 * connected, so a fresh install, a reboot or a swiped-away app meant opening the app by hand.
 */
class BikeWaitStarter : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val why = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "phone restarted"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "app updated"
            else -> return
        }
        startLongWait(context, why)
    }

    companion object {
        /** Wait for the saved bike's Wi-Fi in the background, if the rider wants auto-connect. */
        fun startLongWait(ctx: Context, why: String): Boolean {
            if (!AppSettings.autoConnect(ctx) || !AppSettings.waitForBike(ctx)) return false
            if (BikeMemory.lastQr(ctx) == null) return false
            if (BikeWatchService.running || AndroidAutoService.isRunning) return false
            LogBus.log("[WATCH] $why — waiting for the bike's Wi-Fi in the background")
            return BikeWatchService.start(ctx, BikeWatchService.Mode.LONG)
        }
    }
}
