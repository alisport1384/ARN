package com.bigrocket.config

/**
 * A Proton VPN WireGuard profile, as downloaded from
 * account.protonvpn.com -> Downloads -> WireGuard configuration.
 *
 * Only what the Xray `wireguard` outbound needs is kept. Everything Proton adds for its
 * own clients (`DNS = 10.2.0.1`, the `Jc`/`Jmin`/`S1` Amnezia fields, `Table`) is either
 * dropped on purpose or ignored, because:
 *
 *  - DNS is answered by BigRocket's own DoH resolver over the tunnel (see XrayTuning), so
 *    Proton's in-tunnel resolver is neither needed nor wanted: pointing the device at a
 *    resolver we cannot prove adds a silent failure mode for no benefit.
 *  - Nothing here is ever logged. [describe] prints the endpoint country-ish host and the
 *    address class, never a key.
 */
data class ProtonWireGuardConfig(
    /** Interface PrivateKey - a secret. Never log it, never put it in an exception message. */
    val privateKey: String,
    /** Interface Address, one or more CIDRs (IPv4 and/or IPv6). */
    val addresses: List<String>,
    /** Interface MTU, clamped by [validate]. */
    val mtu: Int,
    /** The single [Peer] these configs carry. */
    val peer: ProtonPeer,
) {
    /** `host:port` of the peer, for logs and for the readiness message. */
    val endpoint: String get() = "${peer.endpointHost}:${peer.endpointPort}"

    /**
     * Short, key-free summary for the in-app log: `NL-free#12 146.70.199.34:51820`.
     * The host is Proton's name for the server and is what a user recognises.
     */
    fun describe(): String = "$endpoint (${addresses.firstOrNull() ?: "no address"}, mtu $mtu)"

    /** Rejects values the core would refuse to start with, with a reason a user can act on. */
    fun validate(): ProtonWireGuardConfig {
        if (privateKey.length < 40) {
            throw ConfigParseException("کلید خصوصی Proton در فایل کانفیگ معتبر نیست")
        }
        if (peer.publicKey.length < 40) {
            throw ConfigParseException("کلید عمومی peer در فایل کانفیگ Proton معتبر نیست")
        }
        if (addresses.isEmpty()) {
            throw ConfigParseException("فایل کانفیگ Proton خط Address ندارد - فایل کامل را از سایت پروتون بگیرید")
        }
        if (peer.endpointHost.isBlank() || peer.endpointPort !in 1..65535) {
            throw ConfigParseException("آدرس سرور Proton در فایل کانفیگ معتبر نیست")
        }
        return this
    }
}

/** One `[Peer]` block. Proton's configs carry exactly one. */
data class ProtonPeer(
    val publicKey: String,
    val endpointHost: String,
    val endpointPort: Int,
    val allowedIps: List<String> = listOf("0.0.0.0/0", "::/0"),
    /** PersistentKeepalive, seconds. Proton writes 25 in its own clients. */
    val keepaliveSecs: Int = 25,
    val presharedKey: String? = null,
)

/**
 * Parses a WireGuard `.conf` (the INI dialect WireGuard itself defines).
 *
 * Deliberately a hand-written parser rather than an INI library: the file is four
 * `key = value` pairs per section, it arrives from the clipboard (so CRLF, stray spaces and
 * `#`/`;` comments are normal), and every failure has to become a Persian sentence the user
 * can act on rather than an index-out-of-bounds.
 *
 * Rules that matter and are pinned by ProtonWireGuardConfigTest:
 *  - keys and section names are case-insensitive (`privatekey`, `PrivateKey`, `PRIVATEKEY`);
 *  - only the FIRST `[Peer]` is used - a Proton free config has one, and silently chaining
 *    two peers would be a routing decision we cannot verify end-to-end;
 *  - a missing `Endpoint` port defaults to 51820 (WireGuard's default) rather than failing;
 *  - `DNS`, `Table`, `Jc`/`Jmin`/`Jmax`/`S1`/`S2`/`H1..H4` are accepted and ignored.
 */
object ProtonWireGuardParser {

    /** WireGuard's own default when a config omits `ListenPort`/peer port. */
    const val DEFAULT_PORT = 51820

    /** Proton's config MTU. Clamped by [XrayConfigBuilder]-side code to 1280..1420. */
    const val DEFAULT_MTU = 1420

    private const val DEFAULT_KEEPALIVE = 25

    fun parse(text: String): ProtonWireGuardConfig {
        if (text.isBlank()) throw ConfigParseException("کانفیگ Proton خالی است")

        var section = ""
        var privateKey = ""
        var address = ""
        var mtu = ""
        var peerPublicKey = ""
        var peerPreshared = ""
        var peerEndpoint = ""
        var peerAllowedIps = ""
        var peerKeepalive = ""
        // Number of `[Peer]` blocks seen so far. Only the first one may write values: a
        // later block must be ignored COMPLETELY, not just skipped as a header (which would
        // leave its keys to overwrite the first peer's fields - the bug this counter fixes).
        var peerBlocks = 0

        for (rawLine in text.lineSequence()) {
            val line = stripComment(rawLine).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[")) {
                section = line.removePrefix("[").removeSuffix("]").trim().lowercase()
                if (section == "peer") peerBlocks++
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when {
                section == "interface" && key == "privatekey" -> privateKey = value
                section == "interface" && key == "address" -> address = value
                section == "interface" && key == "mtu" -> mtu = value
                section == "peer" && peerBlocks != 1 -> Unit // first peer wins
                section == "peer" && key == "publickey" -> peerPublicKey = value
                section == "peer" && key == "presharedkey" -> peerPreshared = value
                section == "peer" && key == "endpoint" -> peerEndpoint = value
                section == "peer" && key == "allowedips" -> peerAllowedIps = value
                section == "peer" && key == "persistentkeepalive" -> peerKeepalive = value
                // Everything else (DNS, Table, Jc, FwMark, ...) is intentionally ignored.
            }
        }

        val (host, port) = splitEndpoint(peerEndpoint)
        val addresses = address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val allowed = peerAllowedIps.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return ProtonWireGuardConfig(
            privateKey = privateKey.trim(),
            addresses = addresses,
            mtu = mtu.trim().toIntOrNull()?.coerceIn(1280, 1420) ?: DEFAULT_MTU,
            peer = ProtonPeer(
                publicKey = peerPublicKey.trim(),
                endpointHost = host,
                endpointPort = port,
                allowedIps = allowed.ifEmpty { listOf("0.0.0.0/0", "::/0") },
                keepaliveSecs = (peerKeepalive.trim().toIntOrNull() ?: DEFAULT_KEEPALIVE)
                    .coerceIn(0, 300),
                presharedKey = peerPreshared.trim().ifEmpty { null },
            ),
        ).validate()
    }

    /** `1.2.3.4:51820`, `[2a01::1]:51820`, `host` (= default port). */
    private fun splitEndpoint(value: String): Pair<String, Int> {
        val v = value.trim()
        if (v.isEmpty()) return "" to DEFAULT_PORT
        if (v.startsWith("[")) {
            val close = v.indexOf(']')
            if (close > 0) {
                val host = v.substring(1, close)
                val rest = v.substring(close + 1).removePrefix(":")
                return host to (rest.toIntOrNull() ?: DEFAULT_PORT)
            }
            return v.trim('[', ']') to DEFAULT_PORT
        }
        val colon = v.lastIndexOf(':')
        // A bare IPv6 literal has many colons - only the LAST one can be a port, and only
        // when what follows is numeric.
        if (colon > 0) {
            val maybePort = v.substring(colon + 1)
            if (maybePort.toIntOrNull() != null) {
                return v.substring(0, colon) to maybePort.toInt()
            }
        }
        return v to DEFAULT_PORT
    }

    /** Drops `#` / `;` comments (WireGuard itself uses `#`; the `;` form is common in samples). */
    private fun stripComment(line: String): String {
        val hash = line.indexOf('#')
        val semi = line.indexOf(';')
        val cut = when {
            hash < 0 && semi < 0 -> return line
            hash < 0 -> semi
            semi < 0 -> hash
            else -> minOf(hash, semi)
        }
        // A `#` inside a base64 key cannot happen (the alphabet is A-Za-z0-9+/=), so a
        // position-based cut is safe here.
        return line.substring(0, cut)
    }
}
