package com.bigrocket.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The forensics recorder is the answer to "it dropped again and we have nothing to look at".
 * What matters is testable without a device: that the structural events are kept even with the
 * log switch OFF, that detail is gated by that switch, and that the summary turns the counters
 * into a verdict that matches what the numbers actually say.
 */
class ForensicsTest {

    @Before
    fun setUp() {
        Forensics.clock = { 1_000L }
        Forensics.clear()
        Forensics.setDetailEnabled(false)
    }

    @After
    fun tearDown() {
        Forensics.clear()
        Forensics.setDetailEnabled(false)
    }

    @Test
    fun `structural events are kept even with logging switched off`() {
        Forensics.event("engine", "hev stopping (switching to the JVM router)")
        val lines = Forensics.recent(10)
        assertTrue("an engine switch is exactly what must survive a logging-off user",
            lines.any { it.contains("hev stopping") && it.contains("[engine]") })
        // ... and the detailed level is still gated.
        Forensics.detail("tcp", "close reason=reaped_idle")
        assertFalse(Forensics.recent(10).any { it.contains("reaped_idle") })
    }

    @Test
    fun `detail is recorded once the switch is on`() {
        Forensics.setDetailEnabled(true)
        Forensics.detail("tcp", "close reason=reaped_idle")
        assertTrue(Forensics.recent(10).any { it.contains("reaped_idle") })
    }

    @Test
    fun `a stall is recorded with the state snapshot frozen into it`() {
        Forensics.stateProvider = { "mode=XRAY ready=true engine=hev entry=1839" }
        Forensics.sample(nowMs = 0, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 25_000, consumed = 0, tunnelUp = true)   // > stallAfterMs
        val stall = Forensics.recent(20).firstOrNull { it.contains("STALL") }
        assertTrue("the drop must carry the surrounding state", stall != null && stall.contains("mode=XRAY"))
        // ... and the episode is counted, so the summary can see it.
        assertTrue(Forensics.reasons.snapshot().any { it.first == "stall_episodes" })
    }

    @Test
    fun `recovery is recorded with the duration`() {
        Forensics.sample(nowMs = 0, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 25_000, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 30_000, consumed = 4_096, tunnelUp = true)
        assertTrue(Forensics.recent(20).any { it.contains("traffic resumed") })
        assertEquals(1, Forensics.reasons.snapshot().first { it.first == "stall_recoveries" }.second)
    }

    @Test
    fun `the verdict names hev when a TCP session died on hev's own timer`() {
        Forensics.reasons.bump("hev_tcp_timeout", 12)
        Forensics.reasons.bump("hev_udp_timeout", 40)
        val summary = Forensics.summary()
        assertTrue(summary, summary.contains("hev closed 12 TCP session(s) on its own read/write timeout"))
        assertTrue("UDP expiries must be named as expected noise", summary.contains("40 UDP flow(s)"))
    }

    /**
     * The first field capture produced exactly this shape and the summary then said "hev closed
     * 151 sessions", which sent the investigation at the wrong protocol: every one of those was a
     * UDP flow expiring in a chain that blocks UDP.
     */
    @Test
    fun `udp expiries alone never claim that hev dropped a session`() {
        Forensics.reasons.bump("hev_udp_timeout", 151)
        val summary = Forensics.summary()
        assertTrue(summary, summary.contains("no TCP session was ended by hev"))
        assertTrue("it must not read like a drop", !summary.contains("hev closed 151"))
    }

    @Test
    fun `an entry that moved without a hev restart is reported as a success, not a drop`() {
        Forensics.reasons.bump("relay_entry_moves", 3)
        val summary = Forensics.summary()
        assertTrue(summary, summary.contains("the chain entry moved 3 time(s) but hev was never restarted"))
    }

    @Test
    fun `the verdict prefers a chain rebuild plus silence over bookkeeping noise`() {
        Forensics.reasons.bump("chain_restart", 2)
        Forensics.reasons.bump("stall_episodes", 3)
        val summary = Forensics.summary()
        assertTrue(summary, summary.contains("chain was rebuilt 2 time(s)"))
        assertTrue(summary, summary.contains("went silent 3 time(s)"))
    }

    @Test
    fun `an empty capture says so instead of inventing a cause`() {
        val summary = Forensics.summary()
        assertTrue(summary, summary.contains("no drop-shaped event was recorded"))
    }

    @Test
    fun `the export contains the summary, the timeline and the reading guide`() {
        Forensics.event("boot", "service created")
        val text = Forensics.exportText()
        assertTrue(text.contains("why this report exists"))
        assertTrue(text.contains("structured timeline"))
        assertTrue(text.contains("service created"))
        assertTrue("the reading guide must explain the native section", text.contains("[hev-native]"))
    }
}
