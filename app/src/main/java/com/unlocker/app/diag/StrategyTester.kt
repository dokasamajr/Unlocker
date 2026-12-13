package com.unlocker.app.diag

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.unlocker.app.data.QuicMode
import com.unlocker.app.dpi.AssetExtractor
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.dpi.ExtractedDpiAssets
import com.unlocker.app.nativebridge.ByeDpiBridge
import com.unlocker.app.service.UnlockerStateHolder
import com.unlocker.app.tgws.SocksEndpoint
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StrategyTestResult(
    val strategy: DpiStrategy,
    val okCount: Int,
    val totalCount: Int,
    val ytVideoOk: Boolean,
    val ytThumbsOk: Boolean,
    val dpi16kOk: Boolean,
    val avgLatencyMs: Long,
    val targetLines: List<String>,
    val startupFailed: Boolean = false,
) {
    val allCoreCategoriesOk: Boolean
        get() = ytVideoOk && ytThumbsOk

    val coreCategoryScore: Int
        get() = (if (ytVideoOk) 1 else 0) + (if (ytThumbsOk) 1 else 0)
}

data class AutoTestProgress(
    val running: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = DpiStrategy.entries.size,
    val currentStrategyName: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val results: List<StrategyTestResult> = emptyList(),
    val bestStrategy: DpiStrategy? = null,
    val reportText: String = "",
)

object StrategyRanking {
    fun rank(results: List<StrategyTestResult>): List<StrategyTestResult> {
        return results.sortedWith(
            compareBy<StrategyTestResult> { it.startupFailed }
                .thenByDescending { it.allCoreCategoriesOk }
                .thenByDescending { it.coreCategoryScore }
                .thenByDescending { it.dpi16kOk }
                .thenByDescending { it.okCount }
                .thenBy { if (it.avgLatencyMs > 0) it.avgLatencyMs else Long.MAX_VALUE }
        )
    }

    fun selectMiniFinalists(
        ranked: List<StrategyTestResult>,
        maxCandidates: Int = 3,
    ): List<StrategyTestResult> {
        val leader = ranked.firstOrNull { !it.startupFailed && it.okCount > 0 } ?: return emptyList()
        val finalists = ranked.filter {
            !it.startupFailed &&
                it.allCoreCategoriesOk == leader.allCoreCategoriesOk &&
                it.coreCategoryScore == leader.coreCategoryScore &&
                it.dpi16kOk == leader.dpi16kOk &&
                (leader.okCount - it.okCount) <= 1
        }.take(maxCandidates)
        return if (finalists.size >= 2) finalists else emptyList()
    }

    fun mergeWithRecheck(
        first: StrategyTestResult,
        second: StrategyTestResult,
    ): StrategyTestResult {
        val avgLat = when {
            first.avgLatencyMs > 0L && second.avgLatencyMs > 0L -> (first.avgLatencyMs + second.avgLatencyMs) / 2L
            first.avgLatencyMs > 0L -> first.avgLatencyMs
            else -> second.avgLatencyMs
        }
        return StrategyTestResult(
            strategy = second.strategy,
            okCount = (first.okCount + second.okCount) / 2,
            totalCount = second.totalCount,
            ytVideoOk = first.ytVideoOk && second.ytVideoOk,
            ytThumbsOk = first.ytThumbsOk && second.ytThumbsOk,
            dpi16kOk = first.dpi16kOk && second.dpi16kOk,
            avgLatencyMs = avgLat,
            targetLines = second.targetLines +
                "Recheck: #1=${first.okCount}/${first.totalCount} (${first.avgLatencyMs}ms), " +
                "#2=${second.okCount}/${second.totalCount} (${second.avgLatencyMs}ms)",
            startupFailed = first.startupFailed || second.startupFailed,
        )
    }

    fun formatReport(
        ranked: List<StrategyTestResult>,
        includeDpi16k: Boolean,
        quicMode: QuicMode,
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val best = ranked.firstOrNull { !it.startupFailed && it.okCount > 0 }
        return buildString {
            appendLine("=== Unlocker YouTube Strategy Report ===")
            appendLine("Time: $ts | DPI16K=$includeDpi16k | QUIC=${quicMode.id}")
            appendLine("Best strategy: ${best?.strategy?.title ?: "NONE"}")
            appendLine()
            appendLine("=== RANKING ===")
            for ((idx, r) in ranked.withIndex()) {
                val flags = buildString {
                    append(if (r.ytVideoOk) "V+" else "V-")
                    append(if (r.ytThumbsOk) " T+" else " T-")
                    if (includeDpi16k) append(if (r.dpi16kOk) " 16K+" else " 16K-")
                }
                appendLine("#${idx + 1} ${r.strategy.shortName}: OK=${r.okCount}/${r.totalCount} [$flags] avg=${r.avgLatencyMs}ms")
            }
            appendLine()
            appendLine("=== DETAILS ===")
            for (r in ranked) {
                appendLine("Strategy: ${r.strategy.title} (${r.strategy.description})")
                for (line in r.targetLines) {
                    appendLine("  $line")
                }
                appendLine()
            }
        }
    }
}

object StrategyTester {

    internal suspend fun waitForNetworkReady(
        timeoutMs: Long = 12_000L,
        pollIntervalMs: Long = 500L,
        isVpnGone: () -> Boolean,
        probeDirectConnectivity: suspend () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            if (isVpnGone() && probeDirectConnectivity()) {
                return true
            }
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
            delay(pollIntervalMs.coerceAtMost(remaining))
        }
        currentCoroutineContext().ensureActive()
        return isVpnGone() && probeDirectConnectivity()
    }

    suspend fun waitForNetworkReadyAfterVpnStop(
        context: Context,
        timeoutMs: Long = 12_000L,
    ): Boolean {
        return waitForNetworkReady(
            timeoutMs = timeoutMs,
            pollIntervalMs = 500L,
            isVpnGone = {
                !UnlockerStateHolder.state.value.vpnTunnelActive &&
                    !ByeDpiBridge.isRunning &&
                    isNonVpnInternetActive(context)
            },
            probeDirectConnectivity = { probeDirectTcpConnectivity() },
        )
    }

    private fun isNonVpnInternetActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun probeDirectTcpConnectivity(): Boolean = withContext(Dispatchers.IO) {
        try {
            val addr = InetAddress.getByName("www.gstatic.com")
            Socket().use { socket ->
                socket.connect(InetSocketAddress(addr, 443), 1500)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun runAutoTest(
        context: Context,
        testerScope: CoroutineScope,
        includeDpi16k: Boolean,
        quicMode: QuicMode,
        strategiesToTest: List<DpiStrategy> = DpiStrategy.entries,
        onProgress: (AutoTestProgress) -> Unit,
    ): AutoTestProgress = coroutineScope {
        val assets = AssetExtractor.ensureExtracted(context)
        val targets = if (includeDpi16k) {
            TestTargets.STANDARD_TARGETS + TestTargets.DPI_16K_TARGETS
        } else {
            TestTargets.STANDARD_TARGETS
        }
        val rawResults = mutableListOf<StrategyTestResult>()

        AppLogger.infoYt("Старт автоподбора стратегий (${strategiesToTest.size} вариантов, DPI16K=$includeDpi16k)")

        try {
            for ((index, strategy) in strategiesToTest.withIndex()) {
                ensureActive()
                onProgress(
                    AutoTestProgress(
                        running = true,
                        currentIndex = index + 1,
                        totalCount = strategiesToTest.size,
                        currentStrategyName = strategy.title,
                        results = StrategyRanking.rank(rawResults),
                    )
                )

                val result = testSingleStrategy(
                    strategy = strategy,
                    assets = assets,
                    targets = targets,
                    includeDpi16k = includeDpi16k,
                    quicMode = quicMode,
                    testerScope = this,
                )
                rawResults += result
                AppLogger.infoYt(
                    "Тест ${strategy.shortName}: OK=${result.okCount}/${result.totalCount} " +
                        "(Видео=${if (result.ytVideoOk) "да" else "нет"}, Превью=${if (result.ytThumbsOk) "да" else "нет"}, ${result.avgLatencyMs}ms)"
                )
            }

            val finalists = StrategyRanking.selectMiniFinalists(
                ranked = StrategyRanking.rank(rawResults),
                maxCandidates = 3,
            )
            if (finalists.isNotEmpty()) {
                AppLogger.infoYt(
                    "Мини-финал: перепроверка топ-${finalists.size} (${finalists.joinToString { it.strategy.shortName }})"
                )
                for ((fIdx, finalist) in finalists.withIndex()) {
                    ensureActive()
                    onProgress(
                        AutoTestProgress(
                            running = true,
                            currentIndex = strategiesToTest.size,
                            totalCount = strategiesToTest.size,
                            currentStrategyName = "Финал ${fIdx + 1}/${finalists.size}: ${finalist.strategy.shortName}",
                            results = StrategyRanking.rank(rawResults),
                        )
                    )
                    val recheck = testSingleStrategy(
                        strategy = finalist.strategy,
                        assets = assets,
                        targets = targets,
                        includeDpi16k = includeDpi16k,
                        quicMode = quicMode,
                        testerScope = this,
                    )
                    val merged = StrategyRanking.mergeWithRecheck(finalist, recheck)
                    val idxInRaw = rawResults.indexOfFirst { it.strategy == finalist.strategy }
                    if (idxInRaw >= 0) {
                        rawResults[idxInRaw] = merged
                    }
                    AppLogger.infoYt(
                        "Финал ${finalist.strategy.shortName}: " +
                            "#1=${finalist.okCount}/${finalist.totalCount}(${finalist.avgLatencyMs}ms) → " +
                            "#2=${recheck.okCount}/${recheck.totalCount}(${recheck.avgLatencyMs}ms), " +
                            "итого Видео=${if (merged.ytVideoOk) "да" else "нет"}, ${merged.avgLatencyMs}ms"
                    )
                }
            }
        } finally {
            ByeDpiBridge.stop()
        }

        val ranked = StrategyRanking.rank(rawResults)
        val best = ranked.firstOrNull { !it.startupFailed && it.okCount > 0 }?.strategy
        val report = StrategyRanking.formatReport(ranked, includeDpi16k, quicMode)
        AppLogger.infoYt("Автоподбор завершён. Лучшая стратегия: ${best?.title ?: "не найдена"}")

        AutoTestProgress(
            running = false,
            currentIndex = strategiesToTest.size,
            totalCount = strategiesToTest.size,
            currentStrategyName = "",
            results = ranked,
            bestStrategy = best,
            reportText = report,
        ).also(onProgress)
    }

    private suspend fun testSingleStrategy(
        strategy: DpiStrategy,
        assets: ExtractedDpiAssets,
        targets: List<ProbeTarget>,
        includeDpi16k: Boolean,
        quicMode: QuicMode,
        testerScope: CoroutineScope,
    ): StrategyTestResult = coroutineScope {
        val args = strategy.buildArgs(
            port = ByeDpiBridge.YT_DIAG_PORT,
            assets = assets,
            quicMode = quicMode,
        )

        val started = ByeDpiBridge.start(
            scope = testerScope,
            args = args,
            port = ByeDpiBridge.YT_DIAG_PORT,
            logCommand = false,
        )
        if (!started) {
            return@coroutineScope StrategyTestResult(
                strategy = strategy,
                okCount = 0,
                totalCount = targets.sumOf { it.checks.size },
                ytVideoOk = false,
                ytThumbsOk = false,
                dpi16kOk = false,
                avgLatencyMs = 0L,
                targetLines = listOf("Failed to start ByeDPI"),
                startupFailed = true,
            )
        }

        delay(90)

        val socks = SocksEndpoint("127.0.0.1", ByeDpiBridge.YT_DIAG_PORT)
        val probeRows = targets.map { target ->
            async(Dispatchers.IO) {
                val outcomes = target.checks.map { check ->
                    check to SocksProbeClient.probeHttps(
                        host = target.host,
                        path = target.path,
                        checkType = check,
                        socks = socks,
                        timeoutMs = if (check == ProbeCheckType.DPI_16K_RANGE) 4500 else 3200,
                    )
                }
                target to outcomes
            }
        }.awaitAll()

        ByeDpiBridge.stop()

        var okCount = 0
        var totalCount = 0
        var latencySum = 0L
        var latencySamples = 0
        var ytCdnOk = false
        var ytThumbsOk = false
        var dpi16kOk = !includeDpi16k

        val lines = mutableListOf<String>()
        for ((target, outcomes) in probeRows) {
            val tokens = mutableListOf<String>()
            var targetAnyOk = false
            for ((check, outcome) in outcomes) {
                totalCount++
                if (outcome.status == ProbeStatus.OK) {
                    okCount++
                    targetAnyOk = true
                    if (outcome.latencyMs > 0) {
                        latencySum += outcome.latencyMs
                        latencySamples++
                    }
                }
                tokens += "${check.label}:${outcome.status.code}"
            }

            when (target.category) {
                TargetCategory.YOUTUBE_VIDEO -> {
                    val isRealVideoCdn = target.host.startsWith("rr") && target.host.endsWith(".googlevideo.com")
                    if (isRealVideoCdn && targetAnyOk) {
                        ytCdnOk = true
                    }
                }
                TargetCategory.YOUTUBE_THUMBS -> {
                    if (target.host == "i.ytimg.com") {
                        val jpegOk = outcomes.any { (chk, res) ->
                            chk == ProbeCheckType.HTTP_GET_BODY && res.status == ProbeStatus.OK
                        }
                        if (jpegOk) ytThumbsOk = true
                    }
                }
                TargetCategory.DPI_16K -> {
                    if (outcomes.all { it.second.status == ProbeStatus.OK }) dpi16kOk = true
                }
            }

            lines += "${target.key} (${target.host}): ${tokens.joinToString(" ")}"
        }

        val avgLat = if (latencySamples > 0) latencySum / latencySamples else 0L
        StrategyTestResult(
            strategy = strategy,
            okCount = okCount,
            totalCount = totalCount,
            ytVideoOk = ytCdnOk,
            ytThumbsOk = ytThumbsOk,
            dpi16kOk = dpi16kOk,
            avgLatencyMs = avgLat,
            targetLines = lines,
        )
    }
}
