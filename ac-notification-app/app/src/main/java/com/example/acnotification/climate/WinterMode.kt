package com.example.acnotification.climate

import android.content.SharedPreferences
import java.time.LocalDate

/**
 * Winter Mode: what the app does when you arrive home in winter.
 *
 * - Behavior [BEHAVIOR_HEAT]: the arrival notification offers to heat, and turning the AC on uses Heat at the
 *   winter temperature (kept apart from the summer temperature).
 * - Behavior [BEHAVIOR_SILENT]: arriving home shows nothing; the manual controls keep cooling as in summer.
 * - With [KEY_AUTO] on, Winter Mode follows the calendar (November to March) instead of the manual switch.
 */
object WinterMode {
    const val KEY_ENABLED = "winter_mode"
    const val KEY_AUTO = "winter_auto"
    const val KEY_BEHAVIOR = "winter_behavior"
    const val KEY_TEMP = "winter_temp"
    private const val KEY_SUMMER_TEMP = "target_temp"

    const val BEHAVIOR_HEAT = "heat"
    const val BEHAVIOR_SILENT = "silent"

    const val DEFAULT_WINTER_TEMP = 24
    const val DEFAULT_SUMMER_TEMP = 22
    const val MIN_TEMP = 16
    const val MAX_TEMP = 30

    private val WINTER_MONTHS = setOf(11, 12, 1, 2, 3)

    /** What turning the AC on, and arriving home, should do right now. */
    data class Plan(
        val winter: Boolean,
        val behavior: String,
        val heating: Boolean,
        val notifyOnArrival: Boolean,
        val mode: String,
        val targetTemp: Int,
    )

    fun isWinterMonth(month: Int): Boolean = month in WINTER_MONTHS

    /** Pure rules, kept apart from SharedPreferences so they can be unit tested. */
    fun plan(
        manualOn: Boolean,
        auto: Boolean,
        behavior: String?,
        winterTemp: Int,
        summerTemp: Int,
        month: Int,
    ): Plan {
        val winter = if (auto) isWinterMonth(month) else manualOn
        val cleanBehavior = if (behavior == BEHAVIOR_SILENT) BEHAVIOR_SILENT else BEHAVIOR_HEAT
        val heating = winter && cleanBehavior == BEHAVIOR_HEAT
        // "No notification" wins over everything else: no temperature setting brings the arrival prompt back
        val notify = !(winter && cleanBehavior == BEHAVIOR_SILENT)
        return Plan(
            winter = winter,
            behavior = cleanBehavior,
            heating = heating,
            notifyOnArrival = notify,
            mode = if (heating) "heat" else "cool",
            targetTemp = (if (heating) winterTemp else summerTemp).coerceIn(MIN_TEMP, MAX_TEMP),
        )
    }

    fun plan(prefs: SharedPreferences, today: LocalDate = LocalDate.now()): Plan = plan(
        manualOn = prefs.getBoolean(KEY_ENABLED, false),
        auto = prefs.getBoolean(KEY_AUTO, false),
        behavior = prefs.getString(KEY_BEHAVIOR, BEHAVIOR_HEAT),
        winterTemp = prefs.getInt(KEY_TEMP, DEFAULT_WINTER_TEMP),
        summerTemp = prefs.getInt(KEY_SUMMER_TEMP, DEFAULT_SUMMER_TEMP),
        month = today.monthValue,
    )

    /**
     * True when the server answered a heat request without confirming Heat. Servers older than Winter Mode
     * ignore the requested mode and always cool, and their reply has no "mode" field.
     */
    fun serverIgnoredHeat(requestedMode: String, responseBody: String?): Boolean {
        if (requestedMode != "heat") return false
        // A plain match rather than org.json, which is only a stub in local unit tests
        return !HEAT_REPLY.containsMatchIn(responseBody.orEmpty())
    }

    private val HEAT_REPLY = Regex("\"mode\"\\s*:\\s*\"heat\"", RegexOption.IGNORE_CASE)
}
