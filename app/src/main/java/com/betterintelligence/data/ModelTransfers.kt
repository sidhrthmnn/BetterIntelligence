package com.betterintelligence.data

import android.content.Context
import android.net.Network
import com.betterintelligence.engine.DownloadStateUpdate
import com.betterintelligence.engine.ModelDownloadManager
import com.betterintelligence.engine.ModelLibrary
import com.betterintelligence.service.DownloadQueueStore
import com.betterintelligence.service.ModelDownloadQueue
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ModelTransfers(
    private val appContext: Context,
    database: AppDatabase,
    private val downloadManager: ModelDownloadManager,
    private val modelLock: Mutex,
    private val activeDownloadJobs: ConcurrentHashMap<Long, Job>,
    private val awaitModelInitialization: suspend () -> Unit
) {
    private val modelDao = database.modelDao()
    private val downloadActions = Mutex()
    private val _downloadErrors = MutableStateFlow<Map<Long, String>>(emptyMap())
    val downloadErrors = _downloadErrors.asStateFlow()

    suspend fun startModelDownload(model: ModelEntity) = withContext(Dispatchers.IO) {
        awaitModelInitialization()
        downloadActions.withLock {
            val current = modelDao.getModelById(model.id) ?: return@withLock
            if (current.isInstalled || current.downloadUrl == null) return@withLock
            val queue = DownloadQueueStore(appContext)
            if (current.id in queue.ids()) return@withLock
            _downloadErrors.update { it - current.id }
            val part = partialFile(current)
            updateTransferState(current, "QUEUED", part.length())
            synchronized(activeDownloadJobs) { queue.enqueue(current.id) }
            ModelDownloadQueue.schedule(appContext, userInitiated = true)
        }
    }

    private fun partialFile(model: ModelEntity) = File(downloadManager.modelsDirectory, "${model.filename}.part")

    suspend fun updateTransferState(model: ModelEntity, state: String, bytes: Long = partialFile(model).length()) {
        val fraction = (bytes.toDouble() / (model.fileSizeMb * 1048576L).coerceAtLeast(1)).coerceIn(0.0, .99).toFloat()
        modelDao.updateTransferState(model.id, state, fraction, if (state == "ERROR") "FAILED" else "NOT_VERIFIED")
    }

    suspend fun executeQueuedDownload(model: ModelEntity, network: Network, canContinue: () -> Boolean,
        progress: suspend (ModelEntity) -> Unit): DownloadStateUpdate.Failure? = kotlinx.coroutines.coroutineScope {
        val queue = DownloadQueueStore(appContext)
        val job = async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var failure: DownloadStateUpdate.Failure? = null
            try {
                _downloadErrors.update { it - model.id }
                updateTransferState(model, "DOWNLOADING")
                modelDao.getModelById(model.id)?.let { progress(it) }
                downloadManager.downloadAndVerifyModel(model, network, canContinue) { update ->
                    when (update) {
                        is DownloadStateUpdate.Progress ->
                            modelDao.updateTransferProgress(model.id, update.progress, update.speedMbps)
                        is DownloadStateUpdate.VerifyingChecksum ->
                            modelDao.updateTransferState(model.id, "DOWNLOADING", .99f, "VERIFYING")
                        is DownloadStateUpdate.Success -> {
                            modelDao.completeDownload(model.id, update.file.absolutePath, update.sha256, update.isVerified,
                                if (update.isVerified) "VERIFIED" else "UNAVAILABLE")
                            if (model.filename.endsWith(".gguf", true)) {
                                com.betterintelligence.engine.GgufParser().parseFromFile(update.file).getOrNull()
                                    ?.let { ModelLibrary.recordMetadata(model.filename, it) }
                            }
                        }
                        is DownloadStateUpdate.Failure -> failure = update
                    }
                    if (update is DownloadStateUpdate.Progress || update is DownloadStateUpdate.VerifyingChecksum) {
                        modelDao.getModelById(model.id)?.let { progress(it) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = DownloadStateUpdate.Failure(e.message ?: "Unable to download this model")
            } finally {
                withContext(NonCancellable) {
                    val interrupted = modelDao.getModelById(model.id)
                    if (interrupted?.downloadState == "DOWNLOADING") {
                        updateTransferState(interrupted, if (model.id in queue.ids()) "QUEUED" else "PAUSED")
                    }
                }
            }
            failure
        }
        val existing = synchronized(activeDownloadJobs) {
            if (model.id !in queue.ids()) { job.cancel(); return@coroutineScope null }
            activeDownloadJobs.putIfAbsent(model.id, job)
        }
        if (existing != null) {
            job.cancel()
            existing.join()
            return@coroutineScope null
        }
        try { job.await() }
        catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null }
        finally { activeDownloadJobs.remove(model.id, job) }
    }

    suspend fun recordDownloadFailure(id: Long, failure: DownloadStateUpdate.Failure): Boolean = downloadActions.withLock {
        val queue = DownloadQueueStore(appContext)
        if (id !in queue.ids()) return@withLock false
        val model = modelDao.getModelById(id)
        if (model == null || model.isInstalled) { queue.remove(id); return@withLock false }
        if (failure.bytesSaved >= 256 * 1024L) queue.resetFailures(id)
        val retry = failure.retryable && queue.autoResumeEnabled() && queue.failure(id) < 8
        _downloadErrors.update { it + (id to failure.error.take(300)) }
        updateTransferState(model, if (retry) "QUEUED" else "ERROR")
        if (!retry) queue.remove(id)
        retry
    }

    suspend fun deletePartialDownload(modelId: Long) = withContext(Dispatchers.IO) {
        downloadActions.withLock {
            stopQueuedDownload(modelId)
            modelLock.withLock {
                val current = modelDao.getModelById(modelId) ?: return@withLock
                val dir = downloadManager.modelsDirectory.canonicalFile
                val part = partialFile(current).canonicalFile
                check(part.parentFile == dir) { "Invalid partial model path" }
                check(!part.exists() || part.delete()) { "Could not remove partial download" }
                _downloadErrors.update { it - modelId }
                if (!current.isInstalled) updateTransferState(current, "NOT_DOWNLOADED", 0)
            }
        }
    }

    private suspend fun stopQueuedDownload(modelId: Long) {
        val running = synchronized(activeDownloadJobs) { DownloadQueueStore(appContext).remove(modelId); activeDownloadJobs[modelId] }
        downloadManager.cancelDownload(modelId)
        running?.cancelAndJoin()
    }

    suspend fun cancelModelDownload(modelId: Long) = withContext(Dispatchers.IO) {
        downloadActions.withLock {
            stopQueuedDownload(modelId)
            val model = modelDao.getModelById(modelId) ?: return@withLock
            if (model.isInstalled) return@withLock
            _downloadErrors.update { it - modelId }
            val bytes = partialFile(model).length()
            updateTransferState(model, if (bytes > 0) "PAUSED" else "NOT_DOWNLOADED", bytes)
        }
    }
}
