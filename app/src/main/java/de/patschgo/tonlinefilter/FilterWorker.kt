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
import java.util.concurrent.atomic.AtomicBoolean
import javax.mail.AuthenticationFailedException

class FilterWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        // Only one check at a time: a widget tap during a background run must not start a
        // second IMAP session on the same mails (duplicates, lost counts, false errors).
        if (!RUNNING.compareAndSet(false, true)) return Result.success()
        try {
            return check()
        } finally {
            RUNNING.set(false)
        }
    }

    private fun check(): Result {
        val settings = Settings(applicationContext)
        val date = Date()
        val now = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(date)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
        val password = settings.getPassword()
        if (password == null && settings.hasPassword()) {
            settings.report(
                "$now: The saved password can no longer be read. Open the app and enter it again.",
                "$time · re-enter password"
            )
            return Result.success()
        }
        if (settings.email.isBlank() || password.isNullOrEmpty()) {
            settings.report("$now: E-mail address or password missing.", "$time · login missing")
            return Result.success()
        }
        settings.report("Checking…", "Checking…")
        return try {
            val outcome = MailFilter(
                settings.email, password, settings.rules(), settings.spamFolder, settings.trackerState
            ).run()
            // Newly learned domains count from the next check on, which leaves time to undo them.
            val learned = settings.learn(outcome.changes)
            settings.trackerState = outcome.changes.state
            Questions.notify(applicationContext, learned.questions)
            settings.appendLog(outcome.moved.map { "$now  $it" })
            settings.addToTotal(outcome.moved.size)
            val added = if (learned.addDomains.isEmpty()) "" else
                " Added to blocked domains: ${learned.addDomains.joinToString(", ")}."
            val waiting = settings.openQuestions().count { it.kind != Question.Kind.ADDED }
            val asks = if (waiting == 0) "" else " $waiting question(s) waiting: open the app."
            settings.report(
                "$now: OK, moved ${outcome.moved.size} message(s) to \"${outcome.spamFolder}\".$added$asks",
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
        private val RUNNING = AtomicBoolean(false)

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

        /** Starts a check as soon as there is a network; a tap while one is queued is ignored. */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<FilterWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.KEEP, request)
        }
    }
}
