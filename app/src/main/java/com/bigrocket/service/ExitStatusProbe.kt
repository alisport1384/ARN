package com.bigrocket.service

import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * "Where am I exiting from, and how far away is it right now?" - the two numbers a user actually
 * wants above the connect button, measured through the tunnel itself.
 *
 * WHAT IT MEASURES, AND WHY THROUGH THE CHAIN ENTRY:
 *  - **location**: the exit IP's geo, resolved by a plain-HTTP geo-IP endpoint dialled *through*
 *    the chain entry's SOCKS5 listener. Nobody else knows the exit: the local config names a
 *    Cloudflare edge, the CDN decides the country, and the Psiphon hop moves it again. Asking
 *    from inside the tunnel is the only honest answer.
 *  - **latency**: time from "request sent" to "first response byte" of a tiny HTTP request that
 *    travels the whole chain and comes back. It used to time the SOCKS5 CONNECT instead, and that
 *    was wrong in a way a user noticed immediately: with a vless/ws chain the client can only
 *    report success once the WebSocket to the CDN edge is up, NOT once the far end has connected,
 *    so the strip showed 5-9 ms for an exit in Bulgaria while pages did not load at all. A number
 *    that stays small while the connection is dead is worse than no number.
 *
 * COST CONTROL (it runs every few seconds while the user is on this screen):
 *  - the location is cached and re-resolved at most once a minute - it changes when the exit
 *    changes, not every five seconds, and the free geo endpoints are rate limited;
 *  - the latency probe is one TCP connect: no payload, no TLS, a couple of packets;
 *  - every socket has a hard timeout and every failure is reported as a value, never thrown.
 *
 * Everything here is deliberately allocation-light and side-effect free apart from the cache;
 * the parsing helpers are plain functions so they can be unit-tested on the JVM.
 */
object ExitStatusProbe {

    /** Geo endpoints are tried in order; the first one that answers wins. */
    private const val GEO_PATH = "/json/?fields=status,country,countryCode,city,query"
    private val GEO_HOSTS = listOf("ip-api.com", "ipinfo.io")
    private const val GEO_IPINFO_PATH = "/json"
    /** A captive-portal-style 204 endpoint: the smallest possible complete round trip. */
    private const val TTFB_HOST = "www.gstatic.com"
    private const val TTFB_PATH = "/generate_204"
    private const val HTTP_PORT = 80
    private const val LOCATION_TTL_MS = 60_000L

    data class Snapshot(
        /** e.g. "🇩🇪 Frankfurt am Main, Germany"; null until resolved. */
        val location: String? = null,
        /** Round trip through the exit in ms; null when the probe failed. */
        val latencyMs: Long? = null,
        val atMs: Long = 0L,
        /** Short, user-readable reason the last attempt failed (null when it worked). */
        val note: String? = null,
    ) {
        val latencyText: String get() = latencyMs?.let { "$it ms" } ?: "—"
        val locationText: String get() = location ?: "—"
    }

    @Volatile private var cachedLocation: String? = null
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var lastLoggedFailure: String? = null

    fun clearCache() {
        cachedLocation = null
        cachedAtMs = 0L
    }

    /**
     * One measurement round. Blocking by design (the caller runs it on [ControlDispatchers.io] or
     * Dispatchers.IO) so it never needs to hold a thread of its own.
     *
     * @param entryHost/entryPort the chain entry's SOCKS5 listener (Xray 1839, Psiphon hop 1821).
     */
    fun measure(entryHost: String, entryPort: Int, timeoutMs: Int = 2_500): Snapshot {
        val now = System.currentTimeMillis()
        var note: String? = null

        // 1) latency - one complete request/response through the chain, timed to the first byte.
        val latency = runCatching {
            timeToFirstByte(entryHost, entryPort, TTFB_HOST, TTFB_PATH, timeoutMs)
        }.getOrElse { error ->
            note = describe(error)
            null
        }

        // 2) location - cached for a minute, and only refreshed while the probe is healthy: a
        //    dead chain cannot answer the geo request either, and hammering it adds nothing.
        val stale = cachedLocation == null || now - cachedAtMs > LOCATION_TTL_MS
        if (latency != null && stale) {
            runCatching { resolveLocation(entryHost, entryPort, timeoutMs) }
                .onSuccess { found -> cachedLocation = found; cachedAtMs = now }
                .onFailure { note = note ?: describe(it) }
        }

        val snapshot = Snapshot(
            location = cachedLocation,
            latencyMs = latency,
            atMs = now,
            note = note,
        )
        logTransitions(snapshot)
        return snapshot
    }

    /** Only changes of state reach the app log: a line every five seconds is noise, not evidence. */
    private fun logTransitions(snapshot: Snapshot) {
        if (snapshot.note != null) {
            if (lastLoggedFailure != snapshot.note) {
                lastLoggedFailure = snapshot.note
                AppLogger.log(
                    "ExitProbe",
                    "no end-to-end answer through the tunnel (${snapshot.note}) - " +
                        "the chain can still accept local connections while nothing gets through",
                )
            }
            return
        }
        if (lastLoggedFailure != null) {
            lastLoggedFailure = null
            AppLogger.log("ExitProbe", "probe recovered: ${snapshot.locationText} · ${snapshot.latencyText}")
        }
        val seen = lastLoggedLocation
        if (snapshot.location != null && snapshot.location != seen) {
            lastLoggedLocation = snapshot.location
            AppLogger.log("ExitProbe", "exit location: ${snapshot.location}")
        }
    }

    @Volatile private var lastLoggedLocation: String? = null

    /**
     * Milliseconds from sending the request to receiving the first byte of the answer.
     *
     * This is the only measurement that cannot lie about a dead chain: the SOCKS reply arrives
     * as soon as the local edge connection is up, but a byte can only come back if the far end
     * really connected, carried the request and answered it.
     */
    private fun timeToFirstByte(
        entryHost: String,
        entryPort: Int,
        host: String,
        path: String,
        timeoutMs: Int,
    ): Long = socksConnect(entryHost, entryPort, host, HTTP_PORT, timeoutMs).use { socket ->
        socket.soTimeout = timeoutMs
        val started = System.currentTimeMillis()
        val out = socket.getOutputStream()
        out.write(
            (
                "GET $path HTTP/1.1\r\n" +
                    "Host: $host\r\n" +
                    "User-Agent: BigRocket\r\n" +
                    "Connection: close\r\n\r\n"
                ).toByteArray(),
        )
        out.flush()
        val first = socket.getInputStream().read()
        if (first < 0) throw java.io.EOFException("the tunnel closed without a response")
        System.currentTimeMillis() - started
    }

    /** Distinguishes "the local entry is gone" from "the chain swallowed the request". */
    private fun describe(error: Throwable): String = when {
        error is java.net.ConnectException -> "entry refused the connection"
        error is java.net.SocketTimeoutException -> "no end-to-end response before the timeout"
        error is java.io.EOFException -> "the tunnel closed without a response"
        error is java.io.IOException && error.message?.contains("SOCKS5 CONNECT failed") == true ->
            error.message ?: "SOCKS5 CONNECT failed"
        error is java.io.IOException -> error.message ?: error.javaClass.simpleName
        else -> error.javaClass.simpleName
    }

    // ---------------------------------------------------------------------------------------
    // geo lookup (plain HTTP through the SOCKS tunnel, so it works exactly where the tunnel does)
    // ---------------------------------------------------------------------------------------

    private fun resolveLocation(entryHost: String, entryPort: Int, timeoutMs: Int): String {
        var last: Throwable? = null
        for (host in GEO_HOSTS) {
            val path = if (host == "ipinfo.io") GEO_IPINFO_PATH else GEO_PATH
            val answer = runCatching { httpGet(entryHost, entryPort, host, path, timeoutMs) }
                .onFailure { last = it }
                .getOrNull() ?: continue
            val iso = jsonString(answer, "countryCode") ?: jsonString(answer, "country")
            val city = jsonString(answer, "city")
            val country = jsonString(answer, "countryName") ?: if (iso != null && iso.length > 2) iso else null
            val label = label(city = city, country = country, iso = iso)
            if (label != null) return label
        }
        throw last ?: IllegalStateException("no geo endpoint answered")
    }

    private fun httpGet(
        entryHost: String,
        entryPort: Int,
        host: String,
        path: String,
        timeoutMs: Int,
    ): String = socksConnect(entryHost, entryPort, host, HTTP_PORT, timeoutMs).use { socket ->
        socket.soTimeout = timeoutMs
        val out: OutputStream = socket.getOutputStream()
        out.write(
            (
                "GET $path HTTP/1.1\r\n" +
                    "Host: $host\r\n" +
                    "User-Agent: BigRocket\r\n" +
                    "Accept: application/json\r\n" +
                    "Connection: close\r\n\r\n"
                ).toByteArray(),
        )
        out.flush()
        readCapped(socket.getInputStream(), 8 * 1024)
    }

    private fun readCapped(input: InputStream, cap: Int): String {
        val buffer = ByteArray(1_024)
        val text = StringBuilder()
        while (text.length < cap) {
            val read = input.read(buffer)
            if (read < 0) break
            text.append(String(buffer, 0, read))
        }
        // Drop the HTTP headers: only the body matters, and it keeps the parser honest.
        val bodyAt = text.indexOf("\r\n\r\n")
        return if (bodyAt >= 0) text.substring(bodyAt + 4) else text.toString()
    }

    // ---------------------------------------------------------------------------------------
    // SOCKS5 (the entry's own listener is a SOCKS5 server - the same one hev dials)
    // ---------------------------------------------------------------------------------------

    private fun socksConnect(
        entryHost: String,
        entryPort: Int,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
    ): Socket {
        val socket = Socket()
        var ok = false
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(entryHost, entryPort), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            val input = socket.getInputStream()

            out.write(byteArrayOf(0x05, 0x01, 0x00)) // version 5, one method, "no auth"
            out.flush()
            val greeting = readFully(input, 2)
            require(greeting[0].toInt() == 0x05 && greeting[1].toInt() == 0x00) {
                "entry refused SOCKS5 without auth (method=0x%02x)".format(greeting[1])
            }

            out.write(buildConnectRequest(targetHost, targetPort))
            out.flush()
            val head = readFully(input, 4)
            require(head[0].toInt() == 0x05) { "not a SOCKS5 reply" }
            val code = head[1].toInt() and 0xFF
            require(code == 0x00) { "SOCKS5 CONNECT failed: ${socksResultText(code)}" }
            // Skip BND.ADDR + BND.PORT so the caller gets a clean stream.
            val addressLength = when (head[3].toInt() and 0xFF) {
                0x01 -> 4
                0x04 -> 16
                0x03 -> readFully(input, 1)[0].toInt() and 0xFF
                else -> throw java.io.IOException("unsupported SOCKS5 address type ${head[3]}")
            }
            readFully(input, addressLength + 2)
            ok = true
            return socket
        } finally {
            if (!ok) runCatching { socket.close() }
        }
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n < 0) throw java.io.EOFException("SOCKS5 stream ended after $read/$count bytes")
            read += n
        }
        return buffer
    }

    /** IPv4 literals are sent as such; anything else goes as a domain name (the entry resolves it). */
    internal fun buildConnectRequest(host: String, port: Int): ByteArray {
        val ipv4 = parseIpv4(host)
        return if (ipv4 != null) {
            byteArrayOf(
                0x05, 0x01, 0x00, 0x01,
                ipv4[0].toByte(), ipv4[1].toByte(), ipv4[2].toByte(), ipv4[3].toByte(),
            ) +
                byteArrayOf((port shr 8).toByte(), port.toByte())
        } else {
            val name = host.toByteArray()
            require(name.size <= 255) { "hostname too long for SOCKS5" }
            byteArrayOf(0x05, 0x01, 0x00, 0x03, name.size.toByte()) + name +
                byteArrayOf((port shr 8).toByte(), port.toByte())
        }
    }

    internal fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val values = IntArray(4)
        parts.forEachIndexed { index, part ->
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            values[index] = value
        }
        return values
    }

    internal fun socksResultText(code: Int): String = when (code) {
        0x01 -> "general failure"
        0x02 -> "not allowed by rules"
        0x03 -> "network unreachable"
        0x04 -> "host unreachable"
        0x05 -> "connection refused"
        0x06 -> "TTL expired"
        0x07 -> "command not supported"
        0x08 -> "address type not supported"
        else -> "code $code"
    }

    // ---------------------------------------------------------------------------------------
    // presentation
    // ---------------------------------------------------------------------------------------

    /**
     * "[flag] City, Country". The flag comes from the ISO code (regional indicator symbols), the
     * country name from the endpoint when it gives one - ipinfo only returns "DE", so the code
     * itself is shown rather than inventing a translation table that would rot.
     */
    internal fun label(city: String?, country: String?, iso: String?): String? {
        val place = city?.takeIf { it.isNotBlank() }
        val where = country?.takeIf { it.isNotBlank() && it.length > 2 } ?: iso?.takeIf { it.length == 2 }
        if (place == null && where == null) return null
        val flag = flagEmoji(iso ?: country)
        val body = listOfNotNull(place, where).joinToString(", ")
        return if (flag.isEmpty()) body else "$flag $body"
    }

    internal fun flagEmoji(iso: String?): String {
        val code = iso?.trim()?.uppercase() ?: return ""
        if (code.length != 2 || code.any { it !in 'A'..'Z' }) return ""
        val base = 0x1F1E6 // REGIONAL INDICATOR SYMBOL LETTER A
        val first = base + (code[0] - 'A')
        val second = base + (code[1] - 'A')
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }

    /** Minimal `"field": "value"` reader - no JSON dependency, and it cannot throw on junk. */
    internal fun jsonString(json: String, field: String): String? {
        val key = "\"$field\""
        val at = json.indexOf(key)
        if (at < 0) return null
        val colon = json.indexOf(':', at + key.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return null
        i++
        val value = StringBuilder()
        while (i < json.length && json[i] != '"') {
            if (json[i] == '\\' && i + 1 < json.length) i++
            value.append(json[i])
            i++
        }
        return value.toString().takeIf { it.isNotBlank() }
    }
}
