package com.bigrocket.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The relay that keeps hev alive while the chain's entry point moves.
 *
 * The properties that matter, in order:
 *  1. it is a byte-exact splice (it must not become a data path bug of its own),
 *  2. a move (`setTarget`) affects NEW connections only - the whole point of the class,
 *  3. it fails a connection honestly when the entry is down, and refuses loudly at capacity.
 */
class ChainEntryRelayTest {

    private val closables = CopyOnWriteArrayList<AutoCloseable>()

    @Before
    fun setUp() {
        Forensics.clock = { 1_000L }
        Forensics.setDetailEnabled(false)
    }

    @After
    fun tearDown() {
        closables.forEach { runCatching { it.close() } }
    }

    /** A trivial line echo server; each instance answers with its own tag so targets are told apart. */
    private fun echoServer(tag: String): Int {
        val server = ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        closables.add(AutoCloseable { runCatching { server.close() } })
        val thread = Thread {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                        val writer = PrintWriter(client.getOutputStream(), true)
                        reader.forEachLine { line -> writer.println("$tag:$line") }
                    }
                    runCatching { client.close() }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }
        thread.start()
        return server.localPort
    }

    private fun ask(port: Int, question: String): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
            socket.soTimeout = 5_000
            val writer = PrintWriter(socket.getOutputStream(), true)
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            writer.println(question)
            return reader.readLine()
        }
    }

    @Test
    fun `it forwards byte for byte to the current entry`() {
        val entryA = echoServer("A")
        val listenPort = freePort()
        val relay = ChainEntryRelay(listenPort = listenPort)
        closables.add(AutoCloseable { relay.stop() })
        assertTrue(relay.start(entryA))
        assertEquals("A:hello", ask(listenPort, "hello"))
        assertEquals(0, relay.repointCount)
    }

    @Test
    fun `a move only affects new connections - live ones keep their upstream`() {
        val entryA = echoServer("A")
        val entryB = echoServer("B")
        val listenPort = freePort()
        val relay = ChainEntryRelay(listenPort = listenPort)
        closables.add(AutoCloseable { relay.stop() })
        assertTrue(relay.start(entryA))

        // An established connection, opened while A was the entry.
        Socket().use { live ->
            live.connect(InetSocketAddress("127.0.0.1", listenPort), 2_000)
            live.soTimeout = 5_000
            val writer = PrintWriter(live.getOutputStream(), true)
            val reader = BufferedReader(InputStreamReader(live.getInputStream()))
            writer.println("first")
            assertEquals("A:first", reader.readLine())

            // The stage moves: hev would have been restarted here, killing `live`.
            relay.setTarget(entryB)
            assertEquals(1, relay.repointCount)

            // The old connection is still served by A...
            writer.println("second")
            assertEquals("A:second", reader.readLine())
            // ...while a brand new one follows the new entry.
            assertEquals("B:fresh", ask(listenPort, "fresh"))
        }
    }

    @Test
    fun `a dead entry fails that connection only`() {
        val dead = freePort()   // nothing is listening there
        val listenPort = freePort()
        val relay = ChainEntryRelay(listenPort = listenPort, connectTimeoutMs = 500)
        closables.add(AutoCloseable { relay.stop() })
        assertTrue(relay.start(dead))
        // The relay is still healthy: the connection is just closed, no exception escapes.
        val closed = runCatching { ask(listenPort, "anyone") }
        assertTrue("expected the connection to be dropped, not answered", closed.getOrNull() == null)
        assertTrue(relay.isRunning)
    }

    @Test
    fun `capacity is refused loudly instead of evicting a live session`() {
        val entry = echoServer("A")
        val listenPort = freePort()
        val relay = ChainEntryRelay(listenPort = listenPort, maxSessions = 1)
        closables.add(AutoCloseable { relay.stop() })
        assertTrue(relay.start(entry))

        val held = Socket()
        held.connect(InetSocketAddress("127.0.0.1", listenPort), 2_000)
        closables.add(AutoCloseable { runCatching { held.close() } })
        val writer = PrintWriter(held.getOutputStream(), true)
        writer.println("hold")
        // The first session must be accepted (and counted) before the second one arrives.
        val deadline = System.currentTimeMillis() + 2_000
        while (relay.sessionCount < 1 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals("the first session must be accepted", 1, relay.sessionCount)
        val second = runCatching { ask(listenPort, "second") }
        assertTrue(relay.refusedCount >= 1 || second.getOrNull() == null)
        assertEquals("the held session must not have been evicted", 1, relay.sessionCount)
    }

    @Test
    fun `bind failure is reported, not thrown`() {
        val taken = ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        closables.add(AutoCloseable { runCatching { taken.close() } })
        var reported: String? = null
        val relay = ChainEntryRelay(listenPort = taken.localPort)
        val ok = relay.start(1839) { reported = it }
        org.junit.Assert.assertFalse("a taken port must not be reported as success", ok)
        assertTrue("the caller must learn why it fell back", reported != null)
        relay.stop()
    }

    private fun freePort(): Int = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
}
