package ir.example.diabetesnative.platform

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ir.example.diabetesnative.data.AppDatabase
import ir.example.diabetesnative.data.PreferencesStore
import ir.example.diabetesnative.data.SecureTokenStore
import ir.example.diabetesnative.data.SyncOutcome
import ir.example.diabetesnative.data.SyncRepository
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = SyncRepository(
            db = AppDatabase.getInstance(applicationContext),
            tokenStore = SecureTokenStore(applicationContext),
            prefsStore = PreferencesStore(applicationContext)
        )
        return when (repo.flushQueue()) {
            is SyncOutcome.Ok, SyncOutcome.NotPaired -> Result.success()
            is SyncOutcome.Error -> Result.retry()
        }
    }

    companion object {
        private const val PERIODIC_NAME = "diabetes_periodic_sync"
        private const val ONE_TIME_NAME = "diabetes_immediate_sync"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun enqueueNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_TIME_NAME,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
