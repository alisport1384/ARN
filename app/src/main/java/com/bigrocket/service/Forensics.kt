package com.bigrocket.service

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Always-on, self-diagnosing record of *why* a connection ended.
 *
 * WHY THIS EXISTS SEPARATELY FROM [AppLogger]: AppLogger is opt-in, and a user reporting "it
 * dropped again" almost never had it on at the moment of the drop - the evidence was gone by the
 * time they could turn it on. So the structural half is recorded unconditionally: engine starts
 * and stops, chain rebuilds, per-session close *reasons*, network/power transitions, and a
 * stall/recovery detector fed by the real byte counter. Nothing here contains user content -
 * no domains, no payloads, no addresses beyond loopback ports - so it is safe to leave on.
 *
 * The rule this implements: a drop is a fact you either captured or lost. Everything else
 * (probe cadence, timeouts) is a guess by comparison, and this codebase already spent several
 * rounds guessing.
 *
 * Correlation: every line carries wall-clock time AND milliseconds since process start, so a
 * line here can be lined up with hev's own native log (see [HevLogTail]) and with logcat.
 *
 * SIZE: bounded and boring on purpose - a ring buffer in memory plus one capped file, rotated
 * once. A diagnostics tool that can fill the user's storage is a new bug, not a fix.
 */
object Forensics {
    private const val MAX_RING = 4_000
    private const val MAX_FILE_BYTES = 512 * 1024L
    private const val LOG_FILE = "forensics.log"
    private const val LOG_FILE_PREV = "forensics.log.1"

    private val wallFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val ring = ArrayDeque<String>()
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "forensics-writer").apply { isDaemon = true }
    }

    @Volatile private var dir: File? = null
    @Volatile private var logFile: File? = null
    /**
     * Monotonic clock, injectable so the recorder can be exercised in plain JVM unit tests
     * (android.os.SystemClock is a stub there) and so a test can drive stall transitions
     * deterministically instead of sleeping.
     */
    @Volatile var clock: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile private var startedAtMs: Long = 0L
    @Volatile private var buildStamp: String = "unknown-build"
    @Volatile private var detailEnabled: Boolean = false

    /** Set by the VPN service: a compact one-line snapshot of everything we know right now. */
    @Volatile var stateProvider: (() -> String)? = null

    /**
     * Called when a stall episode opens - i.e. the user just experienced a drop. Wired by the
     * VPN service to a notification, because the one thing that makes a field report happen is
     * being told, at that moment, that the evidence was captured and where to send it.
     */
    @Volatile var onStall: ((String) -> Unit)? = null

    private var lastStallNotifyAt = 0L
    private const val STALL_NOTIFY_QUIET_MS = 10 * 60 * 1000L

    /** Fed by the relay engines / supervisor; only ever read for the summary. */
    val reasons = ReasonCounters()

    private val stallMonitor = StallMonitor()
    val monitor: StallMonitor get() = stallMonitor

    /** Replies with the same signal hev's native side sees, wired in by the service. */
    @Volatile var trafficProvider: (() -> Long)? = null

    @Synchronized
    fun attach(context: Context) {
        if (dir != null) return
        val app = context.applicationContext
        dir = app.filesDir
        logFile = File(app.filesDir, LOG_FILE)
        buildStamp = runCatching {
            val pi = app.packageManager.getPackageInfo(app.packageName, 0)
            @Suppress("DEPRECATION")
            "${app.packageName}/${pi.versionName} (vc ${pi.versionCode})"
        }.getOrDefault("unknown-build")
        if (startedAtMs == 0L) startedAtMs = now()
        record(
            "boot",
            "forensics attached: $buildStamp, sdk=${Build.VERSION.SDK_INT}, " +
                "device=${Build.MANUFACTURER} ${Build.MODEL}, abi=${Build.SUPPORTED_ABIS.firstOrNull()}",
        )
    }

    fun setDetailEnabled(enabled: Boolean) {
        if (detailEnabled == enabled) return
        detailEnabled = enabled
        event("log", "DETAIL trace " + (if (enabled) "enabled" else "disabled"))
    }

    fun isDetailEnabled(): Boolean = detailEnabled

    /** Structural event - always recorded, even with AppLogger switched off. */
    fun event(tag: String, message: String) = record(tag, message, detailOnly = false)

    /**
     * Verbose event - recorded only while the user has the log switch on. This is where
     * per-session detail (targets, byte counts, latencies) belongs: valuable while hunting a
     * bug, unwanted noise (and unwanted information) the rest of the time.
     */
    fun detail(tag: String, message: String) = record(tag, message, detailOnly = true)

    fun reason(name: String, tag: String = "reason") {
        reasons.bump(name)
        if (detailEnabled) record(tag, "reason=$name")
    }

    /** Never throws: a diagnostics path must not be able to fail the thing it observes. */
    private fun now(): Long = runCatching { clock() }.getOrDefault(0L)

    private fun record(tag: String, message: String, detailOnly: Boolean = false) {
        if (detailOnly && !detailEnabled) return
        val now = now()
        val line = buildString {
            append(wallFormat.format(Date()))
            append(" [+")
            append(now - startedAtMs)
            append("ms] ")
            append(if (detailOnly) "D" else "E")
            append(" [")
            append(tag)
            append("] ")
            append(message)
        }
        synchronized(ring) {
            ring.addLast(line)
            while (ring.size > MAX_RING) ring.removeFirst()
        }
        val file = logFile
        if (file != null) {
            writer.execute {
                runCatching {
                    rotateIfNeeded(file)
                    file.appendText(line + "\n")
                }
            }
        }
        // Mirror into the user-visible log when it is on, so one export has one timeline.
        if (AppLogger.isEnabled()) AppLogger.log("forensics/$tag", message)
    }

    /**
     * One periodic sample. [consumed] is a monotonic byte counter from the live data plane
     * (`TrafficStats.snapshotBytes()` in hev mode is fed from hev's own counters every second).
     *
     * [tunnelUp] must mean "we intend to be carrying traffic right now"; samples taken while
     * the service is deliberately rebuilding are not drops and must not be reported as such.
     */
    fun sample(nowMs: Long = now(), consumed: Long, tunnelUp: Boolean) {
        when (stallMonitor.sample(nowMs, consumed, tunnelUp)) {
            StallMonitor.Transition.STALL -> {
                reasons.bump("stall_episodes")
                val snapshot = runCatching { stateProvider?.invoke() }.getOrNull()
                event("STALL", "no application bytes for ${stallMonitor.lastSilentMs(nowMs)}ms " +
                    "while the tunnel claims to be up; state: ${snapshot ?: "n/a"}")
                if (nowMs - lastStallNotifyAt >= STALL_NOTIFY_QUIET_MS) {
                    lastStallNotifyAt = nowMs
                    runCatching { onStall?.invoke("${stallMonitor.lastSilentMs(nowMs)}ms") }
                }
            }
            StallMonitor.Transition.RECOVERED -> {
                reasons.bump("stall_recoveries")
                event("STALL", "traffic resumed after ${stallMonitor.lastStallDurationMs}ms of silence")
            }
            StallMonitor.Transition.HEARTBEAT -> {
                detail("beat", "delta=${stallMonitor.lastDeltaBytes}B total=${stallMonitor.totalObservedBytes}B")
            }
            StallMonitor.Transition.NONE -> Unit
        }
    }

    // ---- summary ----------------------------------------------------------------

    /**
     * Auto-diagnosis for the top of an export. This is the part that decides what the numbers
     * mean, so the person reading the log does not have to hold five timelines in their head:
     * "the data plane kept carrying traffic while the chain was rebuilt" and "the data plane
     * went silent and nothing restarted it" are different bugs with different fixes.
     */
    fun summary(): String = buildString {
        appendLine("== why this report exists ==")
        appendLine("build: $buildStamp")
        appendLine("process uptime: ${(now() - startedAtMs) / 1000}s")
        appendLine("detail trace: " + (if (detailEnabled) "on" else "off (turn on «ثبت لاگ» for per-session detail)"))
        appendLine("bytes observed by the stall monitor: ${stallMonitor.totalObservedBytes}")
        appendLine("stall episodes: ${reasons.snapshot().firstOrNull { it.first == "stall_episodes" }?.second ?: 0}" +
            ", recovered: ${reasons.snapshot().firstOrNull { it.first == "stall_recoveries" }?.second ?: 0}" +
            ", currently stalled: ${stallMonitor.inStall}")
        val counters = reasons.snapshot()
        if (counters.isEmpty()) {
            appendLine("counters: (none recorded)")
        } else {
            appendLine("counters (what ended sessions / what we did about it):")
            counters.forEach { (name, value) -> appendLine("  $name = $value") }
        }
        val verdict = diagnose()
        if (verdict != null) appendLine("verdict: $verdict")
        appendLine()
        appendLine("How to read the sections below:")
        appendLine("  [hev-native]  hev-socks5-tunnel's OWN log. An \"io timeout\" there means the data")
        appendLine("                plane closed that session itself. Read it by protocol: a TCP session")
        appendLine("                ended that way is a real drop; a UDP flow expiring is housekeeping")
        appendLine("                (this chain blocks UDP, so every QUIC/DNS flow is black-holed and")
        appendLine("                expires on its own timer). The counter names say which is which.")
        appendLine("  [forensics]   our timeline: engine switches, chain rebuilds, session reasons,")
        appendLine("                network/power transitions, stall episodes, entry moves.")
        appendLine("  [hev-native] capture #1..#3 are the runs before the current one - kept so a")
        appendLine("                restart storm cannot erase the evidence of the drop itself.")
        appendLine("  [app]         the opt-in detailed app log (present only if it was enabled).")
        appendLine("")
        appendLine("Chain entry today: hev dials a fixed local relay (127.0.0.1:1849) which forwards")
        appendLine("to the live entry (Psiphong hop 1821, Xray 1839). A move of that entry no longer")
        appendLine("restarts hev, so live sessions survive it; \"relay_entry_moves\" counts the moves.")
    }

    /**
     * Turns the counters into the one sentence that matters. Deliberately conservative: it only
     * claims what the numbers support, and says so when they support nothing.
     */
    private fun diagnose(): String? {
        val c = reasons.snapshot().toMap()
        val hevTcpTimeouts = c["hev_tcp_timeout"] ?: 0
        val hevUdpTimeouts = c["hev_udp_timeout"] ?: 0
        val hevUnknownTimeouts = c["hev_timeout_unknown_kind"] ?: 0
        val hevConnectFail = c["hev_connect_failed"] ?: 0
        val chainRestarts = c["chain_restart"] ?: 0
        val engineSwitches = c["engine_switch"] ?: 0
        val relayRepoints = c["relay_entry_moves"] ?: 0
        val stalls = c["stall_episodes"] ?: 0
        return when {
            // A TCP session ended by the data plane's own timer is the drop the user reports.
            hevTcpTimeouts > 0 ->
                "hev closed $hevTcpTimeouts TCP session(s) on its own read/write timeout - the " +
                    "data plane, not the server." +
                    (if (hevUdpTimeouts > 0) " ($hevUdpTimeouts UDP flow(s) also expired, which is " +
                        "expected while the chain blocks UDP.)" else "")
            chainRestarts > 0 && stalls > 0 ->
                "the chain was rebuilt $chainRestarts time(s) and the data plane went silent " +
                    "$stalls time(s) - suspect the upstream, not the session bookkeeping."
            engineSwitches > 0 ->
                "the TUN packet engine was swapped $engineSwitches time(s); every swap ends all " +
                    "open sessions, so any drop around those lines is explained by them."
            hevConnectFail > 0 ->
                "hev could not connect $hevConnectFail session(s) to the local SOCKS entry - the " +
                    "chain's entry listener was down or refused."
            stalls > 0 ->
                "the data plane went silent $stalls time(s) with no restart in between: the " +
                    "tunnel looked up while nothing moved - look at the network lines around each STALL."
            // Harmless by construction: an entry move that cost no session is the relay working.
            relayRepoints > 0 ->
                "the chain entry moved $relayRepoints time(s) but hev was never restarted: live " +
                    "sessions were preserved (this is the stable-entry relay doing its job)." +
                    (if (hevUdpTimeouts > 0) " ($hevUdpTimeouts UDP flow(s) expired, which is " +
                        "expected while the chain blocks UDP.)" else "")
            // Until this file distinguished them, thousands of UDP expiries were reported as
            // "hev closed N sessions" - alarming, and pointing at the wrong protocol entirely.
            hevUdpTimeouts > 0 || hevUnknownTimeouts > 0 ->
                "no TCP session was ended by hev; the ${hevUdpTimeouts + hevUnknownTimeouts} " +
                    "timeout(s) in hev's log are UDP flows expiring, which is normal for a chain " +
                    "that blocks UDP. Look at the engine/relay/stall lines instead."
            else ->
                "no drop-shaped event was recorded in this capture - if the drop happened " +
                    "before this process started, the evidence is in the previous file (forensics.log.1)."
        }
    }

    /** Last [count] structured lines, newest last - used by the UI's copy action. */
    fun recent(count: Int = 200): List<String> = synchronized(ring) {
        ring.toList().takeLast(count)
    }

    fun exportText(): String = buildString {
        appendLine(summary())
        appendLine("== [forensics] structured timeline ==")
        val fromFile = runCatching { logFile?.takeIf { it.exists() }?.readText() }.getOrNull()
        appendLine(if (!fromFile.isNullOrBlank()) fromFile else synchronized(ring) { ring.joinToString("\n") })
        val prev = runCatching { dir?.let { File(it, LOG_FILE_PREV) }?.takeIf { it.exists() }?.readText() }.getOrNull()
        if (!prev.isNullOrBlank()) {
            appendLine()
            appendLine("== [forensics] previous capture (before the last restart) ==")
            appendLine(prev)
        }
    }

    fun clear() {
        reasons.clear()
        stallMonitor.reset()
        synchronized(ring) { ring.clear() }
        runCatching { logFile?.delete() }
        runCatching { dir?.let { File(it, LOG_FILE_PREV).delete() } }
        startedAtMs = now()
        event("log", "forensics cleared by user")
    }

    private fun rotateIfNeeded(file: File) {
        if (file.length() <= MAX_FILE_BYTES) return
        val dir = file.parentFile ?: return
        runCatching {
            val prev = File(dir, LOG_FILE_PREV)
            if (prev.exists()) prev.delete()
            file.renameTo(prev)
        }
    }
}
