package studio.cluvex.aether.core

import android.os.SystemClock
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Waits until the engine's SOCKS5 listener is actually serving traffic (Aether 1.7.0).
 *
 * `libaether.so` binds `127.0.0.1:1819` in `Listeners::bind` ~0.3 s after spawn — BEFORE
 * endpoint scanning and tunnel establishment — and only accepts SOCKS5 greetings once
 * `socks::serve` starts (`[+] socks5 server listening on ...`). Waiting on TCP connect
 * alone (`PortProbe.awaitOpen`) falsely declared the engine ready at 0.3 s and discarded
 * its scan budget.
 */
object EngineReadiness {

    private const val TAG = "ready"
    private const val GREET_TIMEOUT_MS = 1_500
    private const val POLL_MS = 150L
    private const val BLIND_PROBE_EVERY_MS = 2_000L

    sealed class Outcome {
        data object Ready : Outcome()
        data class ProcessExited(val exitCode: Int?) : Outcome()
        data class AbandonedByBrain(val reason: String) : Outcome()
        data object TimedOut : Outcome()
    }

    suspend fun await(
        host: String,
        port: Int,
        timeoutMs: Long,
        isAlive: () -> Boolean,
        isServingLogSeen: () -> Boolean,
        exitCode: () -> Int? = { null },
        abandonReason: ((elapsedMs: Long) -> String?)? = null,
    ): Outcome = withContext(Dispatchers.IO) {
        val start = monotonicMs()
        val deadline = start + timeoutMs.coerceAtLeast(1_000L)
        var lastBlindProbe = 0L

        while (monotonicMs() < deadline) {
            if (!isAlive()) {
                return@withContext Outcome.ProcessExited(exitCode())
            }
            val now = monotonicMs()
            val elapsed = now - start
            abandonReason?.invoke(elapsed)?.let { why ->
                return@withContext Outcome.AbandonedByBrain(why)
            }

            val logSeen = isServingLogSeen()
            val dueBlindProbe = now - lastBlindProbe >= BLIND_PROBE_EVERY_MS
            if (logSeen || dueBlindProbe) {
                lastBlindProbe = now
                if (socksReady(host, port)) {
                    DiagnosticsLog.i(
                        TAG,
                        "SOCKS5 $host:$port serving after ${monotonicMs() - start}ms (logMarker=$logSeen)",
                    )
                    return@withContext Outcome.Ready
                }
            }
            delay(POLL_MS)
        }
        if (!isAlive()) Outcome.ProcessExited(exitCode()) else Outcome.TimedOut
    }

    /** Sends a real SOCKS5 no-auth greeting (`05 01 00`) and verifies `05 00`. */
    fun socksReady(host: String, port: Int, timeoutMs: Int = GREET_TIMEOUT_MS): Boolean =
        runCatching {
            Socket().use { s ->
                s.soTimeout = timeoutMs
                s.connect(InetSocketAddress(host, port), timeoutMs)
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val ver = inp.read()
                val method = inp.read()
                ver == 0x05 && method == 0x00
            }
        }.getOrDefault(false)

    private fun monotonicMs(): Long =
        runCatching { SystemClock.elapsedRealtime().takeIf { it > 0L } }.getOrNull()
            ?: (System.nanoTime() / 1_000_000L)
}
