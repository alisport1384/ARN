package com.bigrocket.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A field log (b18) showed what the DoH endpoints cost when they are addressed by literal IP:
 * 67 x `x509: cannot validate certificate for 1.1.1.1 ... doesn't contain any IP SANs` and 83 x
 * `context deadline exceeded` in a single session, i.e. name resolution - and therefore every
 * page - failing while the tunnel looked alive.
 *
 * These tests pin the two things that fix it: the defaults are hostnames, and a stored
 * literal-IP endpoint is migrated to the hostname form of the SAME resolver (never to somebody
 * else's).
 */
class XrayTuningDnsTest {

    @Test
    fun `the defaults are hostnames, not bare ip addresses`() {
        val tuning = XrayTuning()
        assertTrue(tuning.dnsUrl.startsWith("https://cloudflare-dns.com"))
        assertTrue(tuning.fallbackDnsUrl!!.startsWith("https://dns.google"))
        assertNotEquals(tuning.dnsUrl, tuning.fallbackDnsUrl)
    }

    @Test
    fun `a stored literal-ip endpoint moves to the same resolver by name`() {
        assertEquals(
            "https://cloudflare-dns.com/dns-query",
            XrayTuning.migrateLegacyDoh("https://1.1.1.1/dns-query"),
        )
        assertEquals(
            "https://cloudflare-dns.com/dns-query",
            XrayTuning.migrateLegacyDoh("https://1.0.0.1/dns-query"),
        )
        assertEquals(
            "https://dns.google/dns-query",
            XrayTuning.migrateLegacyDoh("https://8.8.8.8/dns-query"),
        )
        assertEquals(
            "https://dns.quad9.net/dns-query",
            XrayTuning.migrateLegacyDoh("https://9.9.9.9/dns-query"),
        )
    }

    @Test
    fun `a resolver it does not recognise is left exactly as it was`() {
        val mine = "https://dns.example.org/dns-query"
        assertEquals(mine, XrayTuning.migrateLegacyDoh(mine))
        assertEquals("tcp+local://8.8.8.8", XrayTuning.migrateLegacyDoh("tcp+local://8.8.8.8"))
    }

    @Test
    fun `normalizing an old stored tuning ends up on hostnames`() {
        val old = XrayTuning(dnsUrl = "https://1.1.1.1/dns-query", fallbackDnsUrl = "https://8.8.8.8/dns-query")
        val fixed = old.normalized()
        assertEquals("https://cloudflare-dns.com/dns-query", fixed.dnsUrl)
        assertEquals("https://dns.google/dns-query", fixed.fallbackDnsUrl)
    }

    @Test
    fun `two identical servers are not a fallback`() {
        val tuning = XrayTuning(
            dnsUrl = "https://1.1.1.1/dns-query",
            fallbackDnsUrl = "https://cloudflare-dns.com/dns-query",
        ).normalized()
        assertEquals("https://cloudflare-dns.com/dns-query", tuning.dnsUrl)
        assertEquals("both entries are the same resolver now", null, tuning.fallbackDnsUrl)
    }

    @Test
    fun `a plain ip is still rejected as a resolver`() {
        val tuning = XrayTuning(dnsUrl = "8.8.8.8").normalized()
        assertEquals(XrayTuning.DEFAULT_DNS_URL, tuning.dnsUrl)
    }
}
