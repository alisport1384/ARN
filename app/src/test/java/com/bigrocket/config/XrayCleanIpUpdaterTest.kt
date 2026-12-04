package com.bigrocket.config

import com.bigrocket.service.XrayConfigBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayCleanIpUpdaterTest {

    @Test
    fun `vless domain link pins sni and host when replaced with clean ip and stays valid on second scan`() {
        val original =
            "vless://11111111-2222-3333-4444-555555555555@sub.mydomain.workers.dev:443?security=tls&type=ws&path=%2Fws#MyCF"

        val hint = XrayCleanIpUpdater.inspect(original)
        assertTrue(hint.compatible)
        assertEquals("sub.mydomain.workers.dev", hint.sniOrHost)
        assertEquals(443, hint.port)
        assertTrue(hint.tls)

        val pass1 = XrayCleanIpUpdater.applyCleanIp(original, "104.18.2.161")
        assertTrue(pass1 is XrayCleanIpUpdater.RewriteResult.Updated)
        val updated1 = (pass1 as XrayCleanIpUpdater.RewriteResult.Updated).updatedConfig
        assertTrue(updated1.contains("@104.18.2.161:443?"))
        assertTrue(updated1.contains("sni=sub.mydomain.workers.dev"))
        assertTrue(updated1.contains("host=sub.mydomain.workers.dev"))

        // Verify XrayConfigBuilder builds valid Xray JSON from the rewritten link
        val builtJson1 = JSONObject(XrayConfigBuilder.build(updated1, 10808, 12347))
        val outbound1 = builtJson1.getJSONArray("outbounds").getJSONObject(0)
        assertEquals(
            "104.18.2.161",
            outbound1.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0).getString("address"),
        )
        assertEquals(
            "sub.mydomain.workers.dev",
            outbound1.getJSONObject("streamSettings").getJSONObject("tlsSettings").getString("serverName"),
        )

        // Second scan on the already-rewritten IP link must keep SNI/Host and swap the IP cleanly
        val pass2 = XrayCleanIpUpdater.applyCleanIp(updated1, "172.67.73.40")
        assertTrue(pass2 is XrayCleanIpUpdater.RewriteResult.Updated)
        val updated2 = (pass2 as XrayCleanIpUpdater.RewriteResult.Updated).updatedConfig
        assertTrue(updated2.contains("@172.67.73.40:443?"))
        assertTrue(updated2.contains("sni=sub.mydomain.workers.dev"))
        assertTrue(updated2.contains("host=sub.mydomain.workers.dev"))
    }

    @Test
    fun `vmess base64 link rewrites add and preserves domain in sni and host`() {
        val vmessJson = JSONObject()
            .put("v", "2")
            .put("ps", "CF-VMess")
            .put("add", "cdn.example.com")
            .put("port", "2053")
            .put("id", "11111111-2222-3333-4444-555555555555")
            .put("aid", "0")
            .put("net", "ws")
            .put("type", "none")
            .put("host", "")
            .put("path", "/vmess")
            .put("tls", "tls")
            .put("sni", "")
            .toString()
        val link = "vmess://" + LooseBase64.encode(vmessJson.toByteArray(Charsets.UTF_8))

        val res = XrayCleanIpUpdater.applyCleanIp(link, "162.159.198.1")
        assertTrue(res is XrayCleanIpUpdater.RewriteResult.Updated)
        val updated = (res as XrayCleanIpUpdater.RewriteResult.Updated).updatedConfig
        val built = JSONObject(XrayConfigBuilder.build(updated, 10808, 12347))
        val outbound = built.getJSONArray("outbounds").getJSONObject(0)
        assertEquals(
            "162.159.198.1",
            outbound.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0).getString("address"),
        )
        assertEquals(
            "cdn.example.com",
            outbound.getJSONObject("streamSettings").getJSONObject("tlsSettings").getString("serverName"),
        )
    }

    @Test
    fun `reality and non-cdn links are safely refused`() {
        val reality =
            "vless://11111111-2222-3333-4444-555555555555@1.2.3.4:443?security=reality&pbk=abcd&sni=www.yahoo.com#Reality"
        assertFalse(XrayCleanIpUpdater.inspect(reality).compatible)
        assertTrue(XrayCleanIpUpdater.applyCleanIp(reality, "104.18.2.161") is XrayCleanIpUpdater.RewriteResult.Unsupported)

        val ss = "ss://YWVzLTI1Ni1nY206cGFzcw==@1.2.3.4:8388#SS"
        assertFalse(XrayCleanIpUpdater.inspect(ss).compatible)
    }
}
