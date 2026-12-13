package com.unlocker.app.diag

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import com.unlocker.app.data.TgChannelMode
import com.unlocker.app.data.UnlockerConfig
import com.unlocker.app.data.VpnRoutingMode

enum class DoctorSeverity {
    OK,
    WARN,
    ERROR,
}

enum class DoctorAction(val buttonLabel: String?) {
    NONE(null),
    OPEN_BATTERY_OPT("Отключить"),
    DISABLE_IPV6("Выкл. IPv6"),
    REFRESH_CF_DOMAINS("Обновить"),
    RESTART_ENGINES("Перезапустить"),
}

data class DoctorCheckResult(
    val id: String,
    val title: String,
    val detail: String,
    val severity: DoctorSeverity,
    val action: DoctorAction = DoctorAction.NONE,
)

data class DoctorInput(
    val batteryOptIgnored: Boolean,
    val isCellular: Boolean,
    val enableYouTube: Boolean,
    val enableTelegram: Boolean,
    val routingMode: VpnRoutingMode,
    val enableIpv6: Boolean,
    val tgChannelMode: TgChannelMode,
    val workerDomainsRaw: String,
    val cachedCfCount: Int,
    val cfCacheAgeMs: Long,
    val isServiceRunning: Boolean,
    val vpnTunnelActive: Boolean,
    val byeDpiActive: Boolean,
    val tgActive: Boolean,
    val legacyTgUnlockerInstalled: Boolean,
)

object DoctorEngine {

    private const val CF_STALE_MS = 24L * 3600_000L

    fun evaluateChecks(input: DoctorInput): List<DoctorCheckResult> = buildList {
        // 1. Battery Optimization
        if (input.batteryOptIgnored) {
            add(
                DoctorCheckResult(
                    id = "battery",
                    title = "Работа в фоне без ограничений",
                    detail = "Экономия батареи для Unlocker отключена",
                    severity = DoctorSeverity.OK,
                )
            )
        } else {
            add(
                DoctorCheckResult(
                    id = "battery",
                    title = "Включена экономия батареи",
                    detail = "Система может усыплять сервис и сбрасывать сессии Telegram в фоне",
                    severity = DoctorSeverity.WARN,
                    action = DoctorAction.OPEN_BATTERY_OPT,
                )
            )
        }

        // 2. VPN / TG isolation
        if (input.legacyTgUnlockerInstalled && input.enableYouTube && input.routingMode == VpnRoutingMode.FULL_DEVICE) {
            add(
                DoctorCheckResult(
                    id = "vpn_isolation",
                    title = "Конфликт со старым TGUnlocker",
                    detail = "Режим «Все приложения» пропускает старый TGUnlocker через VPN; используй встроенный TG-прокси Unlocker",
                    severity = DoctorSeverity.WARN,
                )
            )
        } else {
            add(
                DoctorCheckResult(
                    id = "vpn_isolation",
                    title = "Изоляция VPN и TG-прокси",
                    detail = "Встроенный TG-прокси исключён из VPN-туннеля и не конфликтует с ByeDPI",
                    severity = DoctorSeverity.OK,
                )
            )
        }

        // 3. IPv6 on Cellular
        if (input.isCellular && input.enableYouTube && input.enableIpv6) {
            add(
                DoctorCheckResult(
                    id = "ipv6_mobile",
                    title = "IPv6 включён на мобильной сети",
                    detail = "На многих мобильных операторах включённый IPv6 тормозит или ломает загрузку YouTube",
                    severity = DoctorSeverity.WARN,
                    action = DoctorAction.DISABLE_IPV6,
                )
            )
        } else {
            add(
                DoctorCheckResult(
                    id = "ipv6_mobile",
                    title = "Настройка IPv6",
                    detail = if (input.enableIpv6) "IPv6 включён (подходит для Wi-Fi)" else "IPv6 выключен (безопасно для моб. сети)",
                    severity = DoctorSeverity.OK,
                )
            )
        }

        // 4. Unused Worker field check
        if (input.enableTelegram && input.workerDomainsRaw.isNotBlank() &&
            input.tgChannelMode != TgChannelMode.CF_WORKER
        ) {
            add(
                DoctorCheckResult(
                    id = "worker_unused",
                    title = "Указан Worker при режиме «${input.tgChannelMode.label}»",
                    detail = "Если твой Worker заблокирован провайдером без DPI, лучше очистить поле Worker или переключить режим",
                    severity = DoctorSeverity.WARN,
                )
            )
        }

        // 5. CF domain pool health
        val cfOk = input.cachedCfCount >= 3 && input.cfCacheAgeMs in 0..CF_STALE_MS
        add(
            DoctorCheckResult(
                id = "cf_pool",
                title = "Пул доменов CF Proxy",
                detail = if (cfOk) {
                    "Кэш актуален (${input.cachedCfCount} доменов)"
                } else if (input.cachedCfCount == 0) {
                    "Используется встроенный список (20 доменов); кэш ещё не обновлялся"
                } else {
                    "Кэш CF-доменов устарел (${input.cachedCfCount} доменов)"
                },
                severity = if (cfOk) DoctorSeverity.OK else DoctorSeverity.WARN,
                action = DoctorAction.REFRESH_CF_DOMAINS,
            )
        )

        // 6. Active engines liveness
        if (input.isServiceRunning) {
            val ytHealthy = !input.enableYouTube || (input.vpnTunnelActive && input.byeDpiActive)
            val tgHealthy = !input.enableTelegram || input.tgActive
            if (ytHealthy && tgHealthy) {
                add(
                    DoctorCheckResult(
                        id = "engines",
                        title = "Движки работают штатно",
                        detail = buildString {
                            val parts = mutableListOf<String>()
                            if (input.enableYouTube) parts += "ByeDPI + tun2socks OK"
                            if (input.enableTelegram) parts += "TG Proxy OK"
                            append(parts.joinToString(" • "))
                        },
                        severity = DoctorSeverity.OK,
                    )
                )
            } else {
                add(
                    DoctorCheckResult(
                        id = "engines",
                        title = "Сбой одного из движков",
                        detail = "YT=${input.vpnTunnelActive && input.byeDpiActive}, TG=${input.tgActive}",
                        severity = DoctorSeverity.ERROR,
                        action = DoctorAction.RESTART_ENGINES,
                    )
                )
            }
        } else {
            add(
                DoctorCheckResult(
                    id = "engines",
                    title = "Сервис остановлен",
                    detail = "Запустите Unlocker на Главной для проверки живых соединений",
                    severity = DoctorSeverity.OK,
                )
            )
        }
    }

    fun runCheck(
        context: Context,
        config: UnlockerConfig,
        isServiceRunning: Boolean,
        vpnTunnelActive: Boolean,
        byeDpiActive: Boolean,
        tgActive: Boolean,
    ): List<DoctorCheckResult> {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == false

        val legacyInstalled = try {
            context.packageManager.getApplicationInfo("com.tgunlocker.app", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

        val cacheAge = if (config.cachedCfUpdatedAtMs > 0L) {
            (System.currentTimeMillis() - config.cachedCfUpdatedAtMs).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE
        }

        return evaluateChecks(
            DoctorInput(
                batteryOptIgnored = batteryIgnored,
                isCellular = isCellular,
                enableYouTube = config.enableYouTube,
                enableTelegram = config.enableTelegram,
                routingMode = config.yt.routingMode,
                enableIpv6 = config.yt.enableIpv6,
                tgChannelMode = config.tg.channelMode,
                workerDomainsRaw = config.tg.workerDomainsRaw,
                cachedCfCount = config.cachedCfDomains.size,
                cfCacheAgeMs = cacheAge,
                isServiceRunning = isServiceRunning,
                vpnTunnelActive = vpnTunnelActive,
                byeDpiActive = byeDpiActive,
                tgActive = tgActive,
                legacyTgUnlockerInstalled = legacyInstalled,
            )
        )
    }
}
