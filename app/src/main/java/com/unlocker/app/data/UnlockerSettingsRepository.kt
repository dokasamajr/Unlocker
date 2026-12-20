package com.unlocker.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import com.unlocker.app.dpi.DpiStrategy
import com.unlocker.app.nativebridge.MiniDpiPreset
import com.unlocker.app.tgws.MtProtoConstants
import com.unlocker.app.tgws.MtProtoCrypto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

class UnlockerSettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("unlocker_unified_prefs", Context.MODE_PRIVATE)
    private val proxySecretFile = AtomicFile(File(appContext.noBackupFilesDir, "tg_proxy_secret"))

    private val lock = Any()

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<UnlockerProfile>> = _profiles.asStateFlow()

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<UnlockerConfig> = _config.asStateFlow()

    private fun loadProfiles(): List<UnlockerProfile> {
        val raw = prefs.getString(KEY_PROFILES_JSON, null) ?: return emptyList()
        return ProfileJsonCodec.decodeProfilesJson(raw).getOrElse { emptyList() }
    }

    private fun loadConfig(): UnlockerConfig {
        val initialized = prefs.getBoolean(KEY_INITIALIZED_APPS, false)
        val savedApps = prefs.getStringSet(KEY_YT_WHITELIST, null)?.toSet()
        val initialApps = if (!initialized || savedApps == null) {
            val detected = InstalledAppsScanner.detectRecommendedPackages(appContext)
            prefs.edit()
                .putStringSet(KEY_YT_WHITELIST, detected)
                .putBoolean(KEY_INITIALIZED_APPS, true)
                .apply()
            detected
        } else {
            savedApps
        }

        val secret = loadProxySecret()

        val yt = YtProfileSettings(
            strategy = DpiStrategy.fromId(prefs.getString(KEY_YT_STRATEGY, DpiStrategy.S16_OOB_DROPSACK_TLSREC.id)),
            routingMode = VpnRoutingMode.fromId(prefs.getString(KEY_YT_ROUTING, null)),
            whitelistedPackages = initialApps,
            quicMode = QuicMode.fromId(prefs.getString(KEY_YT_QUIC, QuicMode.UDP_FAKE.id)),
            enableIpv6 = prefs.getBoolean(KEY_YT_IPV6, false),
            dnsServer = prefs.getString(KEY_YT_DNS, "1.1.1.1") ?: "1.1.1.1",
            customArgs = prefs.getString(KEY_YT_CUSTOM_ARGS, "") ?: "",
            socksPort = prefs.getInt(KEY_YT_PORT, 1080).coerceIn(1024, 65535),
        )

        val tg = TgProfileSettings(
            listenPort = prefs.getInt(KEY_TG_PORT, 1443).coerceIn(1024, 65535),
            channelMode = TgChannelMode.fromId(prefs.getString(KEY_TG_MODE, null)),
            privacyMode = prefs.getString(KEY_TG_PROFILE_PRIVACY, null)?.let { TgPrivacyMode.fromId(it) },
            mediaViaCfOrWorker = prefs.getBoolean(KEY_TG_MEDIA_CF, true),
            workerDomainsRaw = prefs.getString(KEY_TG_WORKERS, "") ?: "",
            customCfProxyDomainsRaw = prefs.getString(KEY_TG_CUSTOM_CF, "") ?: "",
            enablePublicCfPool = prefs.getBoolean(KEY_TG_PUBLIC_CF, true),
            disableSecurePort80 = prefs.getBoolean(KEY_TG_PORT_80, false),
            dcRedirectsRaw = prefs.getString(KEY_TG_DC_REDIRECTS, MtProtoConstants.DEFAULT_DC_REDIRECTS_TEXT)
                ?: MtProtoConstants.DEFAULT_DC_REDIRECTS_TEXT,
            enableMiniByeDpi = prefs.getBoolean(KEY_TG_MINI_DPI, false),
            miniDpiPreset = MiniDpiPreset.fromId(prefs.getString(KEY_TG_MINI_PRESET, null)),
        )

        val cachedCfRaw = prefs.getString(KEY_CACHED_CF_DOMAINS, "") ?: ""
        val cachedCf = cachedCfRaw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

        return UnlockerConfig(
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            tgPrivacyMode = TgPrivacyMode.fromPreferences(
                id = prefs.getString(KEY_TG_PRIVACY, null),
                hasLegacySettings = prefs.contains(KEY_TG_MODE),
            ),
            showTgPrivacyMigration = prefs.getBoolean(
                KEY_TG_PRIVACY_NOTICE,
                prefs.contains(KEY_TG_MODE) && !prefs.contains(KEY_TG_PRIVACY),
            ),
            expertMode = prefs.getBoolean(KEY_EXPERT_MODE, false),
            themeMode = AppThemeMode.fromId(prefs.getString(KEY_THEME_MODE, null)),
            useDynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false),
            autoSwitchProfilesByNetwork = prefs.getBoolean(KEY_AUTO_SWITCH_NET, false),
            enableSoftWatchdog = prefs.getBoolean(KEY_SOFT_WATCHDOG, true),
            enableYouTube = prefs.getBoolean(KEY_ENABLE_YT, true),
            enableTelegram = prefs.getBoolean(KEY_ENABLE_TG, true),
            activeProfileId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null),
            tgSecretHex = secret,
            yt = yt,
            tg = tg,
            autoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
            lastUpdateCheckAtMs = prefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L),
            lastYtDiagReport = prefs.getString(KEY_LAST_YT_REPORT, "") ?: "",
            lastTgDiagReport = prefs.getString(KEY_LAST_TG_REPORT, "") ?: "",
            cachedCfDomains = cachedCf,
            cachedCfUpdatedAtMs = prefs.getLong(KEY_CACHED_CF_AT, 0L),
        )
    }

    private fun loadProxySecret(): String {
        val stored = try {
            proxySecretFile.readFully().toString(Charsets.UTF_8)
        } catch (_: FileNotFoundException) {
            null
        }
        val candidate = stored ?: prefs.getString(KEY_TG_SECRET_HEX, null)
        val secret = candidate?.takeIf(MtProtoCrypto::isValidSecretHex)
            ?.let(MtProtoCrypto::normalizeSecretHex) ?: MtProtoCrypto.generateRandomSecretHex()
        if (stored != secret) writeProxySecret(secret)
        if (prefs.contains(KEY_TG_SECRET_HEX)) prefs.edit().remove(KEY_TG_SECRET_HEX).apply()
        return secret
    }

    private fun writeProxySecret(secret: String) {
        val output = proxySecretFile.startWrite()
        try {
            output.write(secret.toByteArray(Charsets.UTF_8))
            proxySecretFile.finishWrite(output)
        } catch (e: Exception) {
            proxySecretFile.failWrite(output)
            throw e
        }
    }

    fun update(transform: (UnlockerConfig) -> UnlockerConfig): UnlockerConfig {
        synchronized(lock) {
            val rawNext = transform(_config.value)
            val safeSecret = if (MtProtoCrypto.isValidSecretHex(rawNext.tgSecretHex)) {
                MtProtoCrypto.normalizeSecretHex(rawNext.tgSecretHex)
            } else {
                _config.value.tgSecretHex
            }
            val next = rawNext.copy(
                tgSecretHex = safeSecret,
                yt = rawNext.yt.copy(socksPort = rawNext.yt.socksPort.coerceIn(1024, 65535)),
                tg = rawNext.tg.copy(listenPort = rawNext.tg.listenPort.coerceIn(1024, 65535)),
            )
            if (next.tgSecretHex != _config.value.tgSecretHex) writeProxySecret(next.tgSecretHex)
            persistConfigLocked(next)
            _config.value = next
            return next
        }
    }

    fun createProfileFromCurrent(
        name: String,
        icon: ProfileIcon,
        autoBind: NetworkAutoBind,
    ): UnlockerProfile {
        synchronized(lock) {
            val cfg = _config.value
            val cleanName = name.trim().ifBlank { "Профиль ${_profiles.value.size + 1}" }
            val newProfile = UnlockerProfile(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                icon = icon,
                autoBind = autoBind,
                enableYouTube = cfg.enableYouTube,
                enableTelegram = cfg.enableTelegram,
                yt = cfg.yt,
                tg = cfg.tg,
                updatedAtMs = System.currentTimeMillis(),
            )
            val updatedProfiles = _profiles.value + newProfile
            persistProfilesLocked(updatedProfiles)
            _profiles.value = updatedProfiles

            val nextCfg = cfg.copy(activeProfileId = newProfile.id)
            persistConfigLocked(nextCfg)
            _config.value = nextCfg
            return newProfile
        }
    }

    fun completeOnboarding(
        enableYouTube: Boolean,
        enableTelegram: Boolean,
        profileName: String,
        icon: ProfileIcon,
        autoBind: NetworkAutoBind,
    ): UnlockerProfile {
        synchronized(lock) {
            val cfg = _config.value.copy(
                onboardingCompleted = true,
                enableYouTube = enableYouTube,
                enableTelegram = enableTelegram,
            )
            val newProfile = UnlockerProfile(
                id = UUID.randomUUID().toString(),
                name = profileName.trim().ifBlank { "Мой профиль" },
                icon = icon,
                autoBind = autoBind,
                enableYouTube = enableYouTube,
                enableTelegram = enableTelegram,
                yt = cfg.yt,
                tg = cfg.tg,
                updatedAtMs = System.currentTimeMillis(),
            )
            val updatedProfiles = _profiles.value + newProfile
            persistProfilesLocked(updatedProfiles)
            _profiles.value = updatedProfiles

            val finalCfg = cfg.copy(activeProfileId = newProfile.id)
            persistConfigLocked(finalCfg)
            _config.value = finalCfg
            return newProfile
        }
    }

    fun applyProfile(profileId: String): UnlockerProfile? {
        synchronized(lock) {
            val target = _profiles.value.firstOrNull { it.id == profileId } ?: return null
            val current = _config.value
            // Keep existing detected apps if imported profile had empty whitelist
            val mergedWhitelist = target.yt.whitelistedPackages.ifEmpty { current.yt.whitelistedPackages }
            val nextCfg = current.copy(
                enableYouTube = target.enableYouTube,
                enableTelegram = target.enableTelegram,
                activeProfileId = target.id,
                yt = target.yt.copy(whitelistedPackages = mergedWhitelist),
                tg = target.tg,
            )
            persistConfigLocked(nextCfg)
            _config.value = nextCfg
            return target
        }
    }

    fun overwriteProfileWithCurrent(profileId: String): UnlockerProfile? {
        synchronized(lock) {
            val cfg = _config.value
            var updatedItem: UnlockerProfile? = null
            val nextList = _profiles.value.map { p ->
                if (p.id == profileId) {
                    p.copy(
                        enableYouTube = cfg.enableYouTube,
                        enableTelegram = cfg.enableTelegram,
                        yt = cfg.yt,
                        tg = cfg.tg,
                        updatedAtMs = System.currentTimeMillis(),
                    ).also { updatedItem = it }
                } else {
                    p
                }
            }
            if (updatedItem == null) return null
            persistProfilesLocked(nextList)
            _profiles.value = nextList
            return updatedItem
        }
    }

    fun duplicateProfile(profileId: String): UnlockerProfile? {
        synchronized(lock) {
            val source = _profiles.value.firstOrNull { it.id == profileId } ?: return null
            val copy = source.copy(
                id = UUID.randomUUID().toString(),
                name = "${source.name} (копия)",
                autoBind = NetworkAutoBind.MANUAL,
                updatedAtMs = System.currentTimeMillis(),
            )
            val nextList = _profiles.value + copy
            persistProfilesLocked(nextList)
            _profiles.value = nextList
            return copy
        }
    }

    fun updateProfileMeta(
        profileId: String,
        name: String,
        icon: ProfileIcon,
        autoBind: NetworkAutoBind,
    ): UnlockerProfile? {
        synchronized(lock) {
            val cleanName = name.trim().ifBlank { return null }
            var updatedItem: UnlockerProfile? = null
            val nextList = _profiles.value.map { p ->
                if (p.id == profileId) {
                    p.copy(
                        name = cleanName,
                        icon = icon,
                        autoBind = autoBind,
                        updatedAtMs = System.currentTimeMillis(),
                    ).also { updatedItem = it }
                } else {
                    p
                }
            }
            if (updatedItem == null) return null
            persistProfilesLocked(nextList)
            _profiles.value = nextList
            return updatedItem
        }
    }

    fun deleteProfile(profileId: String): Boolean {
        synchronized(lock) {
            val before = _profiles.value
            val nextList = before.filterNot { it.id == profileId }
            if (nextList.size == before.size) return false
            persistProfilesLocked(nextList)
            _profiles.value = nextList

            if (_config.value.activeProfileId == profileId) {
                val nextCfg = _config.value.copy(activeProfileId = null)
                persistConfigLocked(nextCfg)
                _config.value = nextCfg
            }
            return true
        }
    }

    fun restoreProfile(profile: UnlockerProfile, restoreAsActive: Boolean) {
        synchronized(lock) {
            if (_profiles.value.none { it.id == profile.id }) {
                val nextList = _profiles.value + profile
                persistProfilesLocked(nextList)
                _profiles.value = nextList
            }
            if (restoreAsActive) {
                val nextCfg = _config.value.copy(activeProfileId = profile.id)
                persistConfigLocked(nextCfg)
                _config.value = nextCfg
            }
        }
    }

    fun exportProfilesJson(profileIds: Set<String>? = null): String {
        val current = _profiles.value
        val target = if (profileIds == null) current else current.filter { it.id in profileIds }
        return ProfileJsonCodec.encodeProfilesJson(target)
    }

    fun importProfilesJson(json: String): Result<Int> {
        val decodedResult = ProfileJsonCodec.decodeProfilesJson(json)
        val imported = decodedResult.getOrElse { return Result.failure(it) }
        if (imported.isEmpty()) {
            return Result.failure(IllegalArgumentException("В файле нет ни одного профиля"))
        }
        synchronized(lock) {
            var workingList = _profiles.value.toMutableList()
            val usedIds = workingList.map { it.id }.toMutableSet()

            for (rawProfile in imported) {
                val finalId = if (usedIds.add(rawProfile.id)) {
                    rawProfile.id
                } else {
                    UUID.randomUUID().toString().also { usedIds.add(it) }
                }
                workingList.add(
                    rawProfile.copy(
                        id = finalId,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                )
            }
            persistProfilesLocked(workingList)
            _profiles.value = workingList
        }
        return Result.success(imported.size)
    }

    fun findAutoProfilesForNetwork(isWifi: Boolean, isMobile: Boolean): List<UnlockerProfile> {
        val targetBind = when {
            isWifi -> NetworkAutoBind.WIFI
            isMobile -> NetworkAutoBind.MOBILE
            else -> return emptyList()
        }
        return _profiles.value.filter { it.autoBind == targetBind }
    }

    fun findAutoProfileForNetwork(isWifi: Boolean, isMobile: Boolean): UnlockerProfile? =
        findAutoProfilesForNetwork(isWifi, isMobile).firstOrNull()

    fun updateCachedCfDomains(domains: List<String>) {
        update {
            it.copy(
                cachedCfDomains = domains,
                cachedCfUpdatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    private fun persistProfilesLocked(list: List<UnlockerProfile>) {
        val json = ProfileJsonCodec.encodeProfilesJson(list)
        prefs.edit().putString(KEY_PROFILES_JSON, json).apply()
    }

    private fun persistConfigLocked(cfg: UnlockerConfig) {
        prefs.edit()
            .putBoolean(KEY_ONBOARDING_DONE, cfg.onboardingCompleted)
            .putBoolean(KEY_EXPERT_MODE, cfg.expertMode)
            .putString(KEY_THEME_MODE, cfg.themeMode.id)
            .putBoolean(KEY_DYNAMIC_COLOR, cfg.useDynamicColor)
            .putBoolean(KEY_AUTO_SWITCH_NET, cfg.autoSwitchProfilesByNetwork)
            .putBoolean(KEY_SOFT_WATCHDOG, cfg.enableSoftWatchdog)
            .putBoolean(KEY_ENABLE_YT, cfg.enableYouTube)
            .putBoolean(KEY_ENABLE_TG, cfg.enableTelegram)
            .putString(KEY_ACTIVE_PROFILE_ID, cfg.activeProfileId)
            .putString(KEY_YT_STRATEGY, cfg.yt.strategy.id)
            .putString(KEY_YT_ROUTING, cfg.yt.routingMode.id)
            .putStringSet(KEY_YT_WHITELIST, cfg.yt.whitelistedPackages)
            .putString(KEY_YT_QUIC, cfg.yt.quicMode.id)
            .putBoolean(KEY_YT_IPV6, cfg.yt.enableIpv6)
            .putString(KEY_YT_DNS, cfg.yt.dnsServer)
            .putString(KEY_YT_CUSTOM_ARGS, cfg.yt.customArgs)
            .putInt(KEY_YT_PORT, cfg.yt.socksPort)
            .putInt(KEY_TG_PORT, cfg.tg.listenPort)
            .putString(KEY_TG_MODE, cfg.tg.channelMode.id)
            .putString(KEY_TG_PRIVACY, cfg.tgPrivacyMode.id)
            .putBoolean(KEY_TG_PRIVACY_NOTICE, cfg.showTgPrivacyMigration)
            .putString(KEY_TG_PROFILE_PRIVACY, cfg.tg.privacyMode?.id)
            .putBoolean(KEY_TG_MEDIA_CF, cfg.tg.mediaViaCfOrWorker)
            .putString(KEY_TG_WORKERS, cfg.tg.workerDomainsRaw)
            .putString(KEY_TG_CUSTOM_CF, cfg.tg.customCfProxyDomainsRaw)
            .putBoolean(KEY_TG_PUBLIC_CF, cfg.tg.enablePublicCfPool)
            .putBoolean(KEY_TG_PORT_80, cfg.tg.disableSecurePort80)
            .putString(KEY_TG_DC_REDIRECTS, cfg.tg.dcRedirectsRaw)
            .putBoolean(KEY_TG_MINI_DPI, cfg.tg.enableMiniByeDpi)
            .putString(KEY_TG_MINI_PRESET, cfg.tg.miniDpiPreset.id)
            .putBoolean(KEY_AUTO_CHECK_UPDATES, cfg.autoCheckUpdates)
            .putLong(KEY_LAST_UPDATE_CHECK_AT, cfg.lastUpdateCheckAtMs)
            .putString(KEY_LAST_YT_REPORT, cfg.lastYtDiagReport)
            .putString(KEY_LAST_TG_REPORT, cfg.lastTgDiagReport)
            .putString(KEY_CACHED_CF_DOMAINS, cfg.cachedCfDomains.joinToString("\n"))
            .putLong(KEY_CACHED_CF_AT, cfg.cachedCfUpdatedAtMs)
            .apply()
    }

    companion object {
        private const val KEY_INITIALIZED_APPS = "initialized_apps"
        private const val KEY_PROFILES_JSON = "profiles_json"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_EXPERT_MODE = "expert_mode"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_AUTO_SWITCH_NET = "auto_switch_net"
        private const val KEY_SOFT_WATCHDOG = "soft_watchdog"
        private const val KEY_ENABLE_YT = "enable_yt"
        private const val KEY_ENABLE_TG = "enable_tg"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_TG_SECRET_HEX = "tg_secret_hex"

        private const val KEY_YT_STRATEGY = "yt_strategy"
        private const val KEY_YT_ROUTING = "yt_routing"
        private const val KEY_YT_WHITELIST = "yt_whitelist"
        private const val KEY_YT_QUIC = "yt_quic"
        private const val KEY_YT_IPV6 = "yt_ipv6"
        private const val KEY_YT_DNS = "yt_dns"
        private const val KEY_YT_CUSTOM_ARGS = "yt_custom_args"
        private const val KEY_YT_PORT = "yt_port"

        private const val KEY_TG_PORT = "tg_port"
        private const val KEY_TG_MODE = "tg_mode"
        private const val KEY_TG_PRIVACY = "tg_privacy"
        private const val KEY_TG_PRIVACY_NOTICE = "tg_privacy_notice"
        private const val KEY_TG_PROFILE_PRIVACY = "tg_profile_privacy"
        private const val KEY_TG_MEDIA_CF = "tg_media_cf"
        private const val KEY_TG_WORKERS = "tg_workers"
        private const val KEY_TG_CUSTOM_CF = "tg_custom_cf"
        private const val KEY_TG_PUBLIC_CF = "tg_public_cf"
        private const val KEY_TG_PORT_80 = "tg_port_80"
        private const val KEY_TG_DC_REDIRECTS = "tg_dc_redirects"
        private const val KEY_TG_MINI_DPI = "tg_mini_dpi"
        private const val KEY_TG_MINI_PRESET = "tg_mini_preset"

        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_LAST_UPDATE_CHECK_AT = "last_update_check_at"
        private const val KEY_LAST_YT_REPORT = "last_yt_report"
        private const val KEY_LAST_TG_REPORT = "last_tg_report"
        private const val KEY_CACHED_CF_DOMAINS = "cached_cf_domains"
        private const val KEY_CACHED_CF_AT = "cached_cf_at"

        val DNS_CHOICES = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "system")

        @Volatile
        private var instance: UnlockerSettingsRepository? = null

        fun getInstance(context: Context): UnlockerSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: UnlockerSettingsRepository(context).also { instance = it }
            }
        }
    }
}
