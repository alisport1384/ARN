package com.bigrocket.service

import java.util.concurrent.atomic.AtomicInteger

/**
 * Does the tunnel still carry the user's bytes?
 *
 * The question sounds trivial and is the one we kept getting wrong. Until now the only periodic
 * check was a synthetic probe (a fresh connection through the whole chain), and a probe failing
 * on a link that was merely busy was read as "the tunnel is dead" - which restarted the chain and
 * killed every live session. This class is the alternative question, asked continuously and for
 * free: *did the data plane carry anything since the last sample?* A byte counter is the ground
 * truth, and a probe is only needed once the counter has stopped moving for a while.
 *
 * Kept free of Android types on purpose: the interesting part is the state machine, and a state
 * machine that decides whether to tear down the user's connection has to be unit-testable.
 */
class StallMonitor(
    /** Silence this long (with the tunnel nominally up) opens a stall episode. */
    private val stallAfterMs: Long = 20_000L,
    /** How often a heartbeat sample is worth recording while nothing is wrong. */
    private val heartbeatMs: Long = 15_000L,
    /** Sampling budget: a session that has never carried anything is not "progress". */
    private val minimumProgressBytes: Long = 1L,
) {
    enum class Transition {
        /** Nothing to say this sample. */
        NONE,
        /** Periodic "still here, N bytes since last time" line. */
        HEARTBEAT,
        /** Traffic stopped: the episode starts now, callers should snapshot state. */
        STALL,
        /** Traffic came back: how long it was gone is the number that matters. */
        RECOVERED,
    }

    var lastCarriedBytes: Long = 0L
        private set
    var lastProgressAtMs: Long = 0L
        private set
    var stallSinceMs: Long = 0L
        private set
    private var lastHeartbeatAtMs: Long = 0L
    private var initialized = false

    /** Bytes carried since the previous sample (what the heartbeat reports). */
    var lastDeltaBytes: Long = 0L
        private set

    val inStall: Boolean get() = stallSinceMs != 0L

    /** Duration of the most recent completed stall episode (0 if none yet). */
    var lastStallDurationMs: Long = 0L
        private set

    /** How long the data plane has been silent, whether or not an episode is open. */
    fun lastSilentMs(nowMs: Long): Long =
        if (lastProgressAtMs == 0L) 0L else (nowMs - lastProgressAtMs).coerceAtLeast(0L)

    /** Total bytes seen by this monitor, for the summary header. */
    var totalObservedBytes: Long = 0L
        private set

    /** Clears every piece of state; used when the user wipes the logs. */
    fun reset() {
        initialized = false
        lastCarriedBytes = 0L
        lastProgressAtMs = 0L
        stallSinceMs = 0L
        lastHeartbeatAtMs = 0L
        lastDeltaBytes = 0L
        lastStallDurationMs = 0L
        totalObservedBytes = 0L
    }

    fun stalledForMs(nowMs: Long): Long = if (stallSinceMs == 0L) 0L else nowMs - stallSinceMs

    /**
     * One sample. [tunnelUp] means "the service believes the tunnel is carrying user traffic"
     * - a sample taken while it is down must not open or close a stall episode, otherwise the
     * deliberate reconnect itself shows up as the bug we are hunting.
     *
     * [counter] is monotonic; a lower value than last time is a *reset* (new tunnel process,
     * TrafficStats.reset()), not negative traffic.
     */
    fun sample(nowMs: Long, counter: Long, tunnelUp: Boolean): Transition {
        if (!initialized) {
            initialized = true
            lastProgressAtMs = nowMs
            lastHeartbeatAtMs = nowMs
            // Adopt whatever the counter already reads as the baseline: traffic carried before
            // the first sample is history, not evidence about the next twenty seconds.
            lastCarriedBytes = counter
            return Transition.NONE
        }
        if (counter < lastCarriedBytes) {
            // New baseline (counter object was reset with a fresh tunnel).
            lastCarriedBytes = 0L
        }
        val delta = (counter - lastCarriedBytes).coerceAtLeast(0L)
        lastCarriedBytes = counter
        lastDeltaBytes = delta
        totalObservedBytes += delta

        if (!tunnelUp) {
            // While the tunnel is down there is nothing to judge. Close any open episode
            // silently - it was our own teardown, not a drop.
            stallSinceMs = 0L
            lastProgressAtMs = nowMs
            return Transition.NONE
        }

        if (delta >= minimumProgressBytes) {
            lastProgressAtMs = nowMs
            if (stallSinceMs != 0L) {
                lastStallDurationMs = nowMs - stallSinceMs
                stallSinceMs = 0L
                lastHeartbeatAtMs = nowMs
                return Transition.RECOVERED
            }
        } else if (stallSinceMs == 0L && nowMs - lastProgressAtMs >= stallAfterMs) {
            stallSinceMs = nowMs
            lastHeartbeatAtMs = nowMs
            return Transition.STALL
        }

        if (!inStall && nowMs - lastHeartbeatAtMs >= heartbeatMs) {
            lastHeartbeatAtMs = nowMs
            return Transition.HEARTBEAT
        }
        return Transition.NONE
    }
}

/**
 * Per-key counters, used for the "what killed the sessions" table in the exported log.
 *
 * Deliberately tiny and thread-safe: callers are relay threads, the service, and the supervisor,
 * and a counter that can throw is a counter that turns a diagnostics path into a crash path.
 */
class ReasonCounters(private val limit: Int = 64) {
    private val map = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()

    fun bump(reason: String, by: Int = 1) {
        if (map.size > limit && !map.containsKey(reason)) return
        map.computeIfAbsent(reason) { AtomicInteger(0) }.addAndGet(by)
    }

    fun snapshot(): List<Pair<String, Int>> =
        map.entries.sortedByDescending { it.value.get() }.map { it.key to it.value.get() }

    fun clear() = map.clear()
}
