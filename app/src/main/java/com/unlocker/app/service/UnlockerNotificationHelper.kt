package com.unlocker.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import com.unlocker.app.R
import com.unlocker.app.ui.MainActivity
import com.unlocker.app.util.UptimeFormatter

object UnlockerNotificationHelper {
    const val CHANNEL_ID = "unlocker_main_channel"
    const val NOTIFICATION_ID = 4001

    const val ACTION_START = "com.unlocker.app.action.START"
    const val ACTION_STOP = "com.unlocker.app.action.STOP"
    const val ACTION_RESTART = "com.unlocker.app.action.RESTART"
    const val ACTION_RECONCILE = "com.unlocker.app.action.RECONCILE"
    const val ACTION_RESTART_YT = "com.unlocker.app.action.RESTART_YT"
    const val ACTION_RESTART_TG = "com.unlocker.app.action.RESTART_TG"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Статус Unlocker",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Состояние обхода YouTube и Telegram-прокси"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun promoteToForeground(
        service: Service,
        serviceClass: Class<out Service>,
        title: String,
        contentText: String,
    ) {
        ensureChannel(service)
        val notification = buildNotification(service, serviceClass, title, contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            service.startForeground(NOTIFICATION_ID, notification)
        }
    }

    fun updateNotification(
        context: Context,
        serviceClass: Class<out Service>,
        title: String,
        contentText: String,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(context, serviceClass, title, contentText))
    }

    fun formatStatusNotificationText(
        startedAtMs: Long?,
        ytLabel: String?,
        tgLabel: String?,
    ): String {
        val parts = mutableListOf<String>()
        if (startedAtMs != null) {
            val uptime = UptimeFormatter.formatUptime(System.currentTimeMillis() - startedAtMs)
            parts += "Аптайм: $uptime"
        }
        if (!ytLabel.isNullOrBlank()) {
            parts += "YT: $ytLabel"
        }
        if (!tgLabel.isNullOrBlank()) {
            parts += "TG: $tgLabel"
        }
        return if (parts.isEmpty()) "Unlocker активен" else parts.joinToString(" • ")
    }

    private fun buildNotification(
        context: Context,
        serviceClass: Class<out Service>,
        title: String,
        contentText: String,
    ): Notification {
        val stopIntent = Intent(context, serviceClass).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            context,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val restartIntent = Intent(context, serviceClass).apply {
            action = ACTION_RESTART
        }
        val restartPending = PendingIntent.getService(
            context,
            2,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unlocker_notif)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(buildMainActivityPendingIntent(context))
            .addAction(0, "Перезапуск", restartPending)
            .addAction(0, "Стоп", stopPending)
            .build()
    }

    fun buildMainActivityPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
