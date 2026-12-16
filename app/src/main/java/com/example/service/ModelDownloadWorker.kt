package com.example.service

// Android persists this entry point across upgrades. Implementation lives in BI's namespace.
class ModelDownloadWorker(context: android.content.Context, params: androidx.work.WorkerParameters) : com.betterintelligence.service.ModelDownloadWorker(context, params)
