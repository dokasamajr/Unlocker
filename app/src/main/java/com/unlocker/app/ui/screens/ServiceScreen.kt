package com.unlocker.app.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.unlocker.app.BuildConfig
import com.unlocker.app.data.AppThemeMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.diag.DoctorAction
import com.unlocker.app.diag.DoctorCheckResult
import com.unlocker.app.diag.DoctorSeverity
import com.unlocker.app.ui.components.AdaptiveContentColumn
import com.unlocker.app.ui.components.SectionCard
import com.unlocker.app.ui.components.SwitchSettingRow
import com.unlocker.app.ui.components.UnlockerSegmentedRow
import com.unlocker.app.ui.components.UnlockerTopBar
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalStatusColors
import com.unlocker.app.ui.theme.MonoNumericStyle
import com.unlocker.app.update.ReleaseInfo
import com.unlocker.app.update.UpdateCheckResult
import com.unlocker.app.util.LogCategory
import com.unlocker.app.util.LogEntry
import com.unlocker.app.util.LogLevel

enum class LogFilter(val label: String) {
    ALL("Все"),
    YT("YT"),
    TG("TG"),
    ERRORS("Ошибки"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceScreen(
    config: UnlockerConfig,
    doctorResults: List<DoctorCheckResult>,
    logs: List<LogEntry>,
    updateChecking: Boolean,
    updateStatus: UpdateCheckResult?,
    downloadProgress: Float?,
    onRunDoctor: () -> Unit,
    onDoctorAction: (DoctorAction) -> Unit,
    onResetPoolsAndRestart: () -> Unit,
    onCopyLogs: () -> Unit,
    onExportLogsTxt: () -> Unit,
    onClearLogs: () -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadAndInstall: (ReleaseInfo) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleAutoSwitchNet: (Boolean) -> Unit,
    onToggleSoftWatchdog: (Boolean) -> Unit,
    onRestartOnboarding: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var logFilter by remember { mutableStateOf(LogFilter.ALL) }
    var showFullLogsSheet by remember { mutableStateOf(false) }

    val filteredLogs = remember(logs, logFilter) {
        when (logFilter) {
            LogFilter.ALL -> logs
            LogFilter.YT -> logs.filter { it.category == LogCategory.YT }
            LogFilter.TG -> logs.filter { it.category == LogCategory.TG }
            LogFilter.ERRORS -> logs.filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            UnlockerTopBar(
                titleContent = {
                    Text(text = "Сервис", style = MaterialTheme.typography.titleLarge)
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
            // 1. Doctor Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = UnlockerIcons.Doctor,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text("Доктор (самопроверка)", style = MaterialTheme.typography.titleMedium)
                        }
                        TextButton(onClick = onRunDoctor) {
                            Text("Проверить")
                        }
                    }

                    doctorResults.forEachIndexed { idx, item ->
                        val color = when (item.severity) {
                            DoctorSeverity.OK -> MaterialTheme.colorScheme.primary
                            DoctorSeverity.WARN -> statusColors.warn
                            DoctorSeverity.ERROR -> statusColors.error
                        }
                        val icon = when (item.severity) {
                            DoctorSeverity.OK -> UnlockerIcons.Check
                            DoctorSeverity.WARN, DoctorSeverity.ERROR -> UnlockerIcons.Warning
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = color,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = item.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            item.action.buttonLabel?.let { btnLabel ->
                                TextButton(onClick = { onDoctorAction(item.action) }) {
                                    Text(btnLabel, color = color)
                                }
                            }
                        }
                        if (idx < doctorResults.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        }
                    }

                    OutlinedButton(
                        onClick = onResetPoolsAndRestart,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Icon(UnlockerIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Сбросить пулы и перезапустить")
                    }
                }
            }

            // 2. Logs Card (compact non-scrolling preview + fullscreen sheet)
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Журнал (${filteredLogs.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (filteredLogs.isNotEmpty()) {
                                TextButton(onClick = { showFullLogsSheet = true }) {
                                    Icon(
                                        imageVector = UnlockerIcons.OpenFull,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Весь")
                                }
                            }
                            TextButton(onClick = onClearLogs) {
                                Text("Очистить")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LogFilter.entries.forEach { f ->
                            FilterChip(
                                selected = logFilter == f,
                                onClick = { logFilter = f },
                                label = { Text(f.label) },
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                shape = MaterialTheme.shapes.small,
                            )
                            .padding(10.dp),
                    ) {
                        if (filteredLogs.isEmpty()) {
                            Text(
                                text = "Событий пока нет.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                filteredLogs.takeLast(8).asReversed().forEach { entry ->
                                    LogLineText(entry = entry)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onCopyLogs,
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Копировать")
                        }
                        FilledTonalButton(
                            onClick = onExportLogsTxt,
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(UnlockerIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Экспорт (.txt)")
                        }
                    }
                }
            }

            // 3. GitHub Updates Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Обновления (GitHub)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            style = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Text(
                        text = "Источник: github.com/${BuildConfig.GITHUB_REPO}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    SwitchSettingRow(
                        title = "Автопроверка обновлений",
                        subtitle = "Проверять новые релизы при запуске раз в сутки",
                        checked = config.autoCheckUpdates,
                        onCheckedChange = onToggleAutoCheckUpdates,
                    )

                    Button(
                        onClick = onCheckUpdates,
                        enabled = !updateChecking,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        if (updateChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Проверка…")
                        } else {
                            Text("Проверить обновления")
                        }
                    }

                    when (updateStatus) {
                        is UpdateCheckResult.UpToDate -> Text(
                            text = "Установлена актуальная версия (${updateStatus.currentVersion}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        is UpdateCheckResult.Error -> Text(
                            text = updateStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColors.warn,
                        )
                        is UpdateCheckResult.UpdateAvailable -> {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = statusColors.infoContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Новая версия: ${updateStatus.release.tagName}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = statusColors.onInfoContainer,
                                    )
                                    if (updateStatus.release.body.isNotBlank()) {
                                        Text(
                                            text = updateStatus.release.body.take(400),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColors.onInfoContainer,
                                        )
                                    }
                                    if (downloadProgress != null) {
                                        val pct = (downloadProgress.coerceIn(0f, 1f) * 100).toInt()
                                        Text(
                                            text = "Загрузка APK: $pct%",
                                            style = MonoNumericStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                                            color = statusColors.onInfoContainer,
                                        )
                                        LinearProgressIndicator(
                                            progress = { downloadProgress.coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(7.dp),
                                            strokeCap = StrokeCap.Round,
                                        )
                                    } else if (com.unlocker.app.BuildConfig.ENABLE_APK_UPDATES) {
                                        Button(
                                            onClick = { onDownloadAndInstall(updateStatus.release) },
                                            shape = MaterialTheme.shapes.small,
                                        ) {
                                            Text("Скачать и установить")
                                        }
                                    } else {
                                        Text(
                                            text = "Соберите новую версию из исходного кода.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColors.onInfoContainer,
                                        )
                                    }
                                }
                            }
                        }
                        null -> Unit
                    }
                }
            }

            // 4. General Settings Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Общие настройки", style = MaterialTheme.typography.titleMedium)

                    Text("Тема оформления", style = MaterialTheme.typography.labelMedium)
                    UnlockerSegmentedRow(
                        options = AppThemeMode.entries.map { it to it.label },
                        selected = config.themeMode,
                        onSelect = onSelectTheme,
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        SwitchSettingRow(
                            title = "Динамические цвета (Material You)",
                            subtitle = "Использовать палитру обоев системы вместо зелёного акцента",
                            checked = config.useDynamicColor,
                            onCheckedChange = onToggleDynamicColor,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    SwitchSettingRow(
                        title = "Автопрофили по сети",
                        subtitle = "Автоматически менять профиль при переходе Wi-Fi ↔ Моб. сеть",
                        checked = config.autoSwitchProfilesByNetwork,
                        onCheckedChange = onToggleAutoSwitchNet,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    SwitchSettingRow(
                        title = "Мягкий Watchdog CF-доменов",
                        subtitle = "Тихо менять CF-домен при серии быстрых обрывов",
                        checked = config.enableSoftWatchdog,
                        onCheckedChange = onToggleSoftWatchdog,
                    )

                    OutlinedButton(
                        onClick = onRestartOnboarding,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text("Запустить мастер первого запуска")
                    }
                }
            }
        }
    }

    if (showFullLogsSheet) {
        FullLogsSheet(
            logs = logs,
            initialFilter = logFilter,
            onSelectFilter = { logFilter = it },
            onCopyLogs = onCopyLogs,
            onExportLogsTxt = onExportLogsTxt,
            onDismiss = { showFullLogsSheet = false },
        )
    }
}

@Composable
private fun LogLineText(entry: LogEntry) {
    val statusColors = LocalStatusColors.current
    val lineColor = when (entry.level) {
        LogLevel.ERROR -> statusColors.error
        LogLevel.WARN -> statusColors.warn
        LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
    }
    Text(
        text = entry.formatLine(),
        style = MonoNumericStyle.copy(fontSize = 12.sp, lineHeight = 16.sp),
        color = lineColor,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullLogsSheet(
    logs: List<LogEntry>,
    initialFilter: LogFilter,
    onSelectFilter: (LogFilter) -> Unit,
    onCopyLogs: () -> Unit,
    onExportLogsTxt: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filtered = remember(logs, initialFilter) {
        when (initialFilter) {
            LogFilter.ALL -> logs
            LogFilter.YT -> logs.filter { it.category == LogCategory.YT }
            LogFilter.TG -> logs.filter { it.category == LogCategory.TG }
            LogFilter.ERRORS -> logs.filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
        }.asReversed()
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Журнал событий (${filtered.size})",
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = onDismiss) {
                    Text("Закрыть")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LogFilter.entries.forEach { f ->
                    FilterChip(
                        selected = initialFilter == f,
                        onClick = { onSelectFilter(f) },
                        label = { Text(f.label) },
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered) { entry ->
                        LogLineText(entry = entry)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCopyLogs,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Копировать")
                }
                FilledTonalButton(
                    onClick = onExportLogsTxt,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text("Экспорт (.txt)")
                }
            }
        }
    }
}
