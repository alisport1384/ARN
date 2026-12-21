package com.bigrocket.service

import android.content.Context
import android.os.SystemClock

/**
 * Structural diagnostics - the "who ended the session and why" lines - written into the app's
 * OWN log.
 *
 * WHAT CHANGED AND WHY: this object used to be an *always-on* recorder with its own file
 * (`forensics.log` + a `.1` generation), its own ring buffer, an auto-diagnosis summary and a
 * one-tap "send report" export. The user's verdict after `b17` was that the connection is good
 * again and that they do not want a recorder running behind their back: **remove the automatic
 * logging and the report export, and keep this information in the app's internal log.** So this
 * file is now a thin bridge with no storage of its own:
 *
 *   event/detail ──► AppLogger ──► the app log the user already knows
 *                       │            (menu → «ثبت لاگ» turns recording on,
 *                       │             «ذخیره لاگ…» saves it to a file the user can send)
 *                       └─ when the switch is OFF, nothing is written anywhere.
 *
 * What is deliberately KEPT here (it costs nothing when logging is off):
 *  - [StallMonitor]: the only detector that can tell "the tunnel is up but nothing is moving"
 *    from "the tunnel is busy". It drives one notification when that happens
 *    ([onStall]) - a real event for the user, not a log artefact;
 *  - [reasons]: per-reason counters, so a snapshot line can still say "engine_switch=2" without
 *    anyone reading thousands of lines.
 *
 * The old tags are preserved ("engine", "supervisor", "relay", "hev", "STALL", …) so the app log
 * reads the same way the forensic reports did.
 */
object Forensics {

    /**
     * Monotonic clock, injectable so the stall detector can be driven deterministically in plain
     * JVM unit tests (android.os.SystemClock is a stub there).
     */
    @Volatile var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** Set by the VPN service: a compact one-line snapshot of everything we know right now. */
    @Volatile var stateProvider: (() -> String)? = null

    /**
     * Called when a stall episode opens - i.e. the user just experienced a drop. Wired by the
     * VPN service to a notification: the tunnel going silent is worth telling the user about
     * while it is happening, whether or not logging is on.
     */
    @Volatile var onStall: ((String) -> Unit)? = null

    /** Fed by the relays / supervisor / engine switch; only ever read for a snapshot line. */
    val reasons = ReasonCounters()

    private val stallMonitor = StallMonitor()
    val monitor: StallMonitor get() = stallMonitor

    private var lastStallNotifyAt = 0L
    private const val STALL_NOTIFY_QUIET_MS = 10 * 60 * 1000L

    /**
     * Kept so every call site stays valid; there is nothing to create any more. The old version
     * opened a file here - which is exactly what the user asked to be rid of.
     */
    fun attach(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    /** The app log is the single switch now; this only records the transition for context. */
    fun setDetailEnabled(enabled: Boolean) {
        event("log", "run log " + (if (enabled) "enabled" else "disabled"))
    }

    fun isDetailEnabled(): Boolean = AppLogger.isEnabled()

    /** A structural event: engine switch, session close reason, entry move, network change. */
    fun event(tag: String, message: String) = AppLogger.log(tag, message)

    /**
     * A verbose event. Both go to the same app log now - the difference that matters is the
     * user's switch, not this call - but call sites keep the distinction, because it documents
     * which lines are noise while hunting a bug and which are the answer.
     */
    fun detail(tag: String, message: String) = AppLogger.log(tag, message)

    fun reason(name: String, tag: String = "reason") {
        reasons.bump(name)
        detail(tag, "reason=$name")
    }

    private fun now(): Long = runCatching { clock() }.getOrDefault(0L)

    /**
     * One periodic sample. [consumed] is a monotonic byte counter from the live data plane.
     *
     * [tunnelUp] must mean "we intend to be carrying traffic right now"; samples taken while the
     * service is deliberately rebuilding are not drops and must not be reported as such.
     */
    fun sample(nowMs: Long = now(), consumed: Long, tunnelUp: Boolean) {
        when (stallMonitor.sample(nowMs, consumed, tunnelUp)) {
            StallMonitor.Transition.STALL -> {
                reasons.bump("stall_episodes")
                val snapshot = runCatching { stateProvider?.invoke() }.getOrNull()
                event(
                    "STALL",
                    "no application bytes for ${stallMonitor.lastSilentMs(nowMs)}ms while the " +
                        "tunnel claims to be up; state: ${snapshot ?: "n/a"}",
                )
                // `lastStallNotifyAt == 0L` means "never notified since the process (or the last
                // clear)": comparing against 0 as a timestamp used to silence the FIRST stall of
                // a session - exactly the one the user is most likely to report.
                if (lastStallNotifyAt == 0L || nowMs - lastStallNotifyAt >= STALL_NOTIFY_QUIET_MS) {
                    lastStallNotifyAt = nowMs
                    runCatching { onStall?.invoke("${stallMonitor.lastSilentMs(nowMs)}ms") }
                }
            }
            StallMonitor.Transition.RECOVERED -> {
                reasons.bump("stall_recoveries")
                event("STALL", "traffic resumed after ${stallMonitor.lastStallDurationMs}ms of silence")
            }
            StallMonitor.Transition.HEARTBEAT ->
                detail("beat", "delta=${stallMonitor.lastDeltaBytes}B total=${stallMonitor.totalObservedBytes}B")
            StallMonitor.Transition.NONE -> Unit
        }
    }

    /**
     * Clears the counters and the stall detector and says so in the log - the menu action
     * "پاک کردن لاگ‌ها" also truncates AppLogger's own buffer/file (see MainActivity).
     */
    fun clear() {
        reasons.clear()
        stallMonitor.reset()
        lastStallNotifyAt = 0L
        AppLogger.log("log", "diagnostic counters and stall detector cleared by user")
    }
}
