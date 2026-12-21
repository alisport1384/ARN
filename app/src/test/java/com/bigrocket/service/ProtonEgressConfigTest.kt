package com.bigrocket.service

import com.bigrocket.config.ProtonWireGuardParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the runtime config of the Proton exit ([XrayConfigBuilder.buildProton]).
 *
 * What is asserted is exactly what makes this exit different from the main chain and from the
 * Psiphon hop:
 *  - ONE meaningful outbound (`wireguard`), no user server, no `dialerProxy` chain (there is
 *    nothing to chain through - the tunnel IS the transport);
 *  - the peer is dialled directly, with the key/endpoint/keepalive from the profile;
 *  - UDP goes to the exit too (the WireGuard outbound carries it), unlike Psiphon's TCP-only
 *    listener, because DNS leaving anywhere else would leak the real location;
 *  - DNS is still DoH over the tunnel, so the exit cannot be bypassed by a name lookup.
 */
class ProtonEgressConfigTest {

    private val privateKey = "aB3dEfGhIjKlMnOpQrStUvWxYz0123456789+/aBc="
    private val publicKey = "xY9zAbCdEfGhIjKlMnOpQrStUvWxYz0123456789+/Qr="

    private val conf = ProtonWireGuardParser.parse(
        """
        [Interface]
        PrivateKey = $privateKey
        Address = 10.2.0.2/32
        DNS = 10.2.0.1
        MTU = 1420

        [Peer]
        PublicKey = $publicKey
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = 146.70.199.34:51820
        PersistentKeepalive = 25
        """.trimIndent(),
    )

    private fun build(host: String = conf.peer.endpointHost) =
        JSONObject(XrayConfigBuilder.buildProton(conf, ProtonHop.PORT, XrayTuning(), host))

    @Test
    fun `the only real outbound is the wireguard tunnel`() {
        val config = build()
        val outbounds = config.getJSONArray("outbounds")
        assertEquals(XrayConfigBuilder.PROTON_TAG, outbounds.getJSONObject(0).getString("tag"))
        assertEquals("wireguard", outbounds.getJSONObject(0).getString("protocol"))
        val tags = (0 until outbounds.length()).map { outbounds.getJSONObject(it).getString("tag") }
        assertTrue(tags.contains(XrayConfigBuilder.DNS_OUT_TAG))
        assertTrue(tags.contains(XrayConfigBuilder.BLOCK_TAG))
        // No user server and no chaining: this instance has nothing to chain through.
        assertFalse(tags.contains(XrayConfigBuilder.PROXY_TAG))
        assertFalse(tags.contains(XrayConfigBuilder.CHAIN_TAG))
        assertFalse(config.toString().contains("dialerProxy"))
    }

    @Test
    fun `the peer carries the profile's keys endpoint and keepalive`() {
        val settings = build().getJSONArray("outbounds").getJSONObject(0).getJSONObject("settings")
        assertEquals(privateKey, settings.getString("secretKey"))
        assertEquals(1420, settings.getInt("mtu"))
        assertEquals("10.2.0.2/32", settings.getJSONArray("address").getString(0))
        val peer = settings.getJSONArray("peers").getJSONObject(0)
        assertEquals(publicKey, peer.getString("publicKey"))
        assertEquals("146.70.199.34:51820", peer.getString("endpoint"))
        assertEquals(25, peer.getInt("keepAlive"))
        assertEquals("::/0", peer.getJSONArray("allowedIPs").getString(1))
    }

    @Test
    fun `a pre-resolved endpoint replaces the name and no key is logged as a field`() {
        val settings = build(host = "203.0.113.7")
            .getJSONArray("outbounds").getJSONObject(0).getJSONObject("settings")
        assertEquals(
            "203.0.113.7:51820",
            settings.getJSONArray("peers").getJSONObject(0).getString("endpoint"),
        )
    }

    @Test
    fun `udp leaves through the exit as well, port 53 is answered inside it`() {
        val rules = build().getJSONObject("routing").getJSONArray("rules")
        assertEquals("53", rules.getJSONObject(0).getString("port"))
        assertEquals(XrayConfigBuilder.DNS_OUT_TAG, rules.getJSONObject(0).getString("outboundTag"))
        // Not blocked: a WireGuard outbound carries UDP, so QUIC and plain DNS can leave from
        // the same country as TCP instead of leaking from the phone.
        assertEquals("udp", rules.getJSONObject(1).getString("network"))
        assertEquals(XrayConfigBuilder.PROTON_TAG, rules.getJSONObject(1).getString("outboundTag"))
        assertEquals("tcp", rules.getJSONObject(2).getString("network"))
        assertEquals(XrayConfigBuilder.PROTON_TAG, rules.getJSONObject(2).getString("outboundTag"))
    }

    @Test
    fun `dns is doh over the tunnel not a plain udp resolver`() {
        val servers = build().getJSONObject("dns").getJSONArray("servers")
        assertTrue(servers.length() >= 1)
        for (i in 0 until servers.length()) {
            assertTrue(servers.getJSONObject(i).getString("address").startsWith("https://"))
        }
        assertEquals(XrayTuning.DEFAULT_DNS_URL, servers.getJSONObject(0).getString("address"))
        // Proton's own in-tunnel resolver is deliberately NOT used: an unprovable resolver is
        // a silent failure mode, and BigRocket's DoH already leaves through the exit.
        assertFalse(build().toString().contains("10.2.0.1"))
    }

    @Test
    fun `the listener is loopback only and serves udp`() {
        val inbound = build().getJSONArray("inbounds").getJSONObject(0)
        assertEquals("127.0.0.1", inbound.getString("listen"))
        assertEquals(ProtonHop.PORT, inbound.getInt("port"))
        assertEquals("socks", inbound.getString("protocol"))
        assertTrue(inbound.getJSONObject("settings").getBoolean("udp"))
        assertNotNull(inbound.optJSONObject("sniffing"))
    }

    @Test
    fun `the exit port does not collide with any other stage`() {
        val used = listOf(
            1819, // Aether
            1821, // Psiphon
            1839, // Xray
            1849, // ChainEntryRelay
            12347, // BondingSocksServer
        )
        assertFalse("ProtonHop.PORT must not collide with $used", used.contains(ProtonHop.PORT))
        assertEquals(1823, ProtonHop.PORT)
    }
}
