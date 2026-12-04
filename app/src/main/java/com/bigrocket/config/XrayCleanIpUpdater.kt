package com.bigrocket.config

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Safely inspects and updates BigRocket Xray configs with a Cloudflare Clean IP (Aether 1.7.0).
 *
 * Pure Kotlin/JVM + `org.json` so every rewrite rule is verified in `testDebugUnitTest`:
 *  1. Refuses `security=reality` as well as `ss://`, `wg://`, `wireguard://`, `socks://`
 *     because none of those sit behind Cloudflare's HTTP/TLS CDN reverse proxy.
 *  2. When replacing a domain address (e.g. `sub.mydomain.com`) with a Clean IP
 *     (e.g. `104.18.2.161`), automatically pins `sni` (when TLS is enabled) and `host` to
 *     the original domain if they were previously blank — preventing the classic bug where
 *     replacing the address causes Xray to send the raw IP as TLS SNI / HTTP Host.
 *  3. Supports `vless://`, `trojan://`, `vmess://` (both base64-JSON and URI forms), and
 *     full Xray JSON (`outbounds[0].settings.vnext[0].address` / `servers[0].address`).
 */
object XrayCleanIpUpdater {

    data class ScanHint(
        val compatible: Boolean,
        val sniOrHost: String?,
        val port: Int,
        val tls: Boolean,
        val reasonIfIncompatible: String? = null,
    )

    sealed class RewriteResult {
        data class Updated(val updatedConfig: String, val pinnedDomain: String?) : RewriteResult()
        data class Unsupported(val reason: String) : RewriteResult()
    }

    fun inspect(rawInput: String): ScanHint {
        val cleaned = LinkSyntax.cleanInput(rawInput)
        if (cleaned.isEmpty()) {
            return ScanHint(compatible = false, sniOrHost = null, port = 443, tls = true, reasonIfIncompatible = "کانفیگ Xray خالی است")
        }
        val firstLine = firstConfigEntry(cleaned)
        if (firstLine.startsWith("{")) {
            return inspectJson(cleaned)
        }
        val scheme = firstLine.substringBefore("://", "").lowercase()
        return when (scheme) {
            "vless", "trojan" -> inspectUriLink(firstLine)
            "vmess" -> inspectVmess(firstLine)
            "ss" -> ScanHint(false, null, 443, true, "پروتکل Shadowsocks پشت CDN کلودفلر قرار نمی‌گیرد")
            "wg", "wireguard" -> ScanHint(false, null, 443, true, "پروتکل WireGuard پشت CDN کلودفلر قرار نمی‌گیرد")
            "socks", "socks5" -> ScanHint(false, null, 443, true, "پروکسی SOCKS پشت CDN کلودفلر قرار نمی‌گیرد")
            else -> ScanHint(false, null, 443, true, "فرمت کانفیگ برای جایگزینی خودکار IP کلودفلر پشتیبانی نمی‌شود")
        }
    }

    fun applyCleanIp(rawInput: String, cleanIp: String): RewriteResult {
        val ip = cleanIp.trim()
        if (ip.isEmpty()) return RewriteResult.Unsupported("آدرس IP تمیز معتبر نیست")
        val cleaned = LinkSyntax.cleanInput(rawInput)
        if (cleaned.isEmpty()) return RewriteResult.Unsupported("کانفیگ Xray خالی است")

        if (cleaned.startsWith("{")) {
            return rewriteJson(cleaned, ip)
        }

        val lines = cleaned.lines().toMutableList()
        val idx = lines.indexOfFirst { val t = it.trim(); t.isNotEmpty() && !t.startsWith("#") && !t.startsWith("//") }
        if (idx < 0) return RewriteResult.Unsupported("لینک معتبری یافت نشد")

        val target = lines[idx].trim()
        val scheme = target.substringBefore("://", "").lowercase()
        val singleResult = when (scheme) {
            "vless", "trojan" -> rewriteUriLink(target, scheme, ip)
            "vmess" -> rewriteVmess(target, ip)
            else -> {
                val hint = inspect(target)
                RewriteResult.Unsupported(hint.reasonIfIncompatible ?: "این نوع لینک پشتیبانی نمی‌شود")
            }
        }
        return when (singleResult) {
            is RewriteResult.Updated -> {
                lines[idx] = singleResult.updatedConfig
                RewriteResult.Updated(lines.joinToString("\n"), singleResult.pinnedDomain)
            }
            is RewriteResult.Unsupported -> singleResult
        }
    }

    // ------------------------------------------------------------------ URI links (vless / trojan)

    private fun inspectUriLink(link: String): ScanHint = try {
        val u = LinkSyntax.UriParts.of(link)
        val sec = u.q("security").lowercase()
        if (sec == "reality") {
            ScanHint(false, null, 443, true, "لینک‌های REALITY مستقیماً به سرور وصل می‌شوند و از کلودفلر عبور نمی‌کنند")
        } else {
            val tls = sec == "tls" || (sec.isEmpty() && u.port in TLS_PORTS)
            val domain = u.q("sni", "host").takeIf { LinkSyntax.isDomain(it) }
                ?: u.host.takeIf { LinkSyntax.isDomain(it) }
            ScanHint(true, domain, u.port, tls)
        }
    } catch (e: Exception) {
        ScanHint(false, null, 443, true, e.message ?: "لینک نامعتبر است")
    }

    private fun rewriteUriLink(link: String, scheme: String, cleanIp: String): RewriteResult {
        val u = try {
            LinkSyntax.UriParts.of(link)
        } catch (e: Exception) {
            return RewriteResult.Unsupported(e.message ?: "لینک نامعتبر است")
        }
        val sec = u.q("security").lowercase()
        if (sec == "reality") {
            return RewriteResult.Unsupported("لینک‌های REALITY از CDN کلودفلر پشتیبانی نمی‌کنند")
        }

        val query = LinkedHashMap(u.query)
        val originalDomain = u.host.takeIf { LinkSyntax.isDomain(it) }
        val existingDomain = query["sni"]?.takeIf { LinkSyntax.isDomain(it) }
            ?: query["host"]?.takeIf { LinkSyntax.isDomain(it) }
        val effectiveDomain = existingDomain ?: originalDomain

        if (effectiveDomain == null) {
            return RewriteResult.Unsupported(
                "لینک فاقد دامنه (SNI/Host) است؛ بدون نام دامنه کلودفلر، جایگزینی با IP ممکن نیست",
            )
        }

        val isTls = sec == "tls" || (sec.isEmpty() && scheme == "trojan")
        if (isTls && query["sni"].isNullOrBlank()) {
            query["sni"] = effectiveDomain
        }
        val netType = (query["type"] ?: "tcp").lowercase()
        if (netType in HTTP_CARRIERS && query["host"].isNullOrBlank()) {
            query["host"] = effectiveDomain
        }

        val encodedUser = urlEncodeUser(u.user)
        val hostPart = LinkSyntax.hostPort(cleanIp, u.port)
        val queryPart = if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        val fragPart = if (u.name.isEmpty()) "" else "#${urlEncode(u.name)}"
        return RewriteResult.Updated(
            updatedConfig = "$scheme://$encodedUser@$hostPart$queryPart$fragPart",
            pinnedDomain = effectiveDomain,
        )
    }

    // ------------------------------------------------------------------ VMess

    private fun inspectVmess(link: String): ScanHint = try {
        val body = link.substringAfter("://").trim()
        val decoded = LinkSyntax.decodeLoose(body.substringBefore('#'))
        if (decoded == null || !decoded.trimStart().startsWith("{")) {
            inspectUriLink(link)
        } else {
            val o = JSONObject(decoded)
            val add = LinkSyntax.str(o, "add")
            val port = LinkSyntax.str(o, "port").toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
            val tls = LinkSyntax.str(o, "tls").equals("tls", ignoreCase = true)
            val domain = LinkSyntax.str(o, "sni").takeIf { LinkSyntax.isDomain(it) }
                ?: LinkSyntax.str(o, "host").takeIf { LinkSyntax.isDomain(it) }
                ?: add.takeIf { LinkSyntax.isDomain(it) }
            ScanHint(true, domain, port, tls)
        }
    } catch (e: Exception) {
        ScanHint(false, null, 443, true, e.message ?: "لینک vmess نامعتبر است")
    }

    private fun rewriteVmess(link: String, cleanIp: String): RewriteResult {
        val body = link.substringAfter("://").trim()
        val decoded = LinkSyntax.decodeLoose(body.substringBefore('#'))
        if (decoded == null || !decoded.trimStart().startsWith("{")) {
            return rewriteUriLink(link, "vmess", cleanIp)
        }
        val o = runCatching { JSONObject(decoded) }.getOrNull()
            ?: return RewriteResult.Unsupported("لینک vmess شامل JSON معتبر نیست")
        val add = LinkSyntax.str(o, "add")
        val sni = LinkSyntax.str(o, "sni")
        val host = LinkSyntax.str(o, "host")
        val tls = LinkSyntax.str(o, "tls").equals("tls", ignoreCase = true)

        val effectiveDomain = sni.takeIf { LinkSyntax.isDomain(it) }
            ?: host.takeIf { LinkSyntax.isDomain(it) }
            ?: add.takeIf { LinkSyntax.isDomain(it) }
            ?: return RewriteResult.Unsupported("لینک vmess فاقد دامنه کلودفلر (SNI/Host) است")

        o.put("add", cleanIp)
        if (tls && sni.isBlank()) o.put("sni", effectiveDomain)
        if (host.isBlank()) o.put("host", effectiveDomain)

        val encoded = LooseBase64.encode(o.toString().toByteArray(Charsets.UTF_8))
        return RewriteResult.Updated("vmess://$encoded", effectiveDomain)
    }

    // ------------------------------------------------------------------ Full Xray JSON

    private fun inspectJson(jsonText: String): ScanHint = try {
        val root = JSONObject(jsonText)
        val outbounds = root.optJSONArray("outbounds")
            ?: return ScanHint(false, null, 443, true, "فیلد outbounds در JSON یافت نشد")
        val first = (0 until outbounds.length())
            .mapNotNull { outbounds.optJSONObject(it) }
            .firstOrNull { it.optString("protocol") in setOf("vless", "vmess", "trojan") }
            ?: return ScanHint(false, null, 443, true, "پروتکل سازگار با کلودفلر در JSON یافت نشد")

        val stream = first.optJSONObject("streamSettings")
        val sec = stream?.optString("security")?.lowercase().orEmpty()
        if (sec == "reality") {
            return ScanHint(false, null, 443, true, "کانفیگ REALITY با CDN کلودفلر سازگار نیست")
        }
        val settings = first.optJSONObject("settings")
        val endpointObj = settings?.optJSONArray("vnext")?.optJSONObject(0)
            ?: settings?.optJSONArray("servers")?.optJSONObject(0)
            ?: return ScanHint(false, null, 443, true, "آدرس سرور در JSON یافت نشد")

        val addr = endpointObj.optString("address")
        val port = endpointObj.optInt("port", 443)
        val sni = stream?.optJSONObject("tlsSettings")?.optString("serverName").orEmpty()
        val wsHost = stream?.optJSONObject("wsSettings")?.optJSONObject("headers")?.optString("Host").orEmpty()
        val domain = sni.takeIf { LinkSyntax.isDomain(it) }
            ?: wsHost.takeIf { LinkSyntax.isDomain(it) }
            ?: addr.takeIf { LinkSyntax.isDomain(it) }
        ScanHint(true, domain, port, sec == "tls")
    } catch (e: Exception) {
        ScanHint(false, null, 443, true, "JSON نامعتبر است")
    }

    private fun rewriteJson(jsonText: String, cleanIp: String): RewriteResult = try {
        val root = JSONObject(jsonText)
        val outbounds = root.optJSONArray("outbounds")
            ?: return RewriteResult.Unsupported("فیلد outbounds در JSON یافت نشد")
        val first = (0 until outbounds.length())
            .mapNotNull { outbounds.optJSONObject(it) }
            .firstOrNull { it.optString("protocol") in setOf("vless", "vmess", "trojan") }
            ?: return RewriteResult.Unsupported("پروتکل سازگار با کلودفلر در JSON یافت نشد")

        val stream = first.optJSONObject("streamSettings")
        val sec = stream?.optString("security")?.lowercase().orEmpty()
        if (sec == "reality") {
            return RewriteResult.Unsupported("کانفیگ REALITY با CDN کلودفلر سازگار نیست")
        }
        val settings = first.optJSONObject("settings")
        val endpointObj = settings?.optJSONArray("vnext")?.optJSONObject(0)
            ?: settings?.optJSONArray("servers")?.optJSONObject(0)
            ?: return RewriteResult.Unsupported("آدرس سرور در JSON یافت نشد")

        val oldAddr = endpointObj.optString("address")
        val tlsObj = stream?.optJSONObject("tlsSettings")
        val wsHeaders = stream?.optJSONObject("wsSettings")?.optJSONObject("headers")
        val existingDomain = tlsObj?.optString("serverName")?.takeIf { LinkSyntax.isDomain(it) }
            ?: wsHeaders?.optString("Host")?.takeIf { LinkSyntax.isDomain(it) }
            ?: oldAddr.takeIf { LinkSyntax.isDomain(it) }
            ?: return RewriteResult.Unsupported("JSON فاقد دامنه کلودفلر (serverName/Host) است")

        endpointObj.put("address", cleanIp)
        if (sec == "tls" && tlsObj != null && tlsObj.optString("serverName").isBlank()) {
            tlsObj.put("serverName", existingDomain)
        }
        if (wsHeaders != null && wsHeaders.optString("Host").isBlank()) {
            wsHeaders.put("Host", existingDomain)
        }
        RewriteResult.Updated(root.toString(2), existingDomain)
    } catch (e: Exception) {
        RewriteResult.Unsupported(e.message ?: "خطا در بازنویسی JSON")
    }

    private fun firstConfigEntry(cleaned: String): String =
        cleaned.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .orEmpty()

    private fun urlEncode(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun urlEncodeUser(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%3A", ":")

    private val TLS_PORTS = setOf(443, 2053, 2083, 2087, 2096, 8443)
    private val HTTP_CARRIERS = setOf("ws", "httpupgrade", "xhttp", "splithttp", "http", "h2")
}
