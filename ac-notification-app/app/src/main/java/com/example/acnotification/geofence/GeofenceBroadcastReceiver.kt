package com.example.acnotification.geofence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.acnotification.climate.WinterMode
import com.example.acnotification.notification.NotificationHelper
import com.example.acnotification.util.AppLogger
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GeofenceBroadcastReceiver : BroadcastReceiver() {

    companion object {
        const val TAG = "GeofenceReceiver"
        const val ACTION_SIMULATE_ENTRY = "com.example.acnotification.ACTION_SIMULATE_GEOFENCE_ENTRY"
        private const val PREFS_NAME = "ac_notification_prefs"
        private const val RETRY_DELAY_MS = 3_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
        AppLogger.d(TAG, "[$ts] onReceive — action: ${intent.action}")

        // Simulated entry bypasses dwell — fires immediately for testing
        if (intent.action == ACTION_SIMULATE_ENTRY) {
            AppLogger.w(TAG, "[$ts] 🧪 SIMULATED entry — firing immediately (bypasses 60s dwell)")
            val pending = goAsync()
            Thread {
                try { checkAcStateAndNotify(context, ts) }
                finally { pending.finish() }
            }.start()
            return
        }

        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: run {
            AppLogger.e(TAG, "[$ts] ❌ NULL geofencing event")
            return
        }

        if (geofencingEvent.hasError()) {
            val errorCode = geofencingEvent.errorCode
            val errorMsg = GeofenceStatusCodes.getStatusCodeString(errorCode)
            AppLogger.e(TAG, "[$ts] ❌ Geofencing ERROR code=$errorCode → $errorMsg")
            when (errorCode) {
                GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE ->
                    AppLogger.e(TAG, "[$ts] CAUSE: GPS/Location OFF or Play Services not initialised")
                GeofenceStatusCodes.GEOFENCE_TOO_MANY_GEOFENCES ->
                    AppLogger.e(TAG, "[$ts] CAUSE: System limit (>100 geofences) exceeded")
                GeofenceStatusCodes.GEOFENCE_TOO_MANY_PENDING_INTENTS ->
                    AppLogger.e(TAG, "[$ts] CAUSE: Too many PendingIntents (>5)")
            }
            return
        }

        val transitionType = geofencingEvent.geofenceTransition
        val transitionName = when (transitionType) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "ENTER"
            Geofence.GEOFENCE_TRANSITION_EXIT  -> "EXIT"
            Geofence.GEOFENCE_TRANSITION_DWELL -> "DWELL"
            else -> "UNKNOWN($transitionType)"
        }
        val loc = geofencingEvent.triggeringLocation
        AppLogger.i(TAG, "[$ts] 📍 $transitionName | lat=${loc?.latitude}, lng=${loc?.longitude}, acc=${loc?.accuracy}m")

        when (transitionType) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> {
                // Check action cooldown
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val lastActionTime = prefs.getLong("last_action_time", 0L)
                val cooldownMillis = 30 * 60 * 1000L // 30 minutes
                val elapsed = System.currentTimeMillis() - lastActionTime
                
                if (elapsed < cooldownMillis) {
                    val minutesLeft = ((cooldownMillis - elapsed) / 60_000).toInt()
                    AppLogger.i(TAG, "[$ts] ⏱ COOLDOWN active — user clicked Turn on AC ${30 - minutesLeft}m ago. ${minutesLeft}m remaining. Skipping notification.")
                    return
                }

                // Normal execution
                AppLogger.i(TAG, "[$ts] ✅ ENTER detected — starting AC status check...")
                val pending = goAsync()
                Thread {
                    try { checkAcStateAndNotify(context, ts) }
                    finally { pending.finish() }
                }.start()
            }
            Geofence.GEOFENCE_TRANSITION_EXIT -> {
                AppLogger.i(TAG, "[$ts] 🚪 EXIT detected")
            }
            else -> AppLogger.d(TAG, "[$ts] Ignoring transition: $transitionName")
        }
    }

    /**
     * Quietly calls /api/v1/ac/status on the home server before showing anything.
     * If AC is on  → shows "welcome home, already cool" notification.
     * If AC is off → shows "turn on AC?" notification with action button.
     * If the server is on but gives no AC state → the "turn on AC?" notification, noting the state is unknown.
     * If the server is off (checked twice) → no prompt, since its button could not work; only a silent notice.
     */
    private fun checkAcStateAndNotify(context: Context, ts: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Winter Mode "No notification" overrides everything else, the winter temperature included
        if (!WinterMode.plan(prefs).notifyOnArrival) {
            AppLogger.i(TAG, "[$ts] ⛄ Winter Mode is set to No notification — arrival stays silent")
            return
        }
        val webhookUrl = prefs.getString("webhook_url", null)
        val apiKey = prefs.getString("api_key", null)

        if (webhookUrl.isNullOrBlank()) {
            AppLogger.w(TAG, "[$ts] No webhook URL — showing notification directly")
            NotificationHelper.showACNotification(context)
            return
        }

        // Derive base URL: strip trailing /api/v1/ac/trigger if present
        val baseUrl = webhookUrl.substringBefore("/api/v1/")
        val statusUrl = "$baseUrl/api/v1/ac/status"
        AppLogger.i(TAG, "[$ts] 🔍 Quietly checking the server: GET $statusUrl")

        var probe = ServerProbe.check(statusUrl, apiKey)
        if (probe is ServerProbe.Off) {
            // One quiet retry: a single miss can be a brief network drop on the way home
            AppLogger.w(TAG, "[$ts] Server looks off (${probe.reason}) — checking once more in ${RETRY_DELAY_MS / 1000}s")
            Thread.sleep(RETRY_DELAY_MS)
            probe = ServerProbe.check(statusUrl, apiKey)
        }

        when (probe) {
            is ServerProbe.AcState -> {
                AppLogger.i(TAG, "[$ts] AC status response: ac_on=${probe.acOn}, source=${probe.source}")
                NotificationHelper.clearServerOffNotice(context)
                if (probe.acOn) {
                    AppLogger.i(TAG, "[$ts] ❄️ AC already ON → showing 'house is cool' notification")
                    NotificationHelper.showAlreadyCoolNotification(context)
                } else {
                    AppLogger.i(TAG, "[$ts] 🔴 AC is OFF → showing 'turn on AC' notification")
                    NotificationHelper.showACNotification(context)
                }
            }
            is ServerProbe.Unverified -> {
                AppLogger.w(TAG, "[$ts] Server is on but gave no AC state (${probe.reason}) — prompting without it")
                NotificationHelper.clearServerOffNotice(context)
                NotificationHelper.showACNotification(context, serverReachable = false)
            }
            is ServerProbe.Off -> {
                AppLogger.w(TAG, "[$ts] 🔌 Server is off (${probe.reason}) — no Turn on AC prompt, silent notice only")
                NotificationHelper.showServerOffNotice(context)
            }
        }
    }
}

