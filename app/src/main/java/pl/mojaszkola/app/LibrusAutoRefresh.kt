package pl.mojaszkola.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Schedules one periodic refresh that synchronizes every registered account. */
object LibrusAutoRefreshScheduler {
    private const val PREFS = "librus_auto_refresh"
    private const val INTERVAL_HOURS = "interval_hours"
    private const val UNIQUE_WORK = "librus_periodic_refresh"

    fun intervalHours(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(INTERVAL_HOURS, 0)

    fun setIntervalHours(context: Context, hours: Int) {
        require(hours in setOf(0, 6, 12, 24))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(INTERVAL_HOURS, hours).apply()
        if (hours == 0) cancel(context) else schedule(context, ExistingPeriodicWorkPolicy.REPLACE)
    }

    fun schedule(context: Context) = schedule(context, ExistingPeriodicWorkPolicy.KEEP)

    private fun schedule(context: Context, policy: ExistingPeriodicWorkPolicy) {
        val hours = intervalHours(context)
        if (hours == 0) {
            cancel(context)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<LibrusAutoRefreshWorker>(hours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK, policy, request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK)
    }
}

/** Background work uses the same all-account sync path as the manual refresh button. */
class LibrusAutoRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val weekStart = LocalDate.now().with(DayOfWeek.MONDAY).toString()
        val container = (applicationContext as MojaSzkolaApplication).appContainer
        try {
            val summary = container.refreshAllRegisteredAccounts(weekStart)
            if (summary.shouldRetry) Result.retry() else Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
