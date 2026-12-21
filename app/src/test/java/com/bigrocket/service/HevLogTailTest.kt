package com.bigrocket.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * hev's own log is the only witness to a session that dies inside the data plane, so the parsing
 * of it must not lie. Two properties are locked down here:
 *
 *  1. `io timeout` is attributed to the protocol of the session that expired. Reading the raw
 *     field log by pointer proved that 28 of 35 timed-out sessions were UDP flows; reporting
 *     those as "hev closed N sessions" sends the reader hunting the wrong bug.
 *  2. rotating the log keeps the evidence of earlier runs (a hev restart storm used to erase it
 *     after two restarts).
 */
class HevLogTailTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("hevlog").toFile()
        Forensics.clock = { 5_000L }
        AppLogger.setEnabledForTests(true)
        AppLogger.clear()
        Forensics.reasons.clear()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        AppLogger.setEnabledForTests(false)
    }

    private fun line(ptr: String, level: String, message: String) =
        "[2026-12-21 03:41:00] [$level] $ptr $message\n"

    private fun feed(vararg lines: String) {
        val file = HevLogTail.fileFor(dir)
        lines.forEach { file.appendText(it) }
        HevLogTail.poll()
    }

    private fun counter(name: String): Int =
        HevLogTail.countersSnapshot().firstOrNull { it.first == name }?.second ?: 0

    @Test
    fun `a tcp session killed by hev's own timer is counted separately from a udp expiry`() {
        assertTrue(HevLogTail.prepare(dir))
        feed(
            line("0xaaa1", "D", "socks5 session tcp new"),
            line("0xbbb1", "D", "socks5 session udp new"),
            line("0xaaa1", "E", "io timeout"),
            line("0xbbb1", "E", "io timeout"),
            line("0xbbb1", "E", "io timeout"),
        )
        assertEquals("the TCP drop is the one the user feels", 1, counter("hev_tcp_timeout"))
        assertEquals("UDP expiries are housekeeping", 2, counter("hev_udp_timeout"))
        assertEquals("nothing may be double counted", 0, counter("hev_io_timeout"))
    }

    @Test
    fun `a timeout whose session is unknown is not blamed on tcp`() {
        assertTrue(HevLogTail.prepare(dir))
        // No "session new" line for this pointer (it was rotated away before the timeout).
        feed(line("0xccc1", "E", "io timeout"))
        assertEquals(0, counter("hev_tcp_timeout"))
        assertEquals(0, counter("hev_udp_timeout"))
        assertEquals(1, counter("hev_timeout_unknown_kind"))
    }

    /**
     * Both timeout kinds now land in the app log (that is where the diagnostics live), so what
     * matters is that they stay distinguishable there: a UDP expiry must never read like a TCP
     * session that hev killed.
     */
    @Test
    fun `the app log names the protocol of a timeout`() {
        assertTrue(HevLogTail.prepare(dir))
        feed(
            line("0xddd1", "D", "socks5 session tcp new"),
            line("0xeee1", "D", "socks5 session udp new"),
            line("0xeee1", "E", "io timeout"),
        )
        val afterUdp = AppLogger.recent(200).joinToString("\n")
        assertTrue("the udp expiry is recorded, clearly labelled", afterUdp.contains("hev_udp_timeout"))
        assertTrue("and it is never called a tcp drop", !afterUdp.contains("hev_tcp_timeout"))

        feed(line("0xddd1", "E", "io timeout"))
        val afterTcp = AppLogger.recent(200).joinToString("\n")
        assertTrue(afterTcp.contains("hev_tcp_timeout"))
    }

    /**
     * The raw file is only a short buffer now: the significant lines are mirrored into the app log
     * as they are parsed, so the report machinery that used to read it is gone. What still has to
     * hold is that a restart does not lose the lines that matter and that nothing is exported.
     */
    @Test
    fun `a restart keeps one previous run and there is no export any more`() {
        assertTrue(HevLogTail.prepare(dir))
        feed(line("0xt1", "D", "socks5 session tcp new"), line("0xt1", "E", "io timeout"))
        assertTrue(HevLogTail.prepare(dir))
        val previous = File(dir, "${HevLogTail.fileFor(dir).name}.1")
        assertNotNull("the previous run must survive the rotation", previous.takeIf(File::exists))
        assertTrue(previous.readText().contains("io timeout"))
        assertTrue("HevLogTail must not export a report", "exportText" !in
            HevLogTail::class.java.methods.map { it.name })
    }

    @Test
    fun `a tcp timeout reaches the app log, not a report file`() {
        AppLogger.setEnabledForTests(true)
        AppLogger.clear()
        assertTrue(HevLogTail.prepare(dir))
        feed(line("0xt2", "D", "socks5 session tcp new"), line("0xt2", "E", "io timeout"))
        assertTrue(
            AppLogger.recent(50).toString(),
            AppLogger.recent(50).any { it.contains("[hev]") && it.contains("hev_tcp_timeout") },
        )
        AppLogger.setEnabledForTests(false)
    }
}
