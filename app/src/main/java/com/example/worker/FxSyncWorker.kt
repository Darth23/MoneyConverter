package com.example.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.FxRepository
import com.example.model.CacheStatus
import com.example.model.FxLoadResult
import java.util.Locale
import java.util.concurrent.TimeUnit

class FxSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repository = FxRepository(applicationContext)
        if (!repository.isBackgroundSyncEnabled()) {
            return Result.success()
        }
        val (base, quote) = repository.getSavedPair()
        val pairKey = "${base.uppercase(Locale.ROOT)}_${quote.uppercase(Locale.ROOT)}"
        val existing = repository.getCachedRatesSnapshot().firstOrNull { it.pairKey == pairKey }
        val nearExpiry = existing != null && existing.ttlRemainingSeconds in 1L..EARLY_REFRESH_WINDOW_SECS

        return when (val res = repository.fetchOrReadRate(base, quote, "0", forceRefresh = nearExpiry)) {
            is FxLoadResult.Success -> {
                if (res.data.status == CacheStatus.OFFLINE_STALE) {
                    Result.retry()
                } else {
                    Result.success()
                }
            }
            is FxLoadResult.Error -> {
                if (res.code in TRANSIENT_ERROR_CODES) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        }
    }

    companion object {
        private const val EARLY_REFRESH_WINDOW_SECS = 300L
        private val TRANSIENT_ERROR_CODES = setOf(
            "NETWORK_ERROR",
            "NO_OFFLINE_CACHE",
            "STORAGE_ERROR",
            "JNI_CALL",
        )
    }
}

object FxWorkScheduler {
    private const val UNIQUE_WORK_NAME = "fx_periodic_rate_sync"

    fun setPeriodicSyncEnabled(
        context: Context,
        enabled: Boolean,
        replaceExisting: Boolean = true,
    ) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        // Mínimo permitido por WorkManager: 1 hora (60 minutos) con restricción de red conectada
        val request = PeriodicWorkRequestBuilder<FxSyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        val policy = if (replaceExisting) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            policy,
            request,
        )
    }
}
