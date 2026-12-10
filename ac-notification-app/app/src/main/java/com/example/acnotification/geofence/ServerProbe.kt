package com.example.acnotification.geofence

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the quiet server check on arrival learned, before any notification is shown.
 * Only [Off] stops the Turn on AC prompt: the server is on whenever something of its own answered.
 */
sealed interface ServerProbe {

    /** The server answered with the AC state. */
    data class AcState(val acOn: Boolean, val source: String) : ServerProbe

    /** The request reached the server but no AC state came back (wrong key, a server error, too slow). */
    data class Unverified(val reason: String) : ServerProbe

    /** Nothing of the server's answered: the PC, the server or its ngrok tunnel is down, or the phone is offline. */
    data class Off(val reason: String) : ServerProbe

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        // /api/v1/ac/status itself never sends these: 404 is ngrok's "endpoint offline" page, 502-504 a dead upstream
        private val NOT_FROM_SERVER = setOf(404, 502, 503, 504)

        /** One GET of the server's AC status. Blocks, so call it off the main thread. */
        fun check(statusUrl: String, apiKey: String?, client: OkHttpClient = defaultClient): ServerProbe {
            val requestSent = AtomicBoolean(false)
            return try {
                val tracked = client.newBuilder()
                    .eventListener(object : EventListener() {
                        override fun requestHeadersEnd(call: Call, request: Request) = requestSent.set(true)
                    })
                    .build()
                val request = Request.Builder()
                    .url(statusUrl)
                    .get()
                    .apply {
                        if (!apiKey.isNullOrBlank()) addHeader("X-API-Key", apiKey)
                        addHeader("ngrok-skip-browser-warning", "true")
                    }
                    .build()
                tracked.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) parseStatus(resp.body?.string())
                    else fromHttpError(resp.code, resp.header("ngrok-error-code"))
                }
            } catch (e: Exception) {
                fromFailure(e, requestSent.get())
            }
        }

        /** ngrok tags the error pages it serves for a server that is down (ERR_NGROK_3200 offline, 8012 nothing behind it). */
        fun fromHttpError(code: Int, ngrokErrorCode: String?): ServerProbe = when {
            !ngrokErrorCode.isNullOrBlank() -> Off("the tunnel answered $ngrokErrorCode (HTTP $code)")
            code in NOT_FROM_SERVER -> Off("HTTP $code, not from the server")
            else -> Unverified("the server answered HTTP $code")
        }

        /** A request that never went out could not reach the server; one that went out and got no answer did. */
        fun fromFailure(e: Exception, requestSent: Boolean): ServerProbe =
            if (requestSent) Unverified("no answer in time: ${e.javaClass.simpleName} ${e.message}")
            else Off("could not connect: ${e.javaClass.simpleName} ${e.message}")

        private fun parseStatus(body: String?): ServerProbe = try {
            val json = JSONObject(body.orEmpty())
            AcState(
                acOn = json.optBoolean("success", false) && json.optBoolean("ac_on", false),
                source = json.optString("source", "unknown")
            )
        } catch (e: Exception) {
            Unverified("unreadable answer: ${e.message}")
        }
    }
}
