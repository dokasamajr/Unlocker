package com.unlocker.app.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.AppEntry
import com.unlocker.app.data.InstalledAppsScanner
import com.unlocker.app.data.QuicMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.data.VpnRoutingMode
import com.unlocker.app.diag.AutoTestProgress
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.ui.components.AdaptiveContentColumn
import com.unlocker.app.ui.components.ExpertModeToggle
import com.unlocker.app.ui.components.RadioListRow
import com.unlocker.app.ui.components.SectionCard
import com.unlocker.app.ui.components.StatusPill
import com.unlocker.app.ui.components.SwitchSettingRow
import com.unlocker.app.ui.components.UnlockerSegmentedRow
import com.unlocker.app.ui.components.UnlockerTopBar
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalStatusColors
import com.unlocker.app.ui.theme.MonoNumericStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeScreen(
    context: Context,
    config: UnlockerConfig,
    autoTest: AutoTestProgress,
    onToggleExpertMode: (Boolean) -> Unit,
    onStartAutoTest: (includeDpi16k: Boolean) -> Unit,
    onCancelAutoTest: () -> Unit,
    onSelectStrategy: (DpiStrategy) -> Unit,
    onSelectQuicMode: (QuicMode) -> Unit,
    onToggleIpv6: (Boolean) -> Unit,
    onSelectRoutingMode: (VpnRoutingMode) -> Unit,
    onUpdateWhitelist: (Set<String>) -> Unit,
    onSelectDns: (String) -> Unit,
    onUpdateCustomArgs: (String) -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val focusManager = LocalFocusManager.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val yt = config.yt
    var includeDpi16k by remember { mutableStateOf(false) }
    var showAppsSheet by remember { mutableStateOf(false) }
    var customArgsInput by remember(yt.customArgs) { mutableStateOf(yt.customArgs) }

    val resultsByStrategy = remember(autoTest.results) {
        autoTest.results.associateBy { it.strategy }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            UnlockerTopBar(
                titleContent = {
                    Text(
                        text = "YouTube",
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
            // 1. Auto-Test Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Автоподбор лучшей стратегии",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Тестирует ${DpiStrategy.entries.size} безопасных стратегий под текущего провайдера (видео CDN и превью ytimg).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (config.expertMode) {
                        SwitchSettingRow(
                            title = "Проверять DPI 16–20 КБ",
                            checked = includeDpi16k,
                            onCheckedChange = { includeDpi16k = it },
                        )
                    }

                    if (autoTest.running) {
                        val waitMsg = autoTest.statusMessage
                        if (waitMsg != null && autoTest.currentIndex == 0) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp),
                                strokeCap = StrokeCap.Round,
                            )
                            Text(
                                text = waitMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val progress = if (autoTest.totalCount > 0) {
                                autoTest.currentIndex.toFloat() / autoTest.totalCount.toFloat()
                            } else 0f
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0.03f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp),
                                strokeCap = StrokeCap.Round,
                            )
                            Text(
                                text = "${autoTest.currentIndex}/${autoTest.totalCount}: ${autoTest.currentStrategyName}",
                                style = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onCancelAutoTest,
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text("Остановить тест")
                        }
                    } else {
                        Button(
                            onClick = { onStartAutoTest(includeDpi16k) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Подобрать лучшую стратегию")
                        }
                    }

                    if (!autoTest.running && !autoTest.errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = statusColors.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = UnlockerIcons.Warning,
                                    contentDescription = null,
                                    tint = statusColors.onErrorContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = autoTest.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = statusColors.onErrorContainer,
                                )
                            }
                        }
                    }

                    autoTest.bestStrategy?.let { best ->
                        val metrics = resultsByStrategy[best]?.let { r ->
                            " (OK ${r.okCount}/${r.totalCount} • ${r.avgLatencyMs} мс)"
                        }.orEmpty()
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
                                    text = "Лучшая стратегия: ${best.title}$metrics",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Button(
                                    onClick = { onSelectStrategy(best) },
                                    enabled = yt.strategy != best,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text(if (yt.strategy == best) "Стратегия применена" else "Применить стратегию")
                                }
                            }
                        }
                    }
                }
            }

            // 2. Summary (Simple Mode) OR Detailed Controls (Expert Mode)
            if (!config.expertMode) {
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Текущая конфигурация", style = MaterialTheme.typography.titleMedium)
                        SummaryRow("Стратегия", yt.strategy.title)
                        SummaryRow("QUIC", yt.quicMode.label)
                        SummaryRow("IPv6", if (yt.enableIpv6) "Включён (для Wi-Fi)" else "Выключен (для моб. сети)")
                        SummaryRow("DNS", if (yt.dnsServer == "system") "Системный" else yt.dnsServer)
                        SummaryRow(
                            "Приложения",
                            if (yt.routingMode == VpnRoutingMode.WHITELIST) {
                                "YouTube (авто: ${yt.whitelistedPackages.size})"
                            } else {
                                "Все приложения"
                            },
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Для тонкой настройки стратегий, области обхода, QUIC, IPv6 и DNS включите режим «Эксперт» вверху экрана.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                // Expert: Scope & Apps Card
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(text = "Область обхода VPN", style = MaterialTheme.typography.titleMedium)
                        UnlockerSegmentedRow(
                            options = VpnRoutingMode.entries.map { it to it.label },
                            selected = yt.routingMode,
                            onSelect = onSelectRoutingMode,
                        )
                        if (yt.routingMode == VpnRoutingMode.WHITELIST) {
                            OutlinedButton(
                                onClick = { showAppsSheet = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Text("Выбрать приложения (${yt.whitelistedPackages.size})")
                            }
                        } else {
                            Text(
                                text = "Встроенный Telegram WS-прокси автоматически исключён из VPN-туннеля.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Expert: QUIC & IPv6 & DNS
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Сеть и QUIC", style = MaterialTheme.typography.titleMedium)
                        UnlockerSegmentedRow(
                            options = QuicMode.entries.map { it to it.label },
                            selected = yt.quicMode,
                            onSelect = onSelectQuicMode,
                        )
                        Text(
                            text = yt.quicMode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        SwitchSettingRow(
                            title = "Включить IPv6 в туннеле",
                            subtitle = "Обычно нужно для Wi-Fi и выключать на моб. сети",
                            checked = yt.enableIpv6,
                            onCheckedChange = onToggleIpv6,
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Text("DNS-сервер", style = MaterialTheme.typography.labelMedium)
                        UnlockerSegmentedRow(
                            options = UnlockerSettingsRepository.DNS_CHOICES.map { dns ->
                                dns to if (dns == "system") "Систем." else dns
                            },
                            selected = yt.dnsServer,
                            onSelect = onSelectDns,
                        )
                    }
                }

                // Expert: All Strategies (flat tonal list with dividers, no nested cards)
                SectionCard {
                    Column {
                        Text(
                            text = "Стратегия ByeDPI (${DpiStrategy.entries.size} вариантов)",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        DpiStrategy.entries.forEachIndexed { idx, s ->
                            val selected = yt.strategy == s
                            val diag = resultsByStrategy[s]
                            RadioListRow(
                                title = s.title,
                                subtitle = s.description,
                                subtitleStyle = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                selected = selected,
                                onClick = { onSelectStrategy(s) },
                                trailingContent = diag?.let {
                                    {
                                        StatusPill(
                                            text = "${it.okCount}/${it.totalCount}",
                                            containerColor = if (it.allCoreCategoriesOk) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            },
                                            contentColor = if (it.allCoreCategoriesOk) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                },
                            )
                            if (idx < DpiStrategy.entries.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            }
                        }
                    }
                }

                // Expert: Custom CLI Args
                SectionCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Свои аргументы ByeDPI (опционально)", style = MaterialTheme.typography.titleMedium)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = customArgsInput,
                                onValueChange = { customArgsInput = it },
                                label = { Text("Аргументы ByeDPI") },
                                placeholder = { Text("-K t,h -o 1 -r 1+s -Y") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Оставьте пустым для использования выбранной выше стратегии",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            )
                            val isDirty = customArgsInput.trim() != yt.customArgs.trim()
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        onUpdateCustomArgs(customArgsInput.trim())
                                    },
                                    enabled = isDirty,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Text("Сохранить")
                                }
                                if (yt.customArgs.isNotBlank() || customArgsInput.isNotBlank()) {
                                    TextButton(onClick = {
                                        focusManager.clearFocus()
                                        customArgsInput = ""
                                        onUpdateCustomArgs("")
                                    }) {
                                        Text("Сбросить")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAppsSheet) {
        AppWhitelistSheet(
            context = context,
            selected = yt.whitelistedPackages,
            onDismiss = { showAppsSheet = false },
            onSave = { nextSet ->
                showAppsSheet = false
                onUpdateWhitelist(nextSet)
            },
        )
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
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
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppWhitelistSheet(
    context: Context,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allApps: List<AppEntry> = remember { InstalledAppsScanner.loadSelectableApps(context) }
    var search by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(selected) }
    var showOnlySelected by remember { mutableStateOf(false) }

    val filtered = remember(allApps, search, showOnlySelected, draft) {
        allApps.filter { app ->
            val matchesFilter = !showOnlySelected || app.packageName in draft
            val matchesQuery = search.isBlank() ||
                app.label.contains(search, ignoreCase = true) ||
                app.packageName.contains(search, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Приложения в туннеле (${draft.size})",
                style = MaterialTheme.typography.titleLarge,
            )

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Поиск приложения") },
                placeholder = { Text("Название или package ID") },
                singleLine = true,
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }) {
                            Icon(UnlockerIcons.Close, contentDescription = "Очистить поиск")
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !showOnlySelected,
                    onClick = { showOnlySelected = false },
                    label = { Text("Все (${allApps.size})") },
                )
                FilterChip(
                    selected = showOnlySelected,
                    onClick = { showOnlySelected = true },
                    label = { Text("Выбранные (${draft.size})") },
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    val checked = app.packageName in draft
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { isChk ->
                                    draft = if (isChk) draft + app.packageName else draft - app.packageName
                                },
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Отмена")
                }
                Button(
                    onClick = { onSave(draft) },
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Применить")
                }
            }
        }
    }
}
