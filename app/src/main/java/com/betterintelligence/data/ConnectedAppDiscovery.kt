package com.betterintelligence.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.betterintelligence.BuildConfig
import com.betterintelligence.ipc.LocalAiCaller
import com.betterintelligence.ipc.LocalAiCoreService

internal const val ACTION_CLIENT_DISCOVERY = "${BuildConfig.APPLICATION_ID}.ACTION_CLIENT_DISCOVERY"

internal data class InstalledClientInfo(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean,
    val declaresPermission: Boolean,
    val signerDigest: String?,
)

internal data class EnrolledAppHealth(
    val packageName: String,
    val isInstalledOrVisible: Boolean,
    val isSystemApp: Boolean,
    val declaresPermission: Boolean,
    val signatureChanged: Boolean,
    val currentSignerDigest: String?,
)

internal data class ConnectedAppsSnapshot(
    val refreshing: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val enrolledHealth: Map<String, EnrolledAppHealth> = emptyMap(),
    val detectedApps: List<InstalledClientInfo> = emptyList(),
    val connectedSystemCount: Int = 0,
    val detectedSystemCount: Int = 0,
)

/**
 * Inspects visible installed apps and preinstalled Android system apps without
 * requiring QUERY_ALL_PACKAGES or mutating existing policy approvals.
 */
internal object ConnectedAppDiscovery {

    fun inspectPackage(context: Context, packageName: String): InstalledClientInfo? {
        val manager = context.packageManager
        val info = runCatching {
            manager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        }.getOrNull() ?: return null
        val appInfo = info.applicationInfo ?: return null
        val isSystemApp = (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        val declaresPermission = info.requestedPermissions.orEmpty().contains(LocalAiCoreService.PERMISSION_BIND)
        val label = runCatching { manager.getApplicationLabel(appInfo).toString() }
            .getOrNull()
            ?.trim()
            .orEmpty()
            .ifBlank { packageName }
        val signer = LocalAiCaller.signer(context, packageName)
        return InstalledClientInfo(
            packageName = packageName,
            appName = label,
            isSystemApp = isSystemApp,
            declaresPermission = declaresPermission,
            signerDigest = signer,
        )
    }

    @Suppress("DEPRECATION")
    fun scanVisibleCompatibleApps(context: Context): List<InstalledClientInfo> {
        val pm = context.packageManager
        val ownPackage = context.packageName
        val candidates = LinkedHashSet<String>()

        runCatching { pm.getInstalledPackages(PackageManager.GET_PERMISSIONS) }
            .getOrDefault(emptyList())
            .forEach { pkgInfo ->
                if (pkgInfo.packageName != ownPackage &&
                    pkgInfo.requestedPermissions.orEmpty().contains(LocalAiCoreService.PERMISSION_BIND)
                ) {
                    candidates += pkgInfo.packageName
                }
            }

        runCatching { pm.queryIntentServices(Intent("android.view.InputMethod"), 0) }
            .getOrDefault(emptyList())
            .mapNotNull { it.serviceInfo?.packageName }
            .filterTo(candidates) { it != ownPackage }

        runCatching { pm.queryIntentServices(Intent(ACTION_CLIENT_DISCOVERY), 0) }
            .getOrDefault(emptyList())
            .mapNotNull { it.serviceInfo?.packageName }
            .filterTo(candidates) { it != ownPackage }

        runCatching { pm.queryIntentActivities(Intent(ACTION_CLIENT_DISCOVERY), 0) }
            .getOrDefault(emptyList())
            .mapNotNull { it.activityInfo?.packageName }
            .filterTo(candidates) { it != ownPackage }

        return candidates.mapNotNull { pkg ->
            inspectPackage(context, pkg)?.takeIf { it.declaresPermission }
        }.sortedWith(compareBy<InstalledClientInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.appName }.thenBy { it.packageName })
    }
}
