package com.unlocker.app.dpi

import android.content.Context
import java.io.File

data class ExtractedDpiAssets(
    val googleHostsFile: File,
    val generalHostsFile: File,
    val combinedHostsFile: File,
    val quicFakeFile: File,
    val tlsFakeFile: File,
)

object AssetExtractor {
    fun ensureExtracted(context: Context): ExtractedDpiAssets {
        val baseDir = File(context.filesDir, "dpi_assets").apply { mkdirs() }

        val googleFile = copyAsset(context, "lists/list-google.txt", File(baseDir, "list-google.txt"))
        val generalFile = copyAsset(context, "lists/list-general.txt", File(baseDir, "list-general.txt"))

        val combinedFile = File(baseDir, "list-combined.txt")
        val mergedDomains = buildSet {
            googleFile.readLines().forEach { addCleanHost(it) }
            generalFile.readLines().forEach { addCleanHost(it) }
            add("youtube.com")
            add("youtu.be")
            add("googlevideo.com")
            add("ytimg.com")
            add("i.ytimg.com")
            add("ggpht.com")
            add("yt3.ggpht.com")
            add("googleusercontent.com")
            add("gstatic.com")
            add("googleapis.com")
        }
        combinedFile.writeText(mergedDomains.joinToString("\n"))

        val quicFake = copyAsset(context, "blobs/quic_initial_www_google_com.bin", File(baseDir, "quic_google.bin"))
        val tlsFake = copyAsset(context, "blobs/tls_clienthello_www_google_com.bin", File(baseDir, "tls_google.bin"))

        return ExtractedDpiAssets(
            googleHostsFile = googleFile,
            generalHostsFile = generalFile,
            combinedHostsFile = combinedFile,
            quicFakeFile = quicFake,
            tlsFakeFile = tlsFake,
        )
    }

    private fun MutableSet<String>.addCleanHost(rawLine: String) {
        val clean = rawLine.trim().removePrefix("^").trim().lowercase()
        if (clean.isEmpty() || clean.startsWith("#")) return
        if (clean.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) {
            add(clean)
        }
    }

    private fun copyAsset(context: Context, assetPath: String, target: File): File {
        context.assets.open(assetPath).use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return target
    }
}
