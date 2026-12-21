package com.bigrocket.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The structural diagnostics used to be an always-on recorder with its own file, ring and
 * auto-diagnosis report. The user asked for that to be removed and for the information to live in
 * the app's own log - so what has to be true now is the *opposite* of what the old tests checked:
 *
 *  1. with the log switch OFF, nothing is recorded anywhere (no back door, no automatic file),
 *  2. with it ON, engine/session/relay events appear in the app log under their old tags,
 *  3. the stall detector still works and still tells the user (that is a notification, not a log),
 *  4. there is no export of a separate report any more.
 */
class ForensicsTest {

    @Before
    fun setUp() {
        Forensics.clock = { 0L }
        AppLogger.setEnabledForTests(true)
        AppLogger.clear()
        Forensics.onStall = null
        Forensics.clear()   // counters, stall detector and the notification quiet window
    }

    @After
    fun tearDown() {
        AppLogger.setEnabledForTests(false)
        Forensics.onStall = null
        Forensics.stateProvider = null
    }

    @Test
    fun `an event lands in the app log under its own tag`() {
        Forensics.event("engine", "hev restarting for the new entry port 1839")
        val log = AppLogger.recent(50)
        assertTrue(log.toString(), log.any { it.contains("[engine]") && it.contains("entry port 1839") })
    }

    @Test
    fun `with the log switch off nothing is recorded at all`() {
        AppLogger.setEnabledForTests(false)
        AppLogger.clear()
        // clear() itself logs; drop that line so the assertion is about the event below.
        val before = AppLogger.recent(50).size
        Forensics.event("engine", "this must not be stored")
        Forensics.detail("hev", "nor this")
        assertEquals("a disabled log must stay empty", before, AppLogger.recent(50).size)
        assertTrue(AppLogger.recent(50).none { it.contains("this must not be stored") })
    }

    @Test
    fun `the separate report export is gone`() {
        val methods = Forensics::class.java.methods.map { it.name }
        assertTrue("LogExporter must not exist any more",
            runCatching { Class.forName("com.bigrocket.service.LogExporter") }.isFailure)
        assertTrue("Forensics.exportText must be gone", "exportText" !in methods)
        assertTrue("HevLogTail.exportText must be gone",
            "exportText" !in HevLogTail::class.java.methods.map { it.name })
    }

    @Test
    fun `counters still answer how often something happened`() {
        Forensics.reasons.bump("engine_switch")
        Forensics.reasons.bump("engine_switch")
        assertEquals(2, Forensics.reasons.snapshot().first { it.first == "engine_switch" }.second)
    }

    @Test
    fun `silence while the tunnel claims to be up is reported and the user is told once`() {
        var alerts = 0
        Forensics.onStall = { alerts++ }
        Forensics.stateProvider = { "engine=hev hevUp=true" }

        Forensics.sample(nowMs = 0, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 25_000, consumed = 0, tunnelUp = true)

        val log = AppLogger.recent(50).joinToString("\n")
        assertTrue(log, log.contains("[STALL]") && log.contains("no application bytes"))
        assertTrue("the snapshot must be frozen into the line", log.contains("engine=hev hevUp=true"))
        assertEquals(1, alerts)
        assertEquals(1, Forensics.reasons.snapshot().first { it.first == "stall_episodes" }.second)

        // A second episode inside the quiet window must not buzz the user again.
        Forensics.sample(nowMs = 60_000, consumed = 5_000, tunnelUp = true)
        Forensics.sample(nowMs = 61_000, consumed = 5_000, tunnelUp = true)
        Forensics.sample(nowMs = 90_000, consumed = 5_000, tunnelUp = true)
        assertEquals("one notification per 10 minutes", 1, alerts)
    }

    @Test
    fun `recovery is recorded with the duration`() {
        Forensics.sample(nowMs = 0, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 25_000, consumed = 0, tunnelUp = true)
        Forensics.sample(nowMs = 30_000, consumed = 4_096, tunnelUp = true)
        val log = AppLogger.recent(50).joinToString("\n")
        assertTrue(log, log.contains("traffic resumed"))
        assertEquals(1, Forensics.reasons.snapshot().first { it.first == "stall_recoveries" }.second)
    }

    @Test
    fun `a deliberately down tunnel is not a stall`() {
        Forensics.sample(nowMs = 0, consumed = 0, tunnelUp = false)
        Forensics.sample(nowMs = 60_000, consumed = 0, tunnelUp = false)
        assertTrue(AppLogger.recent(50).none { it.contains("[STALL]") })
        assertEquals(0, Forensics.reasons.snapshot().firstOrNull { it.first == "stall_episodes" }?.second ?: 0)
    }

    @Test
    fun `clearing resets the counters and says so in the log`() {
        Forensics.reasons.bump("engine_switch", 3)
        Forensics.clear()
        assertEquals(0, Forensics.reasons.snapshot().firstOrNull { it.first == "engine_switch" }?.second ?: 0)
        assertTrue(AppLogger.recent(20).any { it.contains("cleared by user") })
    }

    @Test
    fun `the app log export is one file with one timeline`() {
        Forensics.event("relay", "chain entry moved 1821 -> 1839")
        val export = AppLogger.exportText()
        assertTrue(export, export.startsWith("== BigRocket app log =="))
        assertTrue(export, export.contains("chain entry moved 1821 -> 1839"))
        assertTrue("no separate forensics section any more", !export.contains("[forensics] structured timeline"))
    }
}
