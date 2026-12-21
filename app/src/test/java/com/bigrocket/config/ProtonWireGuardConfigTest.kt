package com.bigrocket.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pins the WireGuard `.conf` reader the Proton exit depends on.
 *
 * The profile is what the user pastes from Proton's site, so the shapes that must survive are
 * the ones a clipboard actually produces: CRLF line endings, `#` comments, lower/mixed-case
 * keys, the `DNS`/`Table`/`Jc` fields Proton adds for its own client, an endpoint with or
 * without a port. Every failure has to be a ConfigParseException with a Persian message - never
 * an index error and never a silently half-parsed profile that the core then refuses.
 */
class ProtonWireGuardConfigTest {

    private val privateKey = "aB3dEfGhIjKlMnOpQrStUvWxYz0123456789+/aBc="
    private val publicKey = "xY9zAbCdEfGhIjKlMnOpQrStUvWxYz0123456789+/Qr="

    private fun profile(
        interfaceBlock: String = "PrivateKey = $privateKey\nAddress = 10.2.0.2/32\nDNS = 10.2.0.1\nMTU = 1420",
        peerBlock: String = "PublicKey = $publicKey\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = 146.70.199.34:51820",
    ): String = "[Interface]\n$interfaceBlock\n\n[Peer]\n$peerBlock\n"

    @Test
    fun `reads a standard proton free profile`() {
        val conf = ProtonWireGuardParser.parse(profile())
        assertEquals(privateKey, conf.privateKey)
        assertEquals(listOf("10.2.0.2/32"), conf.addresses)
        assertEquals(1420, conf.mtu)
        assertEquals("146.70.199.34", conf.peer.endpointHost)
        assertEquals(51820, conf.peer.endpointPort)
        assertEquals(publicKey, conf.peer.publicKey)
        assertEquals(listOf("0.0.0.0/0", "::/0"), conf.peer.allowedIps)
        assertEquals(25, conf.peer.keepaliveSecs)
        assertNull(conf.peer.presharedKey)
        assertEquals("146.70.199.34:51820", conf.endpoint)
    }

    @Test
    fun `survives CRLF comments mixed case and proton's own extra fields`() {
        val text = "[interface]\r\n" +
            "# BQM6MDAwMDAwMDA=\r\n" +
            "privatekey = $privateKey\r\n" +
            "address = 10.2.0.2/32\r\n" +
            "dns = 10.2.0.1\r\n" +
            "mtu = 1420\r\n" +
            "table = auto\r\n" +
            "\r\n" +
            "[PEER]\r\n" +
            "# NL-FREE#1\r\n" +
            "PublicKey = $publicKey\r\n" +
            "AllowedIPs = 0.0.0.0/0, ::/0\r\n" +
            "Endpoint = nl-free-01.protonvpn.net:51820\r\n" +
            "PersistentKeepalive = 15\r\n"
        val conf = ProtonWireGuardParser.parse(text)
        assertEquals("nl-free-01.protonvpn.net", conf.peer.endpointHost)
        assertEquals(15, conf.peer.keepaliveSecs)
        assertEquals(1420, conf.mtu)
    }

    @Test
    fun `an endpoint without a port uses wireguard's default`() {
        val conf = ProtonWireGuardParser.parse(
            profile(peerBlock = "PublicKey = $publicKey\nEndpoint = 146.70.199.34"),
        )
        assertEquals("146.70.199.34", conf.peer.endpointHost)
        assertEquals(ProtonWireGuardParser.DEFAULT_PORT, conf.peer.endpointPort)
    }

    @Test
    fun `an ipv6 endpoint in brackets keeps its host and port`() {
        val conf = ProtonWireGuardParser.parse(
            profile(peerBlock = "PublicKey = $publicKey\nEndpoint = [2a01:4f8:c17:1::1]:51820"),
        )
        assertEquals("2a01:4f8:c17:1::1", conf.peer.endpointHost)
        assertEquals(51820, conf.peer.endpointPort)
    }

    @Test
    fun `only the first peer is used`() {
        val conf = ProtonWireGuardParser.parse(
            profile(
                peerBlock = "PublicKey = $publicKey\nEndpoint = 1.2.3.4:51820\n\n" +
                    "[Peer]\nPublicKey = $publicKey\nEndpoint = 5.6.7.8:51820",
            ),
        )
        assertEquals("1.2.3.4", conf.peer.endpointHost)
    }

    @Test
    fun `mtu is clamped to what the tunnel can carry`() {
        assertEquals(1420, ProtonWireGuardParser.parse(profile(interfaceBlock = "PrivateKey = $privateKey\nAddress = 10.2.0.2/32\nMTU = 9000")).mtu)
        assertEquals(1280, ProtonWireGuardParser.parse(profile(interfaceBlock = "PrivateKey = $privateKey\nAddress = 10.2.0.2/32\nMTU = 120")).mtu)
        assertEquals(ProtonWireGuardParser.DEFAULT_MTU, ProtonWireGuardParser.parse(profile(interfaceBlock = "PrivateKey = $privateKey\nAddress = 10.2.0.2/32")).mtu)
    }

    @Test
    fun `several interface addresses are all kept`() {
        val conf = ProtonWireGuardParser.parse(
            profile(interfaceBlock = "PrivateKey = $privateKey\nAddress = 10.2.0.2/32, 2a07:b944::2/128"),
        )
        assertEquals(listOf("10.2.0.2/32", "2a07:b944::2/128"), conf.addresses)
    }

    @Test
    fun `a preshared key is carried only when present`() {
        val psk = "pSk+/0123456789aBcDeFgHiJkLmNoPqRsTuVwXy="
        val conf = ProtonWireGuardParser.parse(
            profile(peerBlock = "PublicKey = $publicKey\nPresharedKey = $psk\nEndpoint = 1.2.3.4:51820"),
        )
        assertEquals(psk, conf.peer.presharedKey)
        assertNull(ProtonWireGuardParser.parse(profile()).peer.presharedKey)
    }

    @Test
    fun `missing parts are rejected with a reason`() {
        assertRejected(profile(interfaceBlock = "Address = 10.2.0.2/32"))          // no PrivateKey
        assertRejected(profile(peerBlock = "AllowedIPs = 0.0.0.0/0"))                // no PublicKey
        assertRejected(profile(interfaceBlock = "PrivateKey = $privateKey"))         // no Address
        assertRejected(profile(peerBlock = "PublicKey = $publicKey"))                // no Endpoint
        assertRejected("")                                                          // empty paste
        assertRejected("   \n\n  ")                                                 // whitespace only
    }

    @Test
    fun `describe never reveals the key`() {
        val conf = ProtonWireGuardParser.parse(profile())
        val text = conf.describe()
        assertTrue(text.contains("146.70.199.34:51820"))
        assertTrue(!text.contains(privateKey))
        assertTrue(!text.contains(publicKey))
    }

    private fun assertRejected(text: String) {
        try {
            ProtonWireGuardParser.parse(text)
            fail("expected ConfigParseException for: $text")
        } catch (e: ConfigParseException) {
            assertTrue("message must be user facing", (e.message ?: "").length > 5)
        }
    }
}
