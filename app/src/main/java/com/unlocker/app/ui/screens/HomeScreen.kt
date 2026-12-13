package com.unlocker.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.diag.DoctorCheckResult
import com.unlocker.app.diag.DoctorSeverity
import com.unlocker.app.service.ActiveNetworkType
import com.unlocker.app.service.EngineStatus
import com.unlocker.app.service.UnlockerRuntimeState
import com.unlocker.app.ui.components.BrandTitle
import com.unlocker.app.ui.components.SectionCard
import com.unlocker.app.ui.components.StatusPill
import com.unlocker.app.ui.components.UnlockerSwitch
import com.unlocker.app.ui.components.UnlockerTopBar
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalReducedMotion
import com.unlocker.app.ui.theme.LocalStatusColors
import com.unlocker.app.ui.theme.MonoNumericStyle
import com.unlocker.app.update.ReleaseInfo
import com.unlocker.app.util.UptimeFormatter
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    config: UnlockerConfig,
    runtime: UnlockerRuntimeState,
    activeProfile: UnlockerProfile?,
    batteryOptIgnored: Boolean,
    doctorResults: List<DoctorCheckResult>,
    availableRelease: ReleaseInfo?,
    onOpenDoctor: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOverwriteActiveProfile: () -> Unit,
    onPowerClick: () -> Unit,
    onToggleYouTube: (Boolean) -> Unit,
    onToggleTelegram: (Boolean) -> Unit,
    onConnectTelegram: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onDismissWatchdogNotice: () -> Unit,
    onOpenUpdateTab: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(runtime.status, runtime.startedAtMs) {
        while (runtime.status == EngineStatus.RUNNING && runtime.startedAtMs != null) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val errorCount = doctorResults.count { it.severity == DoctorSeverity.ERROR }
    val warnCount = doctorResults.count { it.severity == DoctorSeverity.WARN }
    val issueCount = errorCount + warnCount

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            UnlockerTopBar(
                titleContent = { BrandTitle() },
                actions = {
                    StatusPill(
                        text = runtime.activeNetworkType.label,
                        icon = if (runtime.activeNetworkType == ActiveNetworkType.MOBILE) {
                            UnlockerIcons.Cellular
                        } else {
                            UnlockerIcons.Wifi
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(onClick = onOpenDoctor) {
                        val doctorDesc = if (issueCount > 0) {
                            "Доктор: проблем $issueCount"
                        } else {
                            "Доктор"
                        }
                        if (issueCount > 0) {
                            BadgedBox(
                                badge = {
                                    Badge(
                                        containerColor = if (errorCount > 0) statusColors.error else statusColors.warn,
                                        contentColor = if (errorCount > 0) statusColors.onError else statusColors.onWarn,
                                    ) {
                                        Text("$issueCount")
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = UnlockerIcons.Doctor,
                                    contentDescription = doctorDesc,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = UnlockerIcons.Doctor,
                                contentDescription = doctorDesc,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isWide = maxWidth >= 600.dp

            if (isWide) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 960.dp)
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(0.42f)
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            HeroPowerSection(
                                config = config,
                                runtime = runtime,
                                nowMs = nowMs,
                                onPowerClick = onPowerClick,
                                onOpenDoctor = onOpenDoctor,
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(0.58f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ActiveProfileCard(
                                config = config,
                                activeProfile = activeProfile,
                                onOpenProfiles = onOpenProfiles,
                                onOverwriteActiveProfile = onOverwriteActiveProfile,
                            )
                            ContextBanners(
                                batteryOptIgnored = batteryOptIgnored,
                                watchdogNotice = runtime.watchdogNotice,
                                availableRelease = availableRelease,
                                onRequestBatteryOpt = onRequestBatteryOpt,
                                onDismissWatchdogNotice = onDismissWatchdogNotice,
                                onOpenUpdateTab = onOpenUpdateTab,
                            )
                            ServiceToggleCards(
                                config = config,
                                runtime = runtime,
                                onToggleYouTube = onToggleYouTube,
                                onToggleTelegram = onToggleTelegram,
                                onConnectTelegram = onConnectTelegram,
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ActiveProfileCard(
                        config = config,
                        activeProfile = activeProfile,
                        onOpenProfiles = onOpenProfiles,
                        onOverwriteActiveProfile = onOverwriteActiveProfile,
                    )
                    ContextBanners(
                        batteryOptIgnored = batteryOptIgnored,
                        watchdogNotice = runtime.watchdogNotice,
                        availableRelease = availableRelease,
                        onRequestBatteryOpt = onRequestBatteryOpt,
                        onDismissWatchdogNotice = onDismissWatchdogNotice,
                        onOpenUpdateTab = onOpenUpdateTab,
                    )
                    HeroPowerSection(
                        config = config,
                        runtime = runtime,
                        nowMs = nowMs,
                        onPowerClick = onPowerClick,
                        onOpenDoctor = onOpenDoctor,
                    )
                    ServiceToggleCards(
                        config = config,
                        runtime = runtime,
                        onToggleYouTube = onToggleYouTube,
                        onToggleTelegram = onToggleTelegram,
                        onConnectTelegram = onConnectTelegram,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveProfileCard(
    config: UnlockerConfig,
    activeProfile: UnlockerProfile?,
    onOpenProfiles: () -> Unit,
    onOverwriteActiveProfile: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val isDirty = activeProfile != null && !activeProfile.matchesConfig(config)

    SectionCard(
        modifier = Modifier.clickable(onClick = onOpenProfiles),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = activeProfile?.let { UnlockerIcons.forProfileIcon(it.icon) } ?: UnlockerIcons.Service,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .padding(9.dp)
                            .size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Активный профиль",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = activeProfile?.name ?: "Пользовательский (не сохранён)",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (isDirty) {
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusPill(
                                text = "Изменён",
                                containerColor = statusColors.warnContainer,
                                contentColor = statusColors.onWarnContainer,
                                verticalPadding = 2.dp,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = UnlockerIcons.ChevronDown,
                            contentDescription = "Сменить профиль",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (isDirty) {
                FilledTonalButton(
                    onClick = onOverwriteActiveProfile,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Сохранить изменения в профиль")
                }
            }
        }
    }
}

@Composable
private fun ContextBanners(
    batteryOptIgnored: Boolean,
    watchdogNotice: String?,
    availableRelease: ReleaseInfo?,
    onRequestBatteryOpt: () -> Unit,
    onDismissWatchdogNotice: () -> Unit,
    onOpenUpdateTab: () -> Unit,
) {
    val statusColors = LocalStatusColors.current

    if (!batteryOptIgnored) {
        SectionCard(
            containerColor = statusColors.errorContainer,
            border = BorderStroke(1.dp, statusColors.error.copy(alpha = 0.45f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = UnlockerIcons.Warning,
                    contentDescription = null,
                    tint = statusColors.onErrorContainer,
                    modifier = Modifier.size(22.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Отключите экономию батареи",
                        style = MaterialTheme.typography.titleSmall,
                        color = statusColors.onErrorContainer,
                    )
                    Text(
                        text = "Иначе система усыпляет Telegram-прокси и VPN в фоне",
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColors.onErrorContainer,
                    )
                }
                Button(
                    onClick = onRequestBatteryOpt,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = statusColors.error,
                        contentColor = statusColors.onError,
                    ),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("Отключить")
                }
            }
        }
    }

    watchdogNotice?.let { notice ->
        SectionCard(containerColor = statusColors.warnContainer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = UnlockerIcons.Warning,
                    contentDescription = null,
                    tint = statusColors.onWarnContainer,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColors.onWarnContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismissWatchdogNotice) {
                    Text("Ок", color = statusColors.onWarnContainer)
                }
            }
        }
    }

    if (availableRelease != null) {
        SectionCard(
            modifier = Modifier.clickable(onClick = onOpenUpdateTab),
            containerColor = statusColors.infoContainer,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Доступно обновление ${availableRelease.tagName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = statusColors.onInfoContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenUpdateTab) {
                    Text("Открыть", color = statusColors.onInfoContainer)
                }
            }
        }
    }
}

@Composable
private fun HeroPowerSection(
    config: UnlockerConfig,
    runtime: UnlockerRuntimeState,
    nowMs: Long,
    onPowerClick: () -> Unit,
    onOpenDoctor: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val canStart = config.enableYouTube || config.enableTelegram
    val isBusy = runtime.status == EngineStatus.STARTING || runtime.status == EngineStatus.STOPPING
    val buttonEnabled = !isBusy && (runtime.status != EngineStatus.STOPPED || canStart)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowerButtonWidget(
            status = runtime.status,
            enabled = buttonEnabled,
            onClick = onPowerClick,
        )

        val (pillText, pillIcon, pillBg, pillFg) = when (runtime.status) {
            EngineStatus.RUNNING -> {
                val elapsed = (nowMs - (runtime.startedAtMs ?: nowMs)).coerceAtLeast(0L)
                val enginesLabel = buildString {
                    if (config.enableYouTube) append("YT")
                    if (config.enableYouTube && config.enableTelegram) append(" + ")
                    if (config.enableTelegram) append("TG")
                }
                val suffix = if (enginesLabel.isNotEmpty()) " • $enginesLabel" else ""
                Quad(
                    "Работает • ${UptimeFormatter.formatUptime(elapsed)}$suffix",
                    UnlockerIcons.Check,
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            EngineStatus.STARTING -> Quad(
                "Подключение…",
                UnlockerIcons.Refresh,
                statusColors.warnContainer,
                statusColors.onWarnContainer,
            )
            EngineStatus.STOPPING -> Quad(
                "Остановка…",
                UnlockerIcons.Refresh,
                statusColors.warnContainer,
                statusColors.onWarnContainer,
            )
            EngineStatus.ERROR -> Quad(
                runtime.errorMessage ?: "Ошибка запуска",
                UnlockerIcons.Warning,
                statusColors.errorContainer,
                statusColors.onErrorContainer,
            )
            EngineStatus.STOPPED -> Quad(
                if (canStart) "Отключено • Нажмите для запуска" else "Включите YouTube или Telegram ниже",
                UnlockerIcons.Power,
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        StatusPill(
            text = pillText,
            icon = pillIcon,
            containerColor = pillBg,
            contentColor = pillFg,
        )

        if (runtime.status == EngineStatus.ERROR) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onOpenDoctor,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Открыть Доктор")
                }
                TextButton(onClick = onPowerClick) {
                    Text("Повторить")
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun ServiceToggleCards(
    config: UnlockerConfig,
    runtime: UnlockerRuntimeState,
    onToggleYouTube: (Boolean) -> Unit,
    onToggleTelegram: (Boolean) -> Unit,
    onConnectTelegram: () -> Unit,
) {
    ServiceToggleCard(
        title = "YouTube",
        icon = UnlockerIcons.Play,
        enabled = config.enableYouTube,
        onToggle = onToggleYouTube,
        statusSummary = if (config.enableYouTube) {
            "${config.yt.strategy.shortName} • ${config.yt.quicMode.label} • IPv6 ${if (config.yt.enableIpv6) "ВКЛ" else "ВЫКЛ"}"
        } else {
            "Выключен (Telegram-прокси работает без VPN)"
        },
        active = runtime.ytActive && runtime.status == EngineStatus.RUNNING,
    )

    ServiceToggleCard(
        title = "Telegram",
        icon = UnlockerIcons.Send,
        enabled = config.enableTelegram,
        onToggle = onToggleTelegram,
        statusSummary = if (config.enableTelegram) {
            if (runtime.tgActive && runtime.status == EngineStatus.RUNNING) {
                buildString {
                    append("Основной: ${runtime.tgStats.lastActiveChannel}")
                    if (runtime.tgStats.lastMediaChannel.isNotBlank()) {
                        append("\nМедиа: ${runtime.tgStats.lastMediaChannel}")
                    }
                    append("\nАктивных сессий: ${runtime.tgStats.activeSessions}")
                }
            } else {
                "Порт 127.0.0.1:${config.tg.listenPort} • Режим: ${config.tg.channelMode.label}"
            }
        } else {
            "Прокси отключён"
        },
        active = runtime.tgActive && runtime.status == EngineStatus.RUNNING,
        actionContent = if (config.enableTelegram) {
            {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onConnectTelegram,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(UnlockerIcons.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Подключить в Telegram")
                }
            }
        } else null,
    )
}

@Composable
private fun PowerButtonWidget(
    status: EngineStatus,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val reducedMotion = LocalReducedMotion.current
    val isPulsing = status == EngineStatus.RUNNING && !reducedMotion
    val isBusy = status == EngineStatus.STARTING || status == EngineStatus.STOPPING

    val pulseScale = if (isPulsing) {
        val transition = rememberInfiniteTransition(label = "power_pulse")
        val anim by transition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.09f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse_scale",
        )
        anim
    } else {
        1f
    }

    val containerColor by animateColorAsState(
        targetValue = when {
            status == EngineStatus.RUNNING -> MaterialTheme.colorScheme.primary
            isBusy -> statusColors.warnContainer
            status == EngineStatus.ERROR -> statusColors.error
            !enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = if (reducedMotion) tween(0) else tween(220),
        label = "power_color",
    )

    val contentColor = when {
        status == EngineStatus.RUNNING -> MaterialTheme.colorScheme.onPrimary
        isBusy -> statusColors.onWarnContainer
        status == EngineStatus.ERROR -> statusColors.onError
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        else -> MaterialTheme.colorScheme.onSurface
    }

    val actionDesc = when (status) {
        EngineStatus.RUNNING -> "Остановить Unlocker"
        EngineStatus.STARTING -> "Подключение Unlocker"
        EngineStatus.STOPPING -> "Остановка Unlocker"
        EngineStatus.ERROR -> "Повторить запуск Unlocker"
        EngineStatus.STOPPED -> if (enabled) "Запустить Unlocker" else "Запуск недоступен"
    }

    val stateDesc = when (status) {
        EngineStatus.RUNNING -> "Работает"
        EngineStatus.STARTING -> "Подключение"
        EngineStatus.STOPPING -> "Остановка"
        EngineStatus.ERROR -> "Ошибка"
        EngineStatus.STOPPED -> "Отключено"
    }

    val haloColor = when (status) {
        EngineStatus.RUNNING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
        EngineStatus.STARTING, EngineStatus.STOPPING -> statusColors.warn.copy(alpha = 0.14f)
        EngineStatus.ERROR -> statusColors.error.copy(alpha = 0.14f)
        EngineStatus.STOPPED -> MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 0.08f else 0.03f)
    }

    Box(
        modifier = Modifier.size(156.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(144.dp)
                .scale(pulseScale),
        ) {
            drawCircle(color = haloColor)
        }

        if (isBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(136.dp),
                color = statusColors.warn,
                trackColor = statusColors.warnContainer,
                strokeWidth = 3.5.dp,
                strokeCap = StrokeCap.Round,
            )
        }

        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(120.dp)
                .semantics {
                    role = Role.Button
                    contentDescription = actionDesc
                    stateDescription = stateDesc
                },
            shape = CircleShape,
            color = containerColor,
            border = if (status == EngineStatus.STOPPED) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            } else null,
            shadowElevation = if (status == EngineStatus.RUNNING) 6.dp else 2.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = UnlockerIcons.Power,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(46.dp),
                )
            }
        }
    }
}

@Composable
private fun ServiceToggleCard(
    title: String,
    icon: ImageVector,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    statusSummary: String,
    active: Boolean,
    actionContent: (@Composable () -> Unit)? = null,
) {
    SectionCard {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(
                        value = enabled,
                        role = Role.Switch,
                        onValueChange = onToggle,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (active) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (active) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .padding(9.dp)
                            .size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        StatusPill(
                            text = when {
                                active -> "Активен"
                                enabled -> "Вкл"
                                else -> "Выкл"
                            },
                            icon = if (active) UnlockerIcons.Check else null,
                            containerColor = if (active) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (active) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Text(
                        text = statusSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                UnlockerSwitch(
                    checked = enabled,
                    onCheckedChange = null,
                )
            }
            actionContent?.invoke()
        }
    }
}
