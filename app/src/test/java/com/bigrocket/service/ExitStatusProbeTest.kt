package com.bigrocket.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The exit strip is measured through a SOCKS5 handshake, so the pieces that can be wrong in a
 * silent, user-visible way are pinned down here:
 *
 *  - the CONNECT request encoding (IPv4 literal vs domain),
 *  - the reply handling (a refusal must not look like success),
 *  - the geo-JSON reading and the flag/label, because "🇩🇪 Frakfurt" with a typo is what the user
 *    sees,
 *  - and the whole round trip against a real (fake) SOCKS5 server, not just the parts.
 */
class ExitStatusProbeTest {

    private val closables = mutableListOf<AutoCloseable>()

    @Before
    fun setUp() {
        ExitStatusProbe.clearCache()
        AppLogger.setEnabledForTests(false)
    }

    @After
    fun tearDown() {
        closables.forEach { runCatching { it.close() } }
    }

    // ---- encoding / replies ----------------------------------------------------------------

    @Test
    fun `an ipv4 target is sent as four bytes`() {
        val request = ExitStatusProbe.buildConnectRequest("1.1.1.1", 443)
        assertEquals(0x05, request[0].toInt())
        assertEquals(0x01, request[1].toInt())
        assertEquals(0x01, request[3].toInt())  // ATYP = IPv4
        assertEquals(1, request[4].toInt())
        assertEquals(1, request[7].toInt())
        assertEquals(0x01, request[8].toInt())  // port 443 = 0x01BB
        assertEquals(0xBB.toByte(), request[9])
    }

    @Test
    fun `a hostname target is sent as a domain`() {
        val request = ExitStatusProbe.buildConnectRequest("ip-api.com", 80)
        assertEquals(0x03, request[3].toInt())  // ATYP = domain
        assertEquals(10, request[4].toInt())    // "ip-api.com".length
        assertEquals('i'.code.toByte(), request[5])
        assertEquals(0x00, request[request.size - 2].toInt())
        assertEquals(80.toByte(), request[request.size - 1])
    }

    @Test
    fun `a malformed address falls back to the domain form instead of throwing`() {
        assertNull(ExitStatusProbe.parseIpv4("1.1.1"))
        assertNull(ExitStatusProbe.parseIpv4("1.1.1.256"))
        assertNull(ExitStatusProbe.parseIpv4("example.com"))
        assertEquals(0x03, ExitStatusProbe.buildConnectRequest("999.1.1.1", 80)[3].toInt())
    }

    @Test
    fun `socks failures get a readable reason`() {
        assertEquals("connection refused", ExitStatusProbe.socksResultText(0x05))
        assertEquals("host unreachable", ExitStatusProbe.socksResultText(0x04))
        assertEquals("code 99", ExitStatusProbe.socksResultText(99))
    }

    // ---- geo json / presentation -----------------------------------------------------------

    @Test
    fun `the geo answer is read without a json library`() {
        val body = """{"status":"success","country":"Germany","countryCode":"DE","city":"Frankfurt am Main"}"""
        assertEquals("Germany", ExitStatusProbe.jsonString(body, "country"))
        assertEquals("DE", ExitStatusProbe.jsonString(body, "countryCode"))
        assertEquals("Frankfurt am Main", ExitStatusProbe.jsonString(body, "city"))
        assertNull(ExitStatusProbe.jsonString(body, "region"))
        assertNull(ExitStatusProbe.jsonString("not json at all", "city"))
    }

    @Test
    fun `the label is flag plus place`() {
        assertEquals("🇩🇪 Frankfurt am Main, Germany", ExitStatusProbe.label("Frankfurt am Main", "Germany", "DE"))
        // ipinfo returns only the ISO code as "country"; the code is shown rather than guessed.
        assertEquals("🇩🇪 Frankfurt am Main, DE", ExitStatusProbe.label("Frankfurt am Main", "DE", "DE"))
        assertNull(ExitStatusProbe.label(null, null, null))
    }

    @Test
    fun `flags are built from the iso code and junk is rejected`() {
        assertEquals("🇩🇪", ExitStatusProbe.flagEmoji("de"))
        assertEquals("🇮🇷", ExitStatusProbe.flagEmoji("IR"))
        assertEquals("", ExitStatusProbe.flagEmoji("DEU"))
        assertEquals("", ExitStatusProbe.flagEmoji("1x"))
        assertEquals("", ExitStatusProbe.flagEmoji(null))
    }

    // ---- the real round trip ---------------------------------------------------------------

    @Test
    fun `measuring through a socks entry returns latency and the exit location`() {
        val body = """{"status":"success","country":"Germany","countryCode":"DE","city":"Frankfurt am Main"}"""
        val port = fakeSocksServer(body)

        val snapshot = ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 2_000)

        assertNotNull("the latency probe must succeed", snapshot.latencyMs)
        assertTrue("latency must be a real elapsed time", (snapshot.latencyMs ?: -1) >= 0)
        assertNotNull("the exit location must be filled in", snapshot.location)
        assertTrue(snapshot.location!!, snapshot.location!!.contains("Frankfurt am Main"))
        assertTrue(snapshot.location!!, snapshot.location!!.startsWith("🇩🇪"))
        assertNull(snapshot.note)
    }

    @Test
    fun `a refused connect is reported as a value, never thrown`() {
        val port = freePort() // nothing listening
        val snapshot = ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 500)
        assertNull(snapshot.latencyMs)
        assertNotNull("the user must be told why there is no number", snapshot.note)
        assertEquals("—", snapshot.latencyText)
    }

    /**
     * The exact bug the user reported: the strip showed a small ms while no site would open.
     * A SOCKS5 CONNECT is acknowledged as soon as the local edge connection is up, so a probe
     * that stops there always "succeeds" on a dead chain. It must fail here instead.
     */
    @Test
    fun `a chain that accepts the connection but never answers is not reported as healthy`() {
        silent = true
        val port = fakeSocksServer("""{"countryCode":"BG"}""")
        val snapshot = ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 700)
        assertNull("a dead chain must not produce a number", snapshot.latencyMs)
        assertNotNull("and the reason must be recorded", snapshot.note)
        assertTrue(
            snapshot.note!!,
            snapshot.note!!.contains("no end-to-end response") || snapshot.note!!.contains("closed without"),
        )
        assertEquals("—", snapshot.latencyText)
    }

    @Test
    fun `the location is cached so a five second refresh does not hammer the endpoint`() {
        val body = """{"status":"success","country":"Germany","countryCode":"DE","city":"Frankfurt am Main"}"""
        val port = fakeSocksServer(body)
        val hits = java.util.concurrent.atomic.AtomicInteger(0)
        // Count how many times a geo request goes through by wrapping the server's responder.
        geoRequests = { hits.incrementAndGet() }

        ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 2_000)
        ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 2_000)
        ExitStatusProbe.measure("127.0.0.1", port, timeoutMs = 2_000)

        assertTrue("the geo endpoint must be asked at most once a minute", hits.get() <= 1)
        geoRequests = null
    }

    @Volatile private var geoRequests: ((Unit) -> Unit)? = null

    // ---- fakes -----------------------------------------------------------------------------

    /** A SOCKS5 server that accepts every CONNECT and answers with [httpBody], counting geo hits. */
    @Volatile private var silent = false

    private fun fakeSocksServer(httpBody: String): Int {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        closables.add(AutoCloseable { runCatching { server.close() } })
        Thread {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                Thread { serveSocks(client, httpBody) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return server.localPort
    }

    private fun serveSocks(client: Socket, httpBody: String) {
        runCatching {
            client.soTimeout = 3_000
            val input = client.getInputStream()
            val output = client.getOutputStream()

            val greeting = readN(input, 2)
            require(greeting[0].toInt() == 0x05)
            readN(input, greeting[1].toInt())
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            val request = readN(input, 4)
            val host = when (request[3].toInt() and 0xFF) {
                0x01 -> readN(input, 4).joinToString(".") { (it.toInt() and 0xFF).toString() }
                0x03 -> String(readN(input, readN(input, 1)[0].toInt() and 0xFF))
                0x04 -> "v6"
                else -> "?"
            }
            readN(input, 2) // destination port: any is fine, the host says what is wanted

            // CONNECT always "succeeds" - that is exactly the trap this probe must not fall for.
            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()

            if (silent) {
                // Accept the handshake, answer nothing: a chain that is up but dead.
                Thread.sleep(2_000)
                return@runCatching
            }

            readHttpRequest(input)
            if (host == "www.gstatic.com") {
                output.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
            } else {
                geoRequests?.invoke(Unit)
                val body = httpBody.toByteArray()
                output.write(
                    (
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        ).toByteArray(),
                )
                output.write(body)
            }
            output.flush()
        }
        runCatching { client.close() }
    }

    private fun readHttpRequest(input: InputStream): String {
        val text = StringBuilder()
        while (!text.contains("\r\n\r\n") && text.length < 4_096) {
            val b = input.read()
            if (b < 0) break
            text.append(b.toChar())
        }
        return text.toString()
    }

    private fun readN(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            require(n >= 0) { "stream ended early" }
            read += n
        }
        return buffer
    }

    private fun freePort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
}
