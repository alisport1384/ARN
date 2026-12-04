package studio.cluvex.aether.core

import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol

/**
 * Smart Anti-DPI Brain (Aether 1.7.0).
 *
 * Reads the engine's live output lines (`AetherProcess.recentEngineLines()`) to classify
 * the exact censorship mechanism on the active link, abandon hopeless UDP rungs early,
 * adapt the remaining Smart ladder in real time, and apply safe anti-DPI floors without
 * forcing `--ech auto` (which crashes when ECH DNS fetch is blocked).
 */
object DpiBrain {

    enum class Signal {
        UDP_BLOCKED,
        TLS_INTERFERENCE,
        GATEWAYS_FILTERED,
        API_BLOCKED,
        IDENTITY_DAMAGED,
        ECH_UNAVAILABLE,
        ENGINE_FAULT,
    }

    enum class Verdict {
        CLEAN_OR_UNKNOWN,
        IDENTITY_DAMAGED,
        ECH_UNAVAILABLE,
        API_BLOCKED,
        UDP_BLOCKED,
        TLS_INTERFERENCE,
        GATEWAYS_FILTERED,
        ENGINE_FAULT,
    }

    data class Diagnosis(
        val verdict: Verdict,
        val signals: Set<Signal>,
        val summary: String,
    )

    fun signalsOf(lines: List<String>): Set<Signal> {
        if (lines.isEmpty()) return emptySet()
        val found = LinkedHashSet<Signal>()
        var handshakeTimeouts = 0

        for (raw in lines) {
            val l = raw.lowercase()
            when {
                l.contains("stream did not contain valid utf-8") ||
                    l.contains("is not valid utf-8") ||
                    l.contains("config parse:") ->
                    found += Signal.IDENTITY_DAMAGED

                l.contains("ech") && (
                    l.contains("failed to fetch") ||
                        l.contains("no ech config") ||
                        l.contains("ech rejected") ||
                        l.contains("retry config")
                    ) ->
                    found += Signal.ECH_UNAVAILABLE

                (l.contains("registration") || l.contains("enrol") || l.contains("cloudflareclient") || l.contains("warp api")) &&
                    (l.contains("failed") || l.contains("error") || l.contains("timed out") || l.contains("status 403")) ->
                    found += Signal.API_BLOCKED

                l.contains("panic") || l.contains("fatal:") || l.contains("cannot link executable") ->
                    found += Signal.ENGINE_FAULT

                l.contains("connection reset") ||
                    l.contains("tls alert") ||
                    l.contains("handshake failure") ||
                    l.contains("unexpected eof") ||
                    l.contains("ssl_error") ||
                    l.contains("bad record mac") ->
                    found += Signal.TLS_INTERFERENCE

                l.contains("no working") && l.contains("endpoint") ||
                    l.contains("all candidates failed") ||
                    l.contains("0 reachable") ->
                    found += Signal.GATEWAYS_FILTERED

                l.contains("quiche") && l.contains("timed out") ||
                    l.contains("wireguard handshake timed out") ||
                    l.contains("udp send failed") ||
                    l.contains("operation not permitted") && l.contains("udp") -> {
                    handshakeTimeouts++
                    found += Signal.UDP_BLOCKED
                }

                l.contains("handshake timed out") -> {
                    handshakeTimeouts++
                    if (handshakeTimeouts >= 2) found += Signal.UDP_BLOCKED
                }
            }
        }
        return found
    }

    fun diagnose(lines: List<String>, dataProofFailed: Boolean = false): Diagnosis {
        val signals = signalsOf(lines).toMutableSet()
        if (dataProofFailed && signals.isEmpty()) {
            signals += Signal.GATEWAYS_FILTERED
        }
        val verdict = when {
            Signal.IDENTITY_DAMAGED in signals -> Verdict.IDENTITY_DAMAGED
            Signal.ENGINE_FAULT in signals -> Verdict.ENGINE_FAULT
            Signal.ECH_UNAVAILABLE in signals -> Verdict.ECH_UNAVAILABLE
            Signal.API_BLOCKED in signals -> Verdict.API_BLOCKED
            Signal.TLS_INTERFERENCE in signals -> Verdict.TLS_INTERFERENCE
            Signal.UDP_BLOCKED in signals -> Verdict.UDP_BLOCKED
            Signal.GATEWAYS_FILTERED in signals -> Verdict.GATEWAYS_FILTERED
            else -> Verdict.CLEAN_OR_UNKNOWN
        }
        val summary = when (verdict) {
            Verdict.IDENTITY_DAMAGED -> "فایل هویت موتور آسیب دیده بود (ترمیم خودکار فعال شد)"
            Verdict.ENGINE_FAULT -> "خطای داخلی موتور بومی"
            Verdict.ECH_UNAVAILABLE -> "کلید ECH در این شبکه قابل دریافت نیست؛ ادامه بدون اجبار ECH"
            Verdict.API_BLOCKED -> "دسترسی مستقیم به API ثبت‌نام WARP محدود شده است"
            Verdict.TLS_INTERFERENCE -> "تداخل DPI روی هندشیک TLS (اعمال تقطیع بسته و Noize)"
            Verdict.UDP_BLOCKED -> "مسدودی یا اختلال شدید UDP/QUIC؛ انتقال به HTTP/2 روی TCP"
            Verdict.GATEWAYS_FILTERED -> "گیت‌وی‌های فعلی داده عبور ندادند؛ تلاش روی استراتژی بعدی"
            Verdict.CLEAN_OR_UNKNOWN -> "بررسی مسیر شبکه"
        }
        return Diagnosis(verdict, signals, summary)
    }

    /**
     * Early-abandon check called every ~150 ms by [EngineReadiness.await].
     *
     * Never abandons a TCP/HTTP-2 rung early (it may legitimately be scanning), and never
     * abandons before 7 seconds; only cuts short pure-UDP rungs once the engine itself has
     * logged hard failure or repeated UDP handshake blackholing.
     */
    fun shouldAbandon(
        profile: ConnectionProfile,
        lines: List<String>,
        elapsedMs: Long,
    ): String? {
        val signals = signalsOf(lines)
        if (Signal.IDENTITY_DAMAGED in signals) return "identity damaged"
        if (Signal.ECH_UNAVAILABLE in signals && profile.ech) return "ech unavailable"
        if (elapsedMs < 7_000L) return null

        val usesUdp = profile.protocol == Protocol.WIREGUARD ||
            (profile.protocol == Protocol.GOOL && profile.goolMode == GoolMode.CLASSIC) ||
            ((profile.protocol == Protocol.MASQUE || profile.protocol == Protocol.MIM ||
                (profile.protocol == Protocol.GOOL && profile.goolMode == GoolMode.MODERN)) && !profile.masqueHttp2)

        if (usesUdp && Signal.UDP_BLOCKED in signals && Signal.GATEWAYS_FILTERED in signals) {
            return "udp blocked and gateways exhausted"
        }
        if (usesUdp && elapsedMs >= 12_000L && Signal.UDP_BLOCKED in signals) {
            return "udp handshake blocked (${elapsedMs}ms)"
        }
        return null
    }

    /**
     * Re-orders and hardens remaining Smart ladder attempts based on observed [signals].
     */
    fun adaptLadder(
        remaining: List<SmartAuto.Attempt>,
        signals: Set<Signal>,
    ): List<SmartAuto.Attempt> {
        if (remaining.isEmpty() || signals.isEmpty()) return remaining

        val adapted = remaining.map { attempt ->
            var p = attempt.profile
            if (Signal.ECH_UNAVAILABLE in signals && p.ech && p.echConfig.isBlank()) {
                p = p.copy(ech = false)
            }
            if (Signal.TLS_INTERFERENCE in signals) {
                p = p.copy(
                    fragment = true,
                    noize = floorNoize(p.noize, Noize.FIREWALL),
                )
            }
            if (Signal.UDP_BLOCKED in signals &&
                (p.protocol == Protocol.MASQUE || p.protocol == Protocol.MIM ||
                    (p.protocol == Protocol.GOOL && p.goolMode == GoolMode.MODERN))
            ) {
                p = p.copy(masqueHttp2 = true)
            }
            attempt.copy(profile = p)
        }

        return if (Signal.UDP_BLOCKED in signals) {
            // Pull TCP / HTTP-2 strategies ahead of pure-UDP strategies.
            val (tcpFirst, udpRest) = adapted.partition { it.profile.masqueHttp2 }
            tcpFirst + udpRest
        } else {
            adapted
        }
    }

    /**
     * Applies safe anti-DPI floors to a concrete profile without ever forcing `--ech auto`
     * when the user did not supply an explicit Base64 ECH config.
     */
    fun reconcile(
        profile: ConnectionProfile,
        signals: Set<Signal>,
        censoredNetwork: Boolean,
    ): ConnectionProfile {
        var p = profile
        if (Signal.ECH_UNAVAILABLE in signals && p.ech && p.echConfig.isBlank()) {
            p = p.copy(ech = false)
        }
        if (censoredNetwork || Signal.TLS_INTERFERENCE in signals) {
            p = p.copy(
                fragment = true,
                noize = floorNoize(p.noize, if (Signal.TLS_INTERFERENCE in signals) Noize.GFW else Noize.FIREWALL),
            )
        }
        if (Signal.UDP_BLOCKED in signals && p.protocol == Protocol.MASQUE) {
            p = p.copy(masqueHttp2 = true)
        }
        return p
    }

    fun floorNoize(current: Noize, minimum: Noize): Noize =
        if (current.ordinal >= minimum.ordinal) current else minimum
}
