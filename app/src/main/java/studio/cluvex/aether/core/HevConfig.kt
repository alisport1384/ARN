package studio.cluvex.aether.core

import android.content.Context
import java.io.File

/**
 * Writes hev-socks5-tunnel's YAML config to a private file and returns its path.
 *
 * Schema is heiher/hev-socks5-tunnel's own stable, documented format (tunnel/socks5/misc
 * sections) - not something invented here. `tunnel.name`/`tunnel.mtu` only matter for hev's
 * OWN internal lwIP netif; the real TUN device (and its real MTU) is BigRocketVpnService's
 * VpnService.Builder, whose fd is handed to TProxyStartService separately.
 */
object HevConfig {
    /**
     * [socksPort] defaults to Aether's listener; BigRocket's Xray chains pass
     * Xray's local SOCKS port instead so hev feeds whichever embedded engine
     * is the active entry point of the upstream chain.
     */
    fun write(
        context: Context,
        mtu: Int,
        socksPort: Int = TunnelConfig.SOCKS_PORT,
        logFile: String? = null,
        logLevel: String = DEFAULT_LOG_LEVEL,
    ): String {
        val file = File(context.filesDir, "hev-tunnel.yaml")
        file.writeText(buildYaml(mtu, socksPort, logFile, logLevel))
        return file.absolutePath
    }

    /**
     * The YAML on its own, with no Android dependency, so the exact keys the native core will
     * parse can be asserted in a plain JVM unit test (see HevConfigTest). A config that writes
     * keys hev doesn't know is silently ignored at runtime - which is precisely how a
     * six-figure-millisecond idle timeout turned out to be hev's 300000 ms default.
     */
    /**
     * hev's `misc.log-info`/`info` default is `warn`, which records nothing about individual
     * sessions. `info` is what makes the native side say `io timeout` when IT closes a session -
     * the single most useful line for "why did my connection drop" - and costs two lines per
     * TCP session. `debug` (used while the in-app log switch is on) adds session lifecycle.
     */
    const val DEFAULT_LOG_LEVEL = "info"

    fun buildYaml(
        mtu: Int,
        socksPort: Int = TunnelConfig.SOCKS_PORT,
        logFile: String? = null,
        logLevel: String = DEFAULT_LOG_LEVEL,
    ): String {
        // Deliberately NO comments in the emitted YAML: this file is parsed by hev's own
        // in-tree YAML reader, and a config it refuses to load means no packet engine at all
        // (the service falls back to the JVM router). Every value below is documented here,
        // in Kotlin, instead of inside the document.
        val lines = listOf(
            "tunnel:",
            "  mtu: $mtu",
            "  multi-queue: false",
            // hev's OWN userspace lwIP netif - not the Android TUN, whose address comes from
            // VpnService.Builder (see TunnelConfig.TUN_IPV4). Kept at the value every working
            // build so far has shipped: moving it during a stability fix is an unforced
            // variable.
            "  name: hev-tun0",
            "  ipv4: 10.0.0.2/24",
            "",
            "socks5:",
            "  port: $socksPort",
            "  address: '${TunnelConfig.SOCKS_HOST}'",
            // UDP over the SOCKS5 UDP ASSOCIATE datagram path, not TCP - this is what makes
            // QUIC/DNS/WhatsApp calls work at all.
            "  udp: 'udp'",
            "",
            "misc:",
            // Upstream's documented default. It used to be 20480 here; each session task runs
            // the whole relay on that stack, so a stack that small is a plausible cause of a
            // rare, load-dependent loss of a single session - the "one stream dies, everything
            // else is fine" shape of this bug. 86016 costs ~64 KiB more per concurrent
            // session, trivial next to the socket buffers already in play.
            "  task-stack-size: 86016",
            // Upstream's default. 5000 was tight for a mobile radio that is still waking up
            // (RRC idle -> connected can alone eat a couple of seconds).
            "  connect-timeout: 10000",
            // REAL key names, and the single most important line in this file. This used to be
            // written as `read-write-timeout`, a key hev does not know, so it was silently
            // ignored and hev's built-in 300000 ms TCP default applied: any relayed connection
            // that stayed quiet for five minutes was closed by the data plane - in the middle
            // of whatever the app was doing (an SSH session, a WebSocket, a long-poll, a
            // paused download). 900000 leaves Xray's own connIdle (300s, see
            // XrayConfigBuilder) as the innermost - and therefore the only - authority on idle
            // flows, which is exactly the layering a v2rayNG profile has.
            "  tcp-read-write-timeout: 900000",
            "  udp-read-write-timeout: 120000",
            // 0 = unlimited: bound the session table with the OS fd limit, not with a number
            // chosen blind. When it is finite hev evicts the least recently active session to
            // accept a new one, i.e. a live stream is dropped to make room.
            "  max-session-count: 0",
            // hev's logger is what proves who closed a session (see HevLogTail): with a path set
            // it appends to that file itself. IMPORTANT: hev treats a logger-init failure as
            // fatal (`if (res < 0) goto exit;` in hev-main.c), so the caller only passes a path
            // it has already proven writable - a diagnostics feature must never be able to stop
            // the tunnel from starting.
            "  log-level: $logLevel",
        ) + (logFile?.let { listOf("  log-file: '$it'") } ?: emptyList())
        return lines.joinToString("\n")
    }
}
