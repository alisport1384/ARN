package studio.cluvex.aether.core

import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import studio.cluvex.aether.model.ConnectionProfile

/**
 * Manages the `libaether.so` child process (Aether 1.7.0 / Core 2.4.0).
 *
 * Key guarantees:
 *  - Sets `LD_LIBRARY_PATH` to `nativeLibDir` so `libc++_shared.so` (BoringSSL) always loads.
 *  - Prepares/validates `aether*.toml` via [IdentityVault] before spawn and seals it at most
 *    once on stop/exit via [released] so overlapping rungs never race on identity files.
 *  - Tracks [isServing] (`[+] socks5 server listening on ...`) for [EngineReadiness], and
 *    retains a bounded ring buffer [recentEngineLines] for [DpiBrain] and [lastProblem].
 *  - Remains API-24 safe (`minSdk = 24`) via `waitForCompat` and `destroyForciblyCompat`.
 */
class AetherProcess(
    private val nativeLibDir: String,
    private val workingDir: File,
) {
    @Volatile
    private var process: Process? = null

    @Volatile
    var lastExitCode: Int? = null
        private set

    @Volatile
    var isServing: Boolean = false
        private set

    @Volatile
    var isPsiphonServing: Boolean = false
        private set

    private val recentLinesLock = Any()
    private val recentLines = ArrayDeque<String>(MAX_RECENT_LINES)
    private val released = AtomicBoolean(false)

    val isRunning: Boolean
        get() = process?.let { proc ->
            try {
                proc.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            }
        } ?: false

    fun isAlive(): Boolean = isRunning

    /** Up to [limit] of the most recent output lines, oldest first. */
    fun tail(limit: Int = 6): List<String> = recentEngineLines(limit)

    fun recentEngineLines(maxLines: Int = 120): List<String> = synchronized(recentLinesLock) {
        if (recentLines.size <= maxLines) recentLines.toList()
        else recentLines.takeLast(maxLines)
    }

    /** The most recent line that looks like an engine-reported problem, if any. */
    fun lastProblem(): String? = recentEngineLines(32).lastOrNull { line ->
        val text = line.trim()
        text.startsWith("[-]") || text.startsWith("[!]") ||
            text.contains("failed", ignoreCase = true) ||
            text.contains("error", ignoreCase = true) ||
            text.contains("panic", ignoreCase = true)
    }?.trim()

    private fun recordLine(line: String) {
        synchronized(recentLinesLock) {
            if (recentLines.size >= MAX_RECENT_LINES) recentLines.removeFirst()
            recentLines.addLast(line)
        }
    }

    private fun releaseEngine() {
        if (!released.compareAndSet(false, true)) return
        IdentityVault.sealAll(workingDir)
    }

    fun start(profile: ConnectionProfile, extraEnv: Map<String, String> = emptyMap()) {
        stop()

        val binary = File(nativeLibDir, BINARY_NAME)
        if (!binary.exists()) {
            throw IllegalStateException("Engine binary missing: ${binary.absolutePath}")
        }
        binary.setExecutable(true)

        val listen = "${TunnelConfig.SOCKS_HOST}:${TunnelConfig.SOCKS_PORT}"
        val cmd = buildList {
            add(binary.absolutePath)
            add("--bind")
            add(listen)
            addAll(profile.toArgs())
        }

        val pb = ProcessBuilder(cmd)
            .directory(workingDir)
            .redirectErrorStream(true)
        pb.environment().apply {
            val existingLd = get("LD_LIBRARY_PATH")
            put(
                "LD_LIBRARY_PATH",
                if (existingLd.isNullOrBlank()) nativeLibDir else "$nativeLibDir:$existingLd",
            )
            put("HOME", workingDir.absolutePath)
            put("TMPDIR", workingDir.absolutePath)
            put("RUST_BACKTRACE", "1")
            putAll(profile.toEnv())
            putAll(extraEnv)
        }

        DiagnosticsLog.i(TAG, "spawn: ${cmd.drop(1).joinToString(" ")}")
        IdentityVault.prepare(workingDir)
        lastExitCode = null
        isServing = false
        isPsiphonServing = false
        released.set(false)
        synchronized(recentLinesLock) { recentLines.clear() }
        EngineMeta.reset()

        val proc = try {
            pb.start()
        } catch (t: Throwable) {
            releaseEngine()
            throw t
        }
        process = proc

        thread(name = "aether-log", isDaemon = true) {
            runCatching {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trimEnd()
                        if (line.isNotEmpty() && !shouldSuppress(line)) {
                            recordLine(line)
                            if (!isServing && line.contains("socks5 server listening on", ignoreCase = true)) {
                                isServing = true
                            }
                            if (!isPsiphonServing && line.contains("psiphon is ready", ignoreCase = true)) {
                                isPsiphonServing = true
                            }
                            EngineMeta.ingest(line)
                            DiagnosticsLog.log(TAG, classify(line), line)
                        }
                    }
                }
            }
            val code = runCatching { proc.waitFor() }.getOrNull()
            lastExitCode = code
            releaseEngine()
            DiagnosticsLog.w(TAG, "process exited (code=$code)")
        }
    }

    suspend fun awaitExit(timeoutMs: Long): Boolean =
        runCatching {
            runInterruptible(Dispatchers.IO) {
                process?.waitForCompat(timeoutMs) ?: true
            }
        }.getOrDefault(false)

    fun stop() {
        val proc = process ?: return
        process = null
        isServing = false
        isPsiphonServing = false
        runCatching {
            proc.destroy()
            if (!proc.waitForCompat(STOP_GRACE_MS)) {
                DiagnosticsLog.w(TAG, "engine ignored SIGTERM after ${STOP_GRACE_MS}ms; sending SIGKILL")
                proc.destroyForciblyCompat()
                proc.waitForCompat(STOP_KILL_WAIT_MS)
            }
        }
        releaseEngine()
    }

    private fun shouldSuppress(line: String): Boolean {
        if (line.contains("netstack notice:")) {
            return line.contains("updated server") ||
                line.contains("Socket error on established connection")
        }
        return false
    }

    private fun classify(line: String): LogLevel = when {
        line.contains("error", ignoreCase = true) ||
            line.contains("fatal", ignoreCase = true) ||
            line.contains("panic", ignoreCase = true) -> LogLevel.ERROR
        line.contains("warn", ignoreCase = true) ||
            line.contains("timeout", ignoreCase = true) ||
            line.contains("retry", ignoreCase = true) -> LogLevel.WARN
        else -> LogLevel.INFO
    }

    companion object {
        private const val TAG = "engine"
        const val BINARY_NAME = "libaether.so"
        private const val MAX_RECENT_LINES = 160
        private const val STOP_GRACE_MS = 300L
        private const val STOP_KILL_WAIT_MS = 450L
    }
}

private fun Process.destroyForciblyCompat() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        destroyForcibly()
    } else {
        destroy()
    }
}

private fun Process.waitForCompat(timeoutMs: Long): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return waitFor(timeoutMs, TimeUnit.MILLISECONDS)
    }
    val deadline = System.nanoTime() + timeoutMs * 1_000_000L
    while (System.nanoTime() < deadline) {
        try {
            exitValue()
            return true
        } catch (_: IllegalThreadStateException) {
            Thread.sleep(25)
        }
    }
    return try {
        exitValue()
        true
    } catch (_: IllegalThreadStateException) {
        false
    }
}
