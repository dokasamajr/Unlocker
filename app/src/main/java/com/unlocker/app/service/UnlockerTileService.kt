package com.unlocker.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.ui.MainActivity

class UnlockerTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val runtime = UnlockerStateHolder.state.value
        val active = runtime.status == EngineStatus.RUNNING || runtime.status == EngineStatus.STARTING
        if (active) {
            UnlockerController.stop(this)
        } else if (UnlockerController.needsVpnPermission(this)) {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_AUTO_START, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    100,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } else {
            UnlockerController.start(this)
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val runtime = UnlockerStateHolder.state.value
        val repo = UnlockerSettingsRepository.getInstance(applicationContext)
        val cfg = repo.config.value
        val profileName = repo.profiles.value.firstOrNull { it.id == cfg.activeProfileId }?.name

        tile.state = when (runtime.status) {
            EngineStatus.RUNNING, EngineStatus.STARTING -> Tile.STATE_ACTIVE
            EngineStatus.STOPPED, EngineStatus.STOPPING, EngineStatus.ERROR -> {
                if (!cfg.enableYouTube && !cfg.enableTelegram) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
            }
        }
        tile.label = "Unlocker"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (runtime.status) {
                EngineStatus.RUNNING -> profileName ?: "Активно"
                EngineStatus.STARTING -> "Подключение…"
                EngineStatus.STOPPING -> "Остановка…"
                EngineStatus.ERROR -> "Ошибка"
                EngineStatus.STOPPED -> profileName ?: "Отключено"
            }
        }
        tile.updateTile()
    }
}
