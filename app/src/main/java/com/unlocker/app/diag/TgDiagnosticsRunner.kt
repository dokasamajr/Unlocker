package com.unlocker.app.diag

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.unlocker.app.data.TgChannelMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.nativebridge.ByeDpiBridge
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.tgws.CfDomainPool
import com.unlocker.app.tgws.MtProtoConstants
import com.unlocker.app.tgws.RawWebSocketClient
import com.unlocker.app.tgws.SocksEndpoint
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ChannelProbeGroup(val title: String) {
    DIRECT_WS("Direct Telegram WS"),
    CF_WORKER("Cloudflare Worker"),
    CF_PROXY("Cloudflare Proxy"),
}

data class ChannelProbeResult(
    val id: String,
    val group: ChannelProbeGroup,
    val title: String,
    val target: String,
    val ok: Boolean,
    val latencyMs: Long,
    val detail: String,
    val usesMiniDpi: Boolean = false,
    val miniDpiPreset: MiniDpiPreset? = null,
    val usesPort80: Boolean = false,
    val applyPatch: RecommendedConfigPatch? = null,
)

data class RecommendedConfigPatch(
    val channelMode: TgChannelMode,
    val disableSecurePort80: Boolean,
    val enableMiniByeDpi: Boolean,
    val miniDpiPreset: MiniDpiPreset?,
    val summary: String,
)

data class TgDiagProgress(
    val running: Boolean = false,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val currentLabel: String = "",
    val networkLabel: String = "",
    val results: List<ChannelProbeResult> = emptyList(),
    val recommendation: RecommendedConfigPatch? = null,
    val reportText: String = "",
)

object TgDiagnosticsRunner {

    suspend fun runDiagnostics(
        context: Context,
        diagScope: CoroutineScope,
        config: UnlockerConfig,
        onProgress: (TgDiagProgress) -> Unit,
    ): TgDiagProgress {
        val networkLabel = describeActiveNetwork(context)
        val cfg = config.tg
        val cachedCfDomains = config.cachedCfDomains
        val workers = CfDomainPool.coerceDomainList(cfg.workerDomainsRaw)
        val customCf = CfDomainPool.coerceDomainList(cfg.customCfProxyDomainsRaw)
        val cfSample = when {
            customCf.isNotEmpty() -> customCf.take(2)
            !config.allowPublicCfPool -> emptyList()
            cachedCfDomains.isNotEmpty() -> cachedCfDomains.take(2)
            else -> CfDomainPool.ALL_DOMAINS.take(2)
        }

        data class ProbePlan(
            val id: String,
            val group: ChannelProbeGroup,
            val title: String,
            val connectHost: String,
            val domainHeader: String,
            val path: String,
            val sniHost: String,
            val verifyHostname: String,
            val secure: Boolean,
            val preset: MiniDpiPreset?,
        )

        val plans = buildList {
            add(
                ProbePlan(
                    id = "direct_normal",
                    group = ChannelProbeGroup.DIRECT_WS,
                    title = "Direct WS (без обхода)",
                    connectHost = "149.154.167.220",
                    domainHeader = "kws2.web.telegram.org",
                    path = "/apiws",
                    sniHost = "kws2.web.telegram.org",
                    verifyHostname = "kws2.web.telegram.org",
                    secure = true,
                    preset = null,
                )
            )
            add(
                ProbePlan(
                    id = "direct_fronting",
                    group = ChannelProbeGroup.DIRECT_WS,
                    title = "Direct WS + Fronting (sprinthost.ru)",
                    connectHost = "149.154.167.220",
                    domainHeader = "kws2.web.telegram.org",
                    path = "/apiws",
                    sniHost = "sprinthost.ru",
                    verifyHostname = "telegram.org",
                    secure = true,
                    preset = null,
                )
            )

            val primaryWorker = workers.firstOrNull()
            if (primaryWorker != null) {
                val workerPath = "/apiws?dst=${MtProtoConstants.DC_DEFAULT_IPS[2]}&dc=2"
                add(
                    ProbePlan(
                        id = "worker_443_direct",
                        group = ChannelProbeGroup.CF_WORKER,
                        title = "Worker WSS:443 (напрямую)",
                        connectHost = primaryWorker,
                        domainHeader = primaryWorker,
                        path = workerPath,
                        sniHost = primaryWorker,
                        verifyHostname = primaryWorker,
                        secure = true,
                        preset = null,
                    )
                )
                add(
                    ProbePlan(
                        id = "worker_80_direct",
                        group = ChannelProbeGroup.CF_WORKER,
                        title = "Worker WS:80 (без TLS)",
                        connectHost = primaryWorker,
                        domainHeader = primaryWorker,
                        path = workerPath,
                        sniHost = primaryWorker,
                        verifyHostname = primaryWorker,
                        secure = false,
                        preset = null,
                    )
                )
            }

            cfSample.forEachIndexed { idx, baseDomain ->
                val cfHost = "kws2.$baseDomain"
                val tag = if (customCf.isNotEmpty()) baseDomain else "CF #${idx + 1} ($baseDomain)"
                add(
                    ProbePlan(
                        id = "cf_${idx}_443_direct",
                        group = ChannelProbeGroup.CF_PROXY,
                        title = "$tag WSS:443",
                        connectHost = cfHost,
                        domainHeader = cfHost,
                        path = "/apiws",
                        sniHost = cfHost,
                        verifyHostname = cfHost,
                        secure = true,
                        preset = null,
                    )
                )
                add(
                    ProbePlan(
                        id = "cf_${idx}_80_direct",
                        group = ChannelProbeGroup.CF_PROXY,
                        title = "$tag WS:80",
                        connectHost = cfHost,
                        domainHeader = cfHost,
                        path = "/apiws",
                        sniHost = cfHost,
                        verifyHostname = cfHost,
                        secure = false,
                        preset = null,
                    )
                )
            }

            for (preset in listOf(MiniDpiPreset.WIFI_OOB_DROPSACK, MiniDpiPreset.MOBILE_DISOOB_DROPSACK)) {
                if (primaryWorker != null) {
                    val workerPath = "/apiws?dst=${MtProtoConstants.DC_DEFAULT_IPS[2]}&dc=2"
                    add(
                        ProbePlan(
                            id = "worker_443_${preset.id}",
                            group = ChannelProbeGroup.CF_WORKER,
                            title = "Worker WSS:443 + ${preset.shortName}",
                            connectHost = primaryWorker,
                            domainHeader = primaryWorker,
                            path = workerPath,
                            sniHost = primaryWorker,
                            verifyHostname = primaryWorker,
                            secure = true,
                            preset = preset,
                        )
                    )
                }
                cfSample.firstOrNull()?.let { firstCf ->
                    val firstCfHost = "kws2.$firstCf"
                    add(
                        ProbePlan(
                            id = "cf_443_${preset.id}",
                            group = ChannelProbeGroup.CF_PROXY,
                            title = "CF ($firstCf) WSS:443 + ${preset.shortName}",
                            connectHost = firstCfHost,
                            domainHeader = firstCfHost,
                            path = "/apiws",
                            sniHost = firstCfHost,
                            verifyHostname = firstCfHost,
                            secure = true,
                            preset = preset,
                        )
                    )
                }
                add(
                    ProbePlan(
                        id = "direct_443_${preset.id}",
                        group = ChannelProbeGroup.DIRECT_WS,
                        title = "Direct WS + ${preset.shortName}",
                        connectHost = "149.154.167.220",
                        domainHeader = "kws2.web.telegram.org",
                        path = "/apiws",
                        sniHost = "kws2.web.telegram.org",
                        verifyHostname = "kws2.web.telegram.org",
                        secure = true,
                        preset = preset,
                    )
                )
            }
        }.filter { it.secure || config.allowPlainWebSocket }

        val collected = mutableListOf<ChannelProbeResult>()
        var activePreset: MiniDpiPreset? = null

        AppLogger.infoTg("Старт диагностики каналов Telegram ($networkLabel, проверок: ${plans.size})")

        try {
            for ((index, plan) in plans.withIndex()) {
                diagScope.ensureActive()
                onProgress(
                    TgDiagProgress(
                        running = true,
                        currentStep = index + 1,
                        totalSteps = plans.size,
                        currentLabel = plan.title,
                        networkLabel = networkLabel,
                        results = collected.toList(),
                    )
                )

                var socks: SocksEndpoint? = null
                if (plan.preset != null) {
                    if (activePreset != plan.preset || !ByeDpiBridge.isRunning) {
                        val started = ByeDpiBridge.start(
                            scope = diagScope,
                            args = plan.preset.buildArgs(ByeDpiBridge.TG_DIAG_PORT),
                            port = ByeDpiBridge.TG_DIAG_PORT,
                            logCommand = false,
                        )
                        if (started) {
                            activePreset = plan.preset
                            delay(80)
                        } else {
                            collected += ChannelProbeResult(
                                id = plan.id,
                                group = plan.group,
                                title = plan.title,
                                target = "${plan.connectHost}:${if (plan.secure) 443 else 80}",
                                ok = false,
                                latencyMs = 0L,
                                detail = "Не удалось запустить мини-ByeDPI",
                                usesMiniDpi = true,
                                miniDpiPreset = plan.preset,
                                usesPort80 = !plan.secure,
                            )
                            continue
                        }
                    }
                    socks = SocksEndpoint("127.0.0.1", ByeDpiBridge.TG_DIAG_PORT)
                }

                val t0 = System.nanoTime()
                val res = try {
                    val ws = RawWebSocketClient.connect(
                        connectHost = plan.connectHost,
                        domainHeader = plan.domainHeader,
                        path = plan.path,
                        sniHost = plan.sniHost,
                        verifyHostname = plan.verifyHostname,
                        socks = socks,
                        timeoutMs = 4500,
                        secure = plan.secure,
                    )
                    ws.close()
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    val patch = RecommendedConfigPatch(
                        channelMode = when (plan.group) {
                            ChannelProbeGroup.DIRECT_WS ->
                                if (plan.id == "direct_fronting") TgChannelMode.DIRECT_FRONTING else TgChannelMode.AUTO
                            ChannelProbeGroup.CF_WORKER -> TgChannelMode.CF_WORKER
                            ChannelProbeGroup.CF_PROXY -> TgChannelMode.CF_PROXY
                        },
                        disableSecurePort80 = !plan.secure,
                        enableMiniByeDpi = plan.preset != null,
                        miniDpiPreset = plan.preset,
                        summary = "${plan.title} (${ms} мс)",
                    )
                    ChannelProbeResult(
                        id = plan.id,
                        group = plan.group,
                        title = plan.title,
                        target = "${plan.connectHost}:${if (plan.secure) 443 else 80}",
                        ok = true,
                        latencyMs = ms,
                        detail = "HTTP 101 Switching Protocols (${ms} мс)",
                        usesMiniDpi = plan.preset != null,
                        miniDpiPreset = plan.preset,
                        usesPort80 = !plan.secure,
                        applyPatch = patch,
                    )
                } catch (e: SocketTimeoutException) {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    ChannelProbeResult(
                        id = plan.id,
                        group = plan.group,
                        title = plan.title,
                        target = "${plan.connectHost}:${if (plan.secure) 443 else 80}",
                        ok = false,
                        latencyMs = ms,
                        detail = "Таймаут (${ms} мс)",
                        usesMiniDpi = plan.preset != null,
                        miniDpiPreset = plan.preset,
                        usesPort80 = !plan.secure,
                    )
                } catch (e: Exception) {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    ChannelProbeResult(
                        id = plan.id,
                        group = plan.group,
                        title = plan.title,
                        target = "${plan.connectHost}:${if (plan.secure) 443 else 80}",
                        ok = false,
                        latencyMs = ms,
                        detail = "${e.javaClass.simpleName}: ${(e.message ?: "").take(85)}",
                        usesMiniDpi = plan.preset != null,
                        miniDpiPreset = plan.preset,
                        usesPort80 = !plan.secure,
                    )
                }

                collected += res
                AppLogger.infoTg("Диаг [${res.title}]: ${if (res.ok) "OK (${res.latencyMs}ms)" else res.detail}")
            }
        } finally {
            ByeDpiBridge.stop()
        }

        val rec = buildRecommendation(collected, hasWorker = workers.isNotEmpty())
        val report = formatReport(networkLabel, collected, rec)
        AppLogger.infoTg("Диагностика завершена: ${rec.summary}")

        return TgDiagProgress(
            running = false,
            currentStep = plans.size,
            totalSteps = plans.size,
            currentLabel = "",
            networkLabel = networkLabel,
            results = collected,
            recommendation = rec,
            reportText = report,
        ).also(onProgress)
    }

    internal fun buildRecommendation(
        results: List<ChannelProbeResult>,
        hasWorker: Boolean,
    ): RecommendedConfigPatch {
        val directPlainOk = results.filter { it.group == ChannelProbeGroup.DIRECT_WS && !it.usesMiniDpi && it.ok }
            .minByOrNull { it.latencyMs }
        if (directPlainOk != null) {
            val mode = if (directPlainOk.id == "direct_fronting") {
                TgChannelMode.DIRECT_FRONTING
            } else {
                TgChannelMode.AUTO
            }
            return RecommendedConfigPatch(
                channelMode = mode,
                disableSecurePort80 = false,
                enableMiniByeDpi = false,
                miniDpiPreset = null,
                summary = "Прямой Telegram WS (${directPlainOk.title}) работает без обхода DPI (${directPlainOk.latencyMs} мс).",
            )
        }

        val workerPlainOk = results.filter { it.group == ChannelProbeGroup.CF_WORKER && !it.usesMiniDpi && it.ok }
            .minWithOrNull(compareBy<ChannelProbeResult> { it.usesPort80 }.thenBy { it.latencyMs })
        if (workerPlainOk != null) {
            return RecommendedConfigPatch(
                channelMode = TgChannelMode.CF_WORKER,
                disableSecurePort80 = workerPlainOk.usesPort80,
                enableMiniByeDpi = false,
                miniDpiPreset = null,
                summary = "Твой Cloudflare Worker работает напрямую по ${if (workerPlainOk.usesPort80) "порту 80 (WS)" else "порту 443 (WSS)"} (${workerPlainOk.latencyMs} мс) — мини-ByeDPI не нужен.",
            )
        }

        val cfPlainOk = results.filter { it.group == ChannelProbeGroup.CF_PROXY && !it.usesMiniDpi && it.ok }
            .minWithOrNull(compareBy<ChannelProbeResult> { it.usesPort80 }.thenBy { it.latencyMs })
        if (cfPlainOk != null) {
            return RecommendedConfigPatch(
                channelMode = TgChannelMode.CF_PROXY,
                disableSecurePort80 = cfPlainOk.usesPort80,
                enableMiniByeDpi = false,
                miniDpiPreset = null,
                summary = "Cloudflare Proxy работает напрямую по ${if (cfPlainOk.usesPort80) "порту 80 (WS)" else "порту 443 (WSS)"} (${cfPlainOk.latencyMs} мс) — сразу без ожидания Direct WS.",
            )
        }

        val workerDpiOk = results.filter { it.group == ChannelProbeGroup.CF_WORKER && it.usesMiniDpi && it.ok }
            .minByOrNull { it.latencyMs }
        if (workerDpiOk != null) {
            val preset = workerDpiOk.miniDpiPreset ?: MiniDpiPreset.WIFI_OOB_DROPSACK
            return RecommendedConfigPatch(
                channelMode = TgChannelMode.CF_WORKER,
                disableSecurePort80 = false,
                enableMiniByeDpi = true,
                miniDpiPreset = preset,
                summary = "Твой Worker на 443 порту пробивается через мини-ByeDPI (${preset.shortName}, ${workerDpiOk.latencyMs} мс).",
            )
        }

        val directDpiOk = results.filter { it.group == ChannelProbeGroup.DIRECT_WS && it.usesMiniDpi && it.ok }
            .minByOrNull { it.latencyMs }
        if (directDpiOk != null) {
            val preset = directDpiOk.miniDpiPreset ?: MiniDpiPreset.WIFI_OOB_DROPSACK
            return RecommendedConfigPatch(
                channelMode = TgChannelMode.AUTO,
                disableSecurePort80 = false,
                enableMiniByeDpi = true,
                miniDpiPreset = preset,
                summary = "Прямой Telegram WS пробивается через мини-ByeDPI (${preset.shortName}, ${directDpiOk.latencyMs} мс).",
            )
        }

        val cfDpiOk = results.filter { it.group == ChannelProbeGroup.CF_PROXY && it.usesMiniDpi && it.ok }
            .minByOrNull { it.latencyMs }
        if (cfDpiOk != null) {
            val preset = cfDpiOk.miniDpiPreset ?: MiniDpiPreset.WIFI_OOB_DROPSACK
            return RecommendedConfigPatch(
                channelMode = TgChannelMode.CF_PROXY,
                disableSecurePort80 = false,
                enableMiniByeDpi = true,
                miniDpiPreset = preset,
                summary = "Cloudflare Proxy пробивается через мини-ByeDPI (${preset.shortName}, ${cfDpiOk.latencyMs} мс).",
            )
        }

        val hint = if (!hasWorker) {
            "Ни один публичный канал не ответил 101. Попробуй указать свой Cloudflare Worker или включить мини-ByeDPI."
        } else {
            "Ни один проверенный канал не ответил 101 на этой сети. Экспортируй отчёт на вкладке «Сервис»."
        }
        return RecommendedConfigPatch(
            channelMode = if (hasWorker) TgChannelMode.CF_WORKER else TgChannelMode.AUTO,
            disableSecurePort80 = false,
            enableMiniByeDpi = true,
            miniDpiPreset = MiniDpiPreset.MOBILE_DISOOB_DROPSACK,
            summary = hint,
        )
    }

    private fun formatReport(
        networkLabel: String,
        results: List<ChannelProbeResult>,
        rec: RecommendedConfigPatch,
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine("=== Unlocker Telegram Channel Diagnostics ===")
            appendLine("Time: $ts | Network: $networkLabel")
            appendLine("Recommendation: ${rec.summary}")
            appendLine()
            for (r in results) {
                val mark = if (r.ok) "[OK]" else "[FAIL]"
                appendLine("$mark ${r.title} (${r.target}): ${r.detail}")
            }
        }
    }

    private fun describeActiveNetwork(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return "Нет активной сети"
        val caps = cm.getNetworkCapabilities(active) ?: return "Сеть неизвестна"
        val transports = buildList {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Моб. сеть")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN активен")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
        }
        return if (transports.isEmpty()) "Другая сеть" else transports.joinToString(" + ")
    }
}
