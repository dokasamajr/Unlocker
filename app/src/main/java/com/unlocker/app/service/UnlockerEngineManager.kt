package com.unlocker.app.service

import android.app.Service
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import com.unlocker.app.data.QuicMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.data.VpnRoutingMode
import com.unlocker.app.dpi.AssetExtractor
import com.unlocker.app.nativebridge.ByeDpiBridge
import com.unlocker.app.nativebridge.Tun2SocksBridge
import com.unlocker.app.tgws.CfDomainPool
import com.unlocker.app.tgws.MtProtoConstants
import com.unlocker.app.tgws.MtProtoCrypto
import com.unlocker.app.tgws.SocksEndpoint
import com.unlocker.app.tgws.TgProxyStats
import com.unlocker.app.tgws.TgWsProxyServer
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address

/**
 * Process-wide coordinator for independent YouTube (VPN + ByeDPI + hev-socks5-tunnel)
 * and Telegram (TgWsProxyServer + optional mini-ByeDPI) engine lifecycles.
 *
 * Services [UnlockerVpnService] and [UnlockerProxyService] act as foreground-notification
 * hosts and hand off ownership cleanly without tearing down unaffected engines.
 */
object UnlockerEngineManager {

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()

    private var activeVpnService: UnlockerVpnService? = null
    private var activeProxyService: UnlockerProxyService? = null
    private var activeServiceClass: Class<out Service>? = null

    private var tunFd: ParcelFileDescriptor? = null
    private var tunConfigFile: File? = null
    private var ytRunning: Boolean = false
    private var activeYtLabel: String = ""

    private var proxyServer: TgWsProxyServer? = null
    private var statsJob: Job? = null
    private var tgRunning: Boolean = false
    private var activeTgLabel: String? = null

    private var miniByeDpiRunning: Boolean = false

    private var uptimeTickerJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var activeNetworkHandle: Long? = null
    @Volatile
    private var networkWasLost: Boolean = false
    @Volatile
    private var lastServiceNetType: ActiveNetworkType = ActiveNetworkType.NONE

    internal fun desiredServiceKind(enableYouTube: Boolean, enableTelegram: Boolean): ActiveServiceKind = when {
        enableYouTube -> ActiveServiceKind.VPN
        enableTelegram -> ActiveServiceKind.PROXY_ONLY
        else -> ActiveServiceKind.NONE
    }

    internal fun shouldRunMiniByeDpi(
        enableYouTube: Boolean,
        enableTelegram: Boolean,
        enableMiniByeDpi: Boolean,
    ): Boolean = !enableYouTube && enableTelegram && enableMiniByeDpi

    fun handleVpnCommand(service: UnlockerVpnService, action: String?) {
        val appCtx = service.applicationContext
        when (action) {
            UnlockerNotificationHelper.ACTION_STOP -> stopAll(appCtx)
            UnlockerNotificationHelper.ACTION_RESTART -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = service,
                    proxyService = null,
                    forceRestartYt = true,
                    forceRestartTg = true,
                )
            }
            UnlockerNotificationHelper.ACTION_RESTART_YT -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = service,
                    proxyService = null,
                    forceRestartYt = true,
                    forceRestartTg = false,
                )
            }
            UnlockerNotificationHelper.ACTION_RESTART_TG -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = service,
                    proxyService = null,
                    forceRestartYt = false,
                    forceRestartTg = true,
                )
            }
            else -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = service,
                    proxyService = null,
                    forceRestartYt = false,
                    forceRestartTg = false,
                )
            }
        }
    }

    fun handleProxyCommand(service: UnlockerProxyService, action: String?) {
        val appCtx = service.applicationContext
        when (action) {
            UnlockerNotificationHelper.ACTION_STOP -> stopAll(appCtx)
            UnlockerNotificationHelper.ACTION_RESTART,
            UnlockerNotificationHelper.ACTION_RESTART_TG -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = null,
                    proxyService = service,
                    forceRestartYt = false,
                    forceRestartTg = true,
                )
            }
            else -> engineScope.launch {
                reconcile(
                    appCtx = appCtx,
                    vpnService = null,
                    proxyService = service,
                    forceRestartYt = false,
                    forceRestartTg = false,
                )
            }
        }
    }

    fun onVpnRevoked(context: Context) {
        AppLogger.warnYt("Разрешение VPN отозвано системой — остановка сервиса")
        stopAll(context.applicationContext)
    }

    fun onServiceDestroyed(service: Service) {
        val appCtx = service.applicationContext
        engineScope.launch {
            lifecycleMutex.withLock {
                when {
                    service === activeVpnService -> {
                        activeVpnService = null
                        if (activeProxyService == null) {
                            stopAllUnlocked(appCtx)
                            markStoppedState(appCtx)
                        }
                    }
                    service === activeProxyService -> {
                        activeProxyService = null
                        if (activeVpnService == null) {
                            stopAllUnlocked(appCtx)
                            markStoppedState(appCtx)
                        }
                    }
                }
            }
        }
    }

    fun stopAll(context: Context) {
        val appCtx = context.applicationContext
        engineScope.launch {
            lifecycleMutex.withLock {
                UnlockerStateHolder.update { it.copy(status = EngineStatus.STOPPING) }
                stopAllUnlocked(appCtx)
                stopAndRemoveServicesUnlocked()
                markStoppedState(appCtx)
            }
        }
    }

    private suspend fun reconcile(
        appCtx: Context,
        vpnService: UnlockerVpnService?,
        proxyService: UnlockerProxyService?,
        forceRestartYt: Boolean,
        forceRestartTg: Boolean,
    ) = lifecycleMutex.withLock {
        val repo = UnlockerSettingsRepository.getInstance(appCtx)
        val cfg = repo.config.value
        val desiredKind = desiredServiceKind(cfg.enableYouTube, cfg.enableTelegram)

        if (desiredKind == ActiveServiceKind.NONE) {
            UnlockerStateHolder.update { it.copy(status = EngineStatus.STOPPING) }
            stopAllUnlocked(appCtx)
            vpnService?.let { detachOrStopService(it, removeNotification = true) }
            proxyService?.let { detachOrStopService(it, removeNotification = true) }
            stopAndRemoveServicesUnlocked()
            markStoppedState(appCtx)
            return@withLock
        }

        val preserveStartedAt = UnlockerStateHolder.state.value.startedAtMs

        try {
            val ownerService: Service
            val ownerClass: Class<out Service>

            if (cfg.enableYouTube) {
                val activeVpn = vpnService ?: activeVpnService
                if (activeVpn == null) {
                    proxyService?.let { detachOrStopService(it, removeNotification = true) }
                    UnlockerController.start(appCtx)
                    return@withLock
                }
                activeVpnService = activeVpn
                activeServiceClass = UnlockerVpnService::class.java
                ownerService = activeVpn
                ownerClass = UnlockerVpnService::class.java

                // Hand off notification from ProxyService without stopping Telegram proxy.
                val oldProxy = activeProxyService
                activeProxyService = null
                oldProxy?.let { detachOrStopService(it, removeNotification = false) }
                if (proxyService != null && proxyService !== oldProxy) {
                    detachOrStopService(proxyService, removeNotification = false)
                }

                val ytNeedsStart = forceRestartYt ||
                    !ytRunning ||
                    !Tun2SocksBridge.TProxyIsRunning() ||
                    !ByeDpiBridge.isRunning ||
                    miniByeDpiRunning
                val tgNeedsStart = cfg.enableTelegram && (forceRestartTg || !tgRunning || proxyServer == null)

                if (ytNeedsStart || tgNeedsStart) {
                    UnlockerStateHolder.update {
                        it.copy(
                            status = EngineStatus.STARTING,
                            errorMessage = null,
                            activeNetworkType = UnlockerController.detectActiveNetworkType(appCtx),
                            activeServiceKind = ActiveServiceKind.VPN,
                        )
                    }
                    UnlockerController.notifyTileUpdate(appCtx)
                }

                if (ytNeedsStart) {
                    stopYouTubeUnlocked()
                    val assets = AssetExtractor.ensureExtracted(appCtx)
                    val dpiArgs = cfg.yt.strategy.buildArgs(
                        port = cfg.yt.socksPort,
                        assets = assets,
                        quicMode = cfg.yt.quicMode,
                        customArgsRaw = cfg.yt.customArgs,
                    )
                    val dpiStarted = ByeDpiBridge.start(
                        scope = engineScope,
                        args = dpiArgs,
                        port = cfg.yt.socksPort,
                        logCommand = true,
                    )
                    if (!dpiStarted) {
                        throw IllegalStateException("Не удалось запустить движок ByeDPI на порту ${cfg.yt.socksPort}")
                    }
                    delay(100)
                    startVpnTunnel(activeVpn, cfg)
                    ytRunning = true
                    activeYtLabel = if (cfg.yt.customArgs.isNotBlank()) "Custom CLI" else cfg.yt.strategy.shortName
                }

                if (cfg.enableTelegram) {
                    if (tgNeedsStart) {
                        startTelegramUnlocked(repo, cfg)
                    } else {
                        activeTgLabel = cfg.tg.channelMode.label
                    }
                } else {
                    stopTelegramUnlocked()
                }
            } else {
                val activeProxy = proxyService ?: activeProxyService
                if (activeProxy == null) {
                    vpnService?.let { detachOrStopService(it, removeNotification = true) }
                    UnlockerController.start(appCtx)
                    return@withLock
                }
                activeProxyService = activeProxy
                activeServiceClass = UnlockerProxyService::class.java
                ownerService = activeProxy
                ownerClass = UnlockerProxyService::class.java

                val needMiniDpi = shouldRunMiniByeDpi(
                    enableYouTube = cfg.enableYouTube,
                    enableTelegram = cfg.enableTelegram,
                    enableMiniByeDpi = cfg.tg.enableMiniByeDpi,
                )
                val miniNeedsStart = needMiniDpi && (forceRestartTg || !miniByeDpiRunning || !ByeDpiBridge.isRunning)
                val tgNeedsStart = forceRestartTg || !tgRunning || proxyServer == null

                if (ytRunning || miniNeedsStart || tgNeedsStart) {
                    UnlockerStateHolder.update {
                        it.copy(
                            status = EngineStatus.STARTING,
                            errorMessage = null,
                            activeNetworkType = UnlockerController.detectActiveNetworkType(appCtx),
                            activeServiceKind = ActiveServiceKind.PROXY_ONLY,
                        )
                    }
                    UnlockerController.notifyTileUpdate(appCtx)
                }

                // Tear down YouTube VPN & ByeDPI(1080) cleanly while preserving TgWsProxyServer.
                if (ytRunning || Tun2SocksBridge.TProxyIsRunning() || tunFd != null) {
                    stopYouTubeUnlocked()
                }
                val oldVpn = activeVpnService
                activeVpnService = null
                oldVpn?.let { detachOrStopService(it, removeNotification = false) }
                if (vpnService != null && vpnService !== oldVpn) {
                    detachOrStopService(vpnService, removeNotification = false)
                }

                if (needMiniDpi) {
                    if (miniNeedsStart) {
                        val dpiStarted = ByeDpiBridge.start(
                            scope = engineScope,
                            args = cfg.tg.miniDpiPreset.buildArgs(ByeDpiBridge.MINI_DPI_PORT),
                            port = ByeDpiBridge.MINI_DPI_PORT,
                            logCommand = true,
                        )
                        if (!dpiStarted) {
                            throw IllegalStateException("Не удалось запустить мини-ByeDPI на порту ${ByeDpiBridge.MINI_DPI_PORT}")
                        }
                        miniByeDpiRunning = true
                        delay(80)
                    }
                } else if (miniByeDpiRunning || ByeDpiBridge.isRunning) {
                    ByeDpiBridge.stop()
                    miniByeDpiRunning = false
                }

                if (tgNeedsStart) {
                    startTelegramUnlocked(repo, cfg)
                } else {
                    activeTgLabel = cfg.tg.channelMode.label + if (miniByeDpiRunning) " +ByeDPI" else ""
                }
            }

            ensureNetworkCallback(appCtx)

            val startedAt = preserveStartedAt ?: System.currentTimeMillis()
            val ytLabel = if (ytRunning) activeYtLabel else null
            val tgLabel = if (tgRunning) activeTgLabel else null
            val activeProfile = repo.profiles.value.firstOrNull { it.id == cfg.activeProfileId }
            val notifTitle = activeProfile?.name ?: "Активно"

            UnlockerStateHolder.update {
                UnlockerRuntimeState(
                    status = EngineStatus.RUNNING,
                    startedAtMs = startedAt,
                    activeNetworkType = UnlockerController.detectActiveNetworkType(appCtx),
                    ytActive = ytRunning,
                    vpnTunnelActive = ytRunning && Tun2SocksBridge.TProxyIsRunning(),
                    byeDpiActive = ByeDpiBridge.isRunning,
                    activeStrategyName = activeYtLabel,
                    tgActive = tgRunning,
                    tgStats = proxyServer?.stats?.value ?: TgProxyStats(),
                    watchdogNotice = it.watchdogNotice,
                    pendingProfileChoice = it.pendingProfileChoice,
                    errorMessage = null,
                    activeServiceKind = desiredKind,
                )
            }

            UnlockerNotificationHelper.promoteToForeground(
                ownerService,
                ownerClass,
                notifTitle,
                UnlockerNotificationHelper.formatStatusNotificationText(startedAt, ytLabel, tgLabel),
            )
            startUptimeTicker(appCtx, ownerClass, notifTitle, ytLabel, tgLabel, startedAt)
            UnlockerController.notifyTileUpdate(appCtx)

            val summary = buildList {
                if (!ytLabel.isNullOrBlank()) add("YT=$ytLabel")
                if (!tgLabel.isNullOrBlank()) add("TG=$tgLabel")
            }.joinToString(", ")
            AppLogger.info("Unlocker активен ($summary)")
        } catch (e: Exception) {
            AppLogger.error("Ошибка старта Unlocker", e)
            stopAllUnlocked(appCtx)
            stopAndRemoveServicesUnlocked()
            UnlockerStateHolder.update { cur ->
                UnlockerRuntimeState(
                    status = EngineStatus.ERROR,
                    activeNetworkType = UnlockerController.detectActiveNetworkType(appCtx),
                    pendingProfileChoice = cur.pendingProfileChoice,
                    errorMessage = e.message ?: "Неизвестная ошибка запуска",
                )
            }
            UnlockerController.notifyTileUpdate(appCtx)
        }
    }

    private suspend fun startTelegramUnlocked(
        repo: UnlockerSettingsRepository,
        cfg: UnlockerConfig,
    ) {
        stopTelegramUnlocked()
        val srv = buildProxyServer(repo, cfg)
        val started = srv.start()
        if (!started) {
            throw IllegalStateException("Не удалось запустить Telegram WS Proxy на порту ${cfg.tg.listenPort}")
        }
        proxyServer = srv
        UnlockerController.activeProxyServer = srv
        tgRunning = true
        activeTgLabel = cfg.tg.channelMode.label + if (miniByeDpiRunning) " +ByeDPI" else ""

        statsJob?.cancel()
        statsJob = engineScope.launch {
            srv.stats.collect { st ->
                UnlockerStateHolder.update { cur ->
                    cur.copy(
                        byeDpiActive = ByeDpiBridge.isRunning,
                        tgStats = st,
                    )
                }
            }
        }
    }

    private suspend fun stopYouTubeUnlocked() {
        if (tunFd != null || Tun2SocksBridge.TProxyIsRunning()) {
            try {
                if (Tun2SocksBridge.TProxyIsRunning()) {
                    Tun2SocksBridge.TProxyStopService()
                }
            } catch (e: Exception) {
                AppLogger.warnYt("Ошибка остановки tun2socks: ${e.message}")
            }
            try {
                tunFd?.close()
            } catch (_: Exception) {
            }
            tunFd = null
        }

        tunConfigFile?.delete()
        tunConfigFile = null

        if (ytRunning || (!miniByeDpiRunning && ByeDpiBridge.isRunning)) {
            ByeDpiBridge.stop()
        }
        ytRunning = false
        activeYtLabel = ""
    }

    private fun stopTelegramUnlocked() {
        statsJob?.cancel()
        statsJob = null

        proxyServer?.stop()
        proxyServer = null
        UnlockerController.activeProxyServer = null
        tgRunning = false
        activeTgLabel = null
    }

    private suspend fun stopAllUnlocked(appCtx: Context) {
        unregisterNetworkCallback(appCtx)

        uptimeTickerJob?.cancel()
        uptimeTickerJob = null

        stopTelegramUnlocked()
        stopYouTubeUnlocked()

        if (miniByeDpiRunning || ByeDpiBridge.isRunning) {
            ByeDpiBridge.stop()
        }
        miniByeDpiRunning = false
    }

    private fun stopAndRemoveServicesUnlocked() {
        val vpn = activeVpnService
        activeVpnService = null
        vpn?.let { detachOrStopService(it, removeNotification = true) }

        val proxy = activeProxyService
        activeProxyService = null
        proxy?.let { detachOrStopService(it, removeNotification = true) }

        activeServiceClass = null
    }

    private fun detachOrStopService(service: Service, removeNotification: Boolean) {
        try {
            val mode = if (removeNotification) Service.STOP_FOREGROUND_REMOVE else Service.STOP_FOREGROUND_DETACH
            service.stopForeground(mode)
        } catch (_: Exception) {
        }
        try {
            service.stopSelf()
        } catch (_: Exception) {
        }
    }

    private fun markStoppedState(appCtx: Context) {
        UnlockerStateHolder.update { cur ->
            UnlockerRuntimeState(
                status = EngineStatus.STOPPED,
                activeNetworkType = UnlockerController.detectActiveNetworkType(appCtx),
                pendingProfileChoice = cur.pendingProfileChoice,
            )
        }
        UnlockerController.notifyTileUpdate(appCtx)
    }

    private fun buildProxyServer(repo: UnlockerSettingsRepository, cfg: UnlockerConfig): TgWsProxyServer {
        return TgWsProxyServer(
            listenPort = cfg.tg.listenPort,
            secretHex = cfg.tgSecretHex,
            dcRedirectsProvider = {
                MtProtoCrypto.parseDcRedirects(repo.config.value.tg.dcRedirectsRaw)
                    .ifEmpty { MtProtoConstants.DEFAULT_DC_REDIRECTS }
            },
            workerDomainsProvider = {
                CfDomainPool.coerceDomainList(repo.config.value.tg.workerDomainsRaw)
            },
            customCfDomainsProvider = {
                CfDomainPool.coerceDomainList(repo.config.value.tg.customCfProxyDomainsRaw)
            },
            enablePublicCfPoolProvider = { repo.config.value.allowPublicCfPool },
            allowPlainWebSocketProvider = { repo.config.value.allowPlainWebSocket },
            preferPlainOnlyProvider = { repo.config.value.tg.disableSecurePort80 },
            channelModeProvider = { repo.config.value.tg.channelMode },
            mediaViaCfOrWorkerProvider = { repo.config.value.tg.mediaViaCfOrWorker },
            socksEndpointProvider = {
                val cur = repo.config.value
                if (ByeDpiBridge.isRunning && (cur.enableYouTube || cur.tg.enableMiniByeDpi)) {
                    SocksEndpoint("127.0.0.1", ByeDpiBridge.activePort)
                } else {
                    null
                }
            },
            softWatchdogProvider = { repo.config.value.enableSoftWatchdog },
            cachedCfDomains = cfg.cachedCfDomains,
            cachedCfUpdatedAtMs = cfg.cachedCfUpdatedAtMs,
            onDomainsRefreshed = { decoded -> repo.updateCachedCfDomains(decoded) },
            onWatchdogNotice = { msg -> UnlockerStateHolder.update { it.copy(watchdogNotice = msg) } },
        )
    }

    private suspend fun startVpnTunnel(vpnService: UnlockerVpnService, cfg: UnlockerConfig) {
        val builder = vpnService.createVpnBuilder()
            .setSession("Unlocker DPI")
            .setMtu(8500)
            .addAddress("10.10.10.10", 32)
            .addRoute("0.0.0.0", 0)
            .setConfigureIntent(UnlockerNotificationHelper.buildMainActivityPendingIntent(vpnService))

        applyDnsServers(vpnService, builder, cfg.yt.dnsServer, cfg.yt.enableIpv6)

        if (cfg.yt.enableIpv6) {
            builder.addAddress("fd00::1", 128)
                .addRoute("::", 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        when (cfg.yt.routingMode) {
            VpnRoutingMode.WHITELIST -> {
                val validApps = cfg.yt.whitelistedPackages
                    .filter { it != vpnService.packageName && isInstalled(vpnService, it) }
                if (validApps.isEmpty()) {
                    throw IllegalStateException(
                        "В белом списке нет выбранных установленных приложений. Выберите YouTube или режим «Все приложения»."
                    )
                }
                for (pkg in validApps) {
                    try {
                        builder.addAllowedApplication(pkg)
                    } catch (_: PackageManager.NameNotFoundException) {
                        AppLogger.warnYt("Пакет не найден: $pkg")
                    }
                }
                AppLogger.infoYt("VPN туннель (Белый список): ${validApps.size} прил., IPv6=${cfg.yt.enableIpv6}, QUIC=${cfg.yt.quicMode.id}")
            }

            VpnRoutingMode.FULL_DEVICE -> {
                // Exclude own package so built-in Telegram WS proxy never loops back through ByeDPI VPN.
                builder.addDisallowedApplication(vpnService.packageName)
                AppLogger.infoYt("VPN туннель: все приложения (TG-прокси изолирован), IPv6=${cfg.yt.enableIpv6}, QUIC=${cfg.yt.quicMode.id}")
            }
        }

        val pfd = builder.establish()
            ?: throw IllegalStateException("Android отклонил создание VpnService (проверьте разрешение VPN)")
        tunFd = pfd

        val yamlConfig = UnlockerVpnService.buildHevTunnelYaml(
            socksPort = cfg.yt.socksPort,
            enableIpv6 = cfg.yt.enableIpv6,
            blockQuicIcmp = (cfg.yt.quicMode == QuicMode.ICMP_REJECT),
        )

        val cfgFile = File(vpnService.cacheDir, "hev_tun2socks.yml").apply {
            writeText(yamlConfig)
        }
        tunConfigFile = cfgFile

        val ok = Tun2SocksBridge.TProxyStartService(cfgFile.absolutePath, pfd.fd)
        if (!ok) {
            pfd.close()
            tunFd = null
            throw IllegalStateException("hev-socks5-tunnel не смог запуститься")
        }
        delay(150)
        if (!Tun2SocksBridge.TProxyIsRunning()) {
            pfd.close()
            tunFd = null
            throw IllegalStateException("hev-socks5-tunnel завершился сразу после запуска")
        }
        AppLogger.infoYt("hev-socks5-tunnel запущен (TCP + UDP → 127.0.0.1:${cfg.yt.socksPort})")
    }

    private fun applyDnsServers(
        context: Context,
        builder: android.net.VpnService.Builder,
        dnsChoice: String,
        enableIpv6: Boolean,
    ) {
        if (dnsChoice == "system") {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val linkDns = active?.let { cm.getLinkProperties(it)?.dnsServers }.orEmpty()
            val chosen = linkDns.filter { addr ->
                addr is Inet4Address || (enableIpv6 && addr is Inet6Address)
            }
            if (chosen.isNotEmpty()) {
                for (addr in chosen.take(2)) {
                    builder.addDnsServer(addr)
                }
                return
            }
            builder.addDnsServer("1.1.1.1")
            builder.addDnsServer("8.8.8.8")
            return
        }

        val secondary = if (dnsChoice == "8.8.8.8") "1.1.1.1" else "8.8.8.8"
        builder.addDnsServer(dnsChoice)
        builder.addDnsServer(secondary)
    }

    private fun startUptimeTicker(
        appCtx: Context,
        serviceClass: Class<out Service>,
        title: String,
        ytLabel: String?,
        tgLabel: String?,
        startedAtMs: Long,
    ) {
        uptimeTickerJob?.cancel()
        uptimeTickerJob = engineScope.launch {
            while (isActive) {
                delay(30_000L)
                if (UnlockerStateHolder.state.value.status == EngineStatus.RUNNING) {
                    UnlockerNotificationHelper.updateNotification(
                        context = appCtx,
                        serviceClass = serviceClass,
                        title = title,
                        contentText = UnlockerNotificationHelper.formatStatusNotificationText(
                            startedAtMs = startedAtMs,
                            ytLabel = ytLabel,
                            tgLabel = tgLabel,
                        ),
                    )
                }
            }
        }
    }

    private fun ensureNetworkCallback(appCtx: Context) {
        if (networkCallback != null) return
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        activeNetworkHandle = null
        networkWasLost = false
        lastServiceNetType = UnlockerController.detectActiveNetworkType(appCtx)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val handle = network.networkHandle
                val prevHandle = activeNetworkHandle
                val wasLost = networkWasLost
                val netType = UnlockerController.detectActiveNetworkType(appCtx)
                UnlockerStateHolder.update { it.copy(activeNetworkType = netType) }

                if (prevHandle == null) {
                    activeNetworkHandle = handle
                    networkWasLost = false
                    if (netType == ActiveNetworkType.WIFI || netType == ActiveNetworkType.MOBILE) {
                        lastServiceNetType = netType
                    }
                    return
                }
                if (wasLost || prevHandle != handle) {
                    activeNetworkHandle = handle
                    networkWasLost = false
                    if (netType == ActiveNetworkType.WIFI || netType == ActiveNetworkType.MOBILE) {
                        lastServiceNetType = netType
                    }
                    val reason = if (wasLost) "восстановление сети" else "смена сети"
                    engineScope.launch {
                        proxyServer?.onNetworkChanged(reason)
                        UnlockerController.handleNetworkTypeObserved(
                            context = appCtx,
                            newNetType = netType,
                            restartIfRunning = true,
                        )
                    }
                }
            }

            override fun onLost(network: Network) {
                if (activeNetworkHandle == network.networkHandle) {
                    networkWasLost = true
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val netType = UnlockerController.detectNetworkTypeFromCaps(caps)
                UnlockerStateHolder.update { it.copy(activeNetworkType = netType) }
                if (netType != ActiveNetworkType.WIFI && netType != ActiveNetworkType.MOBILE) {
                    return
                }
                val prevType = lastServiceNetType
                if (prevType == ActiveNetworkType.NONE) {
                    lastServiceNetType = netType
                    return
                }
                if (netType != prevType) {
                    lastServiceNetType = netType
                    engineScope.launch {
                        proxyServer?.onNetworkChanged("смена сети на ${netType.label}")
                        UnlockerController.handleNetworkTypeObserved(
                            context = appCtx,
                            newNetType = netType,
                            restartIfRunning = true,
                        )
                    }
                }
            }
        }

        try {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            AppLogger.warn("Не удалось подписаться на события сети: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun unregisterNetworkCallback(appCtx: Context) {
        val cb = networkCallback ?: return
        networkCallback = null
        activeNetworkHandle = null
        networkWasLost = false
        lastServiceNetType = ActiveNetworkType.NONE
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun isInstalled(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getApplicationInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
