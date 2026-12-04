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
import studio.cluvex.aether.core.AetherController
import studio.cluvex.aether.core.AetherProcess
import studio.cluvex.aether.core.DiagnosticsLog
import studio.cluvex.aether.core.DpiBrain
import studio.cluvex.aether.core.EngineMeta
import studio.cluvex.aether.core.EngineReadiness
import studio.cluvex.aether.core.IdentityVault
import studio.cluvex.aether.core.IpEndpoint
import studio.cluvex.aether.core.LiveDataProof
import studio.cluvex.aether.core.NetProbe
import studio.cluvex.aether.core.NetworkIdentity
import studio.cluvex.aether.core.PortProbe
import studio.cluvex.aether.core.SmartAuto
import studio.cluvex.aether.core.SmartPlusMemory
import studio.cluvex.aether.core.SmartPlusPlan
import studio.cluvex.aether.core.TunnelConfig
import studio.cluvex.aether.data.ProfileStore
import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.ConnectionState
import studio.cluvex.aether.model.Protocol

/**
 * Runs Aether in embedded proxy mode (Aether 1.7.0 / Core 2.4.0) so BigRocket remains
 * the only Android VPN and all 5 BigRocket chains + dual-radio bonding stay intact.
 *
 * 1.7.0 runtime upgrades:
 *  1. [EngineReadiness.await] replaces early TCP-open `PortProbe.awaitOpen`: waits for
 *     `[+] socks5 server listening on` (and `[+] psiphon is ready` when PsiphonHop is armed)
 *     plus a real SOCKS5 `05 01 00 -> 05 00` handshake across the rung's full scan budget.
 *  2. [LiveDataProof.prove] replaces fragile Geo-IP blocking checks: proves bidirectional
 *     HTTP bytes across 3 raced endpoints without blocking on UDP DNS, including proving
 *     stage-1 (`:1819`) before waiting on chained Psiphon (`:1821`).
 *  3. Adaptive Smart Ladder ([SmartAuto] + [SmartPlusPlan] + [SmartPlusMemory] + [DpiBrain]):
 *     uses live log signals (`UDP_BLOCKED`, `TLS_INTERFERENCE`, `IDENTITY_DAMAGED`, etc.)
 *     to abandon hopeless UDP rungs early, adapt remaining rungs on the fly, heal corrupt
 *     identities via [IdentityVault], and keep the first proven engine running live without
 *     teardown or `:1821` port conflicts.
 */
object EmbeddedAetherRuntime {

    private val scope = CoroutineScope(ControlDispatchers.control + SupervisorJob())

    private val lock = Any()
    private var job: Job? = null
    private var monitorJob: Job? = null
    private var ipLookupJob: Job? = null
    @Volatile private var process: AetherProcess? = null

    @Volatile private var generation = 0L
    private val phase = PhaseTracker()
    @Volatile private var activeLaunchSignature = ""

    private const val LIVE_PROOF_BUDGET_MS = 16_000L
    private const val STAGE1_PROOF_BUDGET_MS = 12_000L
    private const val EXIT_IP_LOOKUP_CAP_MS = 12_000L
    private const val PORT_RELEASE_TIMEOUT_MS = 3_000L
    private const val HOP_PREFLIGHT_BUDGET_MS = 8_000L
    private const val START_SLACK_MS = 10_000L
    private const val MONITOR_POLL_MS = 1_000L

    private const val UPSTREAM_PREFS = "bigrocket_upstream"
    private const val KEY_UPSTREAM_CHOICE = "upstream_choice"

    enum class UpstreamChoice { NONE, AETHER, XRAY, AETHER_XRAY, XRAY_AETHER }

    fun readUpstreamChoice(context: Context): UpstreamChoice {
        val name = context.getSharedPreferences(UPSTREAM_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_UPSTREAM_CHOICE, null)
        return runCatching { UpstreamChoice.valueOf(name ?: "") }.getOrDefault(UpstreamChoice.NONE)
    }

    fun saveUpstreamChoice(context: Context, choice: UpstreamChoice) {
        context.getSharedPreferences(UPSTREAM_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_UPSTREAM_CHOICE, choice.name)
            .apply()
    }

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _trafficReady = MutableStateFlow(false)
    val trafficReady: StateFlow<Boolean> = _trafficReady.asStateFlow()

    @Volatile private var activeUpstreamPort = -1

    fun start(context: Context, profile: ConnectionProfile, upstreamPort: Int = BondingSocksServer.PORT) {
        val gen: Long
        synchronized(lock) {
            if (job?.isActive == true) return
            gen = ++generation
            _enabled.value = true
            _trafficReady.value = false
            activeUpstreamPort = upstreamPort
            phase.set(RuntimePhase.STARTING, System.currentTimeMillis() + 120_000L)
        }
        val app = context.applicationContext
        val newJob = scope.launch {
            var engine: AetherProcess? = null
            try {
                publish(gen) { AetherController.setState(ConnectionState.Launching) }
                EngineMeta.reset()
                IdentityVault.healCorrupt(app.filesDir)

                // Persist user settings without transient chain/ladder overrides.
                ProfileStore(app).save(
                    profile.copy(
                        proxyMode = true,
                        upstreamProxy = "socks5://127.0.0.1:$upstreamPort",
                    ),
                )

                val choice = readUpstreamChoice(app)
                val hop = PsiphonHop.effective(app, choice)
                if (hop.enabled) {
                    val check = BoundedCall.run(HOP_PREFLIGHT_BUDGET_MS) {
                        PsiphonHop.preflight(app.applicationInfo.nativeLibraryDir)
                    } ?: PsiphonHop.Preflight(true)
                    if (!check.ok) {
                        AppLogger.logError("Aether", "psiphon client unusable", IllegalStateException(check.reason))
                        error(check.reason)
                    }
                    val killed = PsiphonHop.killStaleClients()
                    if (killed > 0) {
                        AppLogger.log("Aether", "killed $killed stale psiphon client(s) from a previous launch")
                    }
                }
                AppLogger.log("Aether", "psiphon hop: ${PsiphonHop.describe(hop)}")

                val xrayChained = upstreamPort == EmbeddedXrayRuntime.SOCKS_PORT
                val baseEmbedded = profile.copy(
                    proxyMode = true,
                    upstreamProxy = "socks5://127.0.0.1:$upstreamPort",
                )

                var networkKey = NetworkIdentity.UNKNOWN
                var operatorKey = NetworkIdentity.UNKNOWN

                val initialPlan: List<SmartAuto.Attempt> = when {
                    xrayChained -> {
                        DiagnosticsLog.i(
                            "bigrocket",
                            "Aether rides on Xray: using 1.7.0 customUpstreamPlan (MASQUE/HTTP-2)",
                        )
                        SmartPlusPlan.customUpstreamPlan(baseEmbedded)
                    }
                    profile.protocol == Protocol.AUTO -> {
                        networkKey = NetworkIdentity.key(app)
                        val fp = SmartAuto.fingerprint(app)
                        operatorKey = fp.operatorKey
                        val remembered = SmartPlusMemory.recall(app, networkKey, operatorKey)
                        SmartPlusPlan.ladder(baseEmbedded, fp, remembered)
                    }
                    else -> SmartPlusPlan.directPlan(baseEmbedded)
                }

                val pending = ArrayDeque(initialPlan)
                var lastFailureMessage = "Aether connection failed"
                var attemptIndex = 0

                while (pending.isNotEmpty()) {
                    ensureCurrent(gen)
                    attemptIndex++
                    val attempt = pending.removeFirst()
                    val hopLaunchId = PsiphonHop.launchId()
                    val hopProfile = attempt.profile.copy(
                        psiphonHop = hop.enabled,
                        psiphonRegion = if (hop.enabled) hop.region else "",
                    )
                    val hopEnv = if (hop.enabled) {
                        PsiphonHop.env(
                            app,
                            launchId = hopLaunchId,
                            baseLogLevel = attempt.profile.coreLogLevel.raw,
                        )
                    } else {
                        emptyMap()
                    }

                    AppLogger.log(
                        "Aether",
                        "rung #$attemptIndex (${attempt.name}): upstream=socks5://127.0.0.1:$upstreamPort " +
                            "protocol=${hopProfile.protocol} gool=${hopProfile.goolMode} h2=${hopProfile.masqueHttp2} " +
                            "frag=${hopProfile.fragment} noize=${hopProfile.noize} scan=${hopProfile.scanMode}",
                    )

                    PortProbe.awaitClosed(
                        TunnelConfig.SOCKS_HOST,
                        TunnelConfig.SOCKS_PORT,
                        PORT_RELEASE_TIMEOUT_MS,
                    )
                    if (hop.enabled) {
                        PsiphonHop.killStaleClients()
                        PortProbe.awaitClosed(
                            PsiphonHop.BIND_HOST,
                            PsiphonHop.BIND_PORT,
                            1_500L,
                        )
                    }

                    val proc = AetherProcess(app.applicationInfo.nativeLibraryDir, app.filesDir)
                    synchronized(lock) {
                        ensureCurrent(gen)
                        process = proc
                    }
                    engine = proc
                    proc.start(hopProfile, hopEnv)
                    publish(gen) { AetherController.setState(ConnectionState.Connecting) }

                    val startupTimeoutMs = hopProfile.connectTimeoutMs().coerceAtLeast(15_000L)
                    synchronized(lock) {
                        ensureCurrent(gen)
                        phase.set(
                            RuntimePhase.STARTING,
                            System.currentTimeMillis() + startupTimeoutMs + START_SLACK_MS,
                        )
                    }

                    // Gate 1: wait for actual SOCKS5 readiness on 127.0.0.1:1819 (not early TCP bind)
                    val stage1Outcome = EngineReadiness.await(
                        host = TunnelConfig.SOCKS_HOST,
                        port = TunnelConfig.SOCKS_PORT,
                        timeoutMs = startupTimeoutMs,
                        isAlive = { proc.isAlive() },
                        isServingLogSeen = { proc.isServing },
                        exitCode = { proc.lastExitCode },
                        abandonReason = { elapsedMs ->
                            if (pending.isNotEmpty()) {
                                DpiBrain.shouldAbandon(hopProfile, proc.recentEngineLines(), elapsedMs)
                            } else {
                                null
                            }
                        },
                    )
                    ensureCurrent(gen)

                    var rungSucceeded = false
                    var dataProofFailed = false

                    if (stage1Outcome is EngineReadiness.Outcome.Ready) {
                        if (hop.enabled) {
                            // 1.7.0 Chained Stage-1 Proof: verify base tunnel carries HTTP data BEFORE
                            // spending up to 300s waiting for Psiphon over a blackholed WARP gateway.
                            val stage1Proof = LiveDataProof.prove(
                                socksHost = TunnelConfig.SOCKS_HOST,
                                socksPort = TunnelConfig.SOCKS_PORT,
                                budgetMs = STAGE1_PROOF_BUDGET_MS,
                                isAlive = { proc.isAlive() },
                            )
                            ensureCurrent(gen)
                            if (!stage1Proof.ok) {
                                dataProofFailed = true
                                lastFailureMessage =
                                    "تانل پایه Aether داده عبور نداد (${stage1Proof.detail})" +
                                        engineReason(proc, hop)
                            } else {
                                AppLogger.log(
                                    "Aether",
                                    "stage-1 live data proven (${stage1Proof.target}, ${stage1Proof.rttMs}ms); waiting for Psiphon on :${PsiphonHop.BIND_PORT}",
                                )
                                val psiphonBudgetMs = PsiphonHop.READY_SECS * 1_000L
                                synchronized(lock) {
                                    ensureCurrent(gen)
                                    phase.set(
                                        RuntimePhase.STARTING,
                                        System.currentTimeMillis() + psiphonBudgetMs + START_SLACK_MS,
                                    )
                                }
                                val psiphonReady = EngineReadiness.await(
                                    host = PsiphonHop.BIND_HOST,
                                    port = PsiphonHop.BIND_PORT,
                                    timeoutMs = psiphonBudgetMs,
                                    isAlive = { proc.isAlive() },
                                    isServingLogSeen = { proc.isPsiphonServing },
                                    exitCode = { proc.lastExitCode },
                                )
                                ensureCurrent(gen)
                                if (psiphonReady !is EngineReadiness.Outcome.Ready) {
                                    lastFailureMessage =
                                        "مرحله Psiphon بالا نیامد (پورت ${PsiphonHop.BIND_PORT} آماده نشد)" +
                                            engineReason(proc, hop)
                                } else {
                                    synchronized(lock) {
                                        ensureCurrent(gen)
                                        phase.set(
                                            RuntimePhase.VERIFYING,
                                            System.currentTimeMillis() + LIVE_PROOF_BUDGET_MS + START_SLACK_MS,
                                        )
                                        AetherController.setState(ConnectionState.Verifying)
                                    }
                                    val hopProof = LiveDataProof.prove(
                                        socksHost = PsiphonHop.BIND_HOST,
                                        socksPort = PsiphonHop.BIND_PORT,
                                        budgetMs = LIVE_PROOF_BUDGET_MS,
                                        isAlive = { proc.isAlive() },
                                    )
                                    ensureCurrent(gen)
                                    if (hopProof.ok) {
                                        rungSucceeded = true
                                    } else {
                                        dataProofFailed = true
                                        lastFailureMessage =
                                            "دروازه هوشمند: عبور داده از مرحله Psiphon تأیید نشد (${hopProof.detail})" +
                                                engineReason(proc, hop)
                                    }
                                }
                            }
                        } else {
                            // Direct / Xray-chained Aether without PsiphonHop: prove live HTTP data on :1819
                            synchronized(lock) {
                                ensureCurrent(gen)
                                phase.set(
                                    RuntimePhase.VERIFYING,
                                    System.currentTimeMillis() + LIVE_PROOF_BUDGET_MS + START_SLACK_MS,
                                )
                                AetherController.setState(ConnectionState.Verifying)
                            }
                            val proof = LiveDataProof.prove(
                                socksHost = TunnelConfig.SOCKS_HOST,
                                socksPort = TunnelConfig.SOCKS_PORT,
                                budgetMs = LIVE_PROOF_BUDGET_MS,
                                isAlive = { proc.isAlive() },
                            )
                            ensureCurrent(gen)
                            if (proof.ok) {
                                rungSucceeded = true
                            } else {
                                dataProofFailed = true
                                lastFailureMessage =
                                    "دروازه هوشمند: عبور داده از تانل Aether تأیید نشد (${proof.detail})" +
                                        engineReason(proc, hop)
                            }
                        }
                    } else {
                        val why = when (stage1Outcome) {
                            is EngineReadiness.Outcome.AbandonedByBrain -> stage1Outcome.reason
                            is EngineReadiness.Outcome.ProcessExited -> "exit=${stage1Outcome.exitCode}"
                            EngineReadiness.Outcome.TimedOut -> "timeout=${startupTimeoutMs}ms"
                            EngineReadiness.Outcome.Ready -> ""
                        }
                        AppLogger.log("Aether", "rung #$attemptIndex (${attempt.name}) not ready: $why")
                        lastFailureMessage = "پورت SOCKS5 موتور Aether آماده نشد" + engineReason(proc, hop)
                    }

                    if (rungSucceeded) {
                        EngineMeta.setProtocol(hopProfile.protocol.name)
                        if (hopProfile.manualPeer.isNotBlank()) {
                            EngineMeta.setEndpoint(hopProfile.manualPeer)
                        }
                        if (profile.protocol == Protocol.AUTO && !xrayChained) {
                            SmartPlusMemory.remember(
                                app,
                                networkKey,
                                operatorKey,
                                SmartPlusMemory.Entry(
                                    protocol = hopProfile.protocol,
                                    goolMode = hopProfile.goolMode,
                                    masqueHttp2 = hopProfile.masqueHttp2,
                                    fragment = hopProfile.fragment,
                                    noize = hopProfile.noize,
                                ),
                            )
                        }
                        AetherEntry.update(hopLive = hop.enabled)
                        PsiphonHop.pruneStateDirs(app)

                        val entryPort = AetherEntry.tcpPort
                        synchronized(lock) {
                            ensureCurrent(gen)
                            AetherController.setIpLoading(true)
                            AetherController.setState(
                                ConnectionState.Connected("${TunnelConfig.SOCKS_HOST}:$entryPort"),
                            )
                            phase.set(RuntimePhase.READY)
                            _trafficReady.value = true
                            activeLaunchSignature = launchSignature(upstreamPort, hop)
                            monitorJob?.cancel()
                            monitorJob = launchMonitor(gen, proc)
                            ipLookupJob?.cancel()
                            ipLookupJob = launchExitIpLookup(gen, proc, entryPort)
                        }
                        AppLogger.log(
                            "Aether",
                            "traffic ready via rung '${attempt.name}' on ${TunnelConfig.SOCKS_HOST}:$entryPort",
                        )
                        return@launch
                    }

                    // Rung failed: inspect logs with DpiBrain, stop this engine, heal/adapt, try next rung.
                    val lines = proc.recentEngineLines()
                    val diagnosis = DpiBrain.diagnose(lines, dataProofFailed)
                    AppLogger.log(
                        "Aether",
                        "DpiBrain verdict on '${attempt.name}': ${diagnosis.verdict} (${diagnosis.signals}) — ${diagnosis.summary}",
                    )
                    runCatching { proc.stop() }
                    synchronized(lock) {
                        if (process === proc) process = null
                    }
                    engine = null

                    if (attempt.name.startsWith("remembered:")) {
                        SmartPlusMemory.forgetNetwork(app, networkKey)
                    }
                    if (diagnosis.verdict == DpiBrain.Verdict.IDENTITY_DAMAGED) {
                        val healed = IdentityVault.healCorrupt(app.filesDir)
                        AppLogger.log("Aether", "IdentityVault healed $healed damaged identity file(s)")
                    }
                    if (pending.isNotEmpty()) {
                        val adapted = DpiBrain.adaptLadder(pending.toList(), diagnosis.signals)
                        pending.clear()
                        pending.addAll(adapted)
                        delay(250L)
                    } else {
                        if (diagnosis.verdict != DpiBrain.Verdict.CLEAN_OR_UNKNOWN) {
                            lastFailureMessage = "${diagnosis.summary}${engineReasonFromLines(lines)}"
                        }
                    }
                }

                error(lastFailureMessage)
            } catch (e: CancellationException) {
                runCatching { engine?.stop() }
                throw e
            } catch (e: Throwable) {
                handleStartFailure(gen, engine, e)
            }
        }
        synchronized(lock) {
            if (generation == gen) job = newJob else newJob.cancel()
        }
    }

    /** Non-blocking exit-IP enrichment after LiveDataProof has already proven the tunnel. */
    private fun launchExitIpLookup(gen: Long, proc: AetherProcess, port: Int): Job = scope.launch {
        val ip = BoundedCall.run(EXIT_IP_LOOKUP_CAP_MS) {
            if (!proc.isAlive()) null
            else NetProbe.fetchIpInfoViaSocksRaced(TunnelConfig.SOCKS_HOST, port)
        }
        publish(gen) {
            if (process === proc) {
                AetherController.setIpInfo(ip?.let { IpEndpoint(it.ip, it.countryCode, true) })
                AetherController.setIpLoading(false)
            }
        }
        if (ip != null) {
            AppLogger.log("Aether", "exit IP resolved: ip=${ip.ip} country=${ip.countryCode}")
        }
    }

    private fun engineReason(engine: AetherProcess, hop: PsiphonHop.Settings): String {
        val problem = engine.lastProblem() ?: return ""
        AppLogger.log("Aether", "engine said: $problem (hop=${PsiphonHop.describe(hop)})")
        val trimmed = if (problem.length > 160) problem.take(157) + "..." else problem
        return " — " + trimmed.removePrefix("[-] ").removePrefix("[!] ").trim()
    }

    private fun engineReasonFromLines(lines: List<String>): String {
        val problem = lines.lastOrNull { line ->
            val t = line.trim()
            t.startsWith("[-]") || t.startsWith("[!]") ||
                t.contains("failed", ignoreCase = true) ||
                t.contains("error", ignoreCase = true)
        }?.trim() ?: return ""
        val trimmed = if (problem.length > 160) problem.take(157) + "..." else problem
        return " — " + trimmed.removePrefix("[-] ").removePrefix("[!] ").trim()
    }

    private fun ensureCurrent(gen: Long) {
        if (generation != gen) throw CancellationException("superseded by a newer start/stop")
    }

    private fun publish(gen: Long, block: () -> Unit) {
        synchronized(lock) { if (generation == gen) block() }
    }

    private fun handleStartFailure(gen: Long, engine: AetherProcess?, error: Throwable) {
        val current = synchronized(lock) {
            if (generation != gen) {
                false
            } else {
                phase.set(RuntimePhase.FAILED, error = error.message ?: error.javaClass.simpleName)
                _trafficReady.value = false
                AetherEntry.reset()
                if (process === engine) process = null
                monitorJob?.cancel()
                monitorJob = null
                ipLookupJob?.cancel()
                ipLookupJob = null
                AetherController.setIpLoading(false)
                AetherController.setState(ConnectionState.Error(error.message ?: "Aether connection failed"))
                true
            }
        }
        runCatching { engine?.stop() }
        if (current) AppLogger.logError("Aether", "start failed", error)
    }

    private fun launchMonitor(gen: Long, proc: AetherProcess): Job = scope.launch {
        while (isActive) {
            delay(MONITOR_POLL_MS)
            if (!isActive) return@launch
            if (!proc.isAlive()) {
                onEngineDied(gen, proc)
                return@launch
            }
        }
    }

    private fun onEngineDied(gen: Long, proc: AetherProcess) {
        val died = synchronized(lock) {
            if (generation != gen || process !== proc || phase.phase() != RuntimePhase.READY) {
                false
            } else {
                phase.set(RuntimePhase.FAILED, error = "engine exited unexpectedly")
                _trafficReady.value = false
                process = null
                ipLookupJob?.cancel()
                ipLookupJob = null
                AetherController.setState(ConnectionState.Error("موتور Aether به‌طور غیرمنتظره متوقف شد"))
                true
            }
        }
        if (died) {
            AppLogger.log("Aether", "engine process exited while carrying traffic")
            runCatching { proc.stop() }
        }
    }

    fun stop(context: Context, keepEnabled: Boolean = false) {
        val oldJob: Job?
        val oldMonitor: Job?
        val oldIpJob: Job?
        val oldProcess: AetherProcess?
        synchronized(lock) {
            if (process != null || job?.isActive == true) {
                AppLogger.log("Aether", "stopping engine (upstreamPort=$activeUpstreamPort)")
            }
            generation++
            if (!keepEnabled) _enabled.value = false
            _trafficReady.value = false
            oldJob = job
            job = null
            oldMonitor = monitorJob
            monitorJob = null
            oldIpJob = ipLookupJob
            ipLookupJob = null
            oldProcess = process
            process = null
            activeUpstreamPort = -1
            activeLaunchSignature = ""
            AetherEntry.reset()
            phase.set(RuntimePhase.IDLE)
            AetherController.setIpLoading(false)
            AetherController.setState(ConnectionState.Idle)
        }
        oldJob?.cancel()
        oldMonitor?.cancel()
        oldIpJob?.cancel()
        runCatching { oldProcess?.stop() }
        EngineMeta.reset()
    }

    fun needsRestart(upstreamPort: Int): Boolean = isRunning() && upstreamPort != activeUpstreamPort

    private fun launchSignature(upstreamPort: Int, hop: PsiphonHop.Settings): String =
        "port=$upstreamPort;psiphon=${hop.signature}"

    fun hopNeedsRestart(context: Context): Boolean {
        if (!isRunning()) return false
        val choice = readUpstreamChoice(context.applicationContext)
        val wanted = launchSignature(activeUpstreamPort, PsiphonHop.effective(context, choice))
        return wanted != activeLaunchSignature
    }

    fun isRunning(): Boolean = process?.isAlive() == true

    fun isTrafficReady(): Boolean = _trafficReady.value

    fun status(): RuntimeStatus = phase.snapshot(isRunning())
}
