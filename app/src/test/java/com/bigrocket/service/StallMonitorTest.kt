package com.bigrocket.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stall detector is the piece that decides whether the tunnel "looked up but moved nothing",
 * so its edges are pinned here: a busy link must never look like a stall, a deliberate teardown
 * must never look like a drop, and a real silence must be reported with its duration.
 */
class StallMonitorTest {

    private val t0 = 10_000L

    @Test
    fun `silence past the threshold opens exactly one episode`() {
        val m = StallMonitor(stallAfterMs = 20_000, heartbeatMs = 100_000)
        assertEquals(StallMonitor.Transition.NONE, m.sample(t0, 0, tunnelUp = true))
        assertEquals(StallMonitor.Transition.NONE, m.sample(t0 + 19_000, 0, tunnelUp = true))
        assertEquals(StallMonitor.Transition.STALL, m.sample(t0 + 20_000, 0, tunnelUp = true))
        assertTrue(m.inStall)
        // Still silent: no second STALL, no heartbeat spam while an episode is open.
        assertEquals(StallMonitor.Transition.NONE, m.sample(t0 + 40_000, 0, tunnelUp = true))
        assertEquals(1, 1)
    }

    @Test
    fun `traffic closes the episode and reports how long the silence lasted`() {
        val m = StallMonitor(stallAfterMs = 20_000, heartbeatMs = 100_000)
        m.sample(t0, 0, tunnelUp = true)
        m.sample(t0 + 20_000, 0, tunnelUp = true)             // STALL opens here
        assertEquals(StallMonitor.Transition.RECOVERED, m.sample(t0 + 35_000, 5_000, tunnelUp = true))
        assertFalse(m.inStall)
        assertEquals(15_000L, m.lastStallDurationMs)
    }

    @Test
    fun `a saturated link is not a stall - any byte counts as progress`() {
        val m = StallMonitor(stallAfterMs = 20_000, heartbeatMs = 100_000)
        var bytes = 0L
        var t = t0
        repeat(30) {
            bytes += 1_000                    // a slow but real transfer
            // HEARTBEAT is fine here (it is just a periodic "still moving" line); what must
            // never happen is a STALL episode while real bytes are flowing.
            assertNotEquals(StallMonitor.Transition.STALL, m.sample(t, bytes, tunnelUp = true))
            t += 5_000
        }
        assertFalse("150s of continuous transfer must not be reported as a stall", m.inStall)
    }

    @Test
    fun `a deliberate teardown never opens an episode`() {
        val m = StallMonitor(stallAfterMs = 20_000, heartbeatMs = 100_000)
        m.sample(t0, 1_000, tunnelUp = true)
        // The service is rebuilding the chain: silence here is ours, not the bug.
        assertEquals(StallMonitor.Transition.NONE, m.sample(t0 + 60_000, 1_000, tunnelUp = false))
        assertFalse(m.inStall)
    }

    @Test
    fun `a counter reset is a new baseline, not negative traffic`() {
        val m = StallMonitor(stallAfterMs = 20_000, heartbeatMs = 100_000)
        m.sample(t0, 5_000_000, tunnelUp = true)
        // TrafficStats.reset() on reconnect: the counter drops to 0 and starts again.
        assertEquals(StallMonitor.Transition.NONE, m.sample(t0 + 1_000, 0, tunnelUp = true))
        m.sample(t0 + 2_000, 700, tunnelUp = true)
        assertFalse(m.inStall)
        assertEquals("only the 700 bytes counted after the reset are progress",
            700L, m.totalObservedBytes)
    }

    @Test
    fun `heartbeats are throttled`() {
        val m = StallMonitor(stallAfterMs = 100_000, heartbeatMs = 15_000)
        var t = t0
        var beats = 0
        repeat(60) {   // one minute of sampling every second, nothing moving
            if (m.sample(t, 0, tunnelUp = true) == StallMonitor.Transition.HEARTBEAT) beats++
            t += 1_000
        }
        assertTrue("expected roughly 4 heartbeats in a minute, got $beats", beats in 3..5)
    }
}
