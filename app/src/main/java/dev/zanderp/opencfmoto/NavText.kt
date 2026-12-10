// SPDX-License-Identifier: AGPL-3.0-or-later
// MotoDash (fork of OpenCfMoto / RideScreen AA): new file, PLAN 8.4 Thai translation.
package dev.zanderp.opencfmoto

import android.content.Context
import android.content.res.Resources

/**
 * Localized text for code that has no Context of its own (GpxNav turn cues, spoken
 * distances). Set from the Application, so it follows the app language.
 */
object NavText {
    @Volatile private var res: Resources? = null

    fun init(context: Context) {
        res = context.applicationContext.resources
    }

    /** The string [id] in the app language, formatted with [args]; "" before [init]. */
    fun t(id: Int, vararg args: Any): String {
        val r = res ?: return ""
        return if (args.isEmpty()) r.getString(id) else r.getString(id, *args)
    }

    /** Display name of a nearby-search category; [label] stays the English key in data. */
    fun poi(label: String): String = when (label) {
        "Fuel" -> t(R.string.poi_fuel)
        "Cafe" -> t(R.string.poi_cafe)
        "Food" -> t(R.string.poi_food)
        "Parking" -> t(R.string.poi_parking)
        "Hotel" -> t(R.string.poi_hotel)
        "ATM" -> t(R.string.poi_atm)
        "Hospital" -> t(R.string.poi_hospital)
        "Viewpoint" -> t(R.string.poi_viewpoint)
        else -> label
    }.ifEmpty { label }
}
