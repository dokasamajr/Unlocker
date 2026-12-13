package com.unlocker.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unlocker.app.data.AppThemeMode
import com.unlocker.app.data.UnlockerSettingsRepository
import com.unlocker.app.service.UnlockerController
import com.unlocker.app.service.UnlockerStateHolder
import com.unlocker.app.ui.theme.UnlockerTheme
import com.unlocker.app.util.AppLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var repo: UnlockerSettingsRepository
    private var batteryOptIgnoredState by mutableStateOf(true)
    private var externalStatusMessage by mutableStateOf<String?>(null)
    private var pendingTxtExportContent: String? = null
    private var pendingJsonExportContent: String? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            UnlockerController.start(this)
        } else {
            AppLogger.warn("Разрешение VPN не предоставлено пользователем")
            externalStatusMessage = "Для обхода YouTube нужно разрешение VPN"
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        proceedStartAfterNotificationCheck()
    }

    private val exportLogsTxtLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val content = pendingTxtExportContent
        pendingTxtExportContent = null
        if (uri != null && content != null) {
            writeTextToUri(uri, content, "Отчёт и логи сохранены (.txt)")
        }
    }

    private val exportProfilesJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val content = pendingJsonExportContent
        pendingJsonExportContent = null
        if (uri != null && content != null) {
            writeTextToUri(uri, content, "Профили экспортированы (.json)")
        }
    }

    private val importProfilesJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalStateException("Пустой файл")
                repo.importProfilesJson(json)
                    .onSuccess { count ->
                        externalStatusMessage = "Импортировано профилей: $count"
                    }
                    .onFailure { err ->
                        externalStatusMessage = err.message ?: "Ошибка импорта профилей"
                    }
            } catch (e: Exception) {
                externalStatusMessage = e.message ?: "Не удалось прочитать файл"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repo = UnlockerSettingsRepository.getInstance(applicationContext)
        refreshDeviceState()

        if (intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true) {
            intent.removeExtra(EXTRA_AUTO_START)
            startUnlockerWithPermissions()
        }

        setContent {
            val config by repo.config.collectAsStateWithLifecycle()
            val isDark = when (config.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
                onDispose {}
            }
            UnlockerTheme(
                themeMode = config.themeMode,
                dynamicColor = config.useDynamicColor,
            ) {
                UnlockerAppRoot(
                    context = this,
                    repo = repo,
                    batteryOptIgnored = batteryOptIgnoredState,
                    externalStatusMessage = externalStatusMessage,
                    onClearExternalStatus = { externalStatusMessage = null },
                    onRequestStart = { startUnlockerWithPermissions() },
                    onRequestBatteryOpt = { requestDisableBatteryOptimization() },
                    onExportLogsTxt = { content ->
                        pendingTxtExportContent = content
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        exportLogsTxtLauncher.launch("unlocker_report_$stamp.txt")
                    },
                    onExportProfilesJson = { content ->
                        pendingJsonExportContent = content
                        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                        exportProfilesJsonLauncher.launch("unlocker_profiles_$stamp.json")
                    },
                    onImportProfilesJson = {
                        importProfilesJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            intent.removeExtra(EXTRA_AUTO_START)
            startUnlockerWithPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDeviceState()
    }

    private fun refreshDeviceState() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        batteryOptIgnoredState = pm?.isIgnoringBatteryOptimizations(packageName) ?: true
        val netType = UnlockerController.detectActiveNetworkType(applicationContext)
        UnlockerController.handleNetworkTypeObserved(
            context = applicationContext,
            newNetType = netType,
            restartIfRunning = true,
            forceEvaluate = true,
        )
    }

    private fun startUnlockerWithPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        proceedStartAfterNotificationCheck()
    }

    private fun proceedStartAfterNotificationCheck() {
        val cfg = repo.config.value
        if (cfg.enableYouTube) {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                vpnPermissionLauncher.launch(prepareIntent)
                return
            }
        }
        UnlockerController.start(this)
    }

    @SuppressLint("BatteryLife")
    private fun requestDisableBatteryOptimization() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                externalStatusMessage = "Откройте настройки батареи вручную для Unlocker"
            }
        }
    }

    private fun writeTextToUri(uri: Uri, content: String, successMessage: String) {
        try {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
            externalStatusMessage = successMessage
        } catch (e: Exception) {
            externalStatusMessage = e.message ?: "Ошибка сохранения файла"
        }
    }

    companion object {
        const val EXTRA_AUTO_START = "com.unlocker.app.extra.AUTO_START"
    }
}
