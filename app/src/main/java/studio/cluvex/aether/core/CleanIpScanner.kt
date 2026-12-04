package studio.cluvex.aether.core

import android.os.SystemClock
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Cloudflare Clean-IP Scanner (Aether 1.7.0).
 *
 * Scans official Cloudflare edge /24 blocks from the user's raw network in three phases:
 *  - Phase 1: TCP + TLS SNI handshake + `GET /cdn-cgi/trace` (`colo=` datacenter proof).
 *  - Phase 1.5: 1.5 s idle-hold + second HTTP request on the SAME TLS stream to catch
 *    Iranian stateful DPI boxes that reset idle CDN connections after ~1 second, plus
 *    neighboring IP expansion around verified clean subnets.
 *  - Phase 2: Short HTTPS download throughput measurement (`speed.cloudflare.com/__down`)
 *    on the top survivors to rank by real throughput as well as latency.
 */
object CleanIpScanner {

    private const val TAG = "clean-ip"
    private const val CONNECT_TIMEOUT_MS = 1_500
    private const val READ_TIMEOUT_MS = 2_000
    private const val SPEED_TIMEOUT_MS = 4_000
    private const val SPEED_BYTES = 100_000
    private const val CONCURRENCY = 20

    data class CleanEndpoint(
        val ip: String,
        val port: Int,
        val latencyMs: Long,
        val colo: String,
        val downloadKbps: Long = 0L,
    )

    data class Progress(
        val phase: String,
        val checked: Int,
        val total: Int,
        val found: Int,
        val best: CleanEndpoint?,
    )

    private val CLOUDFLARE_PREFIXES = listOf(
        "104.16", "104.17", "104.18", "104.19", "104.20", "104.21", "104.22", "104.24",
        "104.25", "104.26", "104.27",
        "162.159",
        "172.64", "172.65", "172.66", "172.67",
        "188.114",
        "198.41",
    )

    private val DEFAULT_SNIS = listOf(
        "speed.cloudflare.com",
        "www.cloudflare.com",
        "workers.dev",
        "pages.dev",
    )

    suspend fun scan(
        targetHost: String? = null,
        port: Int = 443,
        tls: Boolean = true,
        sampleCount: Int = 72,
        maxResults: Int = 5,
        onProgress: (Progress) -> Unit = {},
    ): List<CleanEndpoint> = withContext(Dispatchers.IO) {
        val candidates = generateCandidates(sampleCount)
        val sem = Semaphore(CONCURRENCY)
        val found = ArrayList<CleanEndpoint>()
        val lock = Any()
        var checked = 0

        // Phase 1: fast /cdn-cgi/trace sweep
        coroutineScope {
            candidates.mapIndexed { idx, ip ->
                async {
                    ensureActive()
                    val sni = targetHost?.takeIf { it.isNotBlank() }
                        ?: DEFAULT_SNIS[idx % DEFAULT_SNIS.size]
                    val hit = sem.withPermit {
                        ensureActive()
                        probeTrace(ip, port, sni, tls, holdIdle = false)
                    }
                    synchronized(lock) {
                        checked++
                        if (hit != null) found += hit
                        val best = found.minByOrNull { it.latencyMs }
                        onProgress(
                            Progress(
                                phase = "فاز ۱: بررسی اولیه کلودفلر ($checked/${candidates.size})",
                                checked = checked,
                                total = candidates.size,
                                found = found.size,
                                best = best,
                            ),
                        )
                    }
                }
            }.awaitAll()
        }

        if (found.isEmpty()) {
            DiagnosticsLog.w(TAG, "phase 1 found 0 clean Cloudflare IPs out of ${candidates.size}")
            return@withContext emptyList()
        }

        // Expand ±2 neighbor IPs around top 4 clean hits + run Phase 1.5 DPI idle-hold check
        val seedTop = found.sortedBy { it.latencyMs }.take(6)
        val phase15Pool = LinkedHashSet<String>()
        seedTop.forEach { ep ->
            phase15Pool += ep.ip
            neighborsOf(ep.ip).forEach { phase15Pool += it }
        }

        val verified = ArrayList<CleanEndpoint>()
        var p15Done = 0
        val p15Total = phase15Pool.size
        coroutineScope {
            phase15Pool.mapIndexed { idx, ip ->
                async {
                    ensureActive()
                    val sni = targetHost?.takeIf { it.isNotBlank() }
                        ?: DEFAULT_SNIS[idx % DEFAULT_SNIS.size]
                    val stable = sem.withPermit {
                        ensureActive()
                        probeTrace(ip, port, sni, tls, holdIdle = true)
                    }
                    synchronized(lock) {
                        p15Done++
                        if (stable != null) verified += stable
                        onProgress(
                            Progress(
                                phase = "فاز ۱.۵: تست پایداری در برابر DPI ($p15Done/$p15Total)",
                                checked = p15Done,
                                total = p15Total,
                                found = verified.size,
                                best = verified.minByOrNull { it.latencyMs },
                            ),
                        )
                    }
                }
            }.awaitAll()
        }

        val finalists = (if (verified.isNotEmpty()) verified else seedTop)
            .distinctBy { it.ip }
            .sortedBy { it.latencyMs }
            .take(maxResults.coerceAtLeast(3))

        // Phase 2: micro-download throughput measurement on top finalists
        val ranked = ArrayList<CleanEndpoint>(finalists.size)
        for ((i, ep) in finalists.withIndex()) {
            ensureActive()
            onProgress(
                Progress(
                    phase = "فاز ۲: تست سرعت دانلود (${i + 1}/${finalists.size})",
                    checked = i,
                    total = finalists.size,
                    found = finalists.size,
                    best = ranked.firstOrNull() ?: ep,
                ),
            )
            val kbps = if (tls) measureDownloadKbps(ep.ip, ep.port) else 0L
            ranked += ep.copy(downloadKbps = kbps)
        }

        val sorted = ranked.sortedWith(
            compareByDescending<CleanEndpoint> { it.downloadKbps > 0L }
                .thenByDescending { it.downloadKbps / 250L } // group within ~250 KB/s bands
                .thenBy { it.latencyMs },
        ).take(maxResults)

        DiagnosticsLog.i(
            TAG,
            "clean-ip scan complete: ${sorted.size} winner(s), best=${sorted.firstOrNull()?.let { "${it.ip} (${it.colo}, ${it.latencyMs}ms, ${it.downloadKbps}KB/s)" }}",
        )
        sorted
    }

    private suspend fun probeTrace(
        ip: String,
        port: Int,
        sni: String,
        tls: Boolean,
        holdIdle: Boolean,
    ): CleanEndpoint? {
        val t0 = monotonicMs()
        return try {
            Socket().use { raw ->
                raw.soTimeout = READ_TIMEOUT_MS
                raw.tcpNoDelay = true
                raw.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)

                if (tls) {
                    val sslCtx = SSLContext.getInstance("TLS")
                    sslCtx.init(null, null, null)
                    (sslCtx.socketFactory.createSocket(raw, sni, port, true) as SSLSocket).use { ssl ->
                        ssl.soTimeout = READ_TIMEOUT_MS
                        ssl.sslParameters = ssl.sslParameters.apply {
                            serverNames = listOf(SNIHostName(sni))
                        }
                        ssl.startHandshake()
                        val rtt = (monotonicMs() - t0).coerceAtLeast(1L)
                        val colo = exchangeTrace(ssl.inputStream, ssl.outputStream, sni, keepAlive = holdIdle)
                            ?: return null
                        if (holdIdle) {
                            delay(1_400L)
                            exchangeTrace(ssl.inputStream, ssl.outputStream, sni, keepAlive = false)
                                ?: return null
                        }
                        CleanEndpoint(ip = ip, port = port, latencyMs = rtt, colo = colo)
                    }
                } else {
                    val rtt = (monotonicMs() - t0).coerceAtLeast(1L)
                    val colo = exchangeTrace(raw.getInputStream(), raw.getOutputStream(), sni, keepAlive = holdIdle)
                        ?: return null
                    if (holdIdle) {
                        delay(1_400L)
                        exchangeTrace(raw.getInputStream(), raw.getOutputStream(), sni, keepAlive = false)
                            ?: return null
                    }
                    CleanEndpoint(ip = ip, port = port, latencyMs = rtt, colo = colo)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun exchangeTrace(
        inp: InputStream,
        out: java.io.OutputStream,
        host: String,
        keepAlive: Boolean,
    ): String? {
        val conn = if (keepAlive) "keep-alive" else "close"
        val req = "GET /cdn-cgi/trace HTTP/1.1\r\n" +
            "Host: $host\r\n" +
            "User-Agent: Mozilla/5.0\r\n" +
            "Connection: $conn\r\n\r\n"
        out.write(req.toByteArray(Charsets.US_ASCII))
        out.flush()

        val buf = ByteArray(1024)
        var total = 0
        while (total < buf.size) {
            val n = inp.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
            val text = String(buf, 0, total, Charsets.ISO_8859_1)
            if (text.contains("colo=") && (text.contains("ts=") || text.contains("warp="))) {
                return extractColo(text)
            }
        }
        val finalText = String(buf, 0, total, Charsets.ISO_8859_1)
        return extractColo(finalText)
    }

    internal fun extractColo(response: String): String? {
        if (!response.startsWith("HTTP/1.1 200") && !response.startsWith("HTTP/1.0 200")) {
            return null
        }
        for (line in response.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("colo=")) {
                val code = t.removePrefix("colo=").trim()
                if (code.length in 2..5 && code.all { it.isLetterOrDigit() }) return code
            }
        }
        return null
    }

    private fun measureDownloadKbps(ip: String, port: Int): Long = runCatching {
        val sni = "speed.cloudflare.com"
        val sslCtx = SSLContext.getInstance("TLS")
        sslCtx.init(null, null, null)
        Socket().use { raw ->
            raw.soTimeout = SPEED_TIMEOUT_MS
            raw.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)
            (sslCtx.socketFactory.createSocket(raw, sni, port, true) as SSLSocket).use { ssl ->
                ssl.soTimeout = SPEED_TIMEOUT_MS
                ssl.sslParameters = ssl.sslParameters.apply {
                    serverNames = listOf(SNIHostName(sni))
                }
                ssl.startHandshake()
                val req = "GET /__down?bytes=$SPEED_BYTES HTTP/1.1\r\n" +
                    "Host: $sni\r\n" +
                    "User-Agent: Mozilla/5.0\r\n" +
                    "Connection: close\r\n\r\n"
                ssl.outputStream.write(req.toByteArray(Charsets.US_ASCII))
                ssl.outputStream.flush()

                val start = monotonicMs()
                val buf = ByteArray(8192)
                var bytes = 0L
                while (bytes < SPEED_BYTES + 2048) {
                    val n = ssl.inputStream.read(buf)
                    if (n <= 0) break
                    bytes += n
                    if (monotonicMs() - start > SPEED_TIMEOUT_MS) break
                }
                val elapsedMs = (monotonicMs() - start).coerceAtLeast(1L)
                if (bytes < 8_192L) 0L else (bytes * 1000L / 1024L) / elapsedMs
            }
        }
    }.getOrDefault(0L)

    private fun generateCandidates(count: Int): List<String> {
        val out = LinkedHashSet<String>(count)
        // Always include known responsive WARP/CDN anycast anchors alongside random /24 samples
        out += "162.159.198.1"
        out += "162.159.199.1"
        out += "104.18.2.161"
        out += "172.67.73.40"
        var guard = 0
        while (out.size < count && guard < count * 6) {
            guard++
            val prefix = CLOUDFLARE_PREFIXES[guard % CLOUDFLARE_PREFIXES.size]
            val third = when (prefix) {
                "162.159" -> Random.nextInt(128, 205)
                "188.114" -> Random.nextInt(96, 100)
                "198.41" -> Random.nextInt(128, 220)
                else -> Random.nextInt(0, 255)
            }
            val fourth = Random.nextInt(1, 254)
            out += "$prefix.$third.$fourth"
        }
        return out.toList()
    }

    private fun neighborsOf(ip: String): List<String> {
        val parts = ip.split('.')
        if (parts.size != 4) return emptyList()
        val last = parts[3].toIntOrNull() ?: return emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        return listOf(-2, -1, 1, 2)
            .map { last + it }
            .filter { it in 1..254 }
            .map { "$prefix.$it" }
    }

    private fun monotonicMs(): Long =
        runCatching { SystemClock.elapsedRealtime().takeIf { it > 0L } }.getOrNull()
            ?: (System.nanoTime() / 1_000_000L)
}
