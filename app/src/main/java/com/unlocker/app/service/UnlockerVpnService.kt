package com.unlocker.app.service

import android.content.Intent
import android.net.VpnService

class UnlockerVpnService : VpnService() {

    internal fun createVpnBuilder(): Builder = Builder()

    override fun onCreate() {
        super.onCreate()
        UnlockerNotificationHelper.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == UnlockerNotificationHelper.ACTION_STOP) {
            UnlockerEngineManager.handleVpnCommand(this, action)
            return START_NOT_STICKY
        }

        val (title, text) = when (action) {
            UnlockerNotificationHelper.ACTION_RESTART -> "Перезапуск" to "Перезапуск сервисов…"
            UnlockerNotificationHelper.ACTION_RESTART_YT -> "YouTube" to "Перезапуск YouTube…"
            UnlockerNotificationHelper.ACTION_RESTART_TG -> "Telegram" to "Перезапуск Telegram…"
            else -> "Подключение" to "Применение настроек…"
        }
        UnlockerNotificationHelper.promoteToForeground(
            this,
            UnlockerVpnService::class.java,
            title,
            text,
        )
        UnlockerEngineManager.handleVpnCommand(this, action)
        return START_STICKY
    }

    override fun onRevoke() {
        UnlockerEngineManager.onVpnRevoked(applicationContext)
        super.onRevoke()
    }

    override fun onDestroy() {
        UnlockerEngineManager.onServiceDestroyed(this)
        super.onDestroy()
    }

    companion object {
        internal fun buildHevTunnelYaml(
            socksPort: Int,
            enableIpv6: Boolean,
            blockQuicIcmp: Boolean = false,
        ): String = buildString {
            appendLine("misc:")
            appendLine("  task-stack-size: 81920")
            appendLine("tunnel:")
            appendLine("  mtu: 8500")
            if (blockQuicIcmp) {
                appendLine("  block-quic: true")
            }
            if (enableIpv6) {
                appendLine("  ipv4: 10.10.10.10")
                appendLine("  ipv6: 'fd00::1'")
            }
            appendLine("socks5:")
            appendLine("  port: $socksPort")
            appendLine("  address: 127.0.0.1")
            appendLine("  udp: 'udp'")
        }
    }
}
