package com.unlocker.app.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.unlocker.app.data.NetworkAutoBind
import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.tgws.CfDomainPool
import com.unlocker.app.tgws.TgWsProxyServer
import com.unlocker.app.util.AppLogger

sealed interface AutoProfileDecision {
    data object None : AutoProfileDecision
    data object AlreadyMatching : AutoProfileDecision
    data class AutoSwitch(val profile: UnlockerProfile) : AutoProfileDecision
    data class AskUser(val candidates: List<UnlockerProfile>) : AutoProfileDecision
}

object UnlockerController {

    @Volatile
    var activeProxyServer: TgWsProxyServer? = null

    @Volatile
    private var lastObservedNetType: ActiveNetworkType = ActiveNetworkType.NONE

    internal fun resolveAutoProfileDecision(
        autoSwitchEnabled: Boolean,
        netType: ActiveNetworkType,
        activeProfileId: String?,
        profiles: List<UnlockerProfile>,
    ): AutoProfileDecision {
        if (!autoSwitchEnabled) return AutoProfileDecision.None
        val targetBind = when (netType) {
            ActiveNetworkType.WIFI -> NetworkAutoBind.WIFI
            ActiveNetworkType.MOBILE -> NetworkAutoBind.MOBILE
            else -> return AutoProfileDecision.None
        }
        val matches = profiles.filter { it.autoBind == targetBind }
        if (matches.isEmpty()) return AutoProfileDecision.None
        if (matches.any { it.id == activeProfileId }) return AutoProfileDecision.AlreadyMatching
        return if (matches.size == 1) {
            AutoProfileDecision.AutoSwitch(matches.first())
        } else {
            AutoProfileDecision.AskUser(matches)
        }
    }

    fun handleNetworkTypeObserved(
        context: Context,
        newNetType: ActiveNetworkType,
        restartIfRunning: Boolean,
        forceEvaluate: Boolean = false,
    ): Boolean {
        val appCtx = context.applicationContext
        UnlockerStateHolder.update { it.copy(activeNetworkType = newNetType) }

        if (newNetType != ActiveNetworkType.WIFI && newNetType != ActiveNetworkType.MOBILE) {
            return false
        }

        val changed = newNetType != lastObservedNetType
        lastObservedNetType = newNetType
        if (!changed && !forceEvaluate) {
            return false
        }

        val repo = UnlockerSettingsRepository.getInstance(appCtx)
        val cfg = repo.config.value
        val decision = resolveAutoProfileDecision(
            autoSwitchEnabled = cfg.autoSwitchProfilesByNetwork,
            netType = newNetType,
            activeProfileId = cfg.activeProfileId,
            profiles = repo.profiles.value,
        )

        return when (decision) {
            AutoProfileDecision.None, AutoProfileDecision.AlreadyMatching -> {
                UnlockerStateHolder.clearPendingProfileChoice()
                false
            }

            is AutoProfileDecision.AutoSwitch -> {
                val target = decision.profile
                UnlockerStateHolder.clearPendingProfileChoice()
                repo.applyProfile(target.id)
                AppLogger.info("Автопереключение профиля для ${newNetType.label}: «${target.name}»")
                val st = UnlockerStateHolder.state.value.status
                if (restartIfRunning && (st == EngineStatus.RUNNING || st == EngineStatus.STARTING)) {
                    if (target.enableYouTube && needsVpnPermission(appCtx)) {
                        AppLogger.warn("Для профиля «${target.name}» требуется подтверждение VPN в приложении")
                    } else {
                        restart(appCtx)
                    }
                }
                true
            }

            is AutoProfileDecision.AskUser -> {
                UnlockerStateHolder.setPendingProfileChoice(
                    PendingProfileChoice(
                        networkType = newNetType,
                        candidates = decision.candidates,
                    )
                )
                AppLogger.info("Для сети ${newNetType.label} найдено ${decision.candidates.size} профилей — выберите нужный")
                false
            }
        }
    }

    fun needsVpnPermission(context: Context): Boolean {
        val cfg = UnlockerSettingsRepository.getInstance(context).config.value
        return cfg.enableYouTube && VpnService.prepare(context) != null
    }

    fun start(context: Context) {
        val appCtx = context.applicationContext
        val cfg = UnlockerSettingsRepository.getInstance(appCtx).config.value
        val desiredKind = UnlockerEngineManager.desiredServiceKind(cfg.enableYouTube, cfg.enableTelegram)
        if (desiredKind == ActiveServiceKind.NONE) {
            AppLogger.warn("Включите хотя бы один сервис (YouTube или Telegram) перед запуском")
            return
        }
        sendServiceCommand(appCtx, desiredKind, UnlockerNotificationHelper.ACTION_START)
    }

    fun stop(context: Context) {
        UnlockerEngineManager.stopAll(context.applicationContext)
    }

    fun reconcile(context: Context) {
        val appCtx = context.applicationContext
        val cfg = UnlockerSettingsRepository.getInstance(appCtx).config.value
        val desiredKind = UnlockerEngineManager.desiredServiceKind(cfg.enableYouTube, cfg.enableTelegram)
        if (desiredKind == ActiveServiceKind.NONE) {
            stop(appCtx)
            return
        }
        sendServiceCommand(appCtx, desiredKind, UnlockerNotificationHelper.ACTION_RECONCILE)
    }

    fun restartYouTube(context: Context) {
        val appCtx = context.applicationContext
        val cfg = UnlockerSettingsRepository.getInstance(appCtx).config.value
        if (!cfg.enableYouTube) {
            reconcile(appCtx)
            return
        }
        sendServiceCommand(appCtx, ActiveServiceKind.VPN, UnlockerNotificationHelper.ACTION_RESTART_YT)
    }

    fun restartTelegram(context: Context) {
        val appCtx = context.applicationContext
        val cfg = UnlockerSettingsRepository.getInstance(appCtx).config.value
        val desiredKind = UnlockerEngineManager.desiredServiceKind(cfg.enableYouTube, cfg.enableTelegram)
        if (desiredKind == ActiveServiceKind.NONE) {
            stop(appCtx)
            return
        }
        sendServiceCommand(appCtx, desiredKind, UnlockerNotificationHelper.ACTION_RESTART_TG)
    }

    fun restart(context: Context) {
        val appCtx = context.applicationContext
        val cfg = UnlockerSettingsRepository.getInstance(appCtx).config.value
        val desiredKind = UnlockerEngineManager.desiredServiceKind(cfg.enableYouTube, cfg.enableTelegram)
        if (desiredKind == ActiveServiceKind.NONE) {
            stop(appCtx)
            return
        }
        sendServiceCommand(appCtx, desiredKind, UnlockerNotificationHelper.ACTION_RESTART)
    }

    fun resetPoolsAndRestart(context: Context) {
        val appCtx = context.applicationContext
        activeProxyServer?.resetPoolsAndCooldowns()
        UnlockerStateHolder.clearWatchdogNotice()
        val st = UnlockerStateHolder.state.value.status
        if (st == EngineStatus.RUNNING || st == EngineStatus.STARTING || st == EngineStatus.ERROR) {
            if (needsVpnPermission(appCtx)) {
                AppLogger.warn("Для запуска YouTube требуется подтверждение VPN в приложении")
            } else {
                restart(appCtx)
            }
        }
    }

    private fun sendServiceCommand(
        appCtx: Context,
        kind: ActiveServiceKind,
        action: String,
    ) {
        val targetClass = when (kind) {
            ActiveServiceKind.VPN -> UnlockerVpnService::class.java
            ActiveServiceKind.PROXY_ONLY -> UnlockerProxyService::class.java
            ActiveServiceKind.NONE -> return
        }
        ContextCompat.startForegroundService(
            appCtx,
            Intent(appCtx, targetClass).apply {
                this.action = action
            },
        )
    }

    fun refreshCfDomainsNow(context: Context): Int {
        val repo = UnlockerSettingsRepository.getInstance(context)
        if (!repo.config.value.allowPublicCfPool) return 0
        val srv = activeProxyServer
        if (srv != null) {
            return srv.forceRefreshCfDomains()
        }
        val pool = CfDomainPool()
        val count = pool.refreshFromGitHub(socks = null) { decoded ->
            repo.updateCachedCfDomains(decoded)
        }
        if (count > 0) {
            AppLogger.infoTg("Список CF-доменов обновлён с GitHub ($count доменов)")
        }
        return count
    }

    fun detectActiveNetworkType(context: Context): ActiveNetworkType {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return ActiveNetworkType.NONE
        val net = cm.activeNetwork ?: return ActiveNetworkType.NONE
        val caps = cm.getNetworkCapabilities(net) ?: return ActiveNetworkType.NONE
        return detectNetworkTypeFromCaps(caps)
    }

    fun detectNetworkTypeFromCaps(caps: NetworkCapabilities): ActiveNetworkType = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> ActiveNetworkType.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> ActiveNetworkType.MOBILE
        else -> ActiveNetworkType.OTHER
    }

    fun notifyTileUpdate(context: Context) {
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, UnlockerTileService::class.java),
            )
        } catch (_: Exception) {
        }
    }
}
