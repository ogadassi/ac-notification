package com.example.acnotification.geofence

import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ServerProbeTest {

    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(1, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .build()

    @Test
    fun ngrokOfflinePageMeansOff() {
        assertTrue(ServerProbe.fromHttpError(404, "ERR_NGROK_3200") is ServerProbe.Off)
    }

    @Test
    fun gatewayErrorsMeanOff() {
        listOf(404, 502, 503, 504).forEach { code ->
            assertTrue("HTTP $code", ServerProbe.fromHttpError(code, null) is ServerProbe.Off)
        }
    }

    @Test
    fun serverErrorsMeanItIsOn() {
        listOf(400, 401, 403, 500).forEach { code ->
            assertTrue("HTTP $code", ServerProbe.fromHttpError(code, null) is ServerProbe.Unverified)
        }
    }

    @Test
    fun failureBeforeTheRequestWentOutMeansOff() {
        assertTrue(ServerProbe.fromFailure(ConnectException("refused"), requestSent = false) is ServerProbe.Off)
    }

    @Test
    fun timeoutAfterTheRequestWentOutMeansItIsOn() {
        assertTrue(ServerProbe.fromFailure(SocketTimeoutException("timeout"), requestSent = true) is ServerProbe.Unverified)
    }

    @Test
    fun closedPortIsOff() {
        val port = ServerSocket(0).use { it.localPort }
        val probe = ServerProbe.check("http://127.0.0.1:$port/api/v1/ac/status", "key", fastClient)
        assertTrue(probe.toString(), probe is ServerProbe.Off)
    }

    @Test
    fun malformedUrlIsOff() {
        val probe = ServerProbe.check("not a url/api/v1/ac/status", "key", fastClient)
        assertTrue(probe.toString(), probe is ServerProbe.Off)
    }

    @Test
    fun tunnelOfflineAnswerIsOff() {
        val probe = probeAgainst(
            "HTTP/1.1 404 Not Found\r\nngrok-error-code: ERR_NGROK_3200\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        )
        assertTrue(probe.toString(), probe is ServerProbe.Off)
    }

    @Test
    fun unauthorizedAnswerIsOn() {
        val probe = probeAgainst("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        assertTrue(probe.toString(), probe is ServerProbe.Unverified)
    }

    @Test
    fun silentServerIsOnButUnverified() {
        val probe = probeAgainst(reply = null)
        assertTrue(probe.toString(), probe is ServerProbe.Unverified)
    }

    /** Runs a one-request server on a free local port that sends [reply], or nothing at all when it is null. */
    private fun probeAgainst(reply: String?): ServerProbe = ServerSocket(0).use { server ->
        val worker = thread {
            server.accept().use { socket ->
                val input = socket.getInputStream().bufferedReader()
                while (input.readLine()?.isNotEmpty() == true) Unit
                if (reply != null) socket.getOutputStream().apply { write(reply.toByteArray()); flush() }
                else Thread.sleep(1_000)
            }
        }
        val probe = ServerProbe.check("http://127.0.0.1:${server.localPort}/api/v1/ac/status", "key", fastClient)
        worker.join(2_000)
        probe
    }
}
