package studio.cluvex.aether.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the exact keys the native hev core will parse.
 *
 * This exists because the failure mode being fixed here is silent: hev ignores a `misc` key it
 * does not know, so a typo in this file cannot fail to start - it just quietly leaves the
 * default in force. The default for TCP idle was 300000 ms, so a key named
 * `read-write-timeout` (which is not part of hev's schema) meant "close every relayed
 * connection that has been quiet for five minutes", with nothing anywhere to show for it.
 */
class HevConfigTest {

    private val yaml = HevConfig.buildYaml(mtu = 1400, socksPort = 1839)

    private fun value(key: String): String? =
        yaml.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key:") }
            ?.substringAfter(':')
            ?.trim()

    @Test
    fun `the effective entry port and mtu are written`() {
        assertEquals("1839", value("port"))
        assertEquals("1400", value("mtu"))
        assertEquals("127.0.0.1", value("address")?.trim('\''))
        assertEquals("udp", value("udp")?.trim('\''))
    }

    @Test
    fun `idle flows are not closed by the data plane`() {
        val tcp = value("tcp-read-write-timeout")?.toLong()
        assertTrue("tcp-read-write-timeout must be present (the old key was not one hev knows)",
            tcp != null && tcp >= 600_000L)
        val udp = value("udp-read-write-timeout")?.toLong()
        assertTrue("udp-read-write-timeout must be present", udp != null && udp >= 60_000L)
    }

    @Test
    fun `the legacy non-canonical key is gone`() {
        assertFalse("hev has no `read-write-timeout`; it silently ignored ours",
            yaml.contains(Regex("(?m)^\\s*read-write-timeout:")))
    }

    @Test
    fun `the session table is bounded by the os, not by a magic number`() {
        assertEquals("0", value("max-session-count"))
        assertTrue("a small stack can lose a session under load",
            (value("task-stack-size")?.toLong() ?: 0L) >= 65536L)
        assertTrue("a 5s connect timeout is too tight for a waking mobile radio",
            (value("connect-timeout")?.toLong() ?: 0L) >= 10_000L)
    }

    @Test
    fun `the native log is configured so hev reports its own session deaths`() {
        // Without a log-file hev writes nothing at all, and "hev closed this session" is then
        // invisible from the app - which is exactly the gap this cycle is closing.
        val withLog = HevConfig.buildYaml(mtu = 1400, socksPort = 1839, logFile = "/data/x/hev.log")
        assertTrue(withLog, withLog.contains("log-file: '/data/x/hev.log'"))
        assertEquals("info", withLog.lineSequence().map { it.trim() }
            .first { it.startsWith("log-level:") }.substringAfter(':').trim())

        // A caller that could not prove the path writable must leave it out entirely: hev treats
        // a logger-init failure as fatal, so a broken log path would cost the whole tunnel.
        val withoutLog = HevConfig.buildYaml(mtu = 1400, socksPort = 1839, logFile = null)
        assertFalse(withoutLog.contains("log-file"))
    }

    @Test
    fun `detail mode raises hev's own verbosity`() {
        val debug = HevConfig.buildYaml(mtu = 1400, socksPort = 1839, logLevel = "debug")
        assertTrue(debug, debug.contains("log-level: debug"))
    }

    @Test
    fun `the document stays parseable - no comments, no blank-line oddities`() {
        assertFalse("hev's own YAML reader is best kept with a comment-free document",
            yaml.contains("#"))
        assertTrue(yaml.startsWith("tunnel:"))
        assertTrue(yaml.contains("\nsocks5:\n"))
        assertTrue(yaml.contains("\nmisc:\n"))
    }
}
