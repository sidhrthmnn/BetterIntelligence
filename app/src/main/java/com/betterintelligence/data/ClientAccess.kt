package com.betterintelligence.data

import android.content.Context
import com.betterintelligence.tasks.TaskAccess
import java.util.concurrent.ConcurrentHashMap

internal class ClientAccess(
    private val appContext: Context,
    database: AppDatabase,
    private val registerClient: suspend (String) -> Unit
) {
    private val clientPolicyDao = database.clientPolicyDao()
    private val rateLimitWindows = ConcurrentHashMap<String, MutableList<Long>>()
    fun forget(pkg: String) { rateLimitWindows.remove(pkg) }

    suspend fun clientAccessStatus(packageName: String): String {
        if (packageName == appContext.packageName) return "READY"
        registerClient(packageName)
        val policy = clientPolicyDao.getPolicyForPackage(packageName) ?: return "APPROVAL_REQUIRED"
        return when {
            policy.isBlocked -> "DENIED"
            !policy.isWhitelisted -> "APPROVAL_REQUIRED"
            !policy.allowInference -> "DENIED"
            else -> "READY"
        }
    }

    /**
     * Strict Security Authorization and Rate Limiting Check
     */
    suspend fun checkSecurityAndRateLimit(packageName: String, scope: String = "INFERENCE"): Pair<Boolean, String> {
        val authorization = clientAuthorization(packageName, scope)
        if (!authorization.first || packageName == appContext.packageName) return authorization
        val policy = clientPolicyDao.getPolicyForPackage(packageName) ?: return false to "Approve this app in Apps"
        val now = android.os.SystemClock.elapsedRealtime()
        val window = rateLimitWindows.getOrPut(packageName) { mutableListOf() }
        synchronized(window) {
            window.removeAll { now - it > 60_000 }
            if (window.size >= policy.rateLimitPerMin) {
                return false to "Rate limit exceeded for [$packageName] (${policy.rateLimitPerMin} req/min). Try again later."
            }
            window.add(now)
        }
        return authorization
    }

    suspend fun clientAuthorization(packageName: String, scope: String): Pair<Boolean, String> {
        if (packageName == appContext.packageName) return true to "OK"
        registerClient(packageName)
        val policy = clientPolicyDao.getPolicyForPackage(packageName)
            ?: return false to "Approve this app in Better Intelligence > Apps first"
        if (policy.isBlocked) {
            return Pair(false, "Package [$packageName] is explicitly blocked by Better Intelligence security policy.")
        }
        if (!policy.isWhitelisted) {
            return Pair(false, "Package [$packageName] has not been granted IPC inference permissions.")
        }
        val allowed = when (scope) {
            "INFERENCE" -> policy.allowInference
            "STRUCTURED_JSON" -> policy.allowInference && policy.allowStructuredJson
            "APP_CONTEXT" -> policy.allowAppContext
            "READ_MEMORY" -> policy.allowReadMemory
            "WRITE_MEMORY" -> policy.allowWriteMemory
            else -> TaskAccess.entries.firstOrNull { it.bit != 0 && it.name == scope }
                ?.let { policy.taskScopes and it.bit != 0 } == true
        }
        if (!allowed) return false to "Scope Denied: Access to $scope is disabled in Apps"

        return Pair(true, "OK")
    }

    internal suspend fun taskAccessStatus(pkg: String, access: TaskAccess, intensive: Boolean = false): String {
        if (pkg == appContext.packageName) return "READY"
        registerClient(pkg)
        val policy = clientPolicyDao.getPolicyForPackage(pkg) ?: return "APPROVAL_REQUIRED"
        return when {
            policy.isBlocked -> "DENIED"
            !policy.isWhitelisted -> "APPROVAL_REQUIRED"
            access == TaskAccess.TEXT && !policy.allowInference -> "DENIED"
            access.bit != 0 && policy.taskScopes and access.bit == 0 -> "DENIED"
            intensive && policy.taskScopes and TaskAccess.INTENSIVE.bit == 0 -> "DENIED"
            else -> "READY"
        }
    }
}
