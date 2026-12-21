package com.bigrocket.service

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import studio.cluvex.aether.core.NetProbe
import studio.cluvex.aether.core.PortProbe
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Runs the **Proton exit**: a second Xray core whose only outbound is a WireGuard tunnel to
 * the peer in the user's Proton `.conf`, served to the rest of the app as a loopback SOCKS5
 * listener on [PORT].
 *
 * Structural mirror of [EmbeddedXrayRuntime] on purpose (Service-owned lifecycle, a
 * `ready` StateFlow the VpnService reacts to, `PortProbe` + a real request as ground truth),
 * because it is the same kind of thing: a local SOCKS entry that must not be advertised
 * before it demonstrably carries traffic.
 *
 * ## What "ready" means here
 *
 * A WireGuard peer answers a handshake in one round trip or not at all, so readiness is:
 *
 *  1. the SOCKS listener is open, then
 *  2. a real HTTP request through it came back, then
 *  3. the exit IP/country is fetched and published ([ProtonStatus.exitCountry]), because the
 *     entire point of this exit is *which country* the traffic leaves from.
 *
 * If (2) never happens the failure is reported with its actual cause: on the networks this app
 * is built for, WireGuard's UDP is routinely dropped, and the message has to say that instead
 * of leaving the user to guess (see [describeFailure]).
 *
 * The entry port only moves once [ready] is true - never merely because the switch is on - so
 * a blocked exit can never take a working chain's traffic down with it.
 */
object ProtonEgress {

    const val HOST = ProtonHop.HOST
    const val PORT = ProtonHop.PORT

    private const val CONFIG_FILE = "proton-wg.json"
    private const val MONITOR_POLL_MS = 1_000L
    private const val PORT_RELEASE_TIMEOUT_MS = 3_000L
    private const val STARTUP_TIMEOUT_MS = 12_000L

    /** How long the first end-to-end request may take before the exit is called blocked. */
    private const val VERIFY_BUDGET_MS = ProtonHop.READY_TIMEOUT_MS
    private const val VERIFY_ATTEMPT_CAP_MS = 6_000L

    private val scope = CoroutineScope(ControlDispatchers.control + SupervisorJob())

    /** Snapshot for the UI/log: never contains a key. */
    data class Status(
        val running: Boolean = false,
        val ready: Boolean = false,
        val endpoint: String = "",
        val exitIp: String = "",
        val exitCountry: String = "",
        val error: String = "",
    ) {
        val exitLabel: String
            get() = when {
                exitIp.isEmpty() -> ""
                exitCountry.isEmpty() -> exitIp
                else -> "$exitCountry · $exitIp"
            }
    }

    private val lock = Any()
    private var job: Job? = null
    private var monitorJob: Job? = null
    private var generation = 0L

    @Volatile private var process: XrayProcess? = null
    @Volatile private var activeSignature = ""

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    fun isRunning(): Boolean = process?.isAlive() == true

    fun isReady(): Boolean = _ready.value && isRunning()

    /**
     * True when the armed profile is not the one the live core was started with (a new
     * `.conf` pasted, or the switch re-armed), so the caller must [stop] then [start].
     */
    fun needsRestart(context: Context): Boolean {
        val settings = ProtonHop.read(context.applicationContext)
        if (!settings.enabled) return false
        if (!isRunning()) return true
        return activeSignature != settings.signature
    }

    /**
     * Starts the exit. Returns immediately; watch [ready]. Safe to call repeatedly: a
     * start already in flight or a live core with the same profile is left alone.
     */
    fun start(context: Context, fresh: Boolean = false) {
        val app = context.applicationContext
        val settings = ProtonHop.read(app)
        if (!settings.enabled) {
            AppLogger.log(TAG, "not armed - nothing to start")
            return
        }
        val parsed = ProtonHop.parse(settings)
        if (!parsed.ok) {
            publish(Status(error = parsed.error))
            AppLogger.log(TAG, "cannot start: ${parsed.error}")
            return
        }
        val conf = parsed.config ?: return
        val gen: Long
        synchronized(lock) {
            if (!fresh && (job?.isActive == true || isRunning())) return
            gen = ++generation
            _ready.value = false
            job?.cancel()
        }
        val newJob = scope.launch {
            var core: XrayProcess? = null
            try {
                AppLogger.log(TAG, "starting proton exit: ${conf.describe()}")
                // Resolve the peer while we still can: once this exit IS the device's route,
                // a name lookup for its own endpoint would have to travel through it.
                val endpointHost = resolveEndpoint(conf.peer.endpointHost)
                val tuning = XrayTuningStore.read(app)
                val json = XrayConfigBuilder.buildProton(conf, PORT, tuning, endpointHost)
                val configFile = File(app.filesDir, CONFIG_FILE)
                configFile.writeText(json)

                // A dying previous core may still hold the port.
                PortProbe.awaitClosed(HOST, PORT, PORT_RELEASE_TIMEOUT_MS)
                val proc = XrayProcess(app.applicationInfo.nativeLibraryDir, app.filesDir)
                synchronized(lock) {
                    ensureCurrent(gen)
                    process = proc
                    activeSignature = settings.signature
                }
                core = proc
                proc.start(configFile.absolutePath)

                if (!PortProbe.awaitOpen(HOST, PORT, STARTUP_TIMEOUT_MS, isEngineAlive = { proc.isAlive() })) {
                    throw IllegalStateException(
                        "هستهٔ Xray برای خروجی Proton بالا نیامد - فایل کانفیگ قابل استفاده نیست",
                    )
                }
                AppLogger.log(TAG, "listener on $HOST:$PORT - proving the tunnel")
                val proven = verifyExit(proc)
                ensureCurrent(gen)
                if (!proven) {
                    throw IllegalStateException(describeFailure(conf.endpoint))
                }
                val info = runCatching { NetProbe.fetchIpInfoViaSocksRaced(HOST, PORT, 8_000) }.getOrNull()
                synchronized(lock) {
                    ensureCurrent(gen)
                    publish(
                        Status(
                            running = true,
                            ready = true,
                            endpoint = conf.endpoint,
                            exitIp = info?.ip.orEmpty(),
                            exitCountry = info?.countryCode.orEmpty(),
                        ),
                    )
                    _ready.value = true
                    monitorJob?.cancel()
                    monitorJob = launchMonitor(gen, proc, conf.endpoint)
                }
                AppLogger.log(
                    TAG,
                    "proton exit ready: ${conf.endpoint} -> exit " +
                        (info?.let { "${it.countryCode ?: "?"} ${it.ip}" } ?: "unknown (request worked)"),
                )
            } catch (e: CancellationException) {
                runCatching { core?.stop() }
                throw e
            } catch (e: Throwable) {
                val current = synchronized(lock) {
                    if (generation != gen) {
                        false
                    } else {
                        _ready.value = false
                        if (process === core) process = null
                        monitorJob?.cancel()
                        monitorJob = null
                        publish(Status(error = e.message ?: e.javaClass.simpleName, endpoint = conf.endpoint))
                        true
                    }
                }
                runCatching { core?.stop() }
                if (current) AppLogger.logError(TAG, "proton exit did not come up", e)
            }
        }
        synchronized(lock) {
            if (generation == gen) job = newJob else newJob.cancel()
        }
    }

    fun stop(reason: String) {
        val oldJob: Job?
        val oldMonitor: Job?
        val oldProcess: XrayProcess?
        synchronized(lock) {
            generation++
            _ready.value = false
            oldJob = job
            job = null
            oldMonitor = monitorJob
            monitorJob = null
            oldProcess = process
            process = null
            activeSignature = ""
            publish(Status())
        }
        oldJob?.cancel()
        oldMonitor?.cancel()
        runCatching { oldProcess?.stop() }
        AppLogger.log(TAG, "proton exit stopped: $reason")
    }

    private fun ensureCurrent(gen: Long) {
        if (generation != gen) throw CancellationException("superseded by a newer start/stop")
    }

    private fun publish(status: Status) {
        _status.value = status.copy(
            running = status.running || isRunning(),
            ready = _ready.value,
        )
    }

    /**
     * Proves the exit end-to-end: a real request has to come back through the WireGuard
     * tunnel. A listening SOCKS port proves nothing - the core opens it before its handshake
     * has even been answered.
     */
    private suspend fun verifyExit(proc: XrayProcess): Boolean {
        val deadline = System.currentTimeMillis() + VERIFY_BUDGET_MS
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive()) return false
            val alive = BoundedCall.run(VERIFY_ATTEMPT_CAP_MS) {
                NetProbe.tunnelAlive(HOST, PORT)
            } == true
            if (alive) return true
            delay(1_500L)
        }
        return false
    }

    /**
     * The message a blocked WireGuard exit deserves. Deliberately names the likely cause and
     * the way out, because "connect failed" here has one overwhelmingly common meaning on a
     * censored network: the UDP path to the peer is dropped, which no amount of retrying in
     * this app can fix.
     */
    private fun describeFailure(endpoint: String): String =
        "خروجی Proton جواب نداد ($endpoint) - احتمالاً UDP به سرور پروتون بسته است؛ " +
            "این شبکه اجازهٔ WireGuard نمی‌دهد. برای لوکیشن، مرحلهٔ Psiphon را روشن کنید."

    /** IPv4 literal for the peer, or the name unchanged when it cannot be resolved. */
    private suspend fun resolveEndpoint(host: String): String {
        if (host.isEmpty() || host.first().isDigit() || host.contains(':')) return host
        val resolved = withContext(Dispatchers.IO) {
            runCatching {
                InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }?.hostAddress
            }.getOrNull()
        }
        if (resolved == null) {
            AppLogger.log(TAG, "could not resolve $host locally - handing the name to the core")
        } else {
            AppLogger.log(TAG, "peer $host -> $resolved")
        }
        return resolved ?: host
    }

    private fun launchMonitor(gen: Long, proc: XrayProcess, endpoint: String): Job = scope.launch {
        while (isActive) {
            delay(MONITOR_POLL_MS)
            if (!isActive) return@launch
            if (!proc.isAlive()) {
                val died = synchronized(lock) {
                    if (generation != gen || process !== proc) {
                        false
                    } else {
                        process = null
                        _ready.value = false
                        publish(
                            Status(error = "هستهٔ خروجی Proton بسته شد", endpoint = endpoint),
                        )
                        true
                    }
                }
                if (died) {
                    AppLogger.log(TAG, "proton exit core exited while carrying traffic")
                    runCatching { proc.stop() }
                }
                return@launch
            }
        }
    }

    private const val TAG = "Proton"
}
