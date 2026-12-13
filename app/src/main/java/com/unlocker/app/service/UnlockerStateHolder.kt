package com.unlocker.app.service

import com.unlocker.app.data.UnlockerProfile
import com.unlocker.app.tgws.TgProxyStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class EngineStatus(val label: String) {
    STOPPED("Отключено"),
    STARTING("Подключение…"),
    RUNNING("Активно"),
    STOPPING("Остановка…"),
    ERROR("Ошибка"),
}

enum class ActiveNetworkType(val label: String) {
    WIFI("Wi-Fi"),
    MOBILE("Моб. сеть"),
    OTHER("Сеть"),
    NONE("Нет сети"),
}

enum class ActiveServiceKind {
    NONE,
    VPN,
    PROXY_ONLY,
}

data class PendingProfileChoice(
    val networkType: ActiveNetworkType,
    val candidates: List<UnlockerProfile>,
)

data class UnlockerRuntimeState(
    val status: EngineStatus = EngineStatus.STOPPED,
    val startedAtMs: Long? = null,
    val activeNetworkType: ActiveNetworkType = ActiveNetworkType.NONE,
    val ytActive: Boolean = false,
    val vpnTunnelActive: Boolean = false,
    val byeDpiActive: Boolean = false,
    val activeStrategyName: String = "",
    val tgActive: Boolean = false,
    val tgStats: TgProxyStats = TgProxyStats(),
    val watchdogNotice: String? = null,
    val pendingProfileChoice: PendingProfileChoice? = null,
    val errorMessage: String? = null,
    val activeServiceKind: ActiveServiceKind = ActiveServiceKind.NONE,
)

object UnlockerStateHolder {
    private val _state = MutableStateFlow(UnlockerRuntimeState())
    val state: StateFlow<UnlockerRuntimeState> = _state.asStateFlow()

    fun update(transform: (UnlockerRuntimeState) -> UnlockerRuntimeState) {
        _state.value = transform(_state.value)
    }

    fun clearWatchdogNotice() {
        update { it.copy(watchdogNotice = null) }
    }

    fun setPendingProfileChoice(choice: PendingProfileChoice?) {
        update { it.copy(pendingProfileChoice = choice) }
    }

    fun clearPendingProfileChoice() {
        update { it.copy(pendingProfileChoice = null) }
    }
}
