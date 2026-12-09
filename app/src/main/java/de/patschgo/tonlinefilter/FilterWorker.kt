package de.patschgo.tonlinefilter

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.mail.AuthenticationFailedException

class FilterWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val settings = Settings(applicationContext)
        val date = Date()
        val now = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(date)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
        val password = settings.getPassword()
        if (settings.email.isBlank() || password.isNullOrEmpty()) {
            settings.report("$now: E-mail address or password missing.", "$time · login missing")
            return Result.success()
        }
        return try {
            val outcome = MailFilter(settings.email, password, settings.rules(), settings.spamFolder).run()
            settings.appendLog(outcome.moved.map { "$now  $it" })
            settings.addToTotal(outcome.moved.size)
            settings.report(
                "$now: OK, moved ${outcome.moved.size} message(s) to \"${outcome.spamFolder}\".",
                "$time · ${outcome.moved.size} moved"
            )
            Result.success()
        } catch (e: AuthenticationFailedException) {
            settings.report(
                "$now: Login failed. Check the address and the E-Mail-Passwort. (${e.message})",
                "$time · login failed"
            )
            Result.success()
        } catch (e: Exception) {
            settings.report("$now: Error: ${e.javaClass.simpleName}: ${e.message}", "$time · error")
            // Network trouble is usually temporary; the next periodic run will try again.
            Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "spam-filter-periodic"
        private const val ONCE = "spam-filter-once"

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** Schedules automatic checks every [intervalMinutes] (15 is Android's minimum); 0 turns them off. */
        fun schedule(context: Context, intervalMinutes: Int) {
            val wm = WorkManager.getInstance(context)
            if (intervalMinutes <= 0) {
                wm.cancelUniqueWork(PERIODIC)
                return
            }
            val minutes = intervalMinutes.coerceAtLeast(15).toLong()
            val request = PeriodicWorkRequestBuilder<FilterWorker>(minutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<FilterWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
