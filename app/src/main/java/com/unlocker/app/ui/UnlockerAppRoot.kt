package com.unlocker.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unlocker.app.BuildConfig
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.diag.AutoTestProgress
import com.unlocker.app.diag.DoctorAction
import com.unlocker.app.diag.DoctorCheckResult
import com.unlocker.app.diag.DoctorEngine
import com.unlocker.app.diag.StrategyTester
import com.unlocker.app.diag.TgDiagProgress
import com.unlocker.app.diag.TgDiagnosticsRunner
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.service.EngineStatus
import com.unlocker.app.service.UnlockerController
import com.unlocker.app.service.UnlockerStateHolder
import com.unlocker.app.tgws.MtProtoCrypto
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.screens.HomeScreen
import com.unlocker.app.ui.screens.OnboardingWizard
import com.unlocker.app.ui.screens.ProfileSheet
import com.unlocker.app.ui.screens.ServiceScreen
import com.unlocker.app.ui.screens.TelegramScreen
import com.unlocker.app.ui.screens.YouTubeScreen
import com.unlocker.app.update.GitHubUpdater
import com.unlocker.app.update.ReleaseInfo
import com.unlocker.app.update.UpdateCheckResult
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class NavTab(val label: String, val icon: ImageVector)

@Composable
fun UnlockerAppRoot(
    context: Context,
    repo: UnlockerSettingsRepository,
    batteryOptIgnored: Boolean,
    externalStatusMessage: String?,
    onClearExternalStatus: () -> Unit,
    onRequestStart: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onExportLogsTxt: (content: String) -> Unit,
    onExportProfilesJson: (content: String) -> Unit,
    onImportProfilesJson: () -> Unit,
) {
    val config by repo.config.collectAsStateWithLifecycle()
    val profiles by repo.profiles.collectAsStateWithLifecycle()
    val runtime by UnlockerStateHolder.state.collectAsStateWithLifecycle()
    val logs by AppLogger.entries.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showProfileSheet by remember { mutableStateOf(false) }
    var autoTest by remember { mutableStateOf(AutoTestProgress()) }
    var autoTestJob by remember { mutableStateOf<Job?>(null) }

    var tgDiag by remember { mutableStateOf(TgDiagProgress()) }
    var tgDiagJob by remember { mutableStateOf<Job?>(null) }
    var showManualTgSetup by remember { mutableStateOf(false) }
    var showRotateTgSecret by remember { mutableStateOf(false) }
    var cfRefreshing by remember { mutableStateOf(false) }

    var doctorRefreshTick by remember { mutableIntStateOf(0) }
    var doctorResults by remember { mutableStateOf<List<DoctorCheckResult>>(emptyList()) }

    var updateChecking by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }

    fun showSnack(msg: String) {
        scope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(externalStatusMessage) {
        if (!externalStatusMessage.isNullOrBlank()) {
            showSnack(externalStatusMessage)
            onClearExternalStatus()
        }
    }

    LaunchedEffect(
        config,
        runtime.status,
        runtime.vpnTunnelActive,
        runtime.byeDpiActive,
        runtime.tgActive,
        runtime.activeNetworkType,
        batteryOptIgnored,
        doctorRefreshTick,
    ) {
        doctorResults = DoctorEngine.runCheck(
            context = context,
            config = config,
            isServiceRunning = runtime.status == EngineStatus.RUNNING,
            vpnTunnelActive = runtime.vpnTunnelActive,
            byeDpiActive = runtime.byeDpiActive,
            tgActive = runtime.tgActive,
        )
    }

    fun checkUpdates(silent: Boolean = false) {
        if (updateChecking) return
        updateChecking = true
        scope.launch(Dispatchers.IO) {
            try {
                val res = GitHubUpdater.checkLatestRelease(
                    BuildConfig.GITHUB_REPO,
                    BuildConfig.VERSION_NAME,
                )
                if (res is UpdateCheckResult.UpToDate || res is UpdateCheckResult.UpdateAvailable) {
                    repo.update { it.copy(lastUpdateCheckAtMs = System.currentTimeMillis()) }
                }
                if (!silent || res is UpdateCheckResult.UpdateAvailable) {
                    updateStatus = res
                }
            } finally {
                updateChecking = false
            }
        }
    }

    LaunchedEffect(config.onboardingCompleted, config.autoCheckUpdates) {
        if (config.onboardingCompleted &&
            GitHubUpdater.shouldAutoCheck(config.autoCheckUpdates, config.lastUpdateCheckAtMs)
        ) {
            checkUpdates(silent = true)
        }
    }

    if (!config.onboardingCompleted) {
        OnboardingWizard(
            context = context,
            repo = repo,
            config = config,
            batteryOptIgnored = batteryOptIgnored,
            onRequestBatteryOpt = onRequestBatteryOpt,
            onCompleteAndStart = {
                onRequestStart()
            },
        )
        return
    }

    val pagerState = rememberPagerState(pageCount = { 4 })
    val focusManager = LocalFocusManager.current
    LaunchedEffect(pagerState.currentPage) {
        focusManager.clearFocus(force = true)
    }
    val tabs = remember {
        listOf(
            NavTab("Главная", UnlockerIcons.Home),
            NavTab("YouTube", UnlockerIcons.Play),
            NavTab("Telegram", UnlockerIcons.Send),
            NavTab("Сервис", UnlockerIcons.Service),
        )
    }

    val activeProfile = remember(profiles, config.activeProfileId) {
        profiles.firstOrNull { it.id == config.activeProfileId }
    }

    val availableRelease = (updateStatus as? UpdateCheckResult.UpdateAvailable)?.release

    fun copyToClipboard(label: String, text: String, toast: String, sensitive: Boolean = false) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        cm.setPrimaryClip(clip)
        showSnack(toast)
    }

    fun openTelegramProxyLink(cfg: UnlockerConfig) {
        val primary = Intent(Intent.ACTION_VIEW, Uri.parse(cfg.deepLink))
        val telegramPackages = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram")
        for (pkg in telegramPackages) {
            try {
                context.startActivity(primary.setPackage(pkg))
                return
            } catch (_: ActivityNotFoundException) {
                continue
            }
        }
        showManualTgSetup = true
    }

    fun reconcileIfRunning() {
        val st = UnlockerStateHolder.state.value.status
        if (st == EngineStatus.RUNNING || st == EngineStatus.STARTING) {
            if (repo.config.value.enableYouTube && UnlockerController.needsVpnPermission(context)) {
                onRequestStart()
            } else {
                UnlockerController.reconcile(context)
            }
        }
    }

    fun restartYtIfRunning() {
        val st = UnlockerStateHolder.state.value.status
        if (st == EngineStatus.RUNNING || st == EngineStatus.STARTING) {
            if (repo.config.value.enableYouTube && UnlockerController.needsVpnPermission(context)) {
                onRequestStart()
            } else {
                UnlockerController.restartYouTube(context)
            }
        }
    }

    fun restartTgIfRunning() {
        val st = UnlockerStateHolder.state.value.status
        if (st == EngineStatus.RUNNING || st == EngineStatus.STARTING) {
            UnlockerController.restartTelegram(context)
        }
    }

    fun restartAllIfRunning() {
        val st = UnlockerStateHolder.state.value.status
        if (st == EngineStatus.RUNNING || st == EngineStatus.STARTING) {
            if (repo.config.value.enableYouTube && UnlockerController.needsVpnPermission(context)) {
                onRequestStart()
            } else {
                UnlockerController.restart(context)
            }
        }
    }

    fun refreshCfDomains() {
        if (cfRefreshing) return
        cfRefreshing = true
        scope.launch(Dispatchers.IO) {
            try {
                val count = UnlockerController.refreshCfDomainsNow(context)
                doctorRefreshTick++
                if (count > 0) {
                    showSnack("Список CF-доменов обновлён ($count)")
                } else {
                    showSnack("Не удалось обновить список CF-доменов с GitHub")
                }
            } finally {
                cfRefreshing = false
            }
        }
    }

    fun downloadAndInstall(release: ReleaseInfo) {
        if (!BuildConfig.ENABLE_APK_UPDATES || downloadProgress != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
            context.startActivity(intent)
            showSnack("Разрешите установку из этого источника и нажмите снова")
            return
        }

        downloadProgress = 0f
        scope.launch(Dispatchers.IO) {
            val res = GitHubUpdater.downloadAndVerifyApk(context, release) { p ->
                downloadProgress = p
            }
            try {
                res.onSuccess { installIntent ->
                    withContext(Dispatchers.Main) {
                        try {
                            context.startActivity(installIntent)
                        } catch (_: ActivityNotFoundException) {
                            showSnack("Системный установщик APK недоступен")
                        }
                    }
                }.onFailure { err ->
                    showSnack(err.message ?: "Ошибка загрузки обновления")
                }
            } finally {
                downloadProgress = null
            }
        }
    }

    val pagerContent: @Composable (Modifier) -> Unit = { contentModifier ->
        HorizontalPager(
            state = pagerState,
            modifier = contentModifier.fillMaxSize(),
        ) { page ->
            when (page) {
                0 -> HomeScreen(
                    config = config,
                    runtime = runtime,
                    activeProfile = activeProfile,
                    batteryOptIgnored = batteryOptIgnored,
                    doctorResults = doctorResults,
                    availableRelease = availableRelease,
                    onOpenDoctor = {
                        doctorRefreshTick++
                        scope.launch { pagerState.animateScrollToPage(3) }
                    },
                    onOpenProfiles = { showProfileSheet = true },
                    onOverwriteActiveProfile = {
                        activeProfile?.let { prof ->
                            repo.overwriteProfileWithCurrent(prof.id)
                            showSnack("Профиль «${prof.name}» обновлён")
                        }
                    },
                    onPowerClick = {
                        val active = runtime.status == EngineStatus.RUNNING ||
                            runtime.status == EngineStatus.STARTING
                        if (active) {
                            UnlockerController.stop(context)
                        } else {
                            onRequestStart()
                        }
                    },
                    onToggleYouTube = { enabled ->
                        repo.update { it.copy(enableYouTube = enabled) }
                        reconcileIfRunning()
                    },
                    onToggleTelegram = { enabled ->
                        repo.update { it.copy(enableTelegram = enabled) }
                        reconcileIfRunning()
                    },
                    onConnectTelegram = { openTelegramProxyLink(config) },
                    onRequestBatteryOpt = onRequestBatteryOpt,
                    onDismissWatchdogNotice = { UnlockerStateHolder.clearWatchdogNotice() },
                    onOpenUpdateTab = { scope.launch { pagerState.animateScrollToPage(3) } },
                )

                1 -> YouTubeScreen(
                    context = context,
                    config = config,
                    autoTest = autoTest,
                    onToggleExpertMode = { expert ->
                        repo.update { it.copy(expertMode = expert) }
                    },
                    onStartAutoTest = { include16k ->
                        autoTestJob?.cancel()
                        autoTestJob = scope.launch(Dispatchers.IO) {
                            try {
                                val wasRunning = runtime.status == EngineStatus.RUNNING ||
                                    runtime.status == EngineStatus.STARTING
                                if (wasRunning) {
                                    autoTest = AutoTestProgress(
                                        running = true,
                                        currentIndex = 0,
                                        totalCount = DpiStrategy.entries.size,
                                        statusMessage = "Ожидание восстановления сети после отключения VPN…",
                                    )
                                    AppLogger.infoYt("Остановка VPN перед автоподбором и ожидание готовности сети…")
                                    UnlockerController.stop(context)
                                    val ready = StrategyTester.waitForNetworkReadyAfterVpnStop(context, timeoutMs = 12_000L)
                                    if (!ready) {
                                        AppLogger.warnYt("Сеть не восстановилась за 12с после остановки VPN — автоподбор отменён")
                                        autoTest = AutoTestProgress(
                                            running = false,
                                            errorMessage = "Сеть не восстановилась после отключения VPN. Проверьте интернет и повторите тест.",
                                        )
                                        return@launch
                                    }
                                    AppLogger.infoYt("Сеть готова — старт автоподбора стратегий")
                                }
                                val finalProgress = StrategyTester.runAutoTest(
                                    context = context,
                                    testerScope = this,
                                    includeDpi16k = include16k,
                                    quicMode = config.yt.quicMode,
                                ) { p ->
                                    autoTest = p
                                }
                                repo.update { it.copy(lastYtDiagReport = finalProgress.reportText) }
                            } catch (_: CancellationException) {
                                autoTest = autoTest.copy(running = false, statusMessage = null)
                            }
                        }
                    },
                    onCancelAutoTest = {
                        autoTestJob?.cancel()
                        autoTest = autoTest.copy(running = false)
                    },
                    onSelectStrategy = { strategy ->
                        repo.update { it.copy(yt = it.yt.copy(strategy = strategy)) }
                        restartYtIfRunning()
                    },
                    onSelectQuicMode = { qm ->
                        repo.update { it.copy(yt = it.yt.copy(quicMode = qm)) }
                        restartYtIfRunning()
                    },
                    onToggleIpv6 = { ipv6 ->
                        repo.update { it.copy(yt = it.yt.copy(enableIpv6 = ipv6)) }
                        restartYtIfRunning()
                    },
                    onSelectRoutingMode = { mode ->
                        repo.update { it.copy(yt = it.yt.copy(routingMode = mode)) }
                        restartYtIfRunning()
                    },
                    onUpdateWhitelist = { pkgs ->
                        repo.update { it.copy(yt = it.yt.copy(whitelistedPackages = pkgs)) }
                        restartYtIfRunning()
                    },
                    onSelectDns = { dns ->
                        repo.update { it.copy(yt = it.yt.copy(dnsServer = dns)) }
                        restartYtIfRunning()
                    },
                    onUpdateCustomArgs = { raw ->
                        repo.update { it.copy(yt = it.yt.copy(customArgs = raw)) }
                        restartYtIfRunning()
                    },
                )

                2 -> TelegramScreen(
                    config = config,
                    runtime = runtime,
                    tgDiag = tgDiag,
                    cfRefreshing = cfRefreshing,
                    onToggleExpertMode = { expert ->
                        repo.update { it.copy(expertMode = expert) }
                    },
                    onConnectTelegram = { openTelegramProxyLink(config) },
                    onCopyLink = {
                        copyToClipboard("TG Proxy", config.deepLink, "Ссылка на прокси скопирована", sensitive = true)
                    },
                    onRotateSecret = { showRotateTgSecret = true },
                    onSelectPrivacyMode = { mode ->
                        tgDiagJob?.cancel()
                        tgDiag = TgDiagProgress()
                        repo.update { it.copy(tgPrivacyMode = mode) }
                        restartTgIfRunning()
                    },
                    onStartTgDiag = {
                        tgDiagJob?.cancel()
                        tgDiagJob = scope.launch(Dispatchers.IO) {
                            try {
                                val finalDiag = TgDiagnosticsRunner.runDiagnostics(
                                    context = context,
                                    diagScope = this,
                                    config = repo.config.value,
                                ) { p ->
                                    tgDiag = p
                                }
                                repo.update { it.copy(lastTgDiagReport = finalDiag.reportText) }
                            } catch (_: CancellationException) {
                                tgDiag = tgDiag.copy(running = false)
                            }
                        }
                    },
                    onCancelTgDiag = {
                        tgDiagJob?.cancel()
                        tgDiag = tgDiag.copy(running = false)
                    },
                    onApplyDiagPatch = { patch ->
                        repo.update { cur ->
                            cur.copy(
                                tg = cur.tg.copy(
                                    channelMode = patch.channelMode,
                                    disableSecurePort80 = cur.allowPlainWebSocket && patch.disableSecurePort80,
                                    enableMiniByeDpi = patch.enableMiniByeDpi,
                                    miniDpiPreset = patch.miniDpiPreset ?: cur.tg.miniDpiPreset,
                                )
                            )
                        }
                        showSnack("Применено: ${patch.channelMode.label}")
                        restartTgIfRunning()
                    },
                    onSelectChannelMode = { mode ->
                        repo.update { it.copy(tg = it.tg.copy(channelMode = mode)) }
                        restartTgIfRunning()
                    },
                    onTogglePort80 = { port80 ->
                        repo.update { it.copy(tg = it.tg.copy(disableSecurePort80 = port80)) }
                        restartTgIfRunning()
                    },
                    onToggleMediaViaCf = { mediaCf ->
                        repo.update { it.copy(tg = it.tg.copy(mediaViaCfOrWorker = mediaCf)) }
                        restartTgIfRunning()
                    },
                    onUpdateWorkers = { raw ->
                        repo.update { it.copy(tg = it.tg.copy(workerDomainsRaw = raw)) }
                        restartTgIfRunning()
                    },
                    onUpdateCustomCf = { raw ->
                        repo.update { it.copy(tg = it.tg.copy(customCfProxyDomainsRaw = raw)) }
                        restartTgIfRunning()
                    },
                    onTogglePublicCfPool = { enabled ->
                        repo.update { it.copy(tg = it.tg.copy(enablePublicCfPool = enabled)) }
                        restartTgIfRunning()
                    },
                    onToggleMiniByeDpi = { enabled ->
                        repo.update { it.copy(tg = it.tg.copy(enableMiniByeDpi = enabled)) }
                        restartTgIfRunning()
                    },
                    onSelectMiniDpiPreset = { preset ->
                        repo.update { it.copy(tg = it.tg.copy(miniDpiPreset = preset)) }
                        restartTgIfRunning()
                    },
                    onUpdatePortAndDc = { port, dc ->
                        repo.update {
                            it.copy(
                                tg = it.tg.copy(
                                    listenPort = port,
                                    dcRedirectsRaw = dc.ifBlank { it.tg.dcRedirectsRaw },
                                )
                            )
                        }
                        showSnack("Порт и DC сохранены")
                        restartTgIfRunning()
                    },
                    onRefreshCfFromGitHub = { refreshCfDomains() },
                )

                3 -> ServiceScreen(
                    config = config,
                    doctorResults = doctorResults,
                    logs = logs,
                    updateChecking = updateChecking,
                    updateStatus = updateStatus,
                    downloadProgress = downloadProgress,
                    onRunDoctor = { doctorRefreshTick++ },
                    onDoctorAction = { action ->
                        when (action) {
                            DoctorAction.OPEN_BATTERY_OPT -> onRequestBatteryOpt()
                            DoctorAction.DISABLE_IPV6 -> {
                                repo.update { it.copy(yt = it.yt.copy(enableIpv6 = false)) }
                                restartYtIfRunning()
                                doctorRefreshTick++
                            }
                            DoctorAction.REFRESH_CF_DOMAINS -> refreshCfDomains()
                            DoctorAction.RESTART_ENGINES -> {
                                if (UnlockerController.needsVpnPermission(context)) {
                                    onRequestStart()
                                } else {
                                    UnlockerController.resetPoolsAndRestart(context)
                                }
                            }
                            DoctorAction.NONE -> Unit
                        }
                    },
                    onResetPoolsAndRestart = {
                        if (UnlockerController.needsVpnPermission(context)) {
                            onRequestStart()
                        } else {
                            UnlockerController.resetPoolsAndRestart(context)
                            showSnack("Пулы сброшены, сервис перезапущен")
                        }
                    },
                    onCopyLogs = {
                        val header = buildReportHeader(config, activeProfile?.name, batteryOptIgnored)
                        copyToClipboard("Unlocker Logs", AppLogger.formatExportText(header), "Логи скопированы")
                    },
                    onExportLogsTxt = {
                        val header = buildReportHeader(config, activeProfile?.name, batteryOptIgnored)
                        onExportLogsTxt(AppLogger.formatExportText(header))
                    },
                    onClearLogs = { AppLogger.clear() },
                    onToggleAutoCheckUpdates = { enabled ->
                        repo.update { it.copy(autoCheckUpdates = enabled) }
                    },
                    onCheckUpdates = { checkUpdates(silent = false) },
                    onDownloadAndInstall = { rel -> downloadAndInstall(rel) },
                    onSelectTheme = { theme -> repo.update { it.copy(themeMode = theme) } },
                    onToggleDynamicColor = { enabled -> repo.update { it.copy(useDynamicColor = enabled) } },
                    onToggleAutoSwitchNet = { auto ->
                        repo.update { it.copy(autoSwitchProfilesByNetwork = auto) }
                        if (auto) {
                            UnlockerController.handleNetworkTypeObserved(
                                context = context,
                                newNetType = runtime.activeNetworkType,
                                restartIfRunning = true,
                                forceEvaluate = true,
                            )
                        } else {
                            UnlockerStateHolder.clearPendingProfileChoice()
                        }
                    },
                    onToggleSoftWatchdog = { wd -> repo.update { it.copy(enableSoftWatchdog = wd) } },
                    onRestartOnboarding = { repo.update { it.copy(onboardingCompleted = false) } },
                )
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        if (useRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    modifier = Modifier.fillMaxHeight(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Spacer(modifier = Modifier.weight(0.25f))
                    tabs.forEachIndexed { idx, tab ->
                        NavigationRailItem(
                            selected = pagerState.currentPage == idx,
                            onClick = { scope.launch { pagerState.animateScrollToPage(idx) } },
                            icon = {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(24.dp),
                                )
                            },
                            label = { Text(tab.label, maxLines = 1) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }

                Scaffold(
                    modifier = Modifier.weight(1f),
                    contentWindowInsets = WindowInsets(0),
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                ) { innerPadding ->
                    pagerContent(Modifier.padding(bottom = innerPadding.calculateBottomPadding()))
                }
            }
        } else {
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        tabs.forEachIndexed { idx, tab ->
                            NavigationBarItem(
                                selected = pagerState.currentPage == idx,
                                onClick = { scope.launch { pagerState.animateScrollToPage(idx) } },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(24.dp),
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                pagerContent(Modifier.padding(bottom = innerPadding.calculateBottomPadding()))
            }
        }
    }

    if (showProfileSheet) {
        ProfileSheet(
            profiles = profiles,
            activeProfileId = config.activeProfileId,
            config = config,
            onDismiss = { showProfileSheet = false },
            onSelectProfile = { profile ->
                repo.applyProfile(profile.id)
                showProfileSheet = false
                showSnack("Применён профиль «${profile.name}»")
                restartAllIfRunning()
            },
            onCreateProfile = { name, icon, bind ->
                val created = repo.createProfileFromCurrent(name, icon, bind)
                showSnack("Создан профиль «${created.name}»")
            },
            onEditMeta = { id, name, icon, bind ->
                repo.updateProfileMeta(id, name, icon, bind)
                showSnack("Профиль обновлён")
            },
            onOverwrite = { profile ->
                repo.overwriteProfileWithCurrent(profile.id)
                showSnack("Профиль «${profile.name}» перезаписан текущими настройками")
            },
            onDuplicate = { profile ->
                val copy = repo.duplicateProfile(profile.id)
                if (copy != null) {
                    showSnack("Создана копия «${copy.name}»")
                }
            },
            onDelete = { profile ->
                val wasActive = (config.activeProfileId == profile.id)
                repo.deleteProfile(profile.id)
                scope.launch {
                    val res = snackbarHostState.showSnackbar(
                        message = "Профиль «${profile.name}» удалён",
                        actionLabel = "Отменить",
                        duration = SnackbarDuration.Long,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        repo.restoreProfile(profile, wasActive)
                    }
                }
            },
            onExportJson = {
                onExportProfilesJson(repo.exportProfilesJson())
            },
            onImportJson = {
                onImportProfilesJson()
            },
        )
    }

    runtime.pendingProfileChoice?.let { choice ->
        AlertDialog(
            onDismissRequest = { UnlockerStateHolder.clearPendingProfileChoice() },
            title = { Text("Сеть: ${choice.networkType.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Найдено несколько профилей для этой сети. Выберите нужный:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    choice.candidates.forEach { p ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable {
                                    repo.applyProfile(p.id)
                                    UnlockerStateHolder.clearPendingProfileChoice()
                                    showSnack("Выбран профиль «${p.name}»")
                                    restartAllIfRunning()
                                },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = UnlockerIcons.forProfileIcon(p.icon),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = p.name,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    val summary = buildString {
                                        if (p.enableYouTube) append("YT: ${p.yt.strategy.shortName}")
                                        if (p.enableYouTube && p.enableTelegram) append(" • ")
                                        if (p.enableTelegram) append("TG: ${p.tg.channelMode.label}")
                                    }
                                    if (summary.isNotEmpty()) {
                                        Text(
                                            text = summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { UnlockerStateHolder.clearPendingProfileChoice() }) {
                    Text("Оставить текущий")
                }
            },
        )
    }

    if (showManualTgSetup) {
        AlertDialog(
            onDismissRequest = { showManualTgSetup = false },
            title = { Text("Настройка прокси вручную") },
            text = {
                Text(
                    "Официальный клиент Telegram не найден. Для сторонних клиентов и форков добавьте MTProto-прокси вручную: сервер 127.0.0.1, порт ${config.tg.listenPort}, и вставьте скопированный секрет."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    copyToClipboard("TG Proxy", "dd${config.tgSecretHex}", "Секрет скопирован", sensitive = true)
                    showManualTgSetup = false
                }) { Text("Копировать секрет") }
            },
            dismissButton = {
                TextButton(onClick = { showManualTgSetup = false }) { Text("Закрыть") }
            },
        )
    }

    if (showRotateTgSecret) {
        AlertDialog(
            onDismissRequest = { showRotateTgSecret = false },
            title = { Text("Сменить секрет прокси?") },
            text = { Text("После смены секрета подключите прокси заново в Telegram.") },
            confirmButton = {
                TextButton(onClick = {
                    repo.update { it.copy(tgSecretHex = MtProtoCrypto.generateRandomSecretHex()) }
                    showRotateTgSecret = false
                    restartTgIfRunning()
                    showSnack("Секрет прокси обновлён")
                }) { Text("Сменить секрет") }
            },
            dismissButton = {
                TextButton(onClick = { showRotateTgSecret = false }) { Text("Отмена") }
            },
        )
    }

    if (config.showTgPrivacyMigration) {
        val dismiss: () -> Unit = {
            repo.update { it.copy(showTgPrivacyMigration = false) }
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Режим конфиденциальности Telegram") },
            text = {
                Text(
                    "Для прежних настроек включена максимальная совместимость. Она допускает публичные прокси и WebSocket без TLS. Вы можете изменить режим на вкладке Telegram."
                )
            },
            confirmButton = {
                TextButton(onClick = dismiss) { Text("Понятно") }
            },
        )
    }
}

private fun buildReportHeader(
    config: UnlockerConfig,
    profileName: String?,
    batteryOptIgnored: Boolean,
): String {
    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
    return buildString {
        appendLine("=== Unlocker Diagnostic Report ===")
        appendLine("Time: $ts | Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine("Profile: ${profileName ?: "<custom>"} | batteryOptIgnored=$batteryOptIgnored | expert=${config.expertMode}")
        appendLine("Services: YT=${config.enableYouTube} | TG=${config.enableTelegram} | autoSwitch=${config.autoSwitchProfilesByNetwork} | watchdog=${config.enableSoftWatchdog}")
        appendLine("YT Config: strategy=${config.yt.strategy.id}, quic=${config.yt.quicMode.id}, ipv6=${config.yt.enableIpv6}, routing=${config.yt.routingMode.id}, dns=${config.yt.dnsServer}")
        appendLine("TG Config: port=${config.tg.listenPort}, mode=${config.tg.channelMode.id}, privacy=${config.tgPrivacyMode.id}, port80=${config.allowPlainWebSocket}, mediaCf=${config.tg.mediaViaCfOrWorker}, miniDPI=${config.tg.enableMiniByeDpi}(${config.tg.miniDpiPreset.id})")
        if (config.lastYtDiagReport.isNotBlank()) {
            appendLine()
            appendLine(config.lastYtDiagReport.trimEnd())
        }
        if (config.lastTgDiagReport.isNotBlank()) {
            appendLine()
            val report = config.lastTgDiagReport.trimEnd().lineSequence()
                .filterNot { it.startsWith("Worker: ") }
                .joinToString("\n")
            appendLine(AppLogger.redactTelegramEndpoints(report))
        }
    }
}
