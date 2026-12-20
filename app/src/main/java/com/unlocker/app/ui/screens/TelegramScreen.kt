package com.unlocker.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.TgChannelMode
import com.unlocker.app.data.TgPrivacyMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.diag.RecommendedConfigPatch
import com.unlocker.app.diag.TgDiagProgress
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.service.UnlockerRuntimeState
import com.unlocker.app.tgws.CfDomainPool
import com.unlocker.app.ui.components.AdaptiveContentColumn
import com.unlocker.app.ui.components.ExpertModeToggle
import com.unlocker.app.ui.components.RadioListRow
import com.unlocker.app.ui.components.SectionCard
import com.unlocker.app.ui.components.SwitchSettingRow
import com.unlocker.app.ui.components.UnlockerTopBar
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalStatusColors
import com.unlocker.app.ui.theme.MonoNumericStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramScreen(
    config: UnlockerConfig,
    runtime: UnlockerRuntimeState,
    tgDiag: TgDiagProgress,
    cfRefreshing: Boolean,
    onToggleExpertMode: (Boolean) -> Unit,
    onConnectTelegram: () -> Unit,
    onCopyLink: () -> Unit,
    onRotateSecret: () -> Unit,
    onSelectPrivacyMode: (TgPrivacyMode) -> Unit,
    onStartTgDiag: () -> Unit,
    onCancelTgDiag: () -> Unit,
    onApplyDiagPatch: (RecommendedConfigPatch) -> Unit,
    onSelectChannelMode: (TgChannelMode) -> Unit,
    onTogglePort80: (Boolean) -> Unit,
    onToggleMediaViaCf: (Boolean) -> Unit,
    onUpdateWorkers: (String) -> Unit,
    onUpdateCustomCf: (String) -> Unit,
    onTogglePublicCfPool: (Boolean) -> Unit,
    onToggleMiniByeDpi: (Boolean) -> Unit,
    onSelectMiniDpiPreset: (MiniDpiPreset) -> Unit,
    onUpdatePortAndDc: (port: Int, dcRedirects: String) -> Unit,
    onRefreshCfFromGitHub: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val focusManager = LocalFocusManager.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val tg = config.tg

    var workerInput by remember(tg.workerDomainsRaw) { mutableStateOf(tg.workerDomainsRaw) }
    var customCfInput by remember(tg.customCfProxyDomainsRaw) { mutableStateOf(tg.customCfProxyDomainsRaw) }
    var portInput by remember(tg.listenPort) { mutableStateOf(tg.listenPort.toString()) }
    var dcInput by remember(tg.dcRedirectsRaw) { mutableStateOf(tg.dcRedirectsRaw) }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            UnlockerTopBar(
                titleContent = {
                    Text(
                        text = "Telegram",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    ExpertModeToggle(
                        expertMode = config.expertMode,
                        onToggle = onToggleExpertMode,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        AdaptiveContentColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            // 1. Connect in Telegram + Restart Hint
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onConnectTelegram,
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Подключить в Telegram")
                        }
                        FilledTonalIconButton(onClick = onCopyLink) {
                            Icon(
                                imageVector = UnlockerIcons.Copy,
                                contentDescription = "Копировать ссылку на прокси",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        text = "Совет: если после смены режима зависли фото или видео — полностью закройте (смахните) Telegram и откройте снова.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 2. Live Channels Status
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Статус каналов", style = MaterialTheme.typography.titleMedium)
                    TgStatLine("Основной канал", runtime.tgStats.lastActiveChannel)
                    if (runtime.tgStats.lastMediaChannel.isNotBlank()) {
                        TgStatLine("Медиа-канал", runtime.tgStats.lastMediaChannel)
                    }
                    TgStatLine(
                        "Сессии / Трафик",
                        "${runtime.tgStats.activeSessions} акт. • ↑${formatBytes(runtime.tgStats.bytesUp)} ↓${formatBytes(runtime.tgStats.bytesDown)}",
                        mono = true,
                    )
                }
            }

            // 3. Privacy Mode Card
            SectionCard {
                Column {
                    Text(
                        text = "Конфиденциальность",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    TgPrivacyMode.entries.forEachIndexed { idx, mode ->
                        RadioListRow(
                            title = mode.label,
                            subtitle = mode.description,
                            selected = config.tgPrivacyMode == mode,
                            onClick = { onSelectPrivacyMode(mode) },
                        )
                        if (idx < TgPrivacyMode.entries.lastIndex || tg.privacyMode != null) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        }
                    }
                    tg.privacyMode?.let { limit ->
                        Text(
                            text = "Ограничение активного профиля: ${limit.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // 4. Diagnostics Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Диагностика каналов", style = MaterialTheme.typography.titleMedium)
                    if (tgDiag.running) {
                        val p = if (tgDiag.totalSteps > 0) tgDiag.currentStep.toFloat() / tgDiag.totalSteps else 0f
                        LinearProgressIndicator(
                            progress = { p.coerceIn(0.03f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp),
                            strokeCap = StrokeCap.Round,
                        )
                        Text(
                            text = "${tgDiag.currentStep}/${tgDiag.totalSteps}: ${tgDiag.currentLabel}",
                            style = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onCancelTgDiag,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text("Остановить диагностику")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onStartTgDiag,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Проверить каналы на текущей сети")
                        }
                    }

                    if (!tgDiag.running && tgDiag.results.isNotEmpty() && tgDiag.results.none { it.ok } &&
                        config.tgPrivacyMode != TgPrivacyMode.MAXIMUM_COMPATIBILITY && tg.privacyMode == null
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "На этой сети может понадобиться WebSocket без TLS (порт 80).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = { onSelectPrivacyMode(TgPrivacyMode.MAXIMUM_COMPATIBILITY) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text("Включить максимальную совместимость")
                                }
                            }
                        }
                    }

                    tgDiag.recommendation?.let { rec ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = rec.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Button(
                                    onClick = { onApplyDiagPatch(rec) },
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text("Применить рекомендацию")
                                }
                            }
                        }
                    }

                    if (tgDiag.results.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tgDiag.results.forEach { r ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (r.ok) UnlockerIcons.Check else UnlockerIcons.Warning,
                                            contentDescription = null,
                                            tint = if (r.ok) MaterialTheme.colorScheme.primary else statusColors.error,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = r.title,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Text(
                                        text = if (r.ok) "OK (${r.latencyMs}ms)" else "FAIL",
                                        style = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                                        color = if (r.ok) MaterialTheme.colorScheme.primary else statusColors.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!config.expertMode) {
                Text(
                    text = "Для ручного выбора канала, порта 80, Worker, списка CF-доменов и mini-ByeDPI включите режим «Эксперт» вверху экрана.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                // 4. Expert: Channel Mode & Switches
                SectionCard {
                    Column {
                        Text(
                            text = "Приоритет канала",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        TgChannelMode.entries.forEach { mode ->
                            RadioListRow(
                                title = mode.label,
                                subtitle = mode.description,
                                selected = tg.channelMode == mode,
                                onClick = { onSelectChannelMode(mode) },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        }

                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (config.allowPlainWebSocket) {
                                SwitchSettingRow(
                                    title = "Только порт 80 для CF / Worker",
                                    subtitle = "Принудительно использовать WS без TLS на 80 порту",
                                    checked = tg.disableSecurePort80,
                                    onCheckedChange = onTogglePort80,
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            }
                            SwitchSettingRow(
                                title = "Медиа через CF / Worker",
                                subtitle = "Ускоряет фото и видео через CF / Worker (если разрешено режимом конфиденциальности)",
                                checked = tg.mediaViaCfOrWorker,
                                onCheckedChange = onToggleMediaViaCf,
                            )
                        }
                    }
                }

                // 5. Expert: Custom Worker Card
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Свой Cloudflare Worker (опционально)", style = MaterialTheme.typography.titleMedium)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = workerInput,
                                onValueChange = { workerInput = it },
                                label = { Text("Домен Cloudflare Worker") },
                                placeholder = { Text("example.workers.dev") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Оставьте пустым, если используете Direct WS или публичный CF Proxy",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            )
                            val workerDirty = workerInput.trim() != tg.workerDomainsRaw.trim()
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onUpdateWorkers(workerInput.trim())
                                    },
                                    enabled = workerDirty,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text("Сохранить")
                                }
                                if (tg.workerDomainsRaw.isNotBlank() || workerInput.isNotBlank()) {
                                    TextButton(onClick = {
                                        focusManager.clearFocus()
                                        workerInput = ""
                                        onUpdateWorkers("")
                                    }) {
                                        Text("Очистить")
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Expert: CF Proxy Pool & Mini-ByeDPI & Ports
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Пул CF Proxy и мини-ByeDPI", style = MaterialTheme.typography.titleMedium)

                        val domainCount = config.cachedCfDomains.size.takeIf { it > 0 } ?: CfDomainPool.ALL_DOMAINS.size
                        SwitchSettingRow(
                            title = "Публичный пул CF ($domainCount доменов)",
                            checked = tg.enablePublicCfPool,
                            onCheckedChange = onTogglePublicCfPool,
                        )

                        OutlinedButton(
                            onClick = onRefreshCfFromGitHub,
                            enabled = !cfRefreshing && config.allowPublicCfPool,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            if (cfRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Обновление списка…")
                            } else {
                                Icon(UnlockerIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Обновить список CF-доменов с GitHub")
                            }
                        }

                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = customCfInput,
                                onValueChange = { customCfInput = it },
                                label = { Text("Свои CF Proxy домены") },
                                placeholder = { Text("domain1.com, domain2.com") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Укажите несколько доменов через запятую",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            )
                            val customCfDirty = customCfInput.trim() != tg.customCfProxyDomainsRaw.trim()
                            FilledTonalButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onUpdateCustomCf(customCfInput.trim())
                                },
                                enabled = customCfDirty,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text("Сохранить CF-домены")
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        SwitchSettingRow(
                            title = "Встроенный мини-ByeDPI",
                            subtitle = "Отдельный ByeDPI без VPN (при включённом YouTube уже используется общий ByeDPI)",
                            checked = tg.enableMiniByeDpi,
                            onCheckedChange = onToggleMiniByeDpi,
                        )

                        if (tg.enableMiniByeDpi) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column {
                                    MiniDpiPreset.entries.forEachIndexed { idx, preset ->
                                        RadioListRow(
                                            title = preset.title,
                                            selected = tg.miniDpiPreset == preset,
                                            onClick = { onSelectMiniDpiPreset(preset) },
                                        )
                                        if (idx < MiniDpiPreset.entries.lastIndex) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        val parsedPort = portInput.trim().toIntOrNull()
                        val isPortValid = parsedPort != null && parsedPort in 1024..65535
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = portInput,
                                onValueChange = { portInput = it },
                                label = { Text("Локальный порт прокси") },
                                placeholder = { Text("1443") },
                                isError = !isPortValid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = if (!isPortValid) {
                                    "Укажите порт от 1024 до 65535"
                                } else {
                                    "Диапазон 1024–65535"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!isPortValid) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                            )

                            OutlinedTextField(
                                value = dcInput,
                                onValueChange = { dcInput = it },
                                label = { Text("DC Redirects") },
                                placeholder = { Text("2:149.154.167.220") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Переопределение IP дата-центров при необходимости",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            )

                            val portOrDcDirty = isPortValid &&
                                (parsedPort != tg.listenPort || dcInput.trim() != tg.dcRedirectsRaw.trim())
                            FilledTonalButton(
                                onClick = {
                                    if (parsedPort != null && isPortValid) {
                                        focusManager.clearFocus()
                                        onUpdatePortAndDc(parsedPort, dcInput.trim())
                                    }
                                },
                                enabled = portOrDcDirty,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Text("Применить порт и DC")
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = onRotateSecret,
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Text("Сменить секрет прокси")
                            }
                            Text(
                                text = "Пересоздаёт локальный ключ подключения для ссылки tg://proxy (после смены нужно заново нажать «Подключить в Telegram»)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TgStatLine(label: String, value: String, mono: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (mono) {
                MonoNumericStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize)
            } else {
                MaterialTheme.typography.bodySmall
            },
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "${bytes}B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
}
