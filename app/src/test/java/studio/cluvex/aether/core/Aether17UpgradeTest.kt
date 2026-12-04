package studio.cluvex.aether.core

import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.cluvex.aether.model.ConnectionProfile
import studio.cluvex.aether.model.CoreLogLevel
import studio.cluvex.aether.model.EndpointMode
import studio.cluvex.aether.model.GoolMode
import studio.cluvex.aether.model.Noize
import studio.cluvex.aether.model.Protocol
import studio.cluvex.aether.model.ScanMode
import studio.cluvex.aether.model.Tls24Options

class Aether17UpgradeTest {

    @Test
    fun `iranian sim fingerprint puts MASQUE HTTP2 first and never forces auto ECH`() {
        val fp = SmartAuto.Fingerprint(
            ispTag = "IR-MCI",
            operatorKey = "abc123def456",
            iranSim = true,
            onMobileData = true,
            ranges = listOf(
                SmartAuto.RangeResult(
                    cidr = "162.159.192.0/24",
                    tcpRttMs = 95L,
                    tlsClean = true,
                    udpAlive = true,
                    quicAlive = false,
                ),
            ),
            sniFiltered = true,
            quicReachable = false,
        )
        val base = ConnectionProfile(protocol = Protocol.AUTO, ech = true, echConfig = "")
        val ladder = SmartPlusPlan.ladder(base, fp)

        assertTrue(ladder.isNotEmpty())
        val first = ladder.first().profile
        assertEquals(Protocol.MASQUE, first.protocol)
        assertTrue("Iranian SIM without QUIC must try HTTP/2 first", first.masqueHttp2)
        assertFalse("Smart mode must never force broken auto-ECH", first.ech)
        assertEquals("MASQUE must keep full built-in CIDR scan", EndpointMode.AUTO, first.endpointMode)

        val wg = ladder.first { it.profile.protocol == Protocol.WIREGUARD }.profile
        assertEquals(EndpointMode.MANUAL_RANGE, wg.endpointMode)
        assertEquals("162.159.192.0/24", wg.manualRange)
    }

    @Test
    fun `dpi brain detects signals, abandons hopeless UDP after 7s, and reorders HTTP2 first`() {
        val lines = listOf(
            "[*] probing endpoints",
            "[-] quiche handshake timed out",
            "[-] handshake failure: connection reset by peer",
            "[!] all candidates failed",
        )
        val signals = DpiBrain.signalsOf(lines)
        assertTrue(DpiBrain.Signal.UDP_BLOCKED in signals)
        assertTrue(DpiBrain.Signal.TLS_INTERFERENCE in signals)
        assertTrue(DpiBrain.Signal.GATEWAYS_FILTERED in signals)

        val udpProfile = ConnectionProfile(protocol = Protocol.MASQUE, masqueHttp2 = false)
        val h2Profile = ConnectionProfile(protocol = Protocol.MASQUE, masqueHttp2 = true)
        assertNull("Never abandon before 7s", DpiBrain.shouldAbandon(udpProfile, lines, 4_000L))
        assertNotNull("Abandon blocked UDP after 7s", DpiBrain.shouldAbandon(udpProfile, lines, 8_000L))
        assertNull("Never abandon TCP/HTTP2 rung early", DpiBrain.shouldAbandon(h2Profile, lines, 20_000L))

        val remaining = listOf(
            SmartAuto.Attempt("wg", ConnectionProfile(protocol = Protocol.WIREGUARD)),
            SmartAuto.Attempt("masque-h3", ConnectionProfile(protocol = Protocol.MASQUE, masqueHttp2 = false)),
        )
        val adapted = DpiBrain.adaptLadder(remaining, signals)
        assertEquals(Protocol.MASQUE, adapted.first().profile.protocol)
        assertTrue(adapted.first().profile.masqueHttp2)
        assertTrue(adapted.first().profile.fragment)
    }

    @Test
    fun `custom upstream plan forces TCP HTTP2 with turbo pass first`() {
        val base = ConnectionProfile(
            protocol = Protocol.WIREGUARD,
            scanMode = ScanMode.THOROUGH,
            endpointMode = EndpointMode.MANUAL_PEER,
            manualPeer = "162.159.192.1:2408",
        )
        val plan = SmartPlusPlan.customUpstreamPlan(base)
        assertEquals(2, plan.size)
        assertEquals(Protocol.MASQUE, plan[0].profile.protocol)
        assertTrue(plan[0].profile.masqueHttp2)
        assertEquals(ScanMode.TURBO, plan[0].profile.scanMode)
        assertEquals(EndpointMode.AUTO, plan[0].profile.endpointMode)
        assertEquals("", plan[0].profile.manualPeer)
        assertEquals(ScanMode.THOROUGH, plan[1].profile.scanMode)
    }

    @Test
    fun `core 2_4_0 options and Tls24Options serialize cleanly`() {
        val defaultProfile = ConnectionProfile()
        assertFalse(defaultProfile.toArgs().contains("--tls-verify"))
        assertFalse(defaultProfile.toEnv().containsKey("AETHER_QUICK_RECONNECT_MAX_RTT_MS"))
        assertFalse(defaultProfile.tls24.isCustomized)

        val modernGool = ConnectionProfile(protocol = Protocol.GOOL, goolMode = GoolMode.MODERN)
        val classicGool = ConnectionProfile(protocol = Protocol.GOOL, goolMode = GoolMode.CLASSIC)
        assertTrue(modernGool.toArgs().contains("--gool"))
        assertTrue(classicGool.toArgs().contains("--gool-classic"))

        val custom = ConnectionProfile(
            protocol = Protocol.MASQUE,
            ech = true,
            echConfig = "AEX+DQBBcQAgACBe==",
            fastEndpointOnly = true,
            tlsVerify = true,
            apiAddress = "162.159.192.1:443",
            disableGrease = true,
            coreLogLevel = CoreLogLevel.ERROR,
            tls24 = Tls24Options(
                masqueSni = "engage.cloudflareclient.com",
                apiHost = "api.cloudflareclient.com:443",
                enableEchGrease = true,
                disableExtensionPermutation = true,
            ),
        )
        val args = custom.toArgs()
        assertEquals("AEX+DQBBcQAgACBe==", args[args.indexOf("--ech") + 1])
        assertTrue(args.contains("--tls-verify"))
        assertTrue(args.contains("--disable-grease"))
        assertEquals("162.159.192.1:443", args[args.indexOf("--api-address") + 1])

        val env = custom.toEnv()
        assertEquals("320", env["AETHER_QUICK_RECONNECT_MAX_RTT_MS"])
        assertEquals("error,aether::socks=info", env["RUST_LOG"])
        assertEquals("engage.cloudflareclient.com", env["AETHER_MASQUE_SNI"])
        assertEquals("api.cloudflareclient.com:443", env["AETHER_API_HOST"])
        assertEquals("1", env["AETHER_ENABLE_ECH_GREASE"])
        assertEquals("1", env["AETHER_DISABLE_EXTENSION_PERMUTATION"])
    }

    @Test
    fun `identity vault heals non-utf8 and nul-tainted identity files while keeping valid utf8`() {
        val dir = Files.createTempDirectory("aether-vault-test").toFile()
        try {
            val bad = File(dir, "aether-masque.toml")
            bad.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x41))
            val good = File(dir, "aether-wg.toml")
            good.writeText("device_id = \"ok\"\n", Charsets.UTF_8)

            assertFalse(IdentityVault.isValidTomlBytes(bad.readBytes()))
            assertTrue(IdentityVault.isValidTomlBytes(good.readBytes()))

            val healed = IdentityVault.healCorrupt(dir)
            assertEquals(1, healed)
            assertFalse("Damaged identity must be removed", bad.exists())
            assertTrue("Healthy UTF-8 identity must survive", good.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `smart plus memory round trips tactic entry`() {
        val entry = SmartPlusMemory.Entry(
            protocol = Protocol.GOOL,
            goolMode = GoolMode.MODERN,
            masqueHttp2 = true,
            fragment = true,
            noize = Noize.GFW,
            updatedAtMs = 123456789L,
        )
        val decoded = SmartPlusMemory.Entry.decode(entry.encode())
        assertEquals(entry, decoded)
    }

    @Test
    fun `engine readiness and live data proof verify real SOCKS5 HTTP traffic`() = runBlocking {
        // 1) A socket that accepts TCP and closes immediately (like early bind before serve) MUST NOT pass socksReady
        ServerSocket(0).use { earlyBind ->
            val t = thread(isDaemon = true) {
                runCatching { earlyBind.accept().close() }
            }
            assertFalse(EngineReadiness.socksReady("127.0.0.1", earlyBind.localPort, 400))
            t.join(500)
        }

        // 2) A real minimal SOCKS5 + HTTP 204 responder MUST pass both EngineReadiness and LiveDataProof
        ServerSocket(0).use { socks ->
            val worker = thread(isDaemon = true) {
                repeat(2) {
                    runCatching {
                        socks.accept().use { client ->
                            val inp = client.getInputStream()
                            val out = client.getOutputStream()
                            val greet = ByteArray(3)
                            inp.read(greet)
                            out.write(byteArrayOf(0x05, 0x00))
                            out.flush()
                            // Second connection sends SOCKS5 CONNECT + HTTP GET
                            val head = ByteArray(4)
                            if (inp.read(head) == 4 && head[1] == 0x01.toByte()) {
                                when (head[3].toInt() and 0xFF) {
                                    0x01 -> inp.read(ByteArray(6))
                                    0x03 -> {
                                        val len = inp.read()
                                        inp.read(ByteArray(len + 2))
                                    }
                                }
                                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
                                out.flush()
                                val reqBuf = ByteArray(256)
                                inp.read(reqBuf)
                                out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray())
                                out.flush()
                            }
                        }
                    }
                }
            }

            val outcome = EngineReadiness.await(
                host = "127.0.0.1",
                port = socks.localPort,
                timeoutMs = 2_000L,
                isAlive = { true },
                isServingLogSeen = { true },
            )
            assertEquals(EngineReadiness.Outcome.Ready, outcome)

            val verdict = LiveDataProof.prove(
                socksHost = "127.0.0.1",
                socksPort = socks.localPort,
                budgetMs = 3_000L,
                targets = listOf(
                    LiveDataProof.Target(
                        label = "local-ip",
                        connectHost = "1.1.1.1",
                        port = 80,
                        hostHeader = "one.one.one.one",
                        path = "/generate_204",
                        literalIpv4 = byteArrayOf(1, 1, 1, 1),
                    ),
                ),
            )
            assertTrue("Expected live HTTP proof to succeed: $verdict", verdict.ok)
            worker.join(1_000)
        }
    }

    @Test
    fun `clean ip scanner parses cloudflare trace colo`() {
        val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\nfl=29f1\nh=speed.cloudflare.com\nip=1.2.3.4\nts=1700000\ncolo=FRA\nwarp=off\n"
        assertEquals("FRA", CleanIpScanner.extractColo(resp))
        assertNull(CleanIpScanner.extractColo("HTTP/1.1 403 Forbidden\r\n\r\ncolo=FRA"))
    }
}
