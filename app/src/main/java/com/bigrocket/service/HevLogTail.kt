package com.bigrocket.service

import java.io.File

/**
 * Reads hev-socks5-tunnel's OWN log and turns it into evidence.
 *
 * WHY THIS IS THE DECISIVE INSTRUMENT: in the single-path chain hev owns the TUN fd, so every
 * application connection exists only inside hev's C code - our Kotlin relays never see it. When
 * such a session ends, nothing on the Java side can say who ended it. hev can, and it already
 * writes it down: `misc.log-file` makes its logger append to a file (hev-logger.c:
 * `open(path, O_APPEND|O_CREAT)`), and at `info` level it emits, among others:
 *
 *     [..] [I] 0x7f3c1e20 socks5 session connect      <- a session reached the proxy
 *     [..] [I] 0x7f3c1e20 socks5 session handshake
 *     [..] [I] 0x7f3c1e20 io timeout                   <- HEV closed it, read/write timeout
 *     [..] [D] 0x7f3c1e20 socks5 session tcp destruct   <- destroyed (debug level)
 *
 * `io timeout` is the line that ends the guessing: it proves the data plane closed the session
 * itself, which is a completely different bug from the server dropping it or the radio going
 * away. Pointer values are per-session ids - not addresses - so they are safe to keep and they
 * let a reader follow one session from connect to destruct.
 *
 * This class only tails the file: it never writes it (hev owns the handle, and two writers on
 * one append-mode file would interleave mid-line) and it keeps its own counters, so an export
 * can say "12 io timeouts" without anyone reading 4000 raw lines.
 */
object HevLogTail {
    const val FILE_NAME = "hev-tunnel.log"
    /**
     * How many previous runs are kept beside the live log (`hev-tunnel.log.1` ... `.3`).
     * `.1` is the run before the current one.
     */
    private const val MAX_GENERATIONS = 3
    /** Enough raw lines for a report to be useful, not enough to matter in memory. */
    private const val MAX_KEPT_LINES = 1_500
    private const val MAX_NATIVE_LOG_BYTES = 2L * 1024 * 1024

    private val lines = ArrayDeque<String>()
    private var offset = 0L
    private val counters = LinkedHashMap<String, Int>()

    /**
     * Session pointer -> "tcp"/"udp", from hev's debug lines (`socks5 session tcp new`).
     *
     * WHY: hev's `io timeout` line (hev_socks5_session_idle_wait) does not say which protocol
     * expired, and the difference is the whole diagnosis. In the first field capture the summary
     * reported "hev closed 151 sessions" - and re-reading the raw log by pointer showed 28 of 35
     * timed-out sessions were **UDP** flows. Those are expected: the chain's UDP policy blocks
     * UDP, so every QUIC/DNS flow the apps open is black-holed and expires on its own timer.
     * A TCP session ended by that timeout is a real drop; a UDP flow expiring is housekeeping.
     * Keeping the pointer->kind map (bounded, pointers are reused) lets the two be counted
     * separately instead of alarming about the wrong one.
     */
    private val pointerKinds = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 512
    }

    @Volatile private var file: File? = null
    @Volatile private var lastPolledAt = 0L
    private var totalLines = 0

    /** Path handed to hev's `misc.log-file`, so both sides agree on one file. */
    fun fileFor(dir: File): File = File(dir, FILE_NAME)

    /**
     * Must be called before every hev start: hev appends to whatever is already there, so the
     * previous run is rotated out of the way first.
     *
     * Returns TRUE only when the file is proven writable from this process. The result decides
     * whether the path is handed to hev at all: hev's `hev_logger_init` failure is FATAL to the
     * tunnel (`if (res < 0) goto exit;`), so a log file we cannot write must simply not be
     * mentioned in the config - losing the log is acceptable, losing the tunnel is not.
     */
    fun prepare(dir: File): Boolean {
        val target = fileFor(dir)
        runCatching {
            if (target.exists() && target.length() > 0) {
                // Shift .2 -> .3, .1 -> .2, current -> .1. Keeping only ONE generation looked
                // harmless until a field log showed hev being restarted 12 times in six minutes:
                // each restart rotated the previous run into .1 and overwrote the run before it,
                // so the evidence for the earlier drops was gone before anyone could read it.
                (MAX_GENERATIONS - 1 downTo 1).forEach { generation ->
                    val from = File(dir, "$FILE_NAME.$generation")
                    if (from.exists()) from.renameTo(File(dir, "$FILE_NAME.${generation + 1}"))
                }
                target.renameTo(File(dir, "$FILE_NAME.1"))
            }
        }
        val writable = runCatching {
            target.parentFile?.mkdirs()
            target.appendText("")
            target.exists() && target.canWrite()
        }.getOrDefault(false)
        if (!writable) {
            Forensics.event("hev", "native log path not writable (${target.absolutePath}); " +
                "starting hev WITHOUT log-file so the tunnel still comes up")
            file = null
            return false
        }
        file = target
        offset = 0L
        lastPolledAt = System.currentTimeMillis()
        synchronized(lines) { lines.clear() }
        counters.clear()
        totalLines = 0
        Forensics.event("hev", "native log capture armed at ${target.absolutePath}")
        return true
    }

    /**
     * Reads whatever hev appended since the last poll. Cheap by construction: one stat, one
     * seek, and only the new bytes are parsed.
     */
    fun poll() {
        val target = file ?: return
        lastPolledAt = System.currentTimeMillis()
        val length = runCatching { target.length() }.getOrNull() ?: return
        if (length > MAX_NATIVE_LOG_BYTES) {
            // hev appends forever; a user who stays connected for days would otherwise grow this
            // without bound. Truncating is safe with hev's own O_APPEND handle - its next write
            // simply lands at the new end of file - and we re-seek to 0.
            runCatching { java.io.RandomAccessFile(target, "rw").use { it.setLength(0) } }
            offset = 0L
            Forensics.event("hev", "native log truncated at ${MAX_NATIVE_LOG_BYTES / 1024}KB")
            return
        }
        if (length < offset) {
            // hev truncated/replaced it behind our back (fresh start); start over.
            offset = 0L
        }
        if (length == offset) return
        val chunk = runCatching {
            java.io.RandomAccessFile(target, "r").use { raf ->
                raf.seek(offset)
                val size = (length - offset).coerceAtMost(256 * 1024L).toInt()
                val buf = ByteArray(size)
                val read = raf.read(buf)
                offset += read
                String(buf, 0, read)
            }
        }.getOrNull() ?: return

        chunk.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            totalLines++
            synchronized(lines) {
                lines.addLast(line)
                while (lines.size > MAX_KEPT_LINES) lines.removeFirst()
            }
            classify(line)
        }
    }

    /**
     * Only the handful of patterns that change a diagnosis are counted. The reason strings are
     * also pushed into [Forensics.reasons], because the summary is built from those counters.
     */
    private fun classify(line: String) {
        // hev's format is "[YYYY-MM-DD hh:mm:ss] [L] <message>"; match the message part only so
        // timestamps and level letters cannot confuse the match.
        val message = line.substringAfter("] [", "").substringAfter("] ", line)
        val pointer = line.substringAfter("] [", "").substringAfter("] ", "").substringBefore(' ')
        val reason: String? = when {
            message.contains("session udp new") -> {
                if (pointer.isNotEmpty()) pointerKinds[pointer] = "udp"
                null
            }
            message.contains("session tcp new") -> {
                if (pointer.isNotEmpty()) pointerKinds[pointer] = "tcp"
                null
            }
            message.contains("io timeout") -> when (pointerKinds[pointer]) {
                "tcp" -> "hev_tcp_timeout"
                "udp" -> "hev_udp_timeout"
                // Kind unknown (its "new" line was already rotated away): count it apart so the
                // verdict never claims a protocol it cannot back up.
                else -> "hev_timeout_unknown_kind"
            }
            message.contains("socks5 client connect [") -> null     // per-session, too noisy
            message.contains("socks5 session connect") -> null
            message.contains("session terminate") -> null
            message.contains("connect failed") || message.contains("session connect failed") ->
                "hev_connect_failed"
            message.contains("tcp gso disabled") || message.contains("udp gso disabled") -> null
            else -> null
        }
        if (reason != null) {
            counters[reason] = (counters[reason] ?: 0) + 1
            Forensics.reasons.bump(reason)
            when (reason) {
                // A TCP session killed by the data plane's own timer IS the drop the user
                // reports, so it deserves a full line in the structural timeline.
                "hev_tcp_timeout", "hev_connect_failed" -> Forensics.event("hev", "native: $message ($reason)")
                // UDP expiries are expected while the chain blocks UDP; detail level only.
                else -> Forensics.detail("hev", "native: $message ($reason)")
            }
        }
    }

    fun countersSnapshot(): List<Pair<String, Int>> = counters.toList()

    fun lineCount(): Int = synchronized(lines) { lines.size }

    fun totalLineCount(): Int = totalLines

    fun lastPolledAtMs(): Long = lastPolledAt

    fun recent(count: Int = 400): List<String> = synchronized(lines) { lines.toList().takeLast(count) }

    fun exportText(includePrevious: Boolean = true): String = buildString {
        appendLine("== [hev-native] hev-socks5-tunnel's own log ==")
        appendLine("lines parsed: ${totalLineCount()}, kept: ${lineCount()}, counters: " +
            (countersSnapshot().joinToString(", ") { "${it.first}=${it.second}" }.ifEmpty { "none" }))
        if (lastPolledAt != 0L) {
            appendLine("last poll: ${(System.currentTimeMillis() - lastPolledAt) / 1000}s ago " +
                "(a gap here means the tailer stopped, not that hev went quiet)")
        }
        appendLine()
        val kept = recent(MAX_KEPT_LINES)
        if (kept.isEmpty()) {
            appendLine("(empty - hev has not written anything yet, or log-file was not accepted)")
        } else {
            kept.forEach { appendLine(it) }
        }
        if (includePrevious) {
            val dir = file?.parentFile
            (1..MAX_GENERATIONS).forEach { generation ->
                val prev = dir?.let { File(it, "$FILE_NAME.$generation") }?.takeIf { it.exists() }
                if (prev != null) {
                    appendLine()
                    appendLine("== [hev-native] capture #$generation before the current run ==")
                    runCatching { prev.readLines().takeLast(800) }.getOrNull()?.forEach { appendLine(it) }
                }
            }
        }
    }
}
