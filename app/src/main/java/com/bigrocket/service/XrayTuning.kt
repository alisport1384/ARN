package com.bigrocket.service

/**
 * Runtime tuning for the embedded Xray core, i.e. the parts of the generated config that
 * are NOT the user's server (see [XrayConfigBuilder]).
 *
 * Why this exists at all: BigRocket's Xray is never the device VPN, it is one hop inside an
 * already-established chain, so [XrayConfigBuilder] rebuilds the runtime config instead of
 * trusting the pasted client JSON. That is correct for inbounds/sockopt, but it silently
 * threw away three things every working v2rayNG profile has - DNS, routing and the UDP
 * policy - and their absence is exactly what breaks "Direct + Xray" on this class of
 * config (see docs/DirectXray-Stability-fa.md):
 *
 *  - no `dns` block -> the device resolver queried 1.1.1.1 over raw UDP *through the
 *    tunnel*. A VLESS/WS profile served by a CDN (Cloudflare clean-IP + pages.dev, the
 *    sample profile in that document) carries no UDP, so every lookup died while harmless
 *    IP-literal probes still reported "tunnel is alive": connected, no internet.
 *  - no `routing` -> nothing hijacked port 53, and nothing kept QUIC from hanging on a
 *    transport that cannot carry it.
 *  - no `policy` -> the core fell back to defaults that never expire a half-dead flow.
 *
 * Defaults below mirror the profile the user reported as working in v2rayNG. They are
 * defaults, not policy: [XrayTuningStore] persists whatever the user picks.
 *
 * @param dnsUrl primary DoH resolver. DoH rides TCP, which is the whole point: it works on
 *   a transport that cannot carry UDP, and it is why DNS no longer dies with the tunnel's
 *   UDP path.
 * @param fallbackDnsUrl second DoH resolver, used by Xray only when the first one fails.
 *   `null`/blank disables it.
 * @param blockUdp drop outbound UDP (QUIC, and anything else that is not DNS) instead of
 *   pushing datagrams into a transport that may silently swallow them. `true` = v2rayNG
 *   behaviour: browsers fall back to TCP immediately instead of stalling ~30s on every
 *   QUIC attempt. `false` keeps UDP apps (voice calls, in-tunnel WireGuard) working, but
 *   only for servers whose UDP path actually works.
 * @param routePrivateDirectly send LAN / loopback / CGNAT destinations straight out
 *   (`freedom`) instead of through the server. Local printers, casting, and the router's
 *   own web UI keep working; it never touches the public path.
 * @param sniffDestination rebuild the destination from the TLS SNI / HTTP Host the client
 *   sent, so a domain-based route or a CDN front end sees the real host. `routeOnly` keeps
 *   the dial target as the client asked for it.
 */
data class XrayTuning(
    val dnsUrl: String = DEFAULT_DNS_URL,
    val fallbackDnsUrl: String? = DEFAULT_FALLBACK_DNS_URL,
    val blockUdp: Boolean = DEFAULT_BLOCK_UDP,
    val routePrivateDirectly: Boolean = true,
    val sniffDestination: Boolean = true,
) {

    /**
     * The same tuning with every unusable value replaced by its default.
     *
     * A resolver URL is handed to the core verbatim, so a typo (or a plain `8.8.8.8`, which
     * Xray would treat as a UDP resolver and put us straight back in the broken path this
     * class exists to remove) must never reach the config.
     */
    fun normalized(): XrayTuning {
        val primary = migrateLegacyDoh(normalizeDns(dnsUrl) ?: DEFAULT_DNS_URL)
        val fallback = normalizeDns(fallbackDnsUrl)?.let { migrateLegacyDoh(it) }
        return copy(
            dnsUrl = primary,
            // Two identical servers are not a fallback, they are one server asked twice.
            fallbackDnsUrl = fallback?.takeIf { !it.equals(primary, ignoreCase = true) },
        )
    }

    companion object {
        /**
         * DoH endpoints are addressed by NAME, not by literal IP.
         *
         * A field log settled this: with `https://1.1.1.1/dns-query` in the config, the core
         * logged `x509: cannot validate certificate for 1.1.1.1 because it doesn't contain any IP
         * SANs` 67 times and `context deadline exceeded` 83 times in one session - the DoH ride
         * goes through the same fronted transport as everything else, and what answers a literal
         * IP there can be an edge that has no matching certificate. The hostname form sends SNI,
         * so verification has something to check, and the four Cloudflare addresses are simply
         * not the only way to reach the same resolver.
         */
        const val DEFAULT_DNS_URL = "https://cloudflare-dns.com/dns-query"
        const val DEFAULT_FALLBACK_DNS_URL = "https://dns.google/dns-query"

        /**
         * Rewrites the old literal-IP DoH endpoints to their hostname equivalents.
         *
         * Purely textual and total: anything it does not recognise comes back unchanged, so a
         * user's own resolver is never replaced by a guess.
         */
        fun migrateLegacyDoh(url: String): String {
            val lower = url.lowercase()
            if (!lower.startsWith("https://")) return url
            val host = lower.substring("https://".length).substringBefore('/').substringBefore(':')
            val replacement = when (host) {
                "1.1.1.1", "1.0.0.1" -> "https://cloudflare-dns.com/dns-query"
                "8.8.8.8", "8.8.4.4" -> "https://dns.google/dns-query"
                "9.9.9.9", "149.112.112.112" -> "https://dns.quad9.net/dns-query"
                "94.140.14.14", "94.140.15.15" -> "https://dns.adguard-dns.com/dns-query"
                else -> return url
            }
            return replacement
        }
        const val DEFAULT_BLOCK_UDP = true

        /**
         * Accepts only a resolver that cannot depend on the very UDP path this tuning is
         * trying to replace:
         *  - `https://host/path` (DoH, RFC 8484) - dialled over TCP through the proxy;
         *  - `tcp+local://ip` - plain DNS over TCP, for a resolver on the far side;
         *  - `localhost` - the system resolver, used only when the user explicitly asks.
         * Everything else (`8.8.8.8`, `udp://...`, `https://` with no host) returns null.
         */
        fun normalizeDns(raw: String?): String? {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return null
            val lower = value.lowercase()
            if (lower.startsWith("tcp+local://")) {
                val host = value.substring("tcp+local://".length).substringBefore('/')
                return if (isIpLiteral(host) || host.equals("localhost", true)) value else null
            }
            if (lower == "localhost") return value
            if (!lower.startsWith("https://")) return null
            val host = value.substring("https://".length).substringBefore('/').substringBefore(':')
            if (host.isEmpty()) return null
            // DoH servers are addressed by IP or by a name; either is fine, but the string
            // must not smuggle a second entry or a scheme break into the config.
            if (!host.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' }) return null
            return value
        }

        private fun isIpLiteral(host: String): Boolean =
            host.isNotEmpty() && host.all { it.isDigit() || it == '.' }
    }
}
