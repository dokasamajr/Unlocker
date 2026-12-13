package com.unlocker.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

data class AppEntry(
    val packageName: String,
    val label: String,
    val isRecommendedTarget: Boolean,
)

object InstalledAppsScanner {
    val DEFAULT_TARGET_PACKAGES = listOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.vanced.android.youtube",
        "com.google.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "org.schabi.newpipe",
        "InfinityLoop1309.NewPipeEnhanced",
        "org.polymorphicshade.tubular",
        "com.github.libretube",
        "com.futo.platformplayer",
        "com.google.android.youtube.tv",
        "com.liskovsoft.smarttubetv.stable",
        "com.liskovsoft.smarttubetv.beta",
    )

    val QUICK_SUGGESTED_PACKAGES = DEFAULT_TARGET_PACKAGES + listOf(
        "com.android.chrome",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.opera.browser",
        "com.vivaldi.browser",
    )

    private val EXCLUDED_OWN_AND_LEGACY = setOf(
        "com.unlocker.app",
        "com.tgunlocker.app",
        "com.ytunlocker.app",
    )

    fun detectRecommendedPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val found = LinkedHashSet<String>()
        for (pkg in DEFAULT_TARGET_PACKAGES) {
            if (isPackageInstalled(pm, pkg)) {
                found.add(pkg)
            }
        }
        return found
    }

    fun loadSelectableApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val ownPkg = context.packageName
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        return apps.asSequence()
            .filter { info ->
                info.packageName != ownPkg &&
                    info.packageName !in EXCLUDED_OWN_AND_LEGACY &&
                    (pm.getLaunchIntentForPackage(info.packageName) != null ||
                        info.packageName in QUICK_SUGGESTED_PACKAGES ||
                        (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0)
            }
            .map { info ->
                val label = pm.getApplicationLabel(info).toString().ifBlank { info.packageName }
                AppEntry(
                    packageName = info.packageName,
                    label = label,
                    isRecommendedTarget = info.packageName in QUICK_SUGGESTED_PACKAGES,
                )
            }
            .sortedWith(
                compareByDescending<AppEntry> { it.isRecommendedTarget }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
            )
            .toList()
    }

    private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean {
        return try {
            pm.getApplicationInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
