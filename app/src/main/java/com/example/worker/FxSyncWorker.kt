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
import com.example.model.FxLoadResult
import java.util.concurrent.TimeUnit

class FxSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repository = FxRepository(applicationContext)
        val (base, quote) = repository.getSavedPair()

        return when (repository.fetchOrReadRate(base, quote, "1", forceRefresh = true)) {
            is FxLoadResult.Success -> Result.success()
            is FxLoadResult.Error -> Result.retry()
        }
    }
}

object FxWorkScheduler {
    private const val UNIQUE_WORK_NAME = "fx_periodic_rate_sync"

    fun setPeriodicSyncEnabled(context: Context, enabled: Boolean) {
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

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}
