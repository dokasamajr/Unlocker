package com.unlocker.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.unlocker.app.BuildConfig
import com.unlocker.app.data.ProfileJsonCodec
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val body: String,
    val apkUrl: String,
    val expectedSha256: String?,
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

object GitHubUpdater {
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private val sha256HexRegex = Regex("\\b([a-fA-F0-9]{64})\\b")

    fun shouldAutoCheck(
        autoCheckEnabled: Boolean,
        lastCheckedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        intervalMs: Long = AUTO_CHECK_INTERVAL_MS,
    ): Boolean = autoCheckEnabled && (lastCheckedAtMs <= 0L || (nowMs - lastCheckedAtMs) >= intervalMs)

    fun isAllowedDownloadUrl(url: String): Boolean =
        url.trim().startsWith("https://", ignoreCase = true)

    fun isNewerVersion(current: String, latestTag: String): Boolean {
        val curParts = parseVersionParts(current)
        val newParts = parseVersionParts(latestTag)
        if (curParts.isEmpty() || newParts.isEmpty()) return false
        val maxLen = maxOf(curParts.size, newParts.size)
        for (i in 0 until maxLen) {
            val c = curParts.getOrElse(i) { 0 }
            val n = newParts.getOrElse(i) { 0 }
            if (n > c) return true
            if (n < c) return false
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (clean.isEmpty()) return emptyList()
        return clean.split('.').mapNotNull { it.trim().toIntOrNull() }
    }

    fun checkLatestRelease(
        repoSlug: String,
        currentVersion: String,
        includeApk: Boolean = BuildConfig.ENABLE_APK_UPDATES,
    ): UpdateCheckResult {
        val cleanRepo = repoSlug.trim().removePrefix("https://github.com/").trim('/')
        if (!cleanRepo.contains('/') || cleanRepo.split('/').size != 2) {
            return UpdateCheckResult.Error("Укажите репозиторий в формате owner/repo")
        }

        return try {
            val apiUrl = URL("https://api.github.com/repos/$cleanRepo/releases/latest")
            val conn = (apiUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Unlocker-Android/$currentVersion")
            }
            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                conn.disconnect()
                if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    return UpdateCheckResult.Error("Релизы на GitHub пока не опубликованы")
                }
                return UpdateCheckResult.Error("GitHub API вернул HTTP $code")
            }
            conn.disconnect()

            val obj = ProfileJsonCodec.parseJsonObject(text)
                ?: return UpdateCheckResult.Error("Не удалось разобрать ответ GitHub API")

            val tagName = (obj["tag_name"] as? String)?.trim().orEmpty()
            val title = (obj["name"] as? String)?.trim().orEmpty().ifEmpty { tagName }
            val body = (obj["body"] as? String).orEmpty()

            if (!isNewerVersion(currentVersion, tagName)) {
                return UpdateCheckResult.UpToDate(currentVersion)
            }
            if (!includeApk) {
                return UpdateCheckResult.UpdateAvailable(ReleaseInfo(tagName, title, body, "", null))
            }

            val assets = (obj["assets"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
            val apkAssets = assets.filter {
                val name = (it["name"] as? String).orEmpty()
                name.endsWith(".apk", ignoreCase = true)
            }
            val apkAsset = apkAssets.firstOrNull {
                val name = (it["name"] as? String).orEmpty().lowercase()
                name.contains("unlocker") || name.contains("universal")
            } ?: apkAssets.firstOrNull()

            val apkName = (apkAsset?.get("name") as? String).orEmpty()
            val apkUrl = (apkAsset?.get("browser_download_url") as? String).orEmpty()
            if (apkUrl.isEmpty()) {
                return UpdateCheckResult.Error("В релизе $tagName не найден .apk файл")
            }
            if (!isAllowedDownloadUrl(apkUrl)) {
                return UpdateCheckResult.Error("Небезопасная ссылка на APK в релизе $tagName")
            }

            val exactShaAsset = assets.firstOrNull {
                val name = (it["name"] as? String).orEmpty()
                apkName.isNotEmpty() && name.equals("$apkName.sha256", ignoreCase = true)
            }
            val fallbackShaAsset = assets.firstOrNull {
                val name = (it["name"] as? String).orEmpty()
                name.endsWith(".sha256", ignoreCase = true)
            }
            val shaAssetUrl = ((exactShaAsset ?: fallbackShaAsset)?.get("browser_download_url") as? String)
                ?.takeIf { isAllowedDownloadUrl(it) }

            val expectedSha = if (!shaAssetUrl.isNullOrBlank()) {
                fetchSha256Text(shaAssetUrl) ?: extractSha256FromBody(body)
            } else {
                extractSha256FromBody(body)
            }

            UpdateCheckResult.UpdateAvailable(
                ReleaseInfo(
                    tagName = tagName,
                    title = title,
                    body = body,
                    apkUrl = apkUrl,
                    expectedSha256 = expectedSha,
                )
            )
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun extractSha256FromBody(body: String): String? =
        sha256HexRegex.find(body)?.groupValues?.getOrNull(1)?.lowercase()

    private fun fetchSha256Text(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Unlocker-Android")
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            sha256HexRegex.find(text)?.groupValues?.getOrNull(1)?.lowercase()
        } catch (_: Exception) {
            null
        }
    }

    fun downloadAndVerifyApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (Float) -> Unit,
    ): Result<Intent> = runCatching {
        check(BuildConfig.ENABLE_APK_UPDATES) { "Установка обновлений отключена в этой сборке" }
        require(isAllowedDownloadUrl(release.apkUrl)) { "Небезопасная ссылка загрузки APK" }
        val expected = release.expectedSha256?.takeIf { sha256HexRegex.matches(it) }
            ?: throw SecurityException("В релизе отсутствует контрольная сумма SHA-256 APK")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles { file ->
            file.name.startsWith("unlocker-update-") && file.name.endsWith(".apk")
        }?.forEach { it.delete() }
        val targetFile = File.createTempFile("unlocker-update-", ".apk", updatesDir)
        try {
            val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "Unlocker-Android")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                val code = conn.responseCode
                check(code in 200..299) { "Ошибка загрузки APK: HTTP $code" }
                val totalBytes = conn.contentLengthLong
                check(totalBytes <= MAX_APK_BYTES) { "APK превышает допустимый размер" }
                conn.inputStream.use { input ->
                    targetFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            check(downloaded <= MAX_APK_BYTES) { "APK превышает допустимый размер" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (totalBytes > 0) {
                                onProgress((downloaded.toFloat() / totalBytes).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            if (!expected.equals(actual, ignoreCase = true)) {
                throw SecurityException("Не совпала контрольная сумма SHA-256 APK")
            }
            verifyPackage(context, targetFile)
            val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val installer = context.packageManager.resolveActivity(
                installIntent,
                PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY,
            )
                ?: throw IllegalStateException("Системный установщик APK недоступен")
            installIntent.setPackage(installer.activityInfo.packageName)
        } catch (e: Exception) {
            targetFile.delete()
            throw e
        }
    }

    private const val MAX_APK_BYTES = 256L * 1024 * 1024

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, apk: File) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val candidate = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw SecurityException("Не удалось прочитать пакет обновления")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (candidate.packageName != installed.packageName || versionCode(candidate) <= versionCode(installed)) {
            throw SecurityException("APK должен содержать более новую версию установленного пакета")
        }
        val trusted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val current = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
            val next = candidate.signingInfo
            current.isNotEmpty() && next != null && (
                current == next.apkContentsSigners.orEmpty().toSet() ||
                    (current.size == 1 && !next.hasMultipleSigners() &&
                        current.single() in next.signingCertificateHistory.orEmpty())
                )
        } else {
            val current = installed.signatures.orEmpty().toSet()
            current.isNotEmpty() && current == candidate.signatures.orEmpty().toSet()
        }
        if (!trusted) throw SecurityException("Подпись APK несовместима с установленным приложением")
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
}
