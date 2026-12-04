package studio.cluvex.aether.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.EndpointMode
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol
import studio.cluvex.aether.model.ScanMode

/** Legacy strategy candidate wrapper retained for compatibility with [studio.cluvex.aether.vpn.AetherVpnService]. */
data class AutoCandidate(
    val profile: ConnectionProfile,
    val timeoutMs: Long,
    val label: String,
)

/**
 * Rewritten Smart Auto / DPI Fingerprinter (Aether 1.7.0).
 *
 * Key 1.7.0 fixes:
 *  - Real QUIC Version-Negotiation probe (`0x1a2a3a4a` 1200 B Long Header on UDP/443).
 *  - Dual-SIM active data subscription detection (`iranSim` for `MCC 432` + hashed operator).
 *  - Never forces `--ech auto` (which crashes when ECH DNS fetch is blocked in Iran).
 *  - Never restricts MASQUE/Gool scans to WireGuard UDP probe survivors (`wgRange` applies
 *    ONLY to pure WireGuard rungs).
 *  - Moves Core 2.4.0 Gool (`--gool`, WireGuard inside MASQUE) into the MASQUE family so it
 *    uses `aether-masque.toml` and works over HTTP/2 as well as QUIC.
 */
object SmartAuto {

    private const val TAG = "smart-auto"
    private const val PROBE_TIMEOUT_MS = 1_500
    private const val TOTAL_BUDGET_MS = 3_500L

    private data class ProbeRange(
        val cidr: String,
        val sampleIp: String,
        val tcpPort: Int = 443,
        val udpPort: Int = 2408,
    )

    private val PROBE_RANGES = listOf(
        ProbeRange("162.159.192.0/24", "162.159.192.1"),
        ProbeRange("162.159.193.0/24", "162.159.193.1"),
        ProbeRange("162.159.195.0/24", "162.159.195.1"),
        ProbeRange("162.159.198.0/24", "162.159.198.1", udpPort = 443),
        ProbeRange("162.159.199.0/24", "162.159.199.1", udpPort = 443),
        ProbeRange("188.114.96.0/24", "188.114.96.1"),
        ProbeRange("188.114.97.0/24", "188.114.97.1"),
        ProbeRange("188.114.98.0/24", "188.114.98.1"),
        ProbeRange("188.114.99.0/24", "188.114.99.1"),
    )

    data class RangeResult(
        val cidr: String,
        val tcpRttMs: Long?,
        val tlsClean: Boolean,
        val udpAlive: Boolean,
        val quicAlive: Boolean,
    ) {
        val reachable: Boolean get() = tcpRttMs != null || udpAlive || quicAlive
    }

    data class Fingerprint(
        val ispTag: String,
        val operatorKey: String,
        val iranSim: Boolean,
        val onMobileData: Boolean,
        val ranges: List<RangeResult>,
        val sniFiltered: Boolean,
        val quicReachable: Boolean,
    ) {
        val anyTcp: Boolean get() = ranges.any { it.tcpRttMs != null }
        val anyTls: Boolean get() = ranges.any { it.tlsClean }
        val anyUdp: Boolean get() = ranges.any { it.udpAlive }
        val censored: Boolean get() = iranSim || sniFiltered || (!quicReachable && anyTcp) || !anyTls
        val bestWgCidrs: List<String>
            get() = ranges
                .filter { it.udpAlive }
                .sortedBy { it.tcpRttMs ?: 999L }
                .map { it.cidr }
    }

    data class Attempt(
        val name: String,
        val profile: ConnectionProfile,
    )

    suspend fun fingerprint(context: Context): Fingerprint = withContext(Dispatchers.IO) {
        val meta = detectSimAndNetwork(context)
        val probed = withTimeoutOrNull(TOTAL_BUDGET_MS) {
            coroutineScope {
                val rangeJobs = PROBE_RANGES.map { r ->
                    async { probeRange(r) }
                }
                val sniJob = async { probeSniFilter() }
                Pair(rangeJobs.awaitAll(), sniJob.await())
            }
        }
        val results = probed?.first ?: emptyList()
        val sniFiltered = probed?.second ?: meta.iranSim
        val quicOk = results.any { it.quicAlive }

        val fp = Fingerprint(
            ispTag = meta.ispTag,
            operatorKey = meta.operatorKey,
            iranSim = meta.iranSim,
            onMobileData = meta.onMobileData,
            ranges = results,
            sniFiltered = sniFiltered,
            quicReachable = quicOk,
        )
        DiagnosticsLog.i(
            TAG,
            "DPI fingerprint: isp=${fp.ispTag} iranSim=${fp.iranSim} mobile=${fp.onMobileData} " +
                "tcp=${fp.anyTcp} tls=${fp.anyTls} quic=${fp.quicReachable} wgUdp=${fp.anyUdp} sniBlock=${fp.sniFiltered}",
        )
        fp
    }

    /** Builds the ordered 1.7.0 Smart strategy ladder. */
    fun buildPlan(
        base: ConnectionProfile,
        fp: Fingerprint,
        remembered: SmartPlusMemory.Entry? = null,
    ): List<Attempt> = SmartPlusPlan.ladder(base, fp, remembered)

    suspend fun resolve(context: Context, base: ConnectionProfile): ConnectionProfile {
        val fp = fingerprint(context)
        return buildPlan(base, fp).first().profile
    }

    // ------------------------------------------------------------------ probes

    private fun probeRange(r: ProbeRange): RangeResult {
        val tcp = measureTcp(r.sampleIp, r.tcpPort)
        val tls = if (tcp != null) probeTls(r.sampleIp, r.tcpPort, "cloudflare.com") else false
        val quic = probeQuicVersionNegotiation(r.sampleIp, 443)
        val udp = if (r.udpPort == 443) quic else probeWireGuardUdp(r.sampleIp, r.udpPort)
        return RangeResult(
            cidr = r.cidr,
            tcpRttMs = tcp,
            tlsClean = tls,
            udpAlive = udp,
            quicAlive = quic,
        )
    }

    private fun measureTcp(ip: String, port: Int): Long? = runCatching {
        val t0 = System.nanoTime()
        Socket().use { s ->
            s.soTimeout = PROBE_TIMEOUT_MS
            s.connect(InetSocketAddress(ip, port), PROBE_TIMEOUT_MS)
        }
        ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
    }.getOrNull()

    private fun probeTls(ip: String, port: Int, sni: String): Boolean = runCatching {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, null, null)
        Socket().use { raw ->
            raw.soTimeout = PROBE_TIMEOUT_MS
            raw.connect(InetSocketAddress(ip, port), PROBE_TIMEOUT_MS)
            (ctx.socketFactory.createSocket(raw, sni, port, true) as SSLSocket).use { ssl ->
                ssl.soTimeout = PROBE_TIMEOUT_MS
                ssl.sslParameters = ssl.sslParameters.apply {
                    serverNames = listOf(SNIHostName(sni))
                }
                ssl.startHandshake()
                true
            }
        }
    }.getOrDefault(false)

    private fun probeSniFilter(): Boolean {
        val clean = probeTls("162.159.198.1", 443, "www.cloudflare.com")
        if (!clean) return true
        val warpApi = probeTls("162.159.192.1", 443, "engage.cloudflareclient.com")
        return !warpApi
    }

    /**
     * Real RFC 9000 QUIC Version-Negotiation probe (`0x1a2a3a4a`, 1200 bytes) on UDP/443.
     * Any RFC-compliant QUIC server (including Cloudflare MASQUE edges) replies immediately
     * with a Version Negotiation packet (`version == 0x00000000`) when UDP/443 is open.
     */
    internal fun probeQuicVersionNegotiation(ip: String, port: Int): Boolean = runCatching {
        DatagramSocket().use { sock ->
            sock.soTimeout = 900
            val pkt = ByteArray(1200)
            val rnd = SecureRandom()
            rnd.nextBytes(pkt)
            // Long header (bit 7 = 1) + Fixed bit (bit 6 = 1)
            pkt[0] = 0xC0.toByte()
            // Greased version 0x1a2a3a4a triggers stateless Version Negotiation
            pkt[1] = 0x1A
            pkt[2] = 0x2A
            pkt[3] = 0x3A
            pkt[4] = 0x4A
            pkt[5] = 0x08 // DCID len = 8
            pkt[14] = 0x08 // SCID len = 8
            sock.send(DatagramPacket(pkt, pkt.size, InetSocketAddress(ip, port)))
            val resp = ByteArray(1500)
            val dp = DatagramPacket(resp, resp.size)
            sock.receive(dp)
            dp.length >= 7 && (resp[0].toInt() and 0x80) != 0
        }
    }.getOrDefault(false)

    private fun probeWireGuardUdp(ip: String, port: Int): Boolean = runCatching {
        DatagramSocket().use { sock ->
            sock.soTimeout = 800
            val buf = ByteArray(148)
            SecureRandom().nextBytes(buf)
            // WireGuard Handshake Initiation type = 1, reserved = 0,0,0 -> edge either drops
            // invalid MAC1 silently or returns ICMP/cookie; reachability is combined with QUIC.
            buf[0] = 1
            buf[1] = 0
            buf[2] = 0
            buf[3] = 0
            sock.send(DatagramPacket(buf, buf.size, InetSocketAddress(ip, port)))
            val resp = ByteArray(256)
            val dp = DatagramPacket(resp, resp.size)
            sock.receive(dp)
            dp.length >= 16
        }
    }.getOrDefault(false)

    private data class SimMeta(
        val ispTag: String,
        val operatorKey: String,
        val iranSim: Boolean,
        val onMobileData: Boolean,
    )

    private fun detectSimAndNetwork(context: Context): SimMeta = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val net = cm?.let { NetworkIdentity.physicalNetwork(it) }
        val caps = if (cm != null && net != null) cm.getNetworkCapabilities(net) else null
        val mobile = caps != null &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

        val tm = context.getSystemService(TelephonyManager::class.java)
        val dataTm = runCatching {
            val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SubscriptionManager.getActiveDataSubscriptionId()
            } else {
                SubscriptionManager.getDefaultDataSubscriptionId()
            }
            if (id != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                tm?.createForSubscriptionId(id)
            } else {
                null
            }
        }.getOrNull() ?: tm

        val simOp = dataTm?.simOperator?.trim().orEmpty()
        val netOp = dataTm?.networkOperator?.trim().orEmpty()
        val opCode = simOp.ifEmpty { netOp }
        val iranSim = opCode.startsWith("432")
        val ispTag = when {
            !mobile && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ->
                if (iranSim) "wifi-ir" else "wifi"
            opCode == "43211" -> "IR-MCI"
            opCode == "43235" -> "Irancell"
            opCode == "43220" -> "Rightel"
            opCode == "43232" -> "Taliya"
            opCode == "43212" -> "HiWEB"
            iranSim -> "IR-Cell"
            mobile -> "cellular"
            else -> "unknown"
        }
        val opKey = if (opCode.isNotBlank()) NetworkIdentity.hash("op|$opCode") else NetworkIdentity.UNKNOWN
        SimMeta(
            ispTag = ispTag,
            operatorKey = opKey,
            iranSim = iranSim,
            onMobileData = mobile,
        )
    }.getOrElse {
        SimMeta("unknown", NetworkIdentity.UNKNOWN, iranSim = false, onMobileData = false)
    }

    /** Helper used by [SmartPlusPlan] to apply WireGuard-only range narrowing safely. */
    internal fun applyWgRangeIfHelpful(
        profile: ConnectionProfile,
        fp: Fingerprint,
    ): ConnectionProfile {
        if (profile.endpointMode != EndpointMode.AUTO) return profile
        if (profile.protocol != Protocol.WIREGUARD &&
            !(profile.protocol == Protocol.GOOL && profile.goolMode == GoolMode.CLASSIC)
        ) {
            return profile
        }
        val wgCidrs = fp.bestWgCidrs
        if (wgCidrs.isEmpty()) return profile
        return profile.copy(
            endpointMode = EndpointMode.MANUAL_RANGE,
            manualRange = wgCidrs.take(4).joinToString(","),
        )
    }

    internal fun antiDpiFloor(base: ConnectionProfile, censored: Boolean): Noize =
        if (!censored) base.noize else DpiBrain.floorNoize(base.noize, Noize.FIREWALL)
}
