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
        Forensics.setDetailEnabled(false)
        Forensics.clear()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        Forensics.setDetailEnabled(false)
        Forensics.clear()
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

    @Test
    fun `the structural timeline keeps a tcp drop and buries a udp expiry`() {
        assertTrue(HevLogTail.prepare(dir))
        feed(
            line("0xddd1", "D", "socks5 session tcp new"),
            line("0xeee1", "D", "socks5 session udp new"),
            line("0xeee1", "E", "io timeout"),
        )
        val afterUdp = Forensics.recent(200).count { it.contains("io timeout") }
        feed(line("0xddd1", "E", "io timeout"))
        val afterTcp = Forensics.recent(200).count { it.contains("io timeout") }
        assertEquals("a UDP expiry must not pollute the always-on timeline", 0, afterUdp)
        assertEquals("a TCP drop must be visible without detail mode", 1, afterTcp)
        assertTrue(Forensics.recent(200).any { it.contains("hev_tcp_timeout") })
    }

    @Test
    fun `rotation keeps three previous runs so a restart storm cannot erase the evidence`() {
        // Four hev runs, each with a distinct marker line. (Three runs only fill .1 and .2 -
        // the fourth is what proves the oldest one is still there.)
        listOf("run-one", "run-two", "run-three", "run-four").forEach { run ->
            assertTrue(HevLogTail.prepare(dir))
            feed(line("0x1", "E", "marker $run"))
        }
        val file = HevLogTail.fileFor(dir)
        val names = (1..3).map { File(dir, "${file.name}.$it") }
        names.forEach { file -> assertNotNull("generation ${file.name} must exist", file.takeIf(File::exists)) }
        val history = names.joinToString("\n") { it.readText() }
        assertTrue("the oldest run must still be readable", history.contains("run-one"))
        assertTrue(history.contains("run-two"))
        assertTrue(history.contains("run-three"))
        // And the export shows them, because a report is the only thing the reader ever sees.
        val export = HevLogTail.exportText(includePrevious = true)
        assertTrue(export.contains("capture #1 before the current run"))
    }
}
