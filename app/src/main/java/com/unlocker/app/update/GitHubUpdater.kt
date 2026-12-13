package com.unlocker.app.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.unlocker.app.data.ProfileJsonCodec
import com.unlocker.app.util.AppLogger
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

    fun checkLatestRelease(repoSlug: String, currentVersion: String): UpdateCheckResult {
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
        require(isAllowedDownloadUrl(release.apkUrl)) { "Небезопасная ссылка загрузки APK" }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "unlocker-update.apk")
        if (targetFile.exists()) targetFile.delete()

        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Unlocker-Android")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("Ошибка загрузки APK: HTTP $code")
        }

        val totalBytes = conn.contentLengthLong
        val digest = MessageDigest.getInstance("SHA-256")
        var downloaded = 0L

        conn.inputStream.use { inp ->
            targetFile.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                    downloaded += n
                    if (totalBytes > 0L) {
                        onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
        }
        conn.disconnect()

        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val expected = release.expectedSha256
        if (!expected.isNullOrBlank() && !expected.equals(actualSha256, ignoreCase = true)) {
            targetFile.delete()
            throw SecurityException("Не совпала контрольная сумма SHA-256 APK")
        }

        AppLogger.info("APK обновления загружен (${downloaded / 1024} КБ, sha256=${actualSha256.take(12)}…)")
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile,
        )
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
