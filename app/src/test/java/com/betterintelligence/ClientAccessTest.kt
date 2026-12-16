package com.betterintelligence

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.betterintelligence.data.*
import com.betterintelligence.engine.EngineManager
import com.betterintelligence.ipc.LocalAiAccess
import com.betterintelligence.tasks.TaskAccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClientAccessTest {
    @Test fun rejectedRamAdmissionNeverAttemptsToLoadTheInstalledPrimary() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.shadows.ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        org.robolectric.Shadows.shadowOf(activityManager).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply {
            totalMem = 8L * 1024 * 1024 * 1024
            availMem = 3L * 1024 * 1024 * 1024
        })
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        repository.awaitModelInitialization()
        kotlinx.coroutines.withTimeout(10_000) { while (repository.isModelLoading) kotlinx.coroutines.delay(10) }
        val template = com.betterintelligence.engine.ModelLibrary.inferenceModel(context, "gemma-4-E4B-it.litertlm")!!
        val primaryId = db.modelDao().insertModel(template.copy(id = 0, isInstalled = true, isCustom = true))
        val primary = template.copy(id = primaryId, isInstalled = true, isCustom = true)
        repository.preferencesRepository.savePrimaryModelId(primary.id)
        repository.preferencesRepository.saveAutoRamFallback(false)
        val hardware = com.betterintelligence.engine.HardwareAnalyzer.analyze(context)
        assertTrue(com.betterintelligence.engine.ModelLibrary.memoryEstimate(primary, 512).totalMb > hardware.safeModelRamLimitMb)
        repository.clientPreparation.request()
        kotlinx.coroutines.withTimeout(10_000) { while (repository.clientPreparation.isPreparing) kotlinx.coroutines.delay(10) }
        assertEquals("LOW_MEMORY", repository.clientPreparation.state.value.phase)
        assertFalse(repository.engine.isReady())
        assertNull(db.modelDao().getActiveModel().first())
    }

    @Test fun pendingApprovalScopesRateLimitsAndPrivateLogs() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        repository.awaitModelInitialization()
        val pkg = "example.keyboard"
        assertEquals("APPROVAL_REQUIRED", repository.clientAccessStatus(pkg))
        assertFalse(repository.checkSecurityAndRateLimit(pkg).first)
        val pending = db.clientPolicyDao().getPolicyForPackage(pkg)!!
        assertFalse(pending.isWhitelisted)
        assertFalse(pending.allowInference)
        assertFalse(pending.allowStructuredJson)
        assertFalse(pending.allowReadMemory)
        assertFalse(pending.allowWriteMemory)
        repository.setClientConnection(pkg, allowed = true, text = true)
        repository.updateConnectedPolicy(pkg) { it.copy(rateLimitPerMin = 1) }
        assertFalse(repository.checkSecurityAndRateLimit(pkg, "READ_MEMORY").first)
        assertFalse(repository.checkSecurityAndRateLimit(pkg, "STRUCTURED_JSON").first)
        assertTrue(repository.checkSecurityAndRateLimit(pkg).first)
        assertFalse(repository.checkSecurityAndRateLimit(pkg).first)
        repository.logIpcCall(IpcLogEntity(callingPackage = pkg, callingUid = 1234, requestType = "POLISH",
            promptPreview = "private input", responsePreview = "private output", latencyMs = 1,
            tokensPerSecond = 0f, totalTokens = 0, status = "SUCCESS"))
        val log = repository.recentIpcLogs.first().first()
        assertEquals("", log.promptPreview)
        assertEquals("", log.responsePreview)
        repository.updatePolicy(pending.copy(isWhitelisted = true, isBlocked = true))
        assertEquals("DENIED", repository.clientAccessStatus(pkg))
        kotlinx.coroutines.withTimeout(10_000) { while (repository.isModelLoading) kotlinx.coroutines.delay(10) }
        val status = LocalAiAccess(context, repository).status()
        assertEquals("MODEL_REQUIRED", status.getString("status"))
        assertFalse(status.getBoolean("model_loaded"))
        assertEquals("", status.getString("active_model"))
    }

    @Test fun singleAppGrantUpgradesOnlyReviewedConnectionAndRevokesEverything() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        repository.awaitModelInitialization()
        val pkg = "example.keyboard"
        val other = "example.reader"
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = pkg
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = pkg; uid = 21014 }
            signingInfo = android.content.pm.SigningInfo().also { info ->
                org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowSigningInfo>(info)
                    .setSignatures(arrayOf(android.content.pm.Signature(byteArrayOf(1, 2, 3))))
            }
        })
        repository.registerClient(pkg)
        repository.registerClient(other)
        repository.setClientConnection(pkg, allowed = true, text = true)
        val limited = db.clientPolicyDao().getPolicyForPackage(pkg)!!
        assertFalse(ConnectedAppPermissions.isFull(limited))
        assertEquals("DENIED", repository.taskAccessStatus(pkg, TaskAccess.VISION))
        assertFalse(repository.checkSecurityAndRateLimit(pkg, "READ_MEMORY").first)
        assertNotNull(limited.signerDigest)
        assertFalse(repository.setClientAllAccess(limited.copy(signerDigest = "stale"), true))
        assertFalse(repository.setClientAllAccess(db.clientPolicyDao().getPolicyForPackage(other)!!, true))
        assertFalse(ConnectedAppPermissions.isFull(db.clientPolicyDao().getPolicyForPackage(pkg)!!))

        val memory = db.memoryDao().insertMemory(MemorySnippetEntity(title = "Private note", content = "personal", category = "personal", sourceApp = "Manual"))
        assertTrue(repository.setClientAllAccess(limited, true))
        val full = db.clientPolicyDao().getPolicyForPackage(pkg)!!
        assertTrue(ConnectedAppPermissions.isFull(full))
        TaskAccess.entries.forEach { assertEquals("READY", repository.taskAccessStatus(pkg, it)) }
        assertEquals("READY", repository.taskAccessStatus(pkg, TaskAccess.VISION, intensive = true))
        for (scope in listOf("STRUCTURED_JSON", "APP_CONTEXT", "READ_MEMORY", "WRITE_MEMORY")) {
            assertTrue(repository.checkSecurityAndRateLimit(pkg, scope).first)
            assertFalse(repository.checkSecurityAndRateLimit(other, scope).first)
        }
        assertFalse(repository.querySharedMemoriesAsJson(pkg, "", 10).contains("Private note"))
        repository.shareMemory(pkg, memory, true)
        assertTrue(repository.querySharedMemoriesAsJson(pkg, "", 10).contains("Private note"))

        assertTrue(repository.setClientAllAccess(full, false))
        assertEquals("APPROVAL_REQUIRED", repository.clientAccessStatus(pkg))
        assertTrue(db.memoryDao().grants(pkg).isEmpty())
        assertFalse(repository.checkSecurityAndRateLimit(pkg, "WRITE_MEMORY").first)
        assertEquals(0, db.clientPolicyDao().getPolicyForPackage(pkg)!!.taskScopes)
        repository.updatePolicy(limited.copy(isBlocked = true))
        assertFalse(repository.setClientAllAccess(limited, true))
    }

    @Test fun startupLoadingUsesCompatibleBusyStatusRatherThanAskingForAnotherDownload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setQueryExecutor { query ->
            executor.execute {
                entered.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                query.run()
            }
        }.build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val loading = LocalAiAccess(context, repository).status()
            assertEquals(2, loading.getInt("api_version"))
            assertEquals("BUSY", loading.getString("status"))
            assertTrue(loading.getBoolean("model_loading"))
            assertEquals("LOADING_MODEL", loading.getString("activity"))
            assertTrue(loading.getBoolean("supports_model_preparation"))
            assertFalse(loading.getBoolean("model_loaded"))
        } finally { release.countDown() }
        kotlinx.coroutines.withTimeout(10_000) { while (repository.isModelLoading) kotlinx.coroutines.delay(10) }
        val settled = LocalAiAccess(context, repository).status()
        assertEquals("MODEL_REQUIRED", settled.getString("status"))
        assertFalse(settled.getBoolean("model_loading"))
        executor.shutdown()
    }

    private fun installTestPackage(
        context: Context,
        pkg: String,
        uid: Int,
        label: String,
        appFlags: Int = 0,
        declaresPermission: Boolean = true,
        sigByte: Byte = 1,
    ) {
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = pkg
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = pkg
                this.uid = uid
                flags = appFlags
                nonLocalizedLabel = label
            }
            requestedPermissions = if (declaresPermission) {
                arrayOf(com.betterintelligence.ipc.LocalAiCoreService.PERMISSION_BIND)
            } else {
                emptyArray()
            }
            requestedPermissionsFlags = if (declaresPermission) intArrayOf(0) else intArrayOf()
            signingInfo = android.content.pm.SigningInfo().also { info ->
                org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowSigningInfo>(info)
                    .setSignatures(arrayOf(android.content.pm.Signature(byteArrayOf(sigByte, 2, 3))))
            }
        })
    }

    @Test fun refreshPreservesExistingConnectionsAndDetectsSystemApps() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        repository.awaitModelInitialization()

        val fullPkg = "example.full.app"
        val legacyPkg = "example.legacy.limited"
        val connectedSysPkg = "com.android.system.assistant"
        val detectedSysPkg = "com.android.system.keyboard"
        val detectedUserPkg = "example.detected.notes"
        val unrelatedPkg = "example.unrelated.game"
        val blockedPkg = "example.blocked.app"
        val uninstalledPkg = "example.uninstalled.app"

        installTestPackage(context, fullPkg, 21001, "Full App", 0, true, 10)
        installTestPackage(context, legacyPkg, 21002, "Legacy App", 0, true, 11)
        installTestPackage(
            context,
            connectedSysPkg,
            21003,
            "System Assistant",
            android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            true,
            12,
        )
        installTestPackage(
            context,
            detectedSysPkg,
            21004,
            "System Keyboard",
            android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
            true,
            13,
        )
        installTestPackage(context, detectedUserPkg, 21005, "Detected Notes", 0, true, 14)
        installTestPackage(context, unrelatedPkg, 21006, "Unrelated Game", 0, false, 15)
        installTestPackage(context, blockedPkg, 21007, "Blocked App", 0, true, 16)

        repository.registerClient(fullPkg)
        assertTrue(repository.setClientAllAccess(db.clientPolicyDao().getPolicyForPackage(fullPkg)!!, true))
        repository.updateConnectedPolicy(fullPkg) { it.copy(rateLimitPerMin = 25, primaryModelId = 7L) }

        val legacyBeforeBackfill = ClientAppPolicyEntity(
            packageName = legacyPkg,
            appName = "Legacy App",
            isWhitelisted = true,
            allowInference = true,
            allowStructuredJson = false,
            allowAppContext = false,
            allowReadMemory = false,
            allowWriteMemory = false,
            taskScopes = 0,
            signerDigest = null,
        )
        db.clientPolicyDao().insertOrUpdatePolicy(legacyBeforeBackfill)

        repository.registerClient(connectedSysPkg)
        assertTrue(repository.setClientAllAccess(db.clientPolicyDao().getPolicyForPackage(connectedSysPkg)!!, true))

        repository.registerClient(blockedPkg)
        repository.setClientBlocked(blockedPkg, true)

        db.clientPolicyDao().insertOrUpdatePolicy(
            ClientAppPolicyEntity(
                packageName = uninstalledPkg,
                appName = "Gone App",
                isWhitelisted = true,
                allowInference = true,
                signerDigest = "deadbeef",
            )
        )

        val snapshot = repository.refreshConnectedApps()

        val fullAfter = db.clientPolicyDao().getPolicyForPackage(fullPkg)!!
        assertTrue(fullAfter.isWhitelisted)
        assertEquals(25, fullAfter.rateLimitPerMin)
        assertEquals(7L, fullAfter.primaryModelId)
        assertTrue(ConnectedAppPermissions.isFull(fullAfter))

        val legacyAfter = db.clientPolicyDao().getPolicyForPackage(legacyPkg)!!
        assertFalse(ConnectedAppPermissions.isFull(legacyAfter))
        assertTrue(legacyAfter.allowInference)
        assertFalse(legacyAfter.allowReadMemory)
        assertNotNull(legacyAfter.signerDigest)
        assertTrue(repository.setClientAllAccess(legacyBeforeBackfill, true))
        assertTrue(ConnectedAppPermissions.isFull(db.clientPolicyDao().getPolicyForPackage(legacyPkg)!!))

        val uninstalledAfter = db.clientPolicyDao().getPolicyForPackage(uninstalledPkg)!!
        assertTrue(uninstalledAfter.isWhitelisted)
        assertEquals(false, snapshot.enrolledHealth[uninstalledPkg]?.isInstalledOrVisible)

        assertTrue(db.clientPolicyDao().getPolicyForPackage(blockedPkg)!!.isBlocked)

        assertEquals(setOf(detectedSysPkg, detectedUserPkg), snapshot.detectedApps.map { it.packageName }.toSet())
        assertNull(db.clientPolicyDao().getPolicyForPackage(detectedSysPkg))
        assertNull(db.clientPolicyDao().getPolicyForPackage(detectedUserPkg))
        assertEquals(1, snapshot.connectedSystemCount)
        assertEquals(1, snapshot.detectedSystemCount)
        assertEquals(true, snapshot.enrolledHealth[connectedSysPkg]?.isSystemApp)

        val detectedSys = snapshot.detectedApps.single { it.packageName == detectedSysPkg }
        assertTrue(repository.approveDetectedClient(detectedSys))
        val approvedSysPolicy = db.clientPolicyDao().getPolicyForPackage(detectedSysPkg)!!
        assertTrue(ConnectedAppPermissions.isFull(approvedSysPolicy))

        val snapshotAfterApprove = repository.refreshConnectedApps()
        assertEquals(2, snapshotAfterApprove.connectedSystemCount)
        assertEquals(0, snapshotAfterApprove.detectedSystemCount)
        assertFalse(snapshotAfterApprove.detectedApps.any { it.packageName == detectedSysPkg })

        // Reinstall fullPkg with a different signature: passive refresh preserves DB policy
        // and reports signatureChanged = true; user can turn access off and back on to re-approve.
        installTestPackage(context, fullPkg, 21001, "Full App", 0, true, 99)
        val snapshotResigned = repository.refreshConnectedApps()
        val policyBeforeRevoke = db.clientPolicyDao().getPolicyForPackage(fullPkg)!!
        assertTrue(policyBeforeRevoke.isWhitelisted)
        assertEquals(true, snapshotResigned.enrolledHealth[fullPkg]?.signatureChanged)
        assertTrue(repository.setClientAllAccess(policyBeforeRevoke, false))
        val afterRevoke = db.clientPolicyDao().getPolicyForPackage(fullPkg)!!
        assertFalse(afterRevoke.isWhitelisted)
        assertTrue(repository.setClientAllAccess(afterRevoke, true))
        assertEquals(false, repository.refreshConnectedApps().enrolledHealth[fullPkg]?.signatureChanged)
    }

    @Test fun setClientBlockedPreservesOtherPolicyFields() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = AiCoreRepository(context, db, EngineManager(context), SettingsPreferencesRepository(context))
        repository.awaitModelInitialization()
        val pkg = "example.block.preserve"
        installTestPackage(context, pkg, 21099, "Preserve App", 0, true, 42)
        repository.registerClient(pkg)
        assertTrue(repository.setClientAllAccess(db.clientPolicyDao().getPolicyForPackage(pkg)!!, true))
        repository.updateConnectedPolicy(pkg) { it.copy(rateLimitPerMin = 25, primaryModelId = 7L) }

        repository.setClientBlocked(pkg, true)
        val blocked = db.clientPolicyDao().getPolicyForPackage(pkg)!!
        assertTrue(blocked.isBlocked)
        assertTrue(blocked.isWhitelisted)
        assertEquals(25, blocked.rateLimitPerMin)
        assertEquals(7L, blocked.primaryModelId)
        assertTrue(blocked.allowReadMemory)

        repository.setClientBlocked(pkg, false)
        val unblocked = db.clientPolicyDao().getPolicyForPackage(pkg)!!
        assertFalse(unblocked.isBlocked)
        assertTrue(unblocked.isWhitelisted)
        assertEquals(25, unblocked.rateLimitPerMin)
        assertEquals(7L, unblocked.primaryModelId)
        assertTrue(unblocked.allowReadMemory)
    }
}
