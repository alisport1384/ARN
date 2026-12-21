package com.bigrocket.service

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * A small, honest throughput probe for the exit that is live right now.
 *
 * The question this answers is the one a user actually asks after wiring a new exit - "is
 * Proton faster than Psiphon for me?" - and it has to be answered through the *real* chain,
 * because a speed figure measured outside it says nothing about the path that carries the
 * traffic. So the measurement is:
 *
 *   local SOCKS5 entry (Proton 1823 / Xray 1839 / Psiphon 1821 / Aether 1819)
 *     -> CONNECT to a public plain-HTTP mirror -> download for [budgetMs] -> bits / second
 *
 * Deliberate limits, all of which are reported instead of guessed:
 *
 *  - Plain HTTP on port 80 only. TLS would add a handshake whose cost is not what is being
 *    measured, and these mirrors serve the same file either way.
 *  - The window is short (default 8 s). A full-speed measurement on a metered Iranian mobile
 *    plan would cost real money, and the number is already stable after a couple of seconds.
 *  - `Connection: close` and no keep-alive games: one request, one measurement.
 *  - If nothing arrives, the result says so ([Result.ok] false + [Result.note]) rather than
 *    reporting 0.0 as if it were a measurement.
 */
object ExitSpeedTest {

    data class Result(
        val ok: Boolean,
        val mbps: Double,
        val bytes: Long,
        val elapsedMs: Long,
        val note: String,
    ) {
        /** `12.4 Mbps` or `—`. */
        val text: String get() = if (ok) String.format(java.util.Locale.US, "%.1f Mbps", mbps) else "—"
    }

    /** Public mirrors that serve a fixed-size file over plain HTTP. Tried in order. */
    private val TARGETS = listOf(
        "ipv4.download.thinkbroadband.com" to "/10MB.zip",
        "speed.hetzner.de" to "/10MB.bin",
    )

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 2_500

    /**
     * Measures through [socksPort]. Blocking (up to ~[budgetMs] + a handshake); call from a
     * background thread, never from the main thread or the service's control path.
     */
    fun run(
        socksPort: Int,
        budgetMs: Long = 8_000,
        socksHost: String = "127.0.0.1",
    ): Result {
        var lastNote = "اتصال به سرور تست برقرار نشد"
        for ((host, path) in TARGETS) {
            val attempt = runCatching { measure(socksHost, socksPort, host, path, budgetMs) }
                .onFailure { lastNote = describe(it) }
            val result = attempt.getOrNull() ?: continue
            if (result.ok) return result
            lastNote = result.note
        }
        return Result(false, 0.0, 0, 0, lastNote)
    }

    private fun measure(
        socksHost: String,
        socksPort: Int,
        host: String,
        path: String,
        budgetMs: Long,
    ): Result {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(socksHost, socksPort), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            val out = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream())

            // SOCKS5 greeting, no auth.
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val greeting = ByteArray(2)
            input.readFully(greeting)
            if (greeting[0].toInt() != 0x05 || greeting[1].toInt() != 0x00) {
                return Result(false, 0.0, 0, 0, "ورودی محلی SOCKS درخواست را نپذیرفت")
            }

            // CONNECT with ATYP=DOMAIN so the name is resolved by the far side of the chain.
            val name = host.toByteArray(Charsets.US_ASCII)
            val request = ByteArray(5 + name.size + 2)
            request[0] = 0x05
            request[1] = 0x01
            request[2] = 0x00
            request[3] = 0x03
            request[4] = name.size.toByte()
            System.arraycopy(name, 0, request, 5, name.size)
            request[5 + name.size] = 0
            request[6 + name.size] = 80
            out.write(request)
            out.flush()

            val head = ByteArray(4)
            input.readFully(head)
            if (head[1].toInt() != 0x00) {
                return Result(false, 0.0, 0, 0, "زنجیره نتوانست به $host وصل شود (کد ${head[1]})")
            }
            when (head[3].toInt() and 0xFF) {
                0x01 -> input.skipFully(4)
                0x03 -> input.skipFully(input.readUnsignedByte())
                0x04 -> input.skipFully(16)
            }
            input.skipFully(2)

            out.write(
                (
                    "GET $path HTTP/1.1\r\nHost: $host\r\n" +
                        "User-Agent: BigRocket-SpeedTest\r\nConnection: close\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII),
            )
            out.flush()

            val started = System.currentTimeMillis()
            val deadline = started + budgetMs
            var total = 0L
            var firstByteAt = 0L
            val buffer = ByteArray(16 * 1024)
            while (System.currentTimeMillis() < deadline) {
                val read = try {
                    input.read(buffer)
                } catch (e: IOException) {
                    break
                }
                if (read <= 0) break
                if (firstByteAt == 0L) firstByteAt = System.currentTimeMillis()
                total += read
            }
            val finished = System.currentTimeMillis()
            if (total <= 0L) {
                return Result(false, 0.0, 0, 0, "هیچ بایتی از $host برنگشت - خروجی دیتا رد نمی‌کند")
            }
            // Measure from the first byte, so the chain's own handshake is not counted as
            // "slow download" (that would understate a high-latency but high-bandwidth exit).
            val window = (finished - firstByteAt).coerceAtLeast(1L)
            val mbps = total * 8.0 / (window / 1000.0) / 1_000_000.0
            return Result(true, mbps, total, finished - started, "$host${path}")
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Human sentence for the failure classes that actually happen here. */
    private fun describe(e: Throwable): String = when (e) {
        is java.net.SocketTimeoutException ->
            "خروجی فعال در زمان تست هیچ داده‌ای نداد (timeout)"
        is java.net.SocketException ->
            "اتصال به ورودی محلی قطع شد - تونل برقرار نیست"
        else -> e.message?.take(120) ?: e.javaClass.simpleName
    }

    private fun DataInputStream.skipFully(count: Int) {
        if (count <= 0) return
        val junk = ByteArray(count)
        readFully(junk)
    }
}
