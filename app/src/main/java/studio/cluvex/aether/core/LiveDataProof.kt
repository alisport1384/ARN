package studio.cluvex.aether.core

import android.os.SystemClock
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

/**
 * Always-on Smart Connection Gate (Aether 1.7.0).
 *
 * Proves that bidirectional application-layer HTTP bytes actually traverse the SOCKS5
 * tunnel before `Connected` / `trafficReady = true` is announced.
 *
 * Design guarantees:
 *  - Never depends on UDP DNS: target 1 (`1.1.1.1:80`, SOCKS5 IPv4 `ATYP=0x01`) works
 *    even when UDP inside or behind the tunnel (e.g. TCP-only Psiphon `:1821` or Xray)
 *    is unavailable, while targets 2 and 3 exercise SOCKS5 `ATYP=0x03` remote domain
 *    resolution.
 *  - Races all targets concurrently per round and returns the instant ANY target returns
 *    a valid HTTP status line (`HTTP/1.x 2xx|3xx|4xx`).
 */
object LiveDataProof {

    private const val TAG = "gate"

    data class Target(
        val label: String,
        val connectHost: String,
        val port: Int,
        val hostHeader: String,
        val path: String,
        val literalIpv4: ByteArray? = null,
    )

    data class Verdict(
        val ok: Boolean,
        val target: String,
        val rttMs: Long,
        val detail: String,
    )

    internal val DEFAULT_TARGETS: List<Target> = listOf(
        Target(
            label = "cloudflare-ip",
            connectHost = "1.1.1.1",
            port = 80,
            hostHeader = "one.one.one.one",
            path = "/cdn-cgi/trace",
            literalIpv4 = byteArrayOf(1, 1, 1, 1),
        ),
        Target(
            label = "gstatic-204",
            connectHost = "www.gstatic.com",
            port = 80,
            hostHeader = "www.gstatic.com",
            path = "/generate_204",
        ),
        Target(
            label = "cloudflare-cp",
            connectHost = "cp.cloudflare.com",
            port = 80,
            hostHeader = "cp.cloudflare.com",
            path = "/generate_204",
        ),
    )

    suspend fun prove(
        socksHost: String,
        socksPort: Int,
        budgetMs: Long = 14_000L,
        perTryTimeoutMs: Int = 5_500,
        isAlive: () -> Boolean = { true },
        targets: List<Target> = DEFAULT_TARGETS,
    ): Verdict = withContext(Dispatchers.IO) {
        val started = monotonicMs()
        val deadline = started + budgetMs.coerceAtLeast(2_500L)
        var round = 0
        var lastFailure = "no response"

        while (monotonicMs() < deadline) {
            if (!isAlive()) {
                return@withContext Verdict(false, "engine", monotonicMs() - started, "engine exited")
            }
            round++
            val remaining = (deadline - monotonicMs()).coerceAtLeast(1_200L)
            val tryTimeout = minOf(perTryTimeoutMs.toLong(), remaining).toInt().coerceAtLeast(1_000)

            val roundWinner = raceOnce(socksHost, socksPort, tryTimeout, targets)
            if (roundWinner.ok) {
                DiagnosticsLog.i(
                    TAG,
                    "live data proven via ${roundWinner.target} in ${roundWinner.rttMs}ms (round $round)",
                )
                return@withContext roundWinner
            }
            lastFailure = roundWinner.detail
            if (monotonicMs() + 450L >= deadline) break
            delay(350L)
        }

        val total = monotonicMs() - started
        DiagnosticsLog.w(TAG, "no live data after ${total}ms ($round round(s)): $lastFailure")
        Verdict(false, "none", total, lastFailure)
    }

    private suspend fun raceOnce(
        socksHost: String,
        socksPort: Int,
        timeoutMs: Int,
        targets: List<Target>,
    ): Verdict = coroutineScope {
        val winner = CompletableDeferred<Verdict>()
        val jobs = supervisorScope {
            val deferreds = targets.map { target ->
                async(Dispatchers.IO) {
                    val v = probeSingle(socksHost, socksPort, target, timeoutMs)
                    if (v.ok) winner.complete(v)
                    v
                }
            }
            async {
                val results = deferreds.map { runCatching { it.await() }.getOrNull() }
                if (!winner.isCompleted) {
                    val detail = results.filterNotNull().joinToString("; ") { "${it.target}:${it.detail}" }
                        .ifBlank { "all probes failed" }
                    winner.complete(Verdict(false, "none", 0L, detail))
                }
            }
            deferreds
        }
        val result = winner.await()
        jobs.forEach { it.cancel() }
        result
    }

    internal fun probeSingle(
        socksHost: String,
        socksPort: Int,
        target: Target,
        timeoutMs: Int,
    ): Verdict {
        val t0 = monotonicMs()
        return try {
            Socket().use { s ->
                s.soTimeout = timeoutMs
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(socksHost, socksPort), timeoutMs)
                val out = s.getOutputStream()
                val inp = s.getInputStream()

                // 1) SOCKS5 greeting
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val greet = readExact(inp, 2)
                if (greet[0] != 0x05.toByte() || greet[1] != 0x00.toByte()) {
                    return Verdict(false, target.label, monotonicMs() - t0, "bad socks greet")
                }

                // 2) SOCKS5 CONNECT
                val req = if (target.literalIpv4 != null) {
                    byteArrayOf(
                        0x05, 0x01, 0x00, 0x01,
                        target.literalIpv4[0],
                        target.literalIpv4[1],
                        target.literalIpv4[2],
                        target.literalIpv4[3],
                        ((target.port ushr 8) and 0xFF).toByte(),
                        (target.port and 0xFF).toByte(),
                    )
                } else {
                    val hostBytes = target.connectHost.toByteArray(Charsets.US_ASCII)
                    ByteArray(4 + 1 + hostBytes.size + 2).also { b ->
                        b[0] = 0x05
                        b[1] = 0x01
                        b[2] = 0x00
                        b[3] = 0x03
                        b[4] = hostBytes.size.toByte()
                        System.arraycopy(hostBytes, 0, b, 5, hostBytes.size)
                        b[5 + hostBytes.size] = ((target.port ushr 8) and 0xFF).toByte()
                        b[6 + hostBytes.size] = (target.port and 0xFF).toByte()
                    }
                }
                out.write(req)
                out.flush()

                val head = readExact(inp, 4)
                if (head[0] != 0x05.toByte() || head[1] != 0x00.toByte()) {
                    return Verdict(
                        false,
                        target.label,
                        monotonicMs() - t0,
                        "socks rep=${head[1].toInt() and 0xFF}",
                    )
                }
                when (head[3].toInt() and 0xFF) {
                    0x01 -> readExact(inp, 4 + 2)
                    0x03 -> {
                        val len = readExact(inp, 1)[0].toInt() and 0xFF
                        readExact(inp, len + 2)
                    }
                    0x04 -> readExact(inp, 16 + 2)
                    else -> return Verdict(false, target.label, monotonicMs() - t0, "unknown atyp")
                }

                // 3) Minimal HTTP/1.1 GET -> prove real response status line arrives
                val http = buildString {
                    append("GET ").append(target.path).append(" HTTP/1.1\r\n")
                    append("Host: ").append(target.hostHeader).append("\r\n")
                    append("User-Agent: curl/8.7.1\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(http.toByteArray(Charsets.US_ASCII))
                out.flush()

                val buf = ByteArray(128)
                var total = 0
                while (total < buf.size) {
                    val n = inp.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                    if (total >= 12 && hasNewline(buf, total)) break
                }
                if (total < 12) {
                    return Verdict(false, target.label, monotonicMs() - t0, "eof ($total B)")
                }
                val line = String(buf, 0, total, Charsets.ISO_8859_1)
                    .lineSequence()
                    .firstOrNull()
                    ?.trim()
                    .orEmpty()
                val code = parseHttpStatus(line)
                if (code in 200..499) {
                    Verdict(true, target.label, monotonicMs() - t0, "HTTP $code")
                } else {
                    Verdict(false, target.label, monotonicMs() - t0, "unexpected '$line'")
                }
            }
        } catch (t: Throwable) {
            Verdict(false, target.label, monotonicMs() - t0, t.javaClass.simpleName)
        }
    }

    private fun parseHttpStatus(statusLine: String): Int {
        if (!statusLine.startsWith("HTTP/1.")) return -1
        val parts = statusLine.split(' ')
        if (parts.size < 2) return -1
        return parts[1].toIntOrNull() ?: -1
    }

    private fun hasNewline(buf: ByteArray, len: Int): Boolean {
        for (i in 0 until len) {
            if (buf[i] == '\n'.toByte()) return true
        }
        return false
    }

    private fun readExact(inp: InputStream, n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = inp.read(out, off, n - off)
            if (r < 0) throw java.io.EOFException("short read ($off/$n)")
            off += r
        }
        return out
    }

    private fun monotonicMs(): Long =
        runCatching { SystemClock.elapsedRealtime().takeIf { it > 0L } }.getOrNull()
            ?: (System.nanoTime() / 1_000_000L)
}
