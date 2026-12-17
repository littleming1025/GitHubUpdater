package com.github.updater.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.github.updater.model.TrackedApp

/** 扫描手机已安装的应用。 */
object AppScanner {

    data class InstalledApp(
        val packageName: String,
        val appName: String,
        val versionName: String,
        val versionCode: Long,
        val isSystem: Boolean
    )

    fun scan(context: Context, includeSystem: Boolean = false): List<InstalledApp> {
        val pm = context.packageManager
        val flags = if (includeSystem) 0 else PackageManager.GET_META_DATA
        val packages: List<PackageInfo> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        return packages.map { pkg ->
            val appInfo: ApplicationInfo? = pkg.applicationInfo
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            InstalledApp(
                packageName = pkg.packageName,
                appName = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: pkg.packageName,
                versionName = pkg.versionName ?: "",
                versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkg.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkg.versionCode.toLong()
                },
                isSystem = isSystem
            )
        }.sortedBy { it.appName.lowercase() }
    }

    fun toTracked(app: InstalledApp): TrackedApp = TrackedApp(
        packageName = app.packageName,
        appName = app.appName,
        currentVersion = app.versionName,
        currentVersionCode = app.versionCode
    )
}
