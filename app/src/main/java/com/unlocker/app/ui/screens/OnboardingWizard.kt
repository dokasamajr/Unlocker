package com.unlocker.app.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unlocker.app.data.NetworkAutoBind
import com.unlocker.app.data.ProfileIcon
import com.unlocker.app.data.QuicMode
import com.unlocker.app.data.TgPrivacyMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.diag.StrategyTester
import com.unlocker.app.diag.TgDiagnosticsRunner
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.service.ActiveNetworkType
import com.unlocker.app.service.UnlockerController
import com.unlocker.app.ui.components.AdaptiveContentColumn
import com.unlocker.app.ui.components.BrandTitle
import com.unlocker.app.ui.components.RadioListRow
import com.unlocker.app.ui.components.SectionCard
import com.unlocker.app.ui.components.StatusPill
import com.unlocker.app.ui.components.SwitchSettingRow
import com.unlocker.app.ui.components.UnlockerTopBar
import com.unlocker.app.ui.icons.UnlockerIcons
import com.unlocker.app.ui.theme.LocalReducedMotion
import com.unlocker.app.ui.theme.LocalStatusColors
import com.unlocker.app.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class OnboardingTarget(val title: String, val subtitle: String, val yt: Boolean, val tg: Boolean) {
    ALL("Всё вместе", "YouTube и Telegram в одном профиле", true, true),
    YOUTUBE("Только YouTube", "Обход блокировок видео и превью YouTube", true, false),
    TELEGRAM("Только Telegram", "Быстрый локальный WS-прокси без режима VPN", false, true),
}

private enum class WizardStage {
    SELECT_TARGETS,
    DIAG_FIRST,
    SAVE_FIRST,
    ASK_SECOND_NETWORK,
    DIAG_SECOND,
    SAVE_SECOND,
    FINISH,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingWizard(
    context: Context,
    repo: UnlockerSettingsRepository,
    config: UnlockerConfig,
    batteryOptIgnored: Boolean,
    onRequestBatteryOpt: () -> Unit,
    onCompleteAndStart: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val reducedMotion = LocalReducedMotion.current
    val scope = rememberCoroutineScope()

    var currentNetType by remember { mutableStateOf(UnlockerController.detectActiveNetworkType(context)) }
    var stage by remember { mutableStateOf(WizardStage.SELECT_TARGETS) }
    var chosenTarget by remember { mutableStateOf(OnboardingTarget.ALL) }

    var diagRunning by remember { mutableStateOf(false) }
    var diagProgress by remember { mutableFloatStateOf(0f) }
    var diagLabel by remember { mutableStateOf("Подготовка к проверке…") }
    var diagSummary by remember { mutableStateOf<String?>(null) }
    var diagJob by remember { mutableStateOf<Job?>(null) }

    var firstNetworkType by remember { mutableStateOf(currentNetType) }
    var savedProfiles by remember { mutableStateOf<List<UnlockerProfile>>(emptyList()) }

    var profileName by remember { mutableStateOf("") }
    var profileIcon by remember { mutableStateOf(ProfileIcon.HOME) }
    var profileAutoBind by remember { mutableStateOf(NetworkAutoBind.MANUAL) }
    var enableAutoSwitch by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            currentNetType = UnlockerController.detectActiveNetworkType(context)
            delay(1500L)
        }
    }

    fun prepareDefaultsForSave(net: ActiveNetworkType, isSecond: Boolean) {
        val (defName, defIcon, defBind) = when (net) {
            ActiveNetworkType.WIFI -> Triple("Домашний Wi-Fi", ProfileIcon.HOME, NetworkAutoBind.WIFI)
            ActiveNetworkType.MOBILE -> Triple("Мобильная сеть", ProfileIcon.MOBILE, NetworkAutoBind.MOBILE)
            else -> Triple(
                if (isSecond) "Второй профиль" else "Основной профиль",
                ProfileIcon.STAR,
                NetworkAutoBind.MANUAL,
            )
        }
        profileName = defName
        profileIcon = defIcon
        profileAutoBind = defBind
    }

    fun runQuickNetworkDiagnostics(net: ActiveNetworkType) {
        diagJob?.cancel()
        diagRunning = true
        diagProgress = 0f
        diagSummary = null
        diagLabel = "Подготовка к проверке…"

        diagJob = scope.launch(Dispatchers.IO) {
            try {
                repo.update {
                    it.copy(
                        enableYouTube = chosenTarget.yt,
                        enableTelegram = chosenTarget.tg,
                    )
                }
                val totalPhases = (if (chosenTarget.yt) 1 else 0) + (if (chosenTarget.tg) 1 else 0)
                var completedPhases = 0
                val summaryParts = mutableListOf<String>()

                diagLabel = "Проверка готовности сети…"
                diagProgress = 0.02f
                val netReady = StrategyTester.waitForNetworkReadyAfterVpnStop(context, timeoutMs = 8_000L)
                if (!netReady) {
                    AppLogger.warnYt("Мастер: сеть стабилизируется медленно, продолжаем диагностику")
                }

                if (chosenTarget.yt) {
                    val res = StrategyTester.runAutoTest(
                        context = context,
                        testerScope = this,
                        includeDpi16k = false,
                        quicMode = QuicMode.UDP_FAKE,
                        strategiesToTest = DpiStrategy.entries,
                    ) { p ->
                        val frac = if (p.totalCount > 0) p.currentIndex.toFloat() / p.totalCount else 0f
                        diagProgress = (completedPhases + frac) / totalPhases.coerceAtLeast(1)
                        diagLabel = "YouTube (${p.currentIndex}/${p.totalCount}): ${p.currentStrategyName.ifBlank { "анализ…" }}"
                    }
                    val best = res.bestStrategy ?: DpiStrategy.S16_OOB_DROPSACK_TLSREC
                    val enableIpv6 = (net == ActiveNetworkType.WIFI)
                    repo.update {
                        it.copy(
                            yt = it.yt.copy(
                                strategy = best,
                                quicMode = QuicMode.UDP_FAKE,
                                enableIpv6 = enableIpv6,
                            ),
                            lastYtDiagReport = res.reportText,
                        )
                    }
                    summaryParts += "YT: ${best.shortName}"
                    completedPhases++
                }

                if (chosenTarget.tg) {
                    val tgRes = TgDiagnosticsRunner.runDiagnostics(
                        context = context,
                        diagScope = this,
                        config = repo.config.value,
                    ) { p ->
                        val frac = if (p.totalSteps > 0) p.currentStep.toFloat() / p.totalSteps else 0f
                        diagProgress = (completedPhases + frac) / totalPhases.coerceAtLeast(1)
                        diagLabel = "Telegram: ${p.currentLabel.ifBlank { "проверка каналов…" }}"
                    }
                    val patch = tgRes.recommendation
                    if (patch != null) {
                        repo.update {
                            it.copy(
                                tg = it.tg.copy(
                                    channelMode = patch.channelMode,
                                    disableSecurePort80 = it.allowPlainWebSocket && patch.disableSecurePort80,
                                    enableMiniByeDpi = patch.enableMiniByeDpi,
                                    miniDpiPreset = patch.miniDpiPreset ?: it.tg.miniDpiPreset,
                                ),
                                lastTgDiagReport = tgRes.reportText,
                            )
                        }
                        summaryParts += "TG: ${patch.channelMode.label}"
                    }
                }

                diagProgress = 1f
                diagSummary = summaryParts.joinToString(" • ").ifBlank { "Настройки подобраны" }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
                diagSummary = "Использованы оптимальные настройки по умолчанию"
            } finally {
                diagRunning = false
            }
        }
    }

    LaunchedEffect(stage) {
        when (stage) {
            WizardStage.DIAG_FIRST -> {
                val net = UnlockerController.detectActiveNetworkType(context)
                firstNetworkType = net
                prepareDefaultsForSave(net, isSecond = false)
                runQuickNetworkDiagnostics(net)
            }
            WizardStage.DIAG_SECOND -> {
                val net = UnlockerController.detectActiveNetworkType(context)
                prepareDefaultsForSave(net, isSecond = true)
                runQuickNetworkDiagnostics(net)
            }
            WizardStage.FINISH -> {
                enableAutoSwitch = savedProfiles.size >= 2
            }
            else -> Unit
        }
    }

    val previousStage = when (stage) {
        WizardStage.SAVE_FIRST -> WizardStage.SELECT_TARGETS
        WizardStage.ASK_SECOND_NETWORK -> WizardStage.SAVE_FIRST
        WizardStage.SAVE_SECOND -> WizardStage.ASK_SECOND_NETWORK
        WizardStage.FINISH -> WizardStage.ASK_SECOND_NETWORK
        else -> null
    }

    BackHandler(enabled = previousStage != null) {
        previousStage?.let { stage = it }
    }

    val (stageBadge, stepFraction) = when (stage) {
        WizardStage.SELECT_TARGETS -> "Шаг 1/4" to 0.25f
        WizardStage.DIAG_FIRST, WizardStage.SAVE_FIRST -> "Шаг 2/4" to 0.50f
        WizardStage.ASK_SECOND_NETWORK, WizardStage.DIAG_SECOND, WizardStage.SAVE_SECOND -> "Шаг 3/4" to 0.75f
        WizardStage.FINISH -> "Шаг 4/4" to 1.0f
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column {
                UnlockerTopBar(
                    titleContent = { BrandTitle() },
                    navigationIcon = {
                        if (previousStage != null) {
                            IconButton(onClick = { stage = previousStage }) {
                                Icon(
                                    imageVector = UnlockerIcons.ArrowBack,
                                    contentDescription = "Назад",
                                )
                            }
                        }
                    },
                    actions = {
                        StatusPill(
                            text = "$stageBadge • ${currentNetType.label}",
                            icon = if (currentNetType == ActiveNetworkType.MOBILE) {
                                UnlockerIcons.Cellular
                            } else {
                                UnlockerIcons.Wifi
                            },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    },
                )
                LinearProgressIndicator(
                    progress = { stepFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    strokeCap = StrokeCap.Round,
                )
            }
        },
    ) { innerPadding ->
        AdaptiveContentColumn(
            maxWidth = 600.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            AnimatedContent(
                targetState = stage,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn() togetherWith fadeOut()
                    } else if (targetState.ordinal >= initialState.ordinal) {
                        (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { -it / 4 } + fadeOut())
                    } else {
                        (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { it / 4 } + fadeOut())
                    }
                },
                label = "wizard_stage",
            ) { curStage ->
                when (curStage) {
                    WizardStage.SELECT_TARGETS -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Что хотите разблокировать?",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Выберите нужные сервисы. Затем настроим профили отдельно для Wi-Fi и мобильной сети.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OnboardingTarget.entries.forEach { target ->
                            val selected = chosenTarget == target
                            val icon = when (target) {
                                OnboardingTarget.ALL -> UnlockerIcons.Service
                                OnboardingTarget.YOUTUBE -> UnlockerIcons.Play
                                OnboardingTarget.TELEGRAM -> UnlockerIcons.Send
                            }
                            TargetOptionCard(
                                title = target.title,
                                subtitle = target.subtitle,
                                icon = icon,
                                selected = selected,
                                onClick = { chosenTarget = target },
                            )
                        }
                        if (chosenTarget.tg) {
                            Spacer(modifier = Modifier.height(4.dp))
                            SectionCard {
                                Column {
                                    Text(
                                        text = "Конфиденциальность Telegram",
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    TgPrivacyMode.entries.forEachIndexed { idx, mode ->
                                        RadioListRow(
                                            title = mode.label,
                                            subtitle = mode.description,
                                            selected = config.tgPrivacyMode == mode,
                                            onClick = { repo.update { it.copy(tgPrivacyMode = mode) } },
                                        )
                                        if (idx < TgPrivacyMode.entries.lastIndex) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { stage = WizardStage.DIAG_FIRST },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text("Подобрать настройки", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    WizardStage.DIAG_FIRST, WizardStage.DIAG_SECOND -> {
                        val nextSaveStage = if (curStage == WizardStage.DIAG_FIRST) {
                            WizardStage.SAVE_FIRST
                        } else {
                            WizardStage.SAVE_SECOND
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(
                                text = "Автодиагностика (${currentNetType.label})",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "Проверяем, какие стратегии и каналы работают быстрее всего на текущем подключении.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SectionCard {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    LinearProgressIndicator(
                                        progress = { diagProgress.coerceIn(0.03f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp),
                                        strokeCap = StrokeCap.Round,
                                    )
                                    Text(
                                        text = if (diagRunning) diagLabel else "Диагностика завершена",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (diagSummary != null) {
                                        Text(
                                            text = diagSummary.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }

                            if (diagRunning) {
                                OutlinedButton(
                                    onClick = {
                                        diagJob?.cancel()
                                        diagRunning = false
                                        stage = nextSaveStage
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Text("Пропустить")
                                }
                            } else {
                                Button(
                                    onClick = { stage = nextSaveStage },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Text("Далее", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    WizardStage.SAVE_FIRST, WizardStage.SAVE_SECOND -> {
                        val isFirst = curStage == WizardStage.SAVE_FIRST
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(
                                text = if (isFirst) "Сохранить профиль #1" else "Сохранить профиль #2",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "Параметры подобраны для «${currentNetType.label}». Задайте имя и значок для профиля.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = profileName,
                                onValueChange = { profileName = it },
                                label = { Text("Название профиля") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Значок профиля",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ProfileIconRow(selected = profileIcon, onSelect = { profileIcon = it })

                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    val saved = repo.createProfileFromCurrent(
                                        name = profileName,
                                        icon = profileIcon,
                                        autoBind = profileAutoBind,
                                    )
                                    savedProfiles = savedProfiles + saved
                                    stage = if (isFirst) {
                                        WizardStage.ASK_SECOND_NETWORK
                                    } else {
                                        WizardStage.FINISH
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Text("Сохранить профиль", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    WizardStage.ASK_SECOND_NETWORK -> {
                        val targetLabel = when (firstNetworkType) {
                            ActiveNetworkType.WIFI -> "мобильную сеть"
                            ActiveNetworkType.MOBILE -> "домашний Wi-Fi"
                            else -> "вторую сеть"
                        }
                        val alreadySwitched = firstNetworkType != ActiveNetworkType.NONE &&
                            currentNetType != ActiveNetworkType.NONE &&
                            currentNetType != firstNetworkType

                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(
                                text = "Настроить $targetLabel?",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "Обычно для Wi-Fi и мобильного интернета нужны разные стратегии и настройка IPv6. Переключите сеть на телефоне и нажмите «Проверить».",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            SectionCard(
                                border = if (alreadySwitched) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                } else null,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = if (currentNetType == ActiveNetworkType.MOBILE) {
                                            UnlockerIcons.Cellular
                                        } else {
                                            UnlockerIcons.Wifi
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Сейчас активна: ${currentNetType.label}",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            text = if (alreadySwitched) {
                                                "Сеть переключена — можно запускать проверку"
                                            } else {
                                                "Первая сеть была: ${firstNetworkType.label}"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (alreadySwitched) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { stage = WizardStage.FINISH },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Text("Пропустить")
                                }
                                Button(
                                    onClick = { stage = WizardStage.DIAG_SECOND },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Text("Проверить")
                                }
                            }
                        }
                    }

                    WizardStage.FINISH -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            text = "Всё готово к работе",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = if (savedProfiles.size >= 2) {
                                "Сохранено ${savedProfiles.size} профиля: ${savedProfiles.joinToString(", ") { it.name }}."
                            } else {
                                "Сохранён профиль: ${savedProfiles.firstOrNull()?.name ?: "Основной"}."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        SectionCard {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                                SwitchSettingRow(
                                    title = "Автопрофили по сети",
                                    subtitle = "Автоматически переключать профиль при смене Wi-Fi ↔ Моб. сеть",
                                    checked = enableAutoSwitch,
                                    onCheckedChange = { enableAutoSwitch = it },
                                )
                            }
                        }

                        if (!batteryOptIgnored) {
                            SectionCard(containerColor = statusColors.warnContainer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Экономия батареи",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = statusColors.onWarnContainer,
                                        )
                                        Text(
                                            text = "Рекомендуется разрешить фоновую работу, чтобы Telegram не терял связь.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColors.onWarnContainer,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    TextButton(onClick = onRequestBatteryOpt) {
                                        Text("Разрешить", color = statusColors.onWarnContainer)
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = {
                                val autoMatch = repo.findAutoProfileForNetwork(
                                    isWifi = (currentNetType == ActiveNetworkType.WIFI),
                                    isMobile = (currentNetType == ActiveNetworkType.MOBILE),
                                )
                                val chosenId = autoMatch?.id ?: savedProfiles.lastOrNull()?.id
                                if (chosenId != null) {
                                    repo.applyProfile(chosenId)
                                }
                                repo.update {
                                    it.copy(
                                        onboardingCompleted = true,
                                        autoSwitchProfilesByNetwork = enableAutoSwitch,
                                    )
                                }
                                onCompleteAndStart()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text("Запустить Unlocker", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = MaterialTheme.colorScheme.primary
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        shape = MaterialTheme.shapes.large,
        border = if (selected) BorderStroke(1.5.dp, borderColor) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    imageVector = UnlockerIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
fun ProfileIconRow(
    selected: ProfileIcon,
    onSelect: (ProfileIcon) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProfileIcon.entries.take(4).forEach { icon ->
                ProfileIconChip(
                    icon = icon,
                    selected = selected == icon,
                    onClick = { onSelect(icon) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProfileIcon.entries.drop(4).forEach { icon ->
                ProfileIconChip(
                    icon = icon,
                    selected = selected == icon,
                    onClick = { onSelect(icon) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ProfileIconChip(
    icon: ProfileIcon,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .heightIn(min = 56.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else null,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = UnlockerIcons.forProfileIcon(icon),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = icon.label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
