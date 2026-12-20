package com.unlocker.app.data

import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.tgws.MtProtoConstants

enum class AppThemeMode(val id: String, val label: String) {
    DARK("dark", "Тёмная"),
    LIGHT("light", "Светлая"),
    SYSTEM("system", "Системная");

    companion object {
        fun fromId(id: String?): AppThemeMode = entries.firstOrNull { it.id == id } ?: DARK
    }
}

enum class ProfileIcon(val id: String, val label: String) {
    HOME("home", "Дом"),
    MOBILE("mobile", "Моб. сеть"),
    WORK("work", "Офис"),
    TRAVEL("travel", "Поездка"),
    STAR("star", "Избранный"),
    GAME("game", "Игры"),
    SHIELD("shield", "Защита"),
    BOLT("bolt", "Быстрый");

    companion object {
        fun fromId(id: String?): ProfileIcon = entries.firstOrNull { it.id == id } ?: HOME
    }
}

enum class NetworkAutoBind(val id: String, val label: String, val badge: String?) {
    MANUAL("manual", "Только вручную", null),
    WIFI("wifi", "Авто для Wi-Fi", "Авто Wi-Fi"),
    MOBILE("mobile", "Авто для моб. сети", "Авто Моб.");

    companion object {
        fun fromId(id: String?): NetworkAutoBind = entries.firstOrNull { it.id == id } ?: MANUAL
    }
}

enum class VpnRoutingMode(val id: String, val label: String) {
    WHITELIST("whitelist", "YouTube"),
    FULL_DEVICE("full_device", "Все приложения");

    companion object {
        fun fromId(id: String?): VpnRoutingMode = entries.firstOrNull { it.id == id } ?: WHITELIST
    }
}

enum class QuicMode(val id: String, val label: String, val description: String) {
    UDP_FAKE(
        id = "udp_fake",
        label = "UDP-фейки",
        description = "Отправка 6 фейковых пакетов quic_google.bin (лучшая совместимость)",
    ),
    ICMP_REJECT(
        id = "icmp_reject",
        label = "Сброс ICMP",
        description = "Мгновенный отказ UDP 443 (<1 мс) → откат YouTube на TCP",
    ),
    OFF(
        id = "off",
        label = "Выкл",
        description = "Не трогать QUIC (UDP 443 идёт напрямую)",
    );

    companion object {
        fun fromId(id: String?): QuicMode = entries.firstOrNull { it.id == id } ?: UDP_FAKE
    }
}

enum class TgChannelMode(val id: String, val label: String, val description: String) {
    AUTO("auto", "Авто", "Direct WS → Worker → CF Proxy"),
    DIRECT_FRONTING("direct_fronting", "Direct + Fronting", "Прямой Telegram WS через sprinthost.ru (быстрее на Wi-Fi)"),
    CF_WORKER("cf_worker", "CF Worker", "Сразу через ваш Cloudflare Worker"),
    CF_PROXY("cf_proxy", "CF Proxy", "Сразу через Cloudflare Proxy (лучше на моб. сети)");

    companion object {
        fun fromId(id: String?): TgChannelMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class TgPrivacyMode(val id: String, val label: String, val description: String) {
    PRIVATE("private", "Приватный", "Только Direct WS и свои прокси с TLS (без публичного пула)"),
    BALANCED("balanced", "Сбалансированный", "Публичный пул CF только по TLS:443 (при блокировке 16 КБ выберите «Максимальная совместимость»)"),
    MAXIMUM_COMPATIBILITY("maximum_compatibility", "Максимальная совместимость", "Публичный пул CF и порт 80 без TLS (обходит блокировку 16 КБ на Wi-Fi и моб. сетях)");

    companion object {
        fun fromId(id: String): TgPrivacyMode = entries.firstOrNull { it.id == id } ?: PRIVATE

        fun fromPreferences(id: String?, hasLegacySettings: Boolean): TgPrivacyMode {
            if (id != null) return fromId(id)
            return if (hasLegacySettings) MAXIMUM_COMPATIBILITY else BALANCED
        }
    }
}

data class YtProfileSettings(
    val strategy: DpiStrategy = DpiStrategy.S16_OOB_DROPSACK_TLSREC,
    val routingMode: VpnRoutingMode = VpnRoutingMode.WHITELIST,
    val whitelistedPackages: Set<String> = emptySet(),
    val quicMode: QuicMode = QuicMode.UDP_FAKE,
    val enableIpv6: Boolean = false,
    val dnsServer: String = "1.1.1.1",
    val customArgs: String = "",
    val socksPort: Int = 1080,
)

data class TgProfileSettings(
    val listenPort: Int = 1443,
    val channelMode: TgChannelMode = TgChannelMode.AUTO,
    val mediaViaCfOrWorker: Boolean = true,
    val workerDomainsRaw: String = "",
    val customCfProxyDomainsRaw: String = "",
    val enablePublicCfPool: Boolean = true,
    val disableSecurePort80: Boolean = false,
    val dcRedirectsRaw: String = MtProtoConstants.DEFAULT_DC_REDIRECTS_TEXT,
    val enableMiniByeDpi: Boolean = false,
    val miniDpiPreset: MiniDpiPreset = MiniDpiPreset.WIFI_OOB_DROPSACK,
    // Legacy profiles inherit the device policy. Profiles can only tighten it.
    val privacyMode: TgPrivacyMode? = null,
)

data class UnlockerProfile(
    val id: String,
    val name: String,
    val icon: ProfileIcon = ProfileIcon.HOME,
    val autoBind: NetworkAutoBind = NetworkAutoBind.MANUAL,
    val enableYouTube: Boolean = true,
    val enableTelegram: Boolean = true,
    val yt: YtProfileSettings = YtProfileSettings(),
    val tg: TgProfileSettings = TgProfileSettings(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun matchesConfig(cfg: UnlockerConfig): Boolean {
        return enableYouTube == cfg.enableYouTube &&
            enableTelegram == cfg.enableTelegram &&
            yt == cfg.yt &&
            tg == cfg.tg
    }
}

data class UnlockerConfig(
    val onboardingCompleted: Boolean = false,
    val expertMode: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val useDynamicColor: Boolean = false,
    val autoSwitchProfilesByNetwork: Boolean = false,
    val enableSoftWatchdog: Boolean = true,
    val enableYouTube: Boolean = true,
    val enableTelegram: Boolean = true,
    val activeProfileId: String? = null,
    val tgSecretHex: String,
    val yt: YtProfileSettings = YtProfileSettings(),
    val tg: TgProfileSettings = TgProfileSettings(),
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckAtMs: Long = 0L,
    val lastYtDiagReport: String = "",
    val lastTgDiagReport: String = "",
    val cachedCfDomains: List<String> = emptyList(),
    val cachedCfUpdatedAtMs: Long = 0L,
    val tgPrivacyMode: TgPrivacyMode = TgPrivacyMode.BALANCED,
    val showTgPrivacyMigration: Boolean = false,
) {
    val allowPublicCfPool: Boolean
        get() = tg.enablePublicCfPool && tgPrivacyMode != TgPrivacyMode.PRIVATE &&
            tg.privacyMode != TgPrivacyMode.PRIVATE

    val allowPlainWebSocket: Boolean
        get() = tgPrivacyMode == TgPrivacyMode.MAXIMUM_COMPATIBILITY &&
            (tg.privacyMode == null || tg.privacyMode == TgPrivacyMode.MAXIMUM_COMPATIBILITY)

    val deepLink: String
        get() = "tg://proxy?server=127.0.0.1&port=${tg.listenPort}&secret=dd$tgSecretHex"
}
