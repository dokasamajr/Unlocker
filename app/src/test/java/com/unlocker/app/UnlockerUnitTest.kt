package com.unlocker.app

import com.unlocker.app.data.NetworkAutoBind
import com.unlocker.app.data.ProfileIcon
import com.unlocker.app.data.ProfileJsonCodec
import com.unlocker.app.data.QuicMode
import com.unlocker.app.data.TgChannelMode
import com.unlocker.app.data.TgProfileSettings
import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.data.VpnRoutingMode
import com.unlocker.app.data.YtProfileSettings
import com.unlocker.app.diag.ChannelProbeGroup
import com.unlocker.app.diag.ChannelProbeResult
import com.unlocker.app.diag.DoctorAction
import com.unlocker.app.diag.DoctorEngine
import com.unlocker.app.diag.DoctorInput
import com.unlocker.app.diag.DoctorSeverity
import com.unlocker.app.diag.StrategyRanking
import com.unlocker.app.diag.StrategyTestResult
import com.unlocker.app.diag.StrategyTester
import com.unlocker.app.diag.TestTargets
import com.unlocker.app.diag.TgDiagnosticsRunner
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.dpi.ExtractedDpiAssets
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.service.ActiveNetworkType
import com.unlocker.app.service.ActiveServiceKind
import com.unlocker.app.service.AutoProfileDecision
import com.unlocker.app.service.UnlockerController
import com.unlocker.app.service.UnlockerEngineManager
import com.unlocker.app.service.UnlockerVpnService
import com.unlocker.app.tgws.CfDomainPool
import com.unlocker.app.tgws.MsgSplitter
import com.unlocker.app.tgws.MtProtoConstants
import com.unlocker.app.tgws.MtProtoCrypto
import com.unlocker.app.tgws.RawWebSocketClient
import com.unlocker.app.tgws.TgWsProxyServer
import com.unlocker.app.update.GitHubUpdater
import com.unlocker.app.util.UptimeFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UnlockerUnitTest {

    @Test
    fun strategiesAndMiniPresetsAreSeccompSafe() {
        val dummyFile = File("dummy.bin")
        val dummyAssets = ExtractedDpiAssets(
            googleHostsFile = dummyFile,
            generalHostsFile = dummyFile,
            combinedHostsFile = dummyFile,
            quicFakeFile = dummyFile,
            tlsFakeFile = dummyFile,
        )

        assertEquals(17, DpiStrategy.entries.size)
        for (strategy in DpiStrategy.entries) {
            assertFalse("${strategy.id} must not use -f", "-f" in strategy.tcpArgs)
            assertFalse("${strategy.id} must not use --fake", "--fake" in strategy.tcpArgs)
            for (qm in QuicMode.entries) {
                val built = strategy.buildArgs(port = 1080, assets = dummyAssets, quicMode = qm)
                assertFalse("${strategy.id} ($qm) must not use -f", "-f" in built)
                assertFalse("${strategy.id} ($qm) must not use --fake", "--fake" in built)
            }
        }

        assertEquals(3, MiniDpiPreset.entries.size)
        for (preset in MiniDpiPreset.entries) {
            val args = preset.buildArgs(1085)
            assertFalse("${preset.id} must not use -f", "-f" in args)
            assertFalse("${preset.id} must not use --fake", "--fake" in args)
            assertTrue("${preset.id} must include -X IPv4 flag", "-X" in args)
        }
    }

    @Test
    fun hevTunnelYamlFormatsIpv6AndBlockQuic() {
        val yaml = UnlockerVpnService.buildHevTunnelYaml(
            socksPort = 1080,
            enableIpv6 = true,
            blockQuicIcmp = true,
        )
        assertTrue(yaml.contains("block-quic: true"))
        assertTrue(yaml.contains("ipv4: 10.10.10.10"))
        assertTrue(yaml.contains("ipv6: 'fd00::1'"))
        assertTrue(yaml.contains("port: 1080"))
        assertTrue(yaml.contains("udp: 'udp'"))
    }

    @Test
    fun strategyRankingPrefersCoreOkThenLatency() {
        val failed = StrategyTestResult(
            strategy = DpiStrategy.S1_DISORDER_TLSREC,
            okCount = 0, totalCount = 10, ytVideoOk = false, ytThumbsOk = false,
            dpi16kOk = true, avgLatencyMs = 50, targetLines = emptyList(), startupFailed = true,
        )
        val slowAll = StrategyTestResult(
            strategy = DpiStrategy.S2_OOB_TLSREC,
            okCount = 10, totalCount = 10, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 450, targetLines = emptyList(),
        )
        val fastAll = StrategyTestResult(
            strategy = DpiStrategy.S16_OOB_DROPSACK_TLSREC,
            okCount = 10, totalCount = 10, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 180, targetLines = emptyList(),
        )
        val ranked = StrategyRanking.rank(listOf(failed, slowAll, fastAll))
        assertEquals(DpiStrategy.S16_OOB_DROPSACK_TLSREC, ranked[0].strategy)
        assertEquals(DpiStrategy.S2_OOB_TLSREC, ranked[1].strategy)
        assertEquals(DpiStrategy.S1_DISORDER_TLSREC, ranked[2].strategy)
    }

    @Test
    fun strategyRankingPrefersVideoAndThumbsThenLatency() {
        val fastYtAll = StrategyTestResult(
            strategy = DpiStrategy.S17_DISOOB_TLSREC_3S,
            okCount = 12, totalCount = 12, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 334, targetLines = emptyList(),
        )
        val partialNoVideo = StrategyTestResult(
            strategy = DpiStrategy.S10_OOB_MID_ZERO,
            okCount = 10, totalCount = 12, ytVideoOk = false, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 200, targetLines = emptyList(),
        )
        val slowYtAll = StrategyTestResult(
            strategy = DpiStrategy.S13_DISOOB_DROPSACK,
            okCount = 12, totalCount = 12, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 760, targetLines = emptyList(),
        )
        val ranked = StrategyRanking.rank(listOf(slowYtAll, partialNoVideo, fastYtAll))
        assertEquals(DpiStrategy.S17_DISOOB_TLSREC_3S, ranked[0].strategy)
        assertEquals(DpiStrategy.S13_DISOOB_DROPSACK, ranked[1].strategy)
        assertEquals(DpiStrategy.S10_OOB_MID_ZERO, ranked[2].strategy)
    }

    @Test
    fun mtProtoHandshakeAndSplitterWork() {
        val secretHex = MtProtoCrypto.generateRandomSecretHex()
        val secret = MtProtoCrypto.hexToBytes(secretHex)

        val protoBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(MtProtoConstants.PROTO_ABRIDGED_INT).array()
        val fakeClientHandshake = MtProtoCrypto.generateRelayInit(protoBytes, (-2).toShort())
        // Wait: generateRelayInit encrypts using raw rnd key without hashing secret, whereas client->proxy uses sha256(prekey, secret).
        // Construct a valid client->proxy handshake directly:
        val clientRaw = ByteArray(64) { (it + 7).toByte() }
        val prekey = clientRaw.copyOfRange(8, 40)
        val iv = clientRaw.copyOfRange(40, 56)
        val decKey = MtProtoCrypto.sha256(prekey, secret)
        val encStream = com.unlocker.app.tgws.AesCtrStream(decKey, iv).update(clientRaw)
        val tail = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(MtProtoConstants.PROTO_ABRIDGED_INT)
            .putShort((-2).toShort())
            .putShort(0)
            .array()
        val clientPacket = clientRaw.copyOf()
        for (i in 0 until 8) {
            val ks = encStream[56 + i].toInt() xor clientRaw[56 + i].toInt()
            clientPacket[56 + i] = (tail[i].toInt() xor ks).toByte()
        }

        val parsed = MtProtoCrypto.tryHandshake(clientPacket, secret)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.dcId)
        assertTrue(parsed.isMedia)
        assertFalse(parsed.isTestDc)

        val splitter = MsgSplitter(MtProtoConstants.PROTO_ABRIDGED_INT)
        val plainPkt = byteArrayOf(0x02, 1, 2, 3, 4, 5, 6, 7, 8)
        val cipherPkt = ByteArray(plainPkt.size) { (plainPkt[it].toInt() xor 0x5A).toByte() }
        val split = splitter.split(cipherPkt, plainPkt)
        assertEquals(1, split.size)
        assertArrayEquals(cipherPkt, split[0])

        val wsBytes = RawWebSocketClient.buildFrame(
            RawWebSocketClient.OP_BINARY,
            cipherPkt,
            mask = true,
            maskKeyOverride = byteArrayOf(1, 2, 3, 4),
        )
        val frame = RawWebSocketClient.readFrame(DataInputStream(ByteArrayInputStream(wsBytes)))
        assertEquals(RawWebSocketClient.OP_BINARY, frame.opcode)
        assertArrayEquals(cipherPkt, frame.payload)
        assertTrue(fakeClientHandshake.size == 64)
    }

    @Test
    fun cfDomainPoolDecodingAndSoftWatchdogRotation() {
        val domains = CfDomainPool.ALL_DOMAINS
        assertEquals(20, domains.size)
        assertTrue(domains.all { it.endsWith(".co.uk") && CfDomainPool.isValidDomain(it) })

        val coerced = CfDomainPool.coerceDomainList("https://Worker1.Workers.Dev/api, pclead.co.uk; invalid!")
        assertEquals(listOf("worker1.workers.dev", "pclead.co.uk"), coerced)

        val pool = CfDomainPool()
        pool.markSuccess("pclead.co.uk", secure = false, useSocks = false)
        assertEquals("pclead.co.uk", pool.preferredDomain)

        val now = System.currentTimeMillis()
        // Slow EOF (>= 20s) should NOT rotate
        repeat(5) { idx ->
            assertFalse(pool.recordUpstreamEof("pclead.co.uk", elapsedMs = 91_500L, enabled = true, nowMs = now + idx * 1_000L))
        }
        assertEquals("pclead.co.uk", pool.preferredDomain)

        // 4 rapid EOFs (<20s) within 45s triggers Soft Watchdog cooldown + clears preferredDomain
        assertFalse(pool.recordUpstreamEof("pclead.co.uk", 3_000L, enabled = true, nowMs = now + 10_000L))
        assertFalse(pool.recordUpstreamEof("pclead.co.uk", 5_000L, enabled = true, nowMs = now + 15_000L))
        assertFalse(pool.recordUpstreamEof("pclead.co.uk", 2_000L, enabled = true, nowMs = now + 20_000L))
        assertTrue(pool.recordUpstreamEof("pclead.co.uk", 4_000L, enabled = true, nowMs = now + 25_000L))
        assertNull(pool.preferredDomain)
        assertTrue(pool.isInCooldown("pclead.co.uk", secure = false))
        assertTrue(pool.isInCooldown("pclead.co.uk", secure = true))

        // Parallel in-flight session succeeding right after Watchdog fire must NOT unban or re-pin domain.
        pool.markSuccess("pclead.co.uk", secure = false, useSocks = false)
        assertNull(pool.preferredDomain)
        assertTrue(pool.isInCooldown("pclead.co.uk", secure = false))
        assertTrue(pool.isInCooldown("pclead.co.uk", secure = true))
    }

    @Test
    fun tgProxyBackoffsAndDiagnosticsRecommendation() {
        assertEquals(20_000L, TgWsProxyServer.directWsBackoffMs(2))
        assertEquals(120_000L, TgWsProxyServer.directWsBackoffMs(3))
        assertEquals(300_000L, TgWsProxyServer.directWsBackoffMs(4))
        assertEquals(900_000L, TgWsProxyServer.directWsBackoffMs(5))

        assertEquals(120_000L, TgWsProxyServer.workerBackoffMs(1))
        assertEquals(300_000L, TgWsProxyServer.workerBackoffMs(2))
        assertEquals(900_000L, TgWsProxyServer.workerBackoffMs(3))

        val mobileCf80 = TgDiagnosticsRunner.buildRecommendation(
            results = listOf(
                ChannelProbeResult("direct_normal", ChannelProbeGroup.DIRECT_WS, "Direct", "x", ok = false, latencyMs = 4500, detail = "Timeout"),
                ChannelProbeResult("cf_0_80", ChannelProbeGroup.CF_PROXY, "CF #1", "x", ok = true, latencyMs = 183, detail = "OK", usesPort80 = true),
            ),
            hasWorker = false,
        )
        assertEquals(TgChannelMode.CF_PROXY, mobileCf80.channelMode)
        assertTrue(mobileCf80.disableSecurePort80)
        assertFalse(mobileCf80.enableMiniByeDpi)
    }

    @Test
    fun uptimeFormatterUsesCompactFormatWithoutSeconds() {
        assertEquals("<1мин", UptimeFormatter.formatUptime(0L))
        assertEquals("<1мин", UptimeFormatter.formatUptime(59_999L))
        assertEquals("15мин", UptimeFormatter.formatUptime(15L * 60_000L))
        assertEquals("4ч", UptimeFormatter.formatUptime(4L * 3_600_000L))
        assertEquals("4ч15мин", UptimeFormatter.formatUptime(4L * 3_600_000L + 15L * 60_000L))
        assertEquals("1д4ч12мин", UptimeFormatter.formatUptime(28L * 3_600_000L + 12L * 60_000L))
    }

    @Test
    fun profileJsonCodecRoundTripPreservesCyrillicAndNestedSettings() {
        val profiles = listOf(
            UnlockerProfile(
                id = "home-wifi",
                name = "Домашний Wi-Fi (Основной)",
                icon = ProfileIcon.HOME,
                autoBind = NetworkAutoBind.WIFI,
                enableYouTube = true,
                enableTelegram = true,
                yt = YtProfileSettings(
                    strategy = DpiStrategy.S16_OOB_DROPSACK_TLSREC,
                    routingMode = VpnRoutingMode.WHITELIST,
                    whitelistedPackages = setOf("com.google.android.youtube"),
                    quicMode = QuicMode.UDP_FAKE,
                    enableIpv6 = true,
                    dnsServer = "1.1.1.1",
                    customArgs = "-K t,h -o 1",
                    socksPort = 1080,
                ),
                tg = TgProfileSettings(
                    listenPort = 1443,
                    channelMode = TgChannelMode.DIRECT_FRONTING,
                    mediaViaCfOrWorker = true,
                    workerDomainsRaw = "",
                    customCfProxyDomainsRaw = "pclead.co.uk",
                    enablePublicCfPool = true,
                    disableSecurePort80 = false,
                    enableMiniByeDpi = false,
                    miniDpiPreset = MiniDpiPreset.WIFI_OOB_DROPSACK,
                ),
                updatedAtMs = 1_700_000_000_000L,
            ),
            UnlockerProfile(
                id = "mobile-lte",
                name = "Мобильная сеть \"Теле2\"",
                icon = ProfileIcon.MOBILE,
                autoBind = NetworkAutoBind.MOBILE,
                enableYouTube = true,
                enableTelegram = true,
                yt = YtProfileSettings(
                    strategy = DpiStrategy.S13_DISOOB_DROPSACK,
                    quicMode = QuicMode.UDP_FAKE,
                    enableIpv6 = false,
                ),
                tg = TgProfileSettings(
                    channelMode = TgChannelMode.CF_PROXY,
                    disableSecurePort80 = true,
                ),
                updatedAtMs = 1_700_000_005_000L,
            ),
        )

        val encoded = ProfileJsonCodec.encodeProfilesJson(profiles)
        val decoded = ProfileJsonCodec.decodeProfilesJson(encoded).getOrThrow()
        assertEquals(profiles, decoded)
        assertTrue(ProfileJsonCodec.decodeProfilesJson("{invalid").isFailure)

        // Legacy backups containing unknown field discordVoiceUdp must decode cleanly.
        val legacyJson = encoded.replace("\"enableIpv6\":", "\"discordVoiceUdp\": true,\n      \"enableIpv6\":")
        val legacyDecoded = ProfileJsonCodec.decodeProfilesJson(legacyJson).getOrThrow()
        assertEquals(profiles, legacyDecoded)
    }

    @Test
    fun doctorEngineDetectsWarningsAndCleanState() {
        val clean = DoctorEngine.evaluateChecks(
            DoctorInput(
                batteryOptIgnored = true,
                isCellular = true,
                enableYouTube = true,
                enableTelegram = true,
                routingMode = VpnRoutingMode.FULL_DEVICE,
                enableIpv6 = false,
                tgChannelMode = TgChannelMode.CF_PROXY,
                workerDomainsRaw = "",
                cachedCfCount = 20,
                cfCacheAgeMs = 1000L,
                isServiceRunning = true,
                vpnTunnelActive = true,
                byeDpiActive = true,
                tgActive = true,
                legacyTgUnlockerInstalled = false,
            )
        )
        assertTrue(clean.all { it.severity == DoctorSeverity.OK })

        val warned = DoctorEngine.evaluateChecks(
            DoctorInput(
                batteryOptIgnored = false,
                isCellular = true,
                enableYouTube = true,
                enableTelegram = true,
                routingMode = VpnRoutingMode.WHITELIST,
                enableIpv6 = true,
                tgChannelMode = TgChannelMode.AUTO,
                workerDomainsRaw = "sweet.workers.dev",
                cachedCfCount = 0,
                cfCacheAgeMs = Long.MAX_VALUE,
                isServiceRunning = true,
                vpnTunnelActive = true,
                byeDpiActive = false,
                tgActive = true,
                legacyTgUnlockerInstalled = false,
            )
        )
        assertTrue(warned.any { it.id == "battery" && it.action == DoctorAction.OPEN_BATTERY_OPT })
        assertTrue(warned.any { it.id == "ipv6_mobile" && it.action == DoctorAction.DISABLE_IPV6 })
        assertTrue(warned.any { it.id == "engines" && it.severity == DoctorSeverity.ERROR && it.action == DoctorAction.RESTART_ENGINES })
    }

    @Test
    fun autoProfileDecisionHandlesSingleMultipleAndActiveMatch() {
        val homeWifi = UnlockerProfile(id = "wifi1", name = "Дом Wi-Fi", autoBind = NetworkAutoBind.WIFI)
        val workWifi = UnlockerProfile(id = "wifi2", name = "Офис Wi-Fi", autoBind = NetworkAutoBind.WIFI)
        val beeline = UnlockerProfile(id = "mob1", name = "Билайн", autoBind = NetworkAutoBind.MOBILE)
        val mts = UnlockerProfile(id = "mob2", name = "МТС", autoBind = NetworkAutoBind.MOBILE)
        val manual = UnlockerProfile(id = "man", name = "Ручной", autoBind = NetworkAutoBind.MANUAL)

        assertEquals(
            AutoProfileDecision.None,
            UnlockerController.resolveAutoProfileDecision(
                autoSwitchEnabled = false,
                netType = ActiveNetworkType.WIFI,
                activeProfileId = null,
                profiles = listOf(homeWifi),
            ),
        )
        assertEquals(
            AutoProfileDecision.None,
            UnlockerController.resolveAutoProfileDecision(
                autoSwitchEnabled = true,
                netType = ActiveNetworkType.WIFI,
                activeProfileId = null,
                profiles = listOf(beeline, manual),
            ),
        )
        assertEquals(
            AutoProfileDecision.AutoSwitch(homeWifi),
            UnlockerController.resolveAutoProfileDecision(
                autoSwitchEnabled = true,
                netType = ActiveNetworkType.WIFI,
                activeProfileId = beeline.id,
                profiles = listOf(homeWifi, beeline),
            ),
        )
        assertEquals(
            AutoProfileDecision.AlreadyMatching,
            UnlockerController.resolveAutoProfileDecision(
                autoSwitchEnabled = true,
                netType = ActiveNetworkType.WIFI,
                activeProfileId = homeWifi.id,
                profiles = listOf(homeWifi, beeline),
            ),
        )

        val askUser = UnlockerController.resolveAutoProfileDecision(
            autoSwitchEnabled = true,
            netType = ActiveNetworkType.MOBILE,
            activeProfileId = homeWifi.id,
            profiles = listOf(homeWifi, workWifi, beeline, mts),
        )
        assertTrue(askUser is AutoProfileDecision.AskUser)
        assertEquals(listOf(beeline, mts), (askUser as AutoProfileDecision.AskUser).candidates)

        assertEquals(
            AutoProfileDecision.AlreadyMatching,
            UnlockerController.resolveAutoProfileDecision(
                autoSwitchEnabled = true,
                netType = ActiveNetworkType.MOBILE,
                activeProfileId = beeline.id,
                profiles = listOf(homeWifi, workWifi, beeline, mts),
            ),
        )
    }

    @Test
    fun gitHubUpdaterVersionComparisonHandlesSemverTags() {
        assertTrue(GitHubUpdater.isNewerVersion("0.1", "v0.2"))
        assertTrue(GitHubUpdater.isNewerVersion("1.0.0", "v1.0.1"))
        assertTrue(GitHubUpdater.isNewerVersion("1.2.0", "1.10.0"))
        assertTrue(GitHubUpdater.isNewerVersion("1.0.0", "2.0"))
        assertFalse(GitHubUpdater.isNewerVersion("0.1", "v0.1"))
        assertFalse(GitHubUpdater.isNewerVersion("1.0.0", "v1.0.0"))
        assertFalse(GitHubUpdater.isNewerVersion("1.0.2", "v1.0.1"))
        assertFalse(GitHubUpdater.isNewerVersion("1.0.0", "invalid"))
    }

    @Test
    fun gitHubUpdaterAutoCheckRespectsIntervalAndHttpsUrls() {
        val dayMs = GitHubUpdater.AUTO_CHECK_INTERVAL_MS
        val now = 1_750_000_000_000L

        assertFalse(GitHubUpdater.shouldAutoCheck(autoCheckEnabled = false, lastCheckedAtMs = 0L, nowMs = now))
        assertTrue(GitHubUpdater.shouldAutoCheck(autoCheckEnabled = true, lastCheckedAtMs = 0L, nowMs = now))
        assertFalse(
            GitHubUpdater.shouldAutoCheck(
                autoCheckEnabled = true,
                lastCheckedAtMs = now - 3_600_000L,
                nowMs = now,
            )
        )
        assertTrue(
            GitHubUpdater.shouldAutoCheck(
                autoCheckEnabled = true,
                lastCheckedAtMs = now - dayMs,
                nowMs = now,
            )
        )

        assertTrue(GitHubUpdater.isAllowedDownloadUrl("https://github.com/dokasamajr/Unlocker/releases/download/v1.0.0/unlocker-v1.0.0.apk"))
        assertFalse(GitHubUpdater.isAllowedDownloadUrl("http://github.com/example.apk"))
        assertFalse(GitHubUpdater.isAllowedDownloadUrl(""))
    }

    @Test
    fun networkReadinessWaiterSucceedsAfterVpnClearsAndProbePasses() = runBlocking {
        var poll = 0
        val ready = StrategyTester.waitForNetworkReady(
            timeoutMs = 1_500L,
            pollIntervalMs = 20L,
            isVpnGone = {
                poll++
                poll >= 3
            },
            probeDirectConnectivity = {
                poll >= 4
            },
        )
        assertTrue(ready)
        assertTrue(poll >= 4)
    }

    @Test
    fun networkReadinessWaiterReturnsFalseOnTimeout() = runBlocking {
        var polls = 0
        val ready = StrategyTester.waitForNetworkReady(
            timeoutMs = 120L,
            pollIntervalMs = 25L,
            isVpnGone = { true },
            probeDirectConnectivity = {
                polls++
                false
            },
        )
        assertFalse(ready)
        assertTrue(polls >= 2)
    }

    @Test
    fun testTargetsExcludeCloudflareHosts() {
        val allHosts = (TestTargets.STANDARD_TARGETS + TestTargets.DPI_16K_TARGETS)
            .map { it.host.lowercase() }
        assertFalse(allHosts.any { it.contains("cloudflare") })
        assertTrue(TestTargets.STANDARD_TARGETS.any { it.host.startsWith("rr") && it.host.endsWith(".googlevideo.com") })
        assertTrue(TestTargets.DPI_16K_TARGETS.any { it.host == "i.ytimg.com" })
    }

    @Test
    fun strategyRankingMiniFinalSelectsTiedTopThreeAndMergesRecheck() {
        val s3 = StrategyTestResult(
            strategy = DpiStrategy.S3_DISOOB_TLSREC,
            okCount = 11, totalCount = 12, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 810, targetLines = emptyList(),
        )
        val s13 = StrategyTestResult(
            strategy = DpiStrategy.S13_DISOOB_DROPSACK,
            okCount = 11, totalCount = 12, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 830, targetLines = emptyList(),
        )
        val s17 = StrategyTestResult(
            strategy = DpiStrategy.S17_DISOOB_TLSREC_3S,
            okCount = 10, totalCount = 12, ytVideoOk = true, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 880, targetLines = emptyList(),
        )
        val s10 = StrategyTestResult(
            strategy = DpiStrategy.S10_OOB_MID_ZERO,
            okCount = 9, totalCount = 12, ytVideoOk = false, ytThumbsOk = true,
            dpi16kOk = true, avgLatencyMs = 350, targetLines = emptyList(),
        )
        val ranked = StrategyRanking.rank(listOf(s10, s17, s13, s3))
        val finalists = StrategyRanking.selectMiniFinalists(ranked, maxCandidates = 3)
        assertEquals(listOf(DpiStrategy.S3_DISOOB_TLSREC, DpiStrategy.S13_DISOOB_DROPSACK, DpiStrategy.S17_DISOOB_TLSREC_3S), finalists.map { it.strategy })

        // Single clear leader -> no mini-final needed
        assertTrue(StrategyRanking.selectMiniFinalists(listOf(s3, s10)).isEmpty())

        // Recheck catches flaky ytVideoOk on pass #2 and averages stable winner's latency
        val s3RecheckFail = s3.copy(okCount = 6, ytVideoOk = false, avgLatencyMs = 950)
        val s13RecheckPass = s13.copy(okCount = 12, ytVideoOk = true, avgLatencyMs = 670)
        val finalRanked = StrategyRanking.rank(
            listOf(
                StrategyRanking.mergeWithRecheck(s3, s3RecheckFail),
                StrategyRanking.mergeWithRecheck(s13, s13RecheckPass),
            )
        )
        assertEquals(DpiStrategy.S13_DISOOB_DROPSACK, finalRanked[0].strategy)
        assertEquals(750L, finalRanked[0].avgLatencyMs)
        assertFalse(finalRanked[1].ytVideoOk)
    }

    @Test
    fun engineManagerRoutingAndMiniByeDpiPolicy() {
        assertEquals(ActiveServiceKind.NONE, UnlockerEngineManager.desiredServiceKind(enableYouTube = false, enableTelegram = false))
        assertEquals(ActiveServiceKind.PROXY_ONLY, UnlockerEngineManager.desiredServiceKind(enableYouTube = false, enableTelegram = true))
        assertEquals(ActiveServiceKind.VPN, UnlockerEngineManager.desiredServiceKind(enableYouTube = true, enableTelegram = false))
        assertEquals(ActiveServiceKind.VPN, UnlockerEngineManager.desiredServiceKind(enableYouTube = true, enableTelegram = true))

        assertFalse(UnlockerEngineManager.shouldRunMiniByeDpi(enableYouTube = true, enableTelegram = true, enableMiniByeDpi = true))
        assertFalse(UnlockerEngineManager.shouldRunMiniByeDpi(enableYouTube = false, enableTelegram = false, enableMiniByeDpi = true))
        assertFalse(UnlockerEngineManager.shouldRunMiniByeDpi(enableYouTube = false, enableTelegram = true, enableMiniByeDpi = false))
        assertTrue(UnlockerEngineManager.shouldRunMiniByeDpi(enableYouTube = false, enableTelegram = true, enableMiniByeDpi = true))
    }
}
