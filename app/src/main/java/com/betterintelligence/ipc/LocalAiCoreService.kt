package com.betterintelligence.ipc

import com.example.ipc.IBiTaskCallback

import com.example.ipc.ILocalAiStreamCallback

import com.example.ipc.ILocalAiCoreService

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.betterintelligence.tasks.TaskRequest
import com.betterintelligence.tasks.TaskRouter
import kotlinx.coroutines.CancellationException
import androidx.core.app.NotificationCompat
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.data.IpcLogEntity
import com.betterintelligence.engine.GenerationParams
import com.betterintelligence.engine.StreamTokenListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first

/**
 * Android System Service exposing secure Binder IPC for on-device GGUF LLM inference.
 * Other Android apps can bind to this service to access on-device AI capabilities securely.
 */
open class LocalAiCoreService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val streams = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    private val syncOwner = java.util.concurrent.atomic.AtomicInteger(-1)
    private val repository by lazy { AiCoreRepository.getInstance(applicationContext) }

    private val taskRouter = lazy { TaskRouter(applicationContext, repository, serviceScope) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun enforceCallerPermission() {
        LocalAiCaller.packageForUid(this)
    }

    @Deprecated("Android component memory callback")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (taskRouter.isInitialized()) repository.idleTaskResources(false)
    }

    private suspend fun <T> runOwnedLegacy(pkg: String, uid: Int, scope: String = "INFERENCE", block: suspend () -> T): T =
        repository.runLegacyClient(pkg, scope) {
            syncOwner.set(uid)
            try {
                block()
            } catch (e: ClientRequestFailure) {
                throw e
            } catch (e: Exception) {
                com.betterintelligence.reportRecoverable("Connected app inference", e)
                throw ClientRequestFailure("ERROR", "Could not complete the request.")
            } finally {
                syncOwner.set(-1)
            }
        }

    override fun onDestroy() {
        if (taskRouter.isInitialized()) taskRouter.value.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    private val binder = object : ILocalAiCoreService.Stub() {

        override fun isModelLoaded(): Boolean {
            val pkg = getCallingPackageName()
            return repository.clientTextCloud(pkg) != null || repository.engine.isReady()
        }

        override fun getActiveModelName(): String {
            val pkg = getCallingPackageName()
            return repository.activeClientCloud(pkg)?.let { "${it.first.provider.shortName} · ${it.second}" }
                ?: repository.engine.activeModelName
        }

        override fun getActiveModelQuantization(): String {
            val pkg = getCallingPackageName()
            return if (repository.activeClientCloud(pkg) != null) "Cloud API" else repository.engine.activeQuantization
        }

        override fun getActiveContextSize(): Int {
            val pkg = getCallingPackageName()
            return if (repository.activeClientCloud(pkg) != null) 16384 else repository.engine.activeContextLength
        }

        override fun generateTextSync(
            prompt: String?,
            systemPrompt: String?,
            temperature: Float,
            maxTokens: Int
        ): String {
            val callingPackage = getCallingPackageName()
            val callingUid = Binder.getCallingUid()
            val safePrompt = sanitizeInput(prompt)
            val safeSystemPrompt = sanitizeInput(systemPrompt)

            val (isAuthorized, reason) = checkAuthorizationAndRateLimit(callingPackage)
            if (!isAuthorized) {
                logCall(callingPackage, callingUid, "SYNC", safePrompt, reason, 0L, 0f, 0, if (reason.contains("Rate limit")) "RATE_LIMITED" else "DENIED")
                return legacyError(if (reason.startsWith("Rate limit")) "RATE_LIMITED" else "DENIED", reason)
            }

            val usingCloud = repository.clientTextCloud(callingPackage) != null
            val startTime = System.currentTimeMillis()
            val result = try {
                blockingInference { runOwnedLegacy(callingPackage, callingUid) {
                    suspend fun localPrompt() = repository.buildClientSystemPrompt(callingPackage, safeSystemPrompt)
                    val temp = if (temperature.isFinite()) temperature.coerceIn(0f, 2f) else 0.7f
                    val maxOut = if (maxTokens > 0) maxTokens.coerceIn(1, 4096) else 256
                    if (usingCloud) {
                        repository.runClientCloudOrExplicitFallback(
                            pkg = callingPackage,
                            cloudAction = { backup ->
                                repository.generateClientCloudText(
                                    backup = backup,
                                    pkg = callingPackage,
                                    prompt = safePrompt,
                                    systemPrompt = repository.buildClientSystemPrompt(callingPackage, safeSystemPrompt, false),
                                    temperature = temp,
                                    maxTokens = maxOut
                                ).text
                            },
                            localFallbackAction = { selected ->
                                repository.engine.generateSync(
                                    safePrompt,
                                    GenerationParams(
                                        temperature = temp,
                                        maxTokens = maxOut,
                                        contextSize = selected.effectiveContext,
                                        systemPrompt = localPrompt().ifBlank { null }
                                    )
                                )
                            }
                        )
                    } else {
                        val selected = repository.prepareClientInference(callingPackage)
                        repository.engine.generateSync(
                            safePrompt,
                            GenerationParams(
                                temperature = temp,
                                maxTokens = maxOut,
                                contextSize = selected.effectiveContext,
                                systemPrompt = localPrompt().ifBlank { null }
                            )
                        )
                    }
                } }
            } catch (e: ClientRequestFailure) {
                logCall(callingPackage, callingUid, "SYNC", safePrompt, e.message.orEmpty(), System.currentTimeMillis() - startTime, 0f, 0, e.status)
                return legacyError(e.status, "Inference failed")
            }
            val latency = System.currentTimeMillis() - startTime
            val approxTokens = if (usingCloud) 0 else repository.engine.telemetry.value.completionTokens
            val tokPerSec = if (usingCloud) 0f else repository.engine.telemetry.value.tokensPerSecond

            logCall(callingPackage, callingUid, "SYNC", safePrompt, result, latency, tokPerSec, approxTokens, "SUCCESS")
            return result
        }

        override fun generateStream(
            prompt: String?, systemPrompt: String?, temperature: Float, topP: Float, maxTokens: Int,
            callback: ILocalAiStreamCallback?
        ) {
            val pkg = getCallingPackageName()
            val uid = Binder.getCallingUid()
            if (callback == null) return
            val (allowed, reason) = checkAuthorizationAndRateLimit(pkg)
            if (!allowed) {
                callback.onError(if (reason.contains("Rate limit")) 429 else 403, reason)
                return
            }
            val job = serviceScope.launch(start = CoroutineStart.LAZY) {
                val requestJob = checkNotNull(currentCoroutineContext()[Job])
                try {
                    val (result, elapsed, end) = repository.runLegacyClient(pkg) {
                        val safePrompt = sanitizeInput(prompt)
                        suspend fun localPrompt() = repository.buildClientSystemPrompt(pkg, sanitizeInput(systemPrompt))
                        val temp = if (temperature.isFinite()) temperature.coerceIn(0f, 2f) else .7f
                        val boundedTopP = if (topP.isFinite() && topP > 0) topP.coerceIn(.1f, 1f) else .9f
                        val maxOut = if (maxTokens > 0) maxTokens.coerceIn(1, 4096) else 512
                        val started = android.os.SystemClock.elapsedRealtime()
                        var sequence = 0
                        if (repository.clientTextCloud(pkg) != null) {
                            var fellBack = false
                            val result = repository.runClientCloudOrExplicitFallback(
                                pkg = pkg,
                                canFallback = { sequence == 0 },
                                cloudAction = { backup ->
                                    fellBack = false
                                    repository.generateClientCloudText(
                                        backup = backup,
                                        pkg = pkg,
                                        prompt = safePrompt,
                                        systemPrompt = repository.buildClientSystemPrompt(pkg, sanitizeInput(systemPrompt), false),
                                        temperature = temp,
                                        maxTokens = maxOut
                                    ) { delta -> callback.onToken(delta, sequence++) }.text
                                },
                                localFallbackAction = { selected ->
                                    fellBack = true
                                    repository.engine.generateTaskText(
                                        safePrompt,
                                        GenerationParams(
                                            temperature = temp,
                                            topP = boundedTopP,
                                            maxTokens = maxOut,
                                            contextSize = selected.effectiveContext,
                                            systemPrompt = localPrompt().ifBlank { null }
                                        )
                                    ) { delta -> callback.onToken(delta, sequence++) }
                                }
                            )
                            val elapsed = android.os.SystemClock.elapsedRealtime() - started
                            val end = if (fellBack) repository.engine.telemetry.value else com.betterintelligence.engine.HardwareTelemetry()
                            Triple(result, elapsed, end)
                        } else {
                            val selected = repository.prepareClientInference(pkg)
                            val params = GenerationParams(
                                temperature = temp,
                                topP = boundedTopP,
                                maxTokens = maxOut,
                                contextSize = selected.effectiveContext,
                                systemPrompt = localPrompt().ifBlank { null }
                            )
                            val result = repository.engine.generateTaskText(safePrompt, params) { delta ->
                                callback.onToken(delta, sequence++)
                            }
                            val end = repository.engine.telemetry.value
                            val elapsed = android.os.SystemClock.elapsedRealtime() - started
                            Triple(result, elapsed, end)
                        }
                    }
                    streams.remove(uid, requestJob)
                    runCatching { callback.onComplete(result, elapsed, end.tokensPerSecond, end.promptTokens, end.completionTokens) }
                    logCall(pkg, uid, "STREAM", "", "", elapsed, end.tokensPerSecond, end.completionTokens, "SUCCESS")
                } catch (_: CancellationException) {
                    streams.remove(uid, requestJob)
                    runCatching { callback.onError(499, "Inference cancelled") }
                } catch (e: ClientRequestFailure) {
                    streams.remove(uid, requestJob)
                    val code = when (e.status) {
                        "BUSY" -> 409
                        "DENIED" -> 403
                        else -> 500
                    }
                    runCatching { callback.onError(code, e.message.orEmpty()) }
                } catch (recoverable: Exception) {
                    com.betterintelligence.reportRecoverable("LocalAiCoreService", recoverable)
                    streams.remove(uid, requestJob)
                    runCatching { callback.onError(500, "Inference failed") }
                }
            }
            if (streams.putIfAbsent(uid, job) != null) {
                job.cancel()
                callback.onError(409, "This app already has an active or waiting request")
                return
            }
            val remote = callback.asBinder()
            val death = IBinder.DeathRecipient { job.cancel() }
            job.invokeOnCompletion {
                streams.remove(uid, job)
                runCatching { remote.unlinkToDeath(death, 0) }
            }
            try { remote.linkToDeath(death, 0); job.start() }
            catch (_: android.os.RemoteException) { job.cancel() }
        }

        override fun getEmbeddings(text: String?): FloatArray {
            val callingPackage = getCallingPackageName()
            val callingUid = Binder.getCallingUid()
            val safeText = sanitizeInput(text)

            val (isAuthorized, reason) = checkAuthorizationAndRateLimit(callingPackage)
            if (!isAuthorized) {
                logCall(callingPackage, callingUid, "EMBEDDING", safeText, reason, 0L, 0f, 0, "DENIED")
                return FloatArray(0)
            }

            val embeddings = try { SyncAdmission.run { repository.engine.computeEmbeddings(safeText) } }
            catch (_: ClientRequestFailure) { return FloatArray(0) }
            logCall(callingPackage, callingUid, "EMBEDDING", safeText, "${embeddings.size}-dim semantic vector", 12L, 0f, 1, "SUCCESS")
            return embeddings
        }

        override fun summarizeText(text: String?, maxWords: Int): String {
            val callingPackage = getCallingPackageName()
            val callingUid = Binder.getCallingUid()
            val safeText = sanitizeInput(text)

            val (isAuthorized, reason) = checkAuthorizationAndRateLimit(callingPackage)
            if (!isAuthorized) {
                logCall(callingPackage, callingUid, "SUMMARIZE", safeText, reason, 0L, 0f, 0, "DENIED")
                return legacyError(if (reason.startsWith("Rate limit")) "RATE_LIMITED" else "DENIED", reason)
            }

            val usingCloud = repository.clientTextCloud(callingPackage) != null
            val boundedWords = if (maxWords > 0) maxWords.coerceIn(10, 500) else 60
            val startTime = System.currentTimeMillis()
            val summary = try {
                blockingInference { runOwnedLegacy(callingPackage, callingUid) {
                    if (usingCloud) {
                        repository.runClientCloudOrExplicitFallback(
                            pkg = callingPackage,
                            cloudAction = { repository.summarizeClientCloud(callingPackage, safeText, boundedWords, backup = it) },
                            localFallbackAction = { repository.engine.summarize(safeText, boundedWords) }
                        )
                    } else {
                        repository.prepareClientInference(callingPackage)
                        repository.engine.summarize(safeText, boundedWords)
                    }
                } }
            } catch (e: ClientRequestFailure) {
                logCall(callingPackage, callingUid, "SUMMARIZE", safeText, e.message.orEmpty(), System.currentTimeMillis() - startTime, 0f, 0, e.status)
                return legacyError(e.status, "Summarization failed")
            }
            val latency = System.currentTimeMillis() - startTime
            logCall(callingPackage, callingUid, "SUMMARIZE", safeText, summary, latency, if (usingCloud) 0f else repository.engine.telemetry.value.tokensPerSecond, if (usingCloud) 0 else repository.engine.telemetry.value.completionTokens, "SUCCESS")
            return summary
        }

        override fun classifyText(text: String?, candidateLabels: Array<String>?): String {
            val callingPackage = getCallingPackageName()
            val callingUid = Binder.getCallingUid()
            val safeText = sanitizeInput(text)
            val labels = candidateLabels?.filter { it.isNotBlank() }?.toTypedArray() ?: arrayOf("General", "Other")

            val (isAuthorized, reason) = checkAuthorizationAndRateLimit(callingPackage)
            if (!isAuthorized) {
                logCall(callingPackage, callingUid, "CLASSIFY", safeText, reason, 0L, 0f, 0, "DENIED")
                return legacyError(if (reason.startsWith("Rate limit")) "RATE_LIMITED" else "DENIED", reason)
            }

            val usingCloud = repository.clientTextCloud(callingPackage) != null
            val startTime = System.currentTimeMillis()
            val result = try {
                blockingInference { runOwnedLegacy(callingPackage, callingUid) {
                    if (usingCloud) {
                        repository.runClientCloudOrExplicitFallback(
                            pkg = callingPackage,
                            cloudAction = { repository.classifyClientCloud(callingPackage, safeText, labels, backup = it) },
                            localFallbackAction = { repository.engine.classify(safeText, labels) }
                        )
                    } else {
                        repository.prepareClientInference(callingPackage)
                        repository.engine.classify(safeText, labels)
                    }
                } }
            } catch (e: ClientRequestFailure) {
                logCall(callingPackage, callingUid, "CLASSIFY", safeText, e.message.orEmpty(), System.currentTimeMillis() - startTime, 0f, 0, e.status)
                return legacyError(e.status, "Classification failed")
            }
            val latency = System.currentTimeMillis() - startTime
            logCall(callingPackage, callingUid, "CLASSIFY", safeText, result, latency, if (usingCloud) 0f else repository.engine.telemetry.value.tokensPerSecond, if (usingCloud) 0 else repository.engine.telemetry.value.completionTokens, "SUCCESS")
            return result
        }

        override fun cancelActiveGeneration() {
            enforceCallerPermission()
            val uid = Binder.getCallingUid()
            val stream = streams[uid]
            if (stream != null) stream.cancel()
            else if (syncOwner.get() == uid) repository.engine.cancelGeneration()
        }

        override fun getEngineTelemetryJson(): String {
            enforceCallerPermission()
            return repository.engine.telemetry.value.toJson()
        }

        override fun getServiceStatus(): android.os.Bundle {
            enforceCallerPermission()
            return LocalAiAccess(this@LocalAiCoreService, repository).status(binderTransport = true)
        }

        override fun polishText(text: String?): android.os.Bundle {
            enforceCallerPermission()
            return LocalAiAccess(this@LocalAiCoreService, repository).polish(text)
        }

        override fun getApiVersion(): Int {
            enforceCallerPermission()
            return TaskRequest.API_VERSION
        }

        override fun getCapabilities(): Bundle = routerCall { pkg, router -> router.capabilities(pkg) }
        override fun getInstalledModels(): Bundle = routerCall { pkg, router -> router.installed(pkg) }
        override fun getRecommendedModels(capability: String?): Bundle =
            routerCall { pkg, router -> router.recommended(pkg, capability) }
        override fun getModelStatus(modelId: Long): Bundle = routerCall { pkg, router -> router.modelStatus(pkg, modelId) }
        override fun requestModelDownload(modelId: Long): Bundle = routerCall { pkg, router -> router.requestDownload(pkg, modelId) }

        override fun submitTask(request: Bundle?, mediaInput: ParcelFileDescriptor?, callback: IBiTaskCallback?): Bundle {
            val uid = Binder.getCallingUid()
            val pkg = try { getCallingPackageName() }
            catch (e: SecurityException) { mediaInput?.close(); throw e }
            // The server owns the Binder copy. A local call uses its own duplicate.
            val input = if (uid == Process.myUid() && mediaInput != null) mediaInput.dup() else mediaInput
            return runBlocking(Dispatchers.IO) { taskRouter.value.submit(pkg, uid, request, input, callback) }
        }

        override fun getTaskStatus(taskId: String?): Bundle {
            val pkg = getCallingPackageName()
            return taskRouter.value.status(pkg, Binder.getCallingUid(), taskId)
        }

        override fun cancelTask(taskId: String?): Boolean {
            val pkg = getCallingPackageName()
            return taskRouter.value.cancel(pkg, Binder.getCallingUid(), taskId)
        }

        override fun extractStructuredJson(text: String?, schemaKeys: Array<String>?): String =
            runAuthorized("STRUCTURED_JSON") { pkg ->
                val cleanText = sanitizeInput(text)
                val keys = schemaKeys ?: emptyArray()
                if (repository.clientTextCloud(pkg) != null) {
                    repository.runClientCloudOrExplicitFallback(
                        pkg = pkg,
                        cloudAction = { repository.extractClientCloudJson(pkg, cleanText, keys, backup = it) },
                        localFallbackAction = { repository.engine.extractStructuredJson(cleanText, keys) }
                    )
                } else {
                    repository.engine.extractStructuredJson(cleanText, keys)
                }
            }

        override fun routeIntent(utterance: String?, candidateRoutes: Array<String>?): String =
            runAuthorized("STRUCTURED_JSON") { pkg ->
                val cleanUtterance = sanitizeInput(utterance)
                val routes = candidateRoutes ?: emptyArray()
                if (repository.clientTextCloud(pkg) != null) {
                    repository.runClientCloudOrExplicitFallback(
                        pkg = pkg,
                        cloudAction = { repository.routeClientCloudIntent(pkg, cleanUtterance, routes, backup = it) },
                        localFallbackAction = { repository.engine.routeIntent(cleanUtterance, routes) }
                    )
                } else {
                    repository.engine.routeIntent(cleanUtterance, routes)
                }
            }

        override fun storeSharedMemory(title: String?, content: String?, category: String?): Boolean {
            val pkg = getCallingPackageName()
            return runBlocking(Dispatchers.IO) {
                val (allowed, _) = repository.checkSecurityAndRateLimit(pkg, "WRITE_MEMORY")
                allowed && runCatching { repository.writeSharedMemoryFromApp(pkg, title.orEmpty(), sanitizeInput(content), category ?: "Cross-App") }.isSuccess
            }
        }

        override fun querySharedMemoriesJson(query: String?, limit: Int): String =
            runAuthorized("READ_MEMORY", inference = false) { pkg ->
                repository.querySharedMemoriesAsJson(pkg, query.orEmpty(), limit)
            }
    }

    private fun routerCall(call: suspend (String, TaskRouter) -> Bundle): Bundle {
        val pkg = getCallingPackageName()
        return runBlocking(Dispatchers.IO) { call(pkg, taskRouter.value) }
    }

    private fun runAuthorized(scope: String, inference: Boolean = true, block: suspend (String) -> String): String {
        val pkg = getCallingPackageName()
        val uid = Binder.getCallingUid()
        val (allowed, reason) = runBlocking { repository.checkSecurityAndRateLimit(pkg, scope) }
        if (!allowed) return org.json.JSONObject().put("error", reason).toString()
        return try {
            if (!inference) runBlocking(Dispatchers.IO) { block(pkg) }
            else blockingInference {
                runOwnedLegacy(pkg, uid, scope) {
                    if (repository.clientTextCloud(pkg) == null) repository.prepareClientInference(pkg)
                    block(pkg)
                }
            }
        } catch (e: ClientRequestFailure) {
            org.json.JSONObject().put("status", e.status).put("error", e.message ?: "Request failed").toString()
        }
    }

    private fun sanitizeInput(input: String?): String {
        if (input == null) return ""
        // Cap maximum prompt size to 64KB to avoid buffer overflow and DoS attacks
        val capped = if (input.length > 65536) input.take(65536) else input
        // Remove zero-byte characters and harmful control codes while preserving linebreaks
        return capped.filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 32 }
    }

    private fun getCallingPackageName(): String {
        enforceCallerPermission()
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) {
            return applicationContext.packageName
        }
        return LocalAiAccess(this, repository).callerPackage()
    }

    private fun checkAuthorizationAndRateLimit(packageName: String): Pair<Boolean, String> {
        if (packageName == applicationContext.packageName) return Pair(true, "OK")
        return runBlocking {
            repository.checkSecurityAndRateLimit(packageName)
        }
    }

    private fun logCall(
        packageName: String,
        uid: Int,
        type: String,
        prompt: String,
        response: String,
        latencyMs: Long,
        tokPerSec: Float,
        tokens: Int,
        status: String
    ) {
        serviceScope.launch {
            repository.logIpcCall(
                IpcLogEntity(
                    callingPackage = packageName,
                    callingUid = uid,
                    requestType = type,
                    promptPreview = "",
                    responsePreview = "",
                    latencyMs = latencyMs,
                    tokensPerSecond = tokPerSec,
                    totalTokens = tokens,
                    timestamp = System.currentTimeMillis(),
                    status = status
                )
            )
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Better Intelligence AI Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notifies when on-device GGUF LLM inference service is active"
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_BIND = "${com.betterintelligence.BuildConfig.APPLICATION_ID}.ACTION_BIND_AI_CORE"
        const val PERMISSION_BIND = "${com.betterintelligence.BuildConfig.APPLICATION_ID}.permission.BIND_LOCAL_AI_CORE"
        const val CHANNEL_ID = "better_intelligence_channel"
    }
}
