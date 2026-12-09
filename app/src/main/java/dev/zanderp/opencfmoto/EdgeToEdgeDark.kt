// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of a RideScreen AA / OpenCfMoto fork. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/**
 * MotoDash: edge-to-edge with light status / navigation bar icons in every system theme. The app is dark either
 * way, but the default enableEdgeToEdge() follows the phone's theme and turned the icons dark (nearly invisible
 * on our background) when the phone is in light mode.
 */
fun ComponentActivity.enableEdgeToEdgeDark() = enableEdgeToEdge(
    statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
)
