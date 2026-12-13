package com.unlocker.app.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Standalone Telegram WS Proxy foreground service (no VPN tunnel required when YouTube bypass is off).
 */
class UnlockerProxyService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        UnlockerNotificationHelper.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == UnlockerNotificationHelper.ACTION_STOP) {
            UnlockerEngineManager.handleProxyCommand(this, action)
            return START_NOT_STICKY
        }

        val (title, text) = when (action) {
            UnlockerNotificationHelper.ACTION_RESTART,
            UnlockerNotificationHelper.ACTION_RESTART_TG -> "Перезапуск" to "Перезапуск Telegram-прокси…"
            else -> "Подключение" to "Запуск Telegram-прокси…"
        }
        UnlockerNotificationHelper.promoteToForeground(
            this,
            UnlockerProxyService::class.java,
            title,
            text,
        )
        UnlockerEngineManager.handleProxyCommand(this, action)
        return START_STICKY
    }

    override fun onDestroy() {
        UnlockerEngineManager.onServiceDestroyed(this)
        super.onDestroy()
    }
}
