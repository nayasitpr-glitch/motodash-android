// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash addition (PLAN 10.x): "Navigate with MotoDash" in the share sheet of Google Maps / Apple Maps.
package dev.zanderp.opencfmoto

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Takes the text a maps app shares (place name + link, a dropped pin, or a plain address). With our map
 * already running it goes straight there ([DashRemote]); otherwise [MainActivity] routes it like the
 * "Where to?" box: to Android Auto, or to the map hub on the phone. [MapsLink] reads the link. No UI of its own.
 */
class MapsShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty().take(MAX_CHARS)
        val subject = intent?.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.maps_share_empty, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Some apps send the place name only as the subject; keep it in front of the link.
        val shared = if (subject.isNotEmpty() && !text.contains(subject)) "$subject\n$text" else text
        val label = MapsLink.label(shared)
        LogBus.log("[SHARE] place shared from another app: $label")
        // Our map is already up (on the bike, or on the phone): hand it straight over. Going through
        // MainActivity would close a phone map that sits above it before the place arrives.
        if (GpxSession.active && DashRemote.isAvailable && DashRemote.submit(shared)) {
            Toast.makeText(this, getString(R.string.main_searching_dash, label), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(MainActivity.EXTRA_SHARED_PLACE, shared),
        )
        finish()
    }

    private companion object {
        const val MAX_CHARS = 1_000
    }
}
