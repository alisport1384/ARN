package com.bigrocket.service

import com.bigrocket.config.ConfigInputParser
import com.bigrocket.config.ConfigParseException
import com.bigrocket.config.ProtonWireGuardConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the runtime Xray config for BigRocket's two Xray chains from the
 * user-supplied configuration (XrayConfigStore). Input parsing lives in
 * com.bigrocket.config (ConfigInputParser): share links (vless, vmess, trojan, ss,
 * socks, wireguard), several links in one text, base64 subscription bodies, and full
 * client JSON (v2rayNG / v2rayN style, or a bare outbound). When the input holds more
 * than one config, the first one is used.
 *
 * The parsed outbound is treated as a TEMPLATE for the proxy server itself. The final
 * runtime config is always rebuilt deterministically around BigRocket's own
 * topology, because Xray here is never the device VPN — it is one hop inside
 * an already-established chain:
 *
 *   TUN → hev/JVM router → [socks-in 127.0.0.1:SOCKS_PORT] Xray [proxy outbound]
 *       → dialerProxy → [chain-out socks 127.0.0.1:chainPort] → bonding/Aether
 *
 *  - Inbounds from a pasted JSON are DISCARDED: Xray must listen only on
 *    BigRocket's local SOCKS port, never on the client-config ports (10808...).
 *  - The proxy outbound's transport dial is forced through `dialerProxy` onto
 *    the local chain target (BondingSocksServer for Direct+Xray, Aether's
 *    SOCKS listener for Direct+Aether+Xray). Any user `sockopt` is replaced:
 *    options like domainStrategy=UseIP/tcpFastOpen apply to a direct physical
 *    dial, which must never happen here (it would escape the bonded paths).
 *  - geoip/geosite data files are not shipped with the app, so no routing rule
 *    here may reference them; private ranges are written out as CIDRs.
 *
 * What is NOT discarded any more is DNS, routing and the UDP policy (v1.7.0 changes,
 * [XrayTuning]). They are rebuilt too, but rebuilt to match what a working v2rayNG
 * profile does, because their absence was the difference between "connects" and
 * "actually works":
 *
 *  - `dns` is a DoH resolver dialled over TCP *through the proxy outbound*. BigRocket's
 *    relay engines hand Xray an IP literal for every flow (the TUN packet only carries
 *    an address), so all name resolution for the device happens as UDP:53 through this
 *    core. Straight UDP inside VLESS/WS is the one thing a CDN-fronted profile cannot
 *    carry - the exact profile shape in docs/DirectXray-Stability-fa.md.
 *  - `routing` hijacks port 53 onto that resolver (`dns-out`), sends private ranges
 *    straight out, and decides what happens to the rest of UDP.
 *  - `policy` pins flow timeouts instead of inheriting whatever the core defaults to.
 */
object XrayConfigBuilder {

    /** Outbound tag Xray's transport dials are chained through. */
    const val CHAIN_TAG = "bonding-chain"

    /** Tag of the user's server outbound. Also the default route target. */
    const val PROXY_TAG = "proxy"

    /** Answers hijacked DNS queries from the `dns` block instead of sending them out. */
    const val DNS_OUT_TAG = "dns-out"

    /** `freedom`: private/LAN destinations leave from the phone, not from the server. */
    const val DIRECT_TAG = "direct"

    /** `blackhole`: dropped on purpose (blocked UDP when [XrayTuning.blockUdp]). */
    const val BLOCK_TAG = "block"

    /** The Proton WireGuard egress of the Proton exit instance ([buildProton]). */
    const val PROTON_TAG = "proton"

    /**
     * Private and link-local ranges, written as CIDRs because geosite/geoip databases are
     * not shipped. 100.64.0.0/10 is CGNAT (some carriers put the phone behind it).
     */
    private val PRIVATE_RANGES = listOf(
        "127.0.0.0/8",
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "100.64.0.0/10",
        "::1/128",
        "fc00::/7",
        "fe80::/10",
    )

    /**
     * @param rawConfig    user input: share link(s), subscription body or client JSON
     *                     (see ConfigInputParser)
     * @param inboundPort  local SOCKS5 port Xray must listen on (loopback only)
     * @param chainPort    local SOCKS5 port Xray must dial out through
     *                     (BondingSocksServer.PORT or Aether's SOCKS port)
     * @param tuning       DNS / UDP / routing policy (see [XrayTuning], [XrayTuningStore])
     * @return the complete runtime config JSON text
     */
    fun build(
        rawConfig: String,
        inboundPort: Int,
        chainPort: Int,
        tuning: XrayTuning = XrayTuning(),
    ): String {
        val effective = tuning.normalized()
        val configs = try {
            ConfigInputParser.parse(rawConfig)
        } catch (e: ConfigParseException) {
            AppLogger.log("XrayConfig", "config rejected: ${e.message}")
            throw e
        }
        val selected = configs.first()
        AppLogger.log(
            "XrayConfig",
            "parsed ${configs.size} config(s); using #1 (${selected.protocol})",
        )
        val proxyOutbound = JSONObject(selected.outbound.toString()) // deep copy

        proxyOutbound.put("tag", PROXY_TAG)

        // Force the transport dial through the local chain target. The whole
        // sockopt block is replaced on purpose — see the class doc comment.
        val streamSettings = proxyOutbound.optJSONObject("streamSettings") ?: JSONObject().also {
            proxyOutbound.put("streamSettings", it)
        }
        streamSettings.put("sockopt", JSONObject().put("dialerProxy", CHAIN_TAG))

        // Mux would multiplex every flow onto one upstream stream; harmless in
        // principle, but it is part of the discarded client-side tuning and
        // must not survive from a pasted JSON with settings we cannot verify.
        proxyOutbound.remove("mux")

        val config = JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("dns", dnsBlock(effective))
            .put("inbounds", JSONArray().put(socksInbound(inboundPort, effective)))
            .put("outbounds", outbounds(proxyOutbound, chainPort))
            .put("routing", routing(effective))
            .put("policy", policy())
        // Operational summary for the in-app log: which server shape the chain uses
        // (never credentials - no uuid/password is ever logged).
        val vnext = proxyOutbound.optJSONObject("settings")?.optJSONArray("vnext")?.optJSONObject(0)
        val net = proxyOutbound.optJSONObject("streamSettings")?.optString("network") ?: "?"
        AppLogger.log(
            "XrayConfig",
            "built: ${proxyOutbound.optString("protocol")}/$net -> " +
                "${vnext?.optString("address") ?: "?"}:${vnext?.optInt("port") ?: 0}, " +
                "inbound=127.0.0.1:$inboundPort (udp on), chain dialerProxy -> 127.0.0.1:$chainPort",
        )
        AppLogger.log(
            "XrayConfig",
            "policy: dns=${effective.dnsUrl}" +
                (effective.fallbackDnsUrl?.let { " (fallback $it)" } ?: "") +
                ", port 53 -> $DNS_OUT_TAG, udp=" +
                (if (effective.blockUdp) "block (QUIC falls back to TCP)" else "proxy") +
                ", private ranges -> $DIRECT_TAG",
        )
        return config.toString(2)
    }

    /**
     * Builds the runtime config of the **Proton exit**: a loopback SOCKS5 listener whose only
     * way out is a WireGuard tunnel to the peer in [config].
     *
     * ## Why this is a separate instance and not another outbound in [build]
     *
     * WireGuard is a layer-3 tunnel spoken over UDP to a fixed peer. It cannot be carried by
     * a SOCKS5 hop the way Psiphon can (psiphon-tunnel-core has `UpstreamProxyURL`; the
     * WireGuard outbound dials its peer directly, and Aether's tunnel is TCP-only), so a
     * Proton exit cannot sit *inside* the Aether/Xray chain: it has to BE the outer transport.
     * Hence a second core with its own listener - the same shape [build] produces, minus the
     * user's server and minus `dialerProxy`, because there is nothing to chain through.
     *
     * UDP is deliberately routed to [PROTON_TAG] rather than blocked: unlike the Psiphon hop
     * (which is TCP-only), the WireGuard outbound carries UDP natively, so DNS and QUIC can
     * leave through Proton's exit like any other packet.
     *
     * @param endpointHost the peer address to dial; the caller passes a pre-resolved IP when
     *                     it could resolve one, so the core never has to look a name up while
     *                     its own tunnel is the thing that would have to carry the query.
     */
    fun buildProton(
        config: ProtonWireGuardConfig,
        inboundPort: Int,
        tuning: XrayTuning = XrayTuning(),
        endpointHost: String = config.peer.endpointHost,
    ): String {
        val effective = tuning.normalized()
        val peer = JSONObject()
            .put("publicKey", config.peer.publicKey)
            .put("endpoint", "$endpointHost:${config.peer.endpointPort}")
            .put("allowedIPs", JSONArray(config.peer.allowedIps))
            .put("keepAlive", config.peer.keepaliveSecs)
        config.peer.presharedKey?.let { psk -> peer.put("preSharedKey", psk) }
        val settings = JSONObject()
            .put("secretKey", config.privateKey)
            .put("address", JSONArray(config.addresses))
            .put("mtu", config.mtu)
            // Userspace netstack only: a kernel TUN needs root, which an Android app has not.
            .put("noKernelTun", true)
            .put("domainStrategy", "ForceIPv4")
            .put("peers", JSONArray().put(peer))

        val outbounds = JSONArray()
            .put(
                JSONObject()
                    .put("tag", PROTON_TAG)
                    .put("protocol", "wireguard")
                    .put("settings", settings),
            )
            .put(
                JSONObject()
                    .put("tag", DNS_OUT_TAG)
                    .put("protocol", "dns")
                    .put(
                        "settings",
                        JSONObject().put(
                            "rules",
                            JSONArray().put(JSONObject().put("action", "hijack")),
                        ),
                    ),
            )
            .put(
                JSONObject()
                    .put("tag", BLOCK_TAG)
                    .put("protocol", "blackhole")
                    .put("settings", JSONObject().put("response", JSONObject().put("type", "http"))),
            )
        val rules = JSONArray()
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("port", "53")
                    .put("outboundTag", DNS_OUT_TAG),
            )
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "udp")
                    .put("outboundTag", PROTON_TAG),
            )
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "tcp")
                    .put("outboundTag", PROTON_TAG),
            )
        val root = JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("dns", dnsBlock(effective))
            .put("inbounds", JSONArray().put(socksInbound(inboundPort, effective)))
            .put("outbounds", outbounds)
            .put(
                "routing",
                JSONObject().put("domainStrategy", "AsIs").put("rules", rules),
            )
            .put("policy", policy())
        // Key-free operational summary: the peer address is public, no key is ever logged.
        AppLogger.log(
            "XrayConfig",
            "built proton exit: wireguard -> ${config.endpoint} (dial $endpointHost), " +
                "mtu=${config.mtu}, keepalive=${config.peer.keepaliveSecs}s, " +
                "inbound=127.0.0.1:$inboundPort (udp on, all traffic -> $PROTON_TAG), " +
                "dns=${effective.dnsUrl}",
        )
        return root.toString(2)
    }

    /**
     * The DNS subsystem: DoH only.
     *
     * `queryStrategy: UseIP` (not UseIPv4/UseIPv6) keeps the behaviour Xray ships with and
     * that the reference profile uses; the important part is that every query leaves as an
     * HTTPS request through `proxy`, so it survives a transport with no UDP.
     */
    private fun dnsBlock(tuning: XrayTuning): JSONObject {
        val servers = JSONArray().put(
            JSONObject()
                .put("address", tuning.dnsUrl)
                .put("tag", "remote-dns"),
        )
        tuning.fallbackDnsUrl?.let { fallback ->
            servers.put(
                JSONObject()
                    .put("address", fallback)
                    .put("tag", "remote-dns-fallback"),
            )
        }
        return JSONObject()
            .put("servers", servers)
            .put("queryStrategy", "UseIP")
            .put("tag", "dns")
    }

    /**
     * Loopback SOCKS inbound, UDP on, with sniffing.
     *
     * Sniffing is enabled with `routeOnly: true`: the destination the relay engines asked
     * for is what gets dialled, but routing rules (and a CDN front end) still see the real
     * hostname from the TLS SNI / HTTP Host instead of a bare IP. Without `routeOnly` Xray
     * would silently rewrite the dial target, which is exactly the kind of surprise the
     * rest of this class exists to avoid.
     */
    private fun socksInbound(port: Int, tuning: XrayTuning): JSONObject {
        val inbound = JSONObject()
            .put("tag", "socks-in")
            .put("listen", "127.0.0.1")
            .put("port", port)
            .put("protocol", "socks")
            .put(
                "settings",
                JSONObject().put("auth", "noauth").put("udp", true),
            )
        if (tuning.sniffDestination) {
            inbound.put(
                "sniffing",
                JSONObject()
                    .put("enabled", true)
                    .put("destOverride", JSONArray().put("http").put("tls"))
                    .put("routeOnly", true),
            )
        }
        return inbound
    }

    private fun outbounds(proxy: JSONObject, chainPort: Int): JSONArray = JSONArray()
        .put(proxy)
        .put(
            JSONObject()
                .put("tag", CHAIN_TAG)
                .put("protocol", "socks")
                .put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject()
                                .put("address", "127.0.0.1")
                                .put("port", chainPort),
                        ),
                    ),
                ),
        )
        .put(
            JSONObject()
                .put("tag", DNS_OUT_TAG)
                .put("protocol", "dns")
                .put(
                    "settings",
                    JSONObject().put(
                        "rules",
                        JSONArray().put(JSONObject().put("action", "hijack")),
                    ),
                ),
        )
        .put(
            JSONObject()
                .put("tag", DIRECT_TAG)
                .put("protocol", "freedom")
                .put("settings", JSONObject().put("domainStrategy", "UseIP")),
        )
        .put(
            JSONObject()
                .put("tag", BLOCK_TAG)
                .put("protocol", "blackhole")
                .put("settings", JSONObject().put("response", JSONObject().put("type", "http"))),
        )

    /**
     * Routing, in the order the rules are evaluated.
     *
     * 1. port 53 (TCP *and* UDP) → [DNS_OUT_TAG]. This is the rule that makes name
     *    resolution independent of the server's UDP support: the query is answered by the
     *    DoH resolver above, over TCP, through the proxy outbound.
     * 2. private ranges → [DIRECT_TAG]: LAN, casting, router UI.
     * 3. UDP → block or proxy, per [XrayTuning.blockUdp].
     * 4. everything else (TCP) → the user's server.
     *
     * `domainStrategy: AsIs` on purpose: every destination BigRocket hands over is already
     * an IP literal, so `IPIfNonMatch` would add a DNS round trip per connection for no
     * routing benefit.
     */
    private fun routing(tuning: XrayTuning): JSONObject {
        val rules = JSONArray()
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("port", "53")
                    .put("outboundTag", DNS_OUT_TAG),
            )
        if (tuning.routePrivateDirectly) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("ip", JSONArray(PRIVATE_RANGES))
                    .put("outboundTag", DIRECT_TAG),
            )
        }
        rules
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "udp")
                    .put("outboundTag", if (tuning.blockUdp) BLOCK_TAG else PROXY_TAG),
            )
            .put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "tcp")
                    .put("outboundTag", PROXY_TAG),
            )
        return JSONObject()
            .put("domainStrategy", "AsIs")
            .put("rules", rules)
    }

    /**
     * Flow timeouts, matching the reference v2rayNG profile. `connIdle: 300` closes a flow
     * that has carried nothing for five minutes (without it a half-dead upstream stream can
     * sit there forever); `handshake: 4` bounds the TLS/WS handshake so a blocked server
     * fails in seconds instead of tens of seconds.
     */
    private fun policy(): JSONObject = JSONObject().put(
        "levels",
        JSONObject().put(
            "0",
            JSONObject()
                .put("connIdle", 300)
                .put("handshake", 4)
                .put("uplinkOnly", 1)
                .put("downlinkOnly", 1),
        ),
    )
}
