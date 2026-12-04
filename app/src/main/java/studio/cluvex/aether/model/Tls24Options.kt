package studio.cluvex.aether.model

/**
 * Core 2.4.0's granular TLS 1.3 and Cloudflare API customisation knobs.
 *
 * Kept out of [ConnectionProfile]'s flat field list so a dozen low-level
 * handshake toggles do not sit beside `protocol` and `mtu`. Every field defaults
 * to "off / engine default", so an untouched instance produces an empty map in
 * [toEnv] and leaves the handshake byte-for-byte identical to a plain launch.
 *
 * All twelve settings are handed to the engine through `AETHER_*` environment
 * variables rather than argv (core 2.4.0 parses both identically in `main.rs`).
 * That keeps [ConnectionProfile.toArgs] readable in diagnostics logs and avoids
 * twelve extra entries on the process command line.
 */
data class Tls24Options(
    /** `AETHER_MASQUE_SNI`: TLS SNI sent to the MASQUE gateway (`host`, no port). */
    val masqueSni: String = "",
    /** `AETHER_API_SNI`: TLS SNI sent to the Cloudflare registration API. */
    val apiSni: String = "",
    /** `AETHER_API_HOST`: HTTP `Host` header sent to the registration API. */
    val apiHost: String = "",
    /** `AETHER_TLS13_CIPHERS`: colon/comma-separated TLS 1.3 cipher names. */
    val tls13Ciphers: String = "",
    /** `AETHER_TLS_KEY_SHARES`: key-share groups (`X25519`, `P-256`, `X25519MLKEM768`, …). */
    val tlsKeyShares: String = "",
    /** `AETHER_TLS_SIGALGS`: signature algorithms advertised in ClientHello. */
    val tlsSigalgs: String = "",
    /** `AETHER_TLS_CERT_COMPRESSION`: `brotli`, `zlib`, `none`, or comma list. */
    val tlsCertCompression: String = "",
    /** `AETHER_TLS_ALPS`: ALPS protocol list (`h3`, `h2`) or `off`/`none`. */
    val tlsAlps: String = "",
    /** `AETHER_TLS_TRUST_ANCHORS`: base64 trust-anchor IDs for extension `0xca34`. */
    val tlsTrustAnchors: String = "",
    /** `AETHER_TLS_SERVER_PADDING`: server-side record padding bytes (`0`..`16384`; `-1` = default). */
    val tlsServerPadding: Int = -1,
    /** `AETHER_ENABLE_GREASE_SIGALGS`: append a GREASE codepoint to signature_algorithms. */
    val enableGreaseSigalgs: Boolean = false,
    /** `AETHER_ENABLE_ECH_GREASE`: send BoringSSL's ECH GREASE extension when real ECH is off. */
    val enableEchGrease: Boolean = false,
    /** `AETHER_DISABLE_OCSP_STAPLING`: omit `status_request` from ClientHello. */
    val disableOcspStapling: Boolean = false,
    /** `AETHER_DISABLE_SCT`: omit `signed_certificate_timestamp` from ClientHello. */
    val disableSct: Boolean = false,
    /** `AETHER_DISABLE_SESSION_TICKET`: omit `session_ticket` from ClientHello. */
    val disableSessionTicket: Boolean = false,
    /** `AETHER_DISABLE_EXTENSION_PERMUTATION`: send ClientHello extensions in fixed order. */
    val disableExtensionPermutation: Boolean = false,
) {
    /** True when at least one knob departs from core 2.4.0's built-in defaults. */
    val isCustomized: Boolean
        get() = toEnv().isNotEmpty()

    /**
     * Emits only the variables that actually differ from the engine's defaults,
     * after stripping anything that cannot legally appear in the target grammar.
     */
    fun toEnv(): Map<String, String> = buildMap {
        sanitizeHost(masqueSni)?.let { put("AETHER_MASQUE_SNI", it) }
        sanitizeHost(apiSni)?.let { put("AETHER_API_SNI", it) }
        sanitizeHostHeader(apiHost)?.let { put("AETHER_API_HOST", it) }
        sanitizeTokenList(tls13Ciphers)?.let { put("AETHER_TLS13_CIPHERS", it) }
        sanitizeTokenList(tlsKeyShares)?.let { put("AETHER_TLS_KEY_SHARES", it) }
        sanitizeTokenList(tlsSigalgs)?.let { put("AETHER_TLS_SIGALGS", it) }
        sanitizeTokenList(tlsCertCompression)?.let { put("AETHER_TLS_CERT_COMPRESSION", it) }
        sanitizeTokenList(tlsAlps)?.let { put("AETHER_TLS_ALPS", it) }
        sanitizeTrustAnchors(tlsTrustAnchors)?.let { put("AETHER_TLS_TRUST_ANCHORS", it) }
        if (tlsServerPadding in 0..MAX_SERVER_PADDING) {
            put("AETHER_TLS_SERVER_PADDING", tlsServerPadding.toString())
        }
        if (enableGreaseSigalgs) put("AETHER_ENABLE_GREASE_SIGALGS", "1")
        if (enableEchGrease) put("AETHER_ENABLE_ECH_GREASE", "1")
        if (disableOcspStapling) put("AETHER_DISABLE_OCSP_STAPLING", "1")
        if (disableSct) put("AETHER_DISABLE_SCT", "1")
        if (disableSessionTicket) put("AETHER_DISABLE_SESSION_TICKET", "1")
        if (disableExtensionPermutation) put("AETHER_DISABLE_EXTENSION_PERMUTATION", "1")
    }

    companion object {
        const val MAX_SERVER_PADDING = 16_384

        private val HOST_RE = Regex("^[A-Za-z0-9._-]{1,253}$")
        private val HOST_HEADER_RE = Regex("^[A-Za-z0-9._:-]{1,260}$")
        private val TOKEN_LIST_RE = Regex("^[A-Za-z0-9_.,:+\\-/]{1,512}$")
        private val TRUST_ANCHORS_RE = Regex("^[A-Za-z0-9+/=_,\\-]{1,1024}$")

        /** Valid TLS SNI hostname (no scheme, path, whitespace or port). */
        fun sanitizeHost(raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty() || !HOST_RE.matches(t)) return null
            if (t.startsWith('.') || t.endsWith('.') || ".." in t) return null
            return t
        }

        /** Valid HTTP `Host` header (`host` or `host:port`, no CR/LF or path). */
        fun sanitizeHostHeader(raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty() || !HOST_HEADER_RE.matches(t)) return null
            val colon = t.indexOf(':')
            if (colon < 0) return sanitizeHost(t)
            val host = sanitizeHost(t.substring(0, colon)) ?: return null
            val port = t.substring(colon + 1).toIntOrNull() ?: return null
            if (port !in 1..65_535) return null
            return "$host:$port"
        }

        /** Cipher / group / sigalg / ALPS token list with whitespace collapsed out. */
        fun sanitizeTokenList(raw: String): String? {
            val compact = raw.trim().replace(" ", "")
            return compact.takeIf { it.isNotEmpty() && TOKEN_LIST_RE.matches(it) }
        }

        /** Base64 / URL-safe-base64 trust-anchor ID list. */
        fun sanitizeTrustAnchors(raw: String): String? {
            val compact = raw.trim().replace(" ", "")
            return compact.takeIf { it.isNotEmpty() && TRUST_ANCHORS_RE.matches(it) }
        }
    }
}
