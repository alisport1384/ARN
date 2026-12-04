package studio.cluvex.aether.core

import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.EndpointMode
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol
import studio.cluvex.aether.model.ScanMode

/**
 * Builds Aether 1.7.0's Smart, Manual-Fallback, and Chained-Upstream connection plans.
 *
 * All three plans preserve every BigRocket invariant:
 *  - Never force `--ech auto` when the user did not configure a custom ECHConfigList.
 *  - Keep MASQUE / Modern-Gool / MIM on full built-in WARP ranges (never narrowed to
 *    WireGuard UDP probe survivors).
 *  - Put `MASQUE/HTTP-2` ahead of QUIC on Iranian SIMs, mobile data without proven QUIC,
 *    or SNI-filtered links so 15–60 s of hopeless UDP timeouts are skipped up front.
 *  - Give manual MASQUE (`directPlan`) a 3-pass fallback (`as configured` -> `HTTP/2` ->
 *    `HTTP/2 + fragment + GFW noize`) and `Xray -> Aether` (`customUpstreamPlan`) a fast
 *    `TURBO` pass before the user's full scan mode.
 */
object SmartPlusPlan {

    fun ladder(
        base: ConnectionProfile,
        fp: SmartAuto.Fingerprint,
        remembered: SmartPlusMemory.Entry? = null,
    ): List<SmartAuto.Attempt> {
        val safeBase = sanitizeAutoBase(base)
        val censored = fp.censored
        val floor = SmartAuto.antiDpiFloor(safeBase, censored)
        val preferH2First = fp.iranSim || !fp.quicReachable || (fp.onMobileData && fp.sniFiltered)

        val raw = ArrayList<SmartAuto.Attempt>(6)

        // 0) Remembered tactic for this exact network / mobile operator goes first.
        remembered?.let { mem ->
            raw += SmartAuto.Attempt(
                name = "remembered:${mem.protocol.name.lowercase()}${if (mem.masqueHttp2) "-h2" else ""}",
                profile = applyRemembered(safeBase, mem),
            )
        }

        val masqueH2 = safeBase.copy(
            protocol = Protocol.MASQUE,
            masqueHttp2 = true,
            fragment = safeBase.fragment || censored,
            noize = DpiBrain.floorNoize(floor, if (fp.sniFiltered) Noize.GFW else floor),
            scanMode = fastFirstScan(safeBase.scanMode),
        )

        val masqueH3 = safeBase.copy(
            protocol = Protocol.MASQUE,
            masqueHttp2 = false,
            fragment = safeBase.fragment || censored,
            noize = floor,
            scanMode = fastFirstScan(safeBase.scanMode),
        )

        val wireguard = SmartAuto.applyWgRangeIfHelpful(
            safeBase.copy(
                protocol = Protocol.WIREGUARD,
                masqueHttp2 = false,
                noize = DpiBrain.floorNoize(floor, if (censored) Noize.BALANCED else Noize.LIGHT),
                scanMode = fastFirstScan(safeBase.scanMode),
            ),
            fp,
        )

        // Core 2.4.0 Modern Gool (WireGuard inside MASQUE) lives in the MASQUE family!
        val goolModern = safeBase.copy(
            protocol = Protocol.GOOL,
            goolMode = GoolMode.MODERN,
            masqueHttp2 = preferH2First,
            fragment = true,
            noize = DpiBrain.floorNoize(floor, Noize.GFW),
            scanMode = thoroughFallbackScan(safeBase.scanMode),
        )

        val masqueDeepH2 = safeBase.copy(
            protocol = Protocol.MASQUE,
            masqueHttp2 = true,
            fragment = true,
            noize = DpiBrain.floorNoize(floor, Noize.AGGRESSIVE),
            scanMode = thoroughFallbackScan(safeBase.scanMode),
        )

        if (preferH2First) {
            raw += SmartAuto.Attempt("masque-h2", masqueH2)
            if (fp.quicReachable) raw += SmartAuto.Attempt("masque-h3", masqueH3)
            raw += SmartAuto.Attempt("wireguard-noize", wireguard)
            if (!fp.quicReachable) raw += SmartAuto.Attempt("masque-h3", masqueH3)
            raw += SmartAuto.Attempt("gool-masque", goolModern)
            raw += SmartAuto.Attempt("masque-h2-deep", masqueDeepH2)
        } else {
            raw += SmartAuto.Attempt("masque-h3", masqueH3)
            raw += SmartAuto.Attempt("wireguard", wireguard)
            raw += SmartAuto.Attempt("masque-h2", masqueH2)
            raw += SmartAuto.Attempt("gool-masque", goolModern)
            raw += SmartAuto.Attempt("masque-h2-deep", masqueDeepH2)
        }

        // Deduplicate by effective launch signature while preserving order.
        val seen = HashSet<String>()
        return raw.filter { attempt ->
            val key = "${attempt.profile.protocol}|${attempt.profile.goolMode}|" +
                "${attempt.profile.masqueHttp2}|${attempt.profile.fragment}|" +
                "${attempt.profile.noize}|${attempt.profile.scanMode}"
            seen.add(key)
        }
    }

    fun applyRemembered(base: ConnectionProfile, entry: SmartPlusMemory.Entry): ConnectionProfile =
        sanitizeAutoBase(base).copy(
            protocol = entry.protocol,
            goolMode = entry.goolMode,
            masqueHttp2 = entry.masqueHttp2,
            fragment = entry.fragment || base.fragment,
            noize = DpiBrain.floorNoize(base.noize, entry.noize),
            scanMode = fastFirstScan(base.scanMode),
        )

    /**
     * 3-pass fallback plan for a manually selected protocol (Aether 1.7.0 `directPlan`):
     *  - Keeps the user's exact protocol first.
     *  - If manual `MASQUE` (or `GOOL` Modern) on QUIC/HTTP-3 fails, falls back to HTTP/2
     *    over TCP and then HTTP/2 + fragmentation + GFW obfuscation.
     *  - If manual `WIREGUARD` fails with `Noize.OFF`, retries with `Noize.GFW`.
     */
    fun directPlan(userProfile: ConnectionProfile): List<SmartAuto.Attempt> {
        val clean = if (userProfile.ech && userProfile.echConfig.isBlank()) {
            // Keep explicit user ECH on pass 1, but fallback passes disable broken auto-ECH.
            userProfile
        } else {
            userProfile
        }
        val out = ArrayList<SmartAuto.Attempt>(3)
        out += SmartAuto.Attempt("manual:${clean.protocol.name.lowercase()}", clean)

        if (userProfile.hasManualPeer) return out

        when (userProfile.protocol) {
            Protocol.MASQUE, Protocol.MIM -> {
                if (!userProfile.masqueHttp2) {
                    out += SmartAuto.Attempt(
                        "manual:${userProfile.protocol.name.lowercase()}-h2",
                        userProfile.copy(
                            masqueHttp2 = true,
                            ech = userProfile.ech && userProfile.echConfig.isNotBlank(),
                        ),
                    )
                }
                val hardened = userProfile.copy(
                    masqueHttp2 = true,
                    fragment = true,
                    noize = DpiBrain.floorNoize(userProfile.noize, Noize.GFW),
                    ech = userProfile.ech && userProfile.echConfig.isNotBlank(),
                )
                if (hardened != out.last().profile) {
                    out += SmartAuto.Attempt(
                        "manual:${userProfile.protocol.name.lowercase()}-h2-hardened",
                        hardened,
                    )
                }
            }
            Protocol.GOOL -> {
                if (userProfile.goolMode == GoolMode.MODERN && !userProfile.masqueHttp2) {
                    out += SmartAuto.Attempt(
                        "manual:gool-h2",
                        userProfile.copy(
                            masqueHttp2 = true,
                            fragment = true,
                            noize = DpiBrain.floorNoize(userProfile.noize, Noize.GFW),
                            ech = userProfile.ech && userProfile.echConfig.isNotBlank(),
                        ),
                    )
                }
            }
            Protocol.WIREGUARD -> {
                if (userProfile.noize == Noize.OFF) {
                    out += SmartAuto.Attempt(
                        "manual:wireguard-gfw",
                        userProfile.copy(noize = Noize.GFW),
                    )
                }
            }
            Protocol.AUTO -> Unit
        }
        return out
    }

    /**
     * 2-pass plan when Aether runs chained behind Xray (`Direct + Xray + Aether`):
     * Xray's local SOCKS5/outbound is TCP-reliable, so Aether MUST run `MASQUE + HTTP/2`
     * (or `GOOL Modern + HTTP/2` / `MIM + HTTP/2`) without local ISP peer/range overrides.
     * Pass 1 tries a fast `TURBO` scan; if Xray's remote exit needs a wider scan, Pass 2
     * runs the user's full [ConnectionProfile.scanMode].
     */
    fun customUpstreamPlan(base: ConnectionProfile): List<SmartAuto.Attempt> {
        val tcpProto = when (base.protocol) {
            Protocol.MIM -> Protocol.MIM
            Protocol.GOOL -> Protocol.GOOL
            else -> Protocol.MASQUE
        }
        val stage = base.copy(
            protocol = tcpProto,
            goolMode = GoolMode.MODERN,
            masqueHttp2 = true,
            endpointMode = EndpointMode.AUTO,
            manualPeer = "",
            manualRange = "",
            chainedStage = true,
            ech = base.ech && base.echConfig.isNotBlank(),
        )
        if (base.scanMode == ScanMode.TURBO) {
            return listOf(SmartAuto.Attempt("chained:${tcpProto.name.lowercase()}-turbo", stage))
        }
        return listOf(
            SmartAuto.Attempt(
                "chained:${tcpProto.name.lowercase()}-turbo",
                stage.copy(scanMode = ScanMode.TURBO),
            ),
            SmartAuto.Attempt(
                "chained:${tcpProto.name.lowercase()}-${base.scanMode.name.lowercase()}",
                stage,
            ),
        )
    }

    private fun sanitizeAutoBase(base: ConnectionProfile): ConnectionProfile =
        if (base.ech && base.echConfig.isBlank()) base.copy(ech = false) else base

    private fun fastFirstScan(userScan: ScanMode): ScanMode = when (userScan) {
        ScanMode.TURBO, ScanMode.BALANCED -> userScan
        ScanMode.THOROUGH, ScanMode.STEALTH, ScanMode.IRONCLAD -> ScanMode.BALANCED
    }

    private fun thoroughFallbackScan(userScan: ScanMode): ScanMode = when (userScan) {
        ScanMode.TURBO -> ScanMode.BALANCED
        else -> userScan
    }
}
