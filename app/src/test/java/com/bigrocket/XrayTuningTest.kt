package com.bigrocket

import com.bigrocket.service.XrayTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [XrayTuning] decides what reaches the core's `dns` block, and a resolver URL is handed
 * to the core verbatim. These tests pin the cases that must never get through: a plain UDP
 * resolver (the exact shape that put the device back on the broken path), an empty host,
 * and a "fallback" that is really the primary asked twice.
 */
class XrayTuningTest {

    @Test
    fun `doh urls are accepted as written`() {
        assertEquals(
            "https://1.1.1.1/dns-query",
            XrayTuning.normalizeDns("https://1.1.1.1/dns-query"),
        )
        assertEquals(
            "https://dns.google/dns-query",
            XrayTuning.normalizeDns("  https://dns.google/dns-query  "),
        )
        assertEquals("tcp+local://8.8.8.8", XrayTuning.normalizeDns("tcp+local://8.8.8.8"))
        assertEquals("localhost", XrayTuning.normalizeDns("localhost"))
    }

    @Test
    fun `plain udp resolvers are refused`() {
        assertNull(XrayTuning.normalizeDns("8.8.8.8"))
        assertNull(XrayTuning.normalizeDns("udp://1.1.1.1"))
        assertNull(XrayTuning.normalizeDns("1.1.1.1:53"))
        assertNull(XrayTuning.normalizeDns(""))
        assertNull(XrayTuning.normalizeDns(null))
        assertNull(XrayTuning.normalizeDns("https://"))
    }

    @Test
    fun `an unusable value falls back to the default resolver`() {
        assertEquals(
            XrayTuning.DEFAULT_DNS_URL,
            XrayTuning(dnsUrl = "8.8.8.8").normalized().dnsUrl,
        )
    }

    @Test
    fun `a fallback equal to the primary is dropped`() {
        val tuning = XrayTuning(
            dnsUrl = "https://1.1.1.1/dns-query",
            fallbackDnsUrl = "https://1.1.1.1/dns-query",
        ).normalized()
        assertNull(tuning.fallbackDnsUrl)
    }

    @Test
    fun `defaults mirror the profile that works in v2rayng`() {
        val tuning = XrayTuning()
        // Hostnames, not literal IPs: a field log showed the literal-IP DoH endpoints failing
        // certificate validation (no IP SANs) and timing out, which breaks every name lookup.
        // Asserted through the constants so this cannot rot again.
        assertEquals(XrayTuning.DEFAULT_DNS_URL, tuning.dnsUrl)
        assertEquals(XrayTuning.DEFAULT_FALLBACK_DNS_URL, tuning.fallbackDnsUrl)
        assertTrue(tuning.dnsUrl.startsWith("https://cloudflare-dns.com"))
        assertTrue(tuning.fallbackDnsUrl!!.startsWith("https://dns.google"))
        assertEquals(true, tuning.blockUdp)
    }
}
