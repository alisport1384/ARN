package com.bigrocket

import com.bigrocket.service.XrayConfigBuilder
import com.bigrocket.service.XrayTuning
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the runtime Xray config generated for BigRocket's two Xray chains from
 * both supported input models: a vless:// share link (model 1) and a full
 * v2rayNG/v2rayN-style JSON client config (model 2).
 */
class XrayConfigBuilderTest {

    private val vlessLink =
        "vless://d9924deb-67fa-45c1-b867-d0110af15f4a@example.alex-test.org:443" +
            "?encryption=none&security=tls&sni=example.alex-test.org&fp=firefox" +
            "&alpn=http%2F1.1&insecure=0&allowInsecure=0&type=ws&host=example.alex-test.org" +
            "&path=%2Fvl%2F09N6testGvwMS7F7%3Fed%3D2560#%F0%9F%92%A6%2026.%20VLESS"

    private fun clientJson(): String = JSONObject(
        """
        {
          "remarks": "VLESS - Domain : 443",
          "log": {"loglevel": "none"},
          "dns": {"servers": ["8.8.8.8"]},
          "inbounds": [
            {"listen": "127.0.0.1", "port": 10808, "protocol": "mixed", "tag": "mixed-in"}
          ],
          "outbounds": [
            {
              "protocol": "vless",
              "settings": {"vnext": [{"address": "example.alex-test.org", "port": 443,
                "users": [{"id": "d9924deb-67fa-45c1-b867-d0110af15f4a", "encryption": "none"}]}]},
              "streamSettings": {
                "network": "ws",
                "wsSettings": {"host": "example.alex-test.org", "path": "/vl/Etest?ed=2560"},
                "security": "tls",
                "tlsSettings": {"serverName": "example.alex-test.org", "fingerprint": "firefox"},
                "sockopt": {"domainStrategy": "UseIP", "tcpFastOpen": true}
              },
              "tag": "proxy"
            },
            {"protocol": "freedom", "tag": "direct"},
            {"protocol": "blackhole", "tag": "block"}
          ],
          "routing": {"rules": [{"network": "tcp", "outboundTag": "proxy", "type": "field"}]}
        }
        """.trimIndent()
    ).toString()

    @Test
    fun `vless link builds complete chained runtime config`() {
        val config = JSONObject(XrayConfigBuilder.build(vlessLink, inboundPort = 1839, chainPort = 12347))

        val inbounds = config.getJSONArray("inbounds")
        assertEquals(1, inbounds.length())
        val inbound = inbounds.getJSONObject(0)
        assertEquals("127.0.0.1", inbound.getString("listen"))
        assertEquals(1839, inbound.getInt("port"))
        assertEquals("socks", inbound.getString("protocol"))
        assertTrue(inbound.getJSONObject("settings").getBoolean("udp"))

        val outbounds = config.getJSONArray("outbounds")
        // proxy + chain + dns-out + direct + block (v1.7.0: DNS/routing are part of the
        // runtime config now, see XrayTuning)
        assertEquals(5, outbounds.length())
        assertEquals("proxy", outbounds.getJSONObject(0).getString("tag"))
        assertEquals("bonding-chain", outbounds.getJSONObject(1).getString("tag"))
        assertEquals("dns-out", outbounds.getJSONObject(2).getString("tag"))
        assertEquals("direct", outbounds.getJSONObject(3).getString("tag"))
        assertEquals("block", outbounds.getJSONObject(4).getString("tag"))

        val proxy = outbounds.getJSONObject(0)
        assertEquals("proxy", proxy.getString("tag"))
        assertEquals("vless", proxy.getString("protocol"))
        val vnext = proxy.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
        assertEquals("example.alex-test.org", vnext.getString("address"))
        assertEquals(443, vnext.getInt("port"))
        val user = vnext.getJSONArray("users").getJSONObject(0)
        assertEquals("d9924deb-67fa-45c1-b867-d0110af15f4a", user.getString("id"))
        assertEquals("none", user.getString("encryption"))

        val stream = proxy.getJSONObject("streamSettings")
        assertEquals("ws", stream.getString("network"))
        assertEquals("/vl/09N6testGvwMS7F7?ed=2560", stream.getJSONObject("wsSettings").getString("path"))
        assertEquals("example.alex-test.org", stream.getJSONObject("wsSettings").getString("host"))
        assertEquals("tls", stream.getString("security"))
        val tls = stream.getJSONObject("tlsSettings")
        assertEquals("example.alex-test.org", tls.getString("serverName"))
        assertEquals("firefox", tls.getString("fingerprint"))
        assertEquals("http/1.1", tls.getJSONArray("alpn").getString(0))
        assertFalse(tls.optBoolean("allowInsecure", false))

        // The transport dial MUST be chained through the local boundary.
        assertEquals("bonding-chain", stream.getJSONObject("sockopt").getString("dialerProxy"))
        val chain = outbounds.getJSONObject(1)
        assertEquals("bonding-chain", chain.getString("tag"))
        assertEquals("socks", chain.getString("protocol"))
        val server = chain.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("127.0.0.1", server.getString("address"))
        assertEquals(12347, server.getInt("port"))
    }

    @Test
    fun `client json keeps proxy outbound but replaces inbounds routing and sockopt`() {
        val config = JSONObject(XrayConfigBuilder.build(clientJson(), inboundPort = 1839, chainPort = 1819))

        // Client-config inbounds (10808 mixed) must not survive. The client's own dns and
        // routing blocks do not survive either - but the runtime config now always carries
        // BigRocket's own, so "discarded" is checked by content, not by absence.
        assertTrue(config.optJSONObject("routing") != null)
        assertTrue(config.optJSONObject("dns") != null)
        val dnsServers = config.getJSONObject("dns").getJSONArray("servers")
        assertEquals(
            "https://1.1.1.1/dns-query",
            dnsServers.getJSONObject(0).getString("address"),
        )
        // The pasted client routed only TCP with no DNS hijack; ours always hijacks port 53
        // first, so a name lookup can never depend on the server's UDP path.
        val firstRule = config.getJSONObject("routing").getJSONArray("rules").getJSONObject(0)
        assertEquals("53", firstRule.getString("port"))
        assertEquals("dns-out", firstRule.getString("outboundTag"))
        val inbound = config.getJSONArray("inbounds").getJSONObject(0)
        assertEquals(1839, inbound.getInt("port"))
        assertEquals("socks", inbound.getString("protocol"))

        val proxy = config.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vless", proxy.getString("protocol"))
        assertEquals(
            "example.alex-test.org",
            proxy.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0).getString("address"),
        )
        val sockopt = proxy.getJSONObject("streamSettings").getJSONObject("sockopt")
        // User sockopt (UseIP/tcpFastOpen = direct physical dial tuning) must be gone;
        // only the chain dialerProxy may remain.
        assertEquals("bonding-chain", sockopt.getString("dialerProxy"))
        assertFalse(sockopt.has("domainStrategy"))
        assertFalse(sockopt.has("tcpFastOpen"))

        // Aether chain target for Direct+Aether+Xray.
        val chain = config.getJSONArray("outbounds").getJSONObject(1)
        assertEquals(
            1819,
            chain.getJSONObject("settings").getJSONArray("servers").getJSONObject(0).getInt("port"),
        )
    }

    @Test
    fun `json without proxy outbound is rejected`() {
        val bad = """{"outbounds":[{"protocol":"freedom","tag":"direct"}]}"""
        try {
            XrayConfigBuilder.build(bad, 1839, 12347)
            throw AssertionError("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun `unsupported input is rejected`() {
        try {
            XrayConfigBuilder.build("ftp://not-a-config", 1839, 12347)
            throw AssertionError("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun `trojan link is chained through the local boundary`() {
        val config = JSONObject(
            XrayConfigBuilder.build("trojan://pw@t.example.com:443?sni=t.example.com#T", 1839, 12347)
        )
        val proxy = config.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("trojan", proxy.getString("protocol"))
        assertEquals(
            "bonding-chain",
            proxy.getJSONObject("streamSettings").getJSONObject("sockopt").getString("dialerProxy"),
        )
    }

    @Test
    fun `wireguard outbound gets only the chain dialer`() {
        val link = "wireguard://PRIVKEY@5.6.7.8:51820?publickey=PUB#wg"
        val proxy = JSONObject(XrayConfigBuilder.build(link, 1839, 12347))
            .getJSONArray("outbounds").getJSONObject(0)
        assertEquals("wireguard", proxy.getString("protocol"))
        val stream = proxy.getJSONObject("streamSettings")
        assertEquals(1, stream.length())
        assertEquals("bonding-chain", stream.getJSONObject("sockopt").getString("dialerProxy"))
    }

    @Test
    fun `several configs use the first and never leak user routing`() {
        val text = "trojan://pw@first.example.com:443#1\nvless://d9924deb-67fa-45c1-b867-d0110af15f4a@second.example.com:443?security=tls#2"
        val config = JSONObject(XrayConfigBuilder.build(text, 1839, 12347))
        val server = config.getJSONArray("outbounds").getJSONObject(0)
            .getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("first.example.com", server.getString("address"))
        assertEquals(5, config.getJSONArray("outbounds").length())
    }

    @Test
    fun `user proxySettings and mux cannot escape the chain`() {
        val json = """
            {"outbounds":[{"protocol":"vless","tag":"proxy","mux":{"enabled":true},
              "proxySettings":{"tag":"elsewhere"},"sendThrough":"192.168.1.5",
              "settings":{"vnext":[{"address":"a.example.com","port":443,"users":[{"id":"x"}]}]},
              "streamSettings":{"network":"tcp"}}]}
        """.trimIndent()
        val proxy = JSONObject(XrayConfigBuilder.build(json, 1839, 12347))
            .getJSONArray("outbounds").getJSONObject(0)
        assertFalse(proxy.has("mux"))
        assertFalse(proxy.has("proxySettings"))
        assertFalse(proxy.has("sendThrough"))
        assertEquals("proxy", proxy.getString("tag"))
    }

    @Test
    fun `dns is answered over tcp inside the tunnel not over plain udp`() {
        val config = JSONObject(XrayConfigBuilder.build(vlessLink, 1839, 12347))
        val dns = config.getJSONObject("dns")
        val servers = dns.getJSONArray("servers")
        assertEquals(2, servers.length())
        // Both resolvers must be DoH (https://) - a plain "8.8.8.8" entry would send the
        // device's lookups back over the UDP path this fix exists to remove.
        for (i in 0 until servers.length()) {
            assertTrue(servers.getJSONObject(i).getString("address").startsWith("https://"))
        }
        assertEquals("UseIP", dns.getString("queryStrategy"))

        val tags = config.getJSONArray("outbounds").let { array ->
            (0 until array.length()).map { array.getJSONObject(it).getString("tag") }
        }
        assertTrue(tags.contains("dns-out"))
        val dnsOut = config.getJSONArray("outbounds").getJSONObject(2)
        assertEquals("dns", dnsOut.getString("protocol"))
        assertEquals(
            "hijack",
            dnsOut.getJSONObject("settings").getJSONArray("rules").getJSONObject(0).getString("action"),
        )
    }

    @Test
    fun `udp is blocked by default and switched to the proxy on request`() {
        fun udpRule(tuning: XrayTuning): String {
            val rules = JSONObject(XrayConfigBuilder.build(vlessLink, 1839, 12347, tuning))
                .getJSONObject("routing").getJSONArray("rules")
            for (i in 0 until rules.length()) {
                val rule = rules.getJSONObject(i)
                if (rule.optString("network") == "udp") return rule.getString("outboundTag")
            }
            throw AssertionError("no udp rule")
        }
        assertEquals("block", udpRule(XrayTuning()))
        assertEquals("proxy", udpRule(XrayTuning(blockUdp = false)))
    }

    @Test
    fun `private ranges go direct and the port 53 rule stays first`() {
        val rules = JSONObject(XrayConfigBuilder.build(vlessLink, 1839, 12347))
            .getJSONObject("routing").getJSONArray("rules")
        // Order matters: port 53 first, otherwise a private-range match could swallow a
        // query aimed at a LAN resolver before the hijack ever sees it.
        assertEquals("53", rules.getJSONObject(0).getString("port"))
        assertEquals("direct", rules.getJSONObject(1).getString("outboundTag"))
        val ranges = rules.getJSONObject(1).getJSONArray("ip")
        val asText = (0 until ranges.length()).map { ranges.getString(it) }
        assertTrue(asText.contains("192.168.0.0/16"))
        assertTrue(asText.contains("10.0.0.0/8"))
        // geoip/geosite databases are not shipped with the app; a rule naming them would make
        // the core exit at startup.
        assertFalse(asText.any { it.startsWith("geoip:") || it.startsWith("geosite:") })
    }

    @Test
    fun `turning private routing off leaves only the port 53 hijack`() {
        val rules = JSONObject(
            XrayConfigBuilder.build(vlessLink, 1839, 12347, XrayTuning(routePrivateDirectly = false))
        ).getJSONObject("routing").getJSONArray("rules")
        assertEquals(3, rules.length())
        assertEquals("53", rules.getJSONObject(0).getString("port"))
        assertEquals("udp", rules.getJSONObject(1).getString("network"))
        assertEquals("tcp", rules.getJSONObject(2).getString("network"))
    }

    @Test
    fun `a plain udp resolver is replaced by doh instead of reaching the config`() {
        val config = JSONObject(
            XrayConfigBuilder.build(
                vlessLink,
                1839,
                12347,
                XrayTuning(dnsUrl = "8.8.8.8", fallbackDnsUrl = ""),
            )
        )
        val servers = config.getJSONObject("dns").getJSONArray("servers")
        assertEquals(1, servers.length())
        assertEquals(XrayTuning.DEFAULT_DNS_URL, servers.getJSONObject(0).getString("address"))
    }

    @Test
    fun `sniffing keeps the dial target as the client asked for it`() {
        val inbound = JSONObject(XrayConfigBuilder.build(vlessLink, 1839, 12347))
            .getJSONArray("inbounds").getJSONObject(0)
        val sniffing = inbound.getJSONObject("sniffing")
        assertTrue(sniffing.getBoolean("enabled"))
        assertTrue(sniffing.getBoolean("routeOnly"))
    }

    @Test
    fun `policy pins flow timeouts instead of inheriting core defaults`() {
        val level = JSONObject(XrayConfigBuilder.build(vlessLink, 1839, 12347))
            .getJSONObject("policy").getJSONObject("levels").getJSONObject("0")
        assertEquals(300, level.getInt("connIdle"))
        assertEquals(4, level.getInt("handshake"))
    }
}
