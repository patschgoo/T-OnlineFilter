package de.patschgo.tonlinefilter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import de.patschgo.tonlinefilter.Question.Kind
import de.patschgo.tonlinefilter.Settings.Answer

/** Wording of the questions, and showing them as notifications. The app shows the same ones as dialogs. */
object Questions {

    private const val CHANNEL = "domains"

    fun title(q: Question): String = when (q.kind) {
        Kind.ADDED -> "${q.domain} is now blocked"
        Kind.BLOCK -> "Block ${q.domain}?"
        Kind.UNBLOCK -> "Unblock ${q.domain}?"
    }

    fun text(context: Context, q: Question): String {
        val from = q.senders.take(3).joinToString(", ") + if (q.senders.size > 3) " and others" else ""
        return when (q.kind) {
            Kind.ADDED -> "You moved mail from $from to spam, so ${q.domain} was added to your blocked " +
                "domains. All its mail goes to spam from the next check on."
            Kind.BLOCK -> "Mail from $from is now in your spam folder. Should all mail from ${q.domain} " +
                "go to spam from now on?"
            Kind.UNBLOCK -> {
                val blocked = SenderRules.parseList(Settings(context).blockedText)
                val entries = SenderRules.entriesBlocking(blocked, q.domain).joinToString(", ")
                "You took mail from $from out of spam. It stays in your inbox. Remove $entries from your " +
                    "blocked domains, or only allow this sender?"
            }
        }
    }

    /** Button labels with what they do, most likely choice first. */
    fun choices(q: Question): List<Pair<String, Answer>> = when (q.kind) {
        Kind.ADDED -> listOf("OK" to Answer.DISMISS, "Undo" to Answer.UNBLOCK)
        Kind.BLOCK -> listOf("Block" to Answer.BLOCK, "Don't block" to Answer.DISMISS)
        Kind.UNBLOCK -> listOf(
            "Unblock" to Answer.UNBLOCK,
            "Keep blocked" to Answer.DISMISS,
            (if (q.senders.size > 1) "Allow senders" else "Allow sender") to Answer.ALLOW_SENDERS,
        )
    }

    fun canNotify(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun notify(context: Context, questions: List<Question>) {
        if (questions.isEmpty() || !canNotify(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Blocked domains", NotificationManager.IMPORTANCE_DEFAULT)
        )
        // Use the saved version, which also has the senders from earlier checks.
        val ids = questions.map { it.id }.toSet()
        for (q in Settings(context).openQuestions().filter { it.id in ids }) {
            val text = text(context, q)
            val open = PendingIntent.getActivity(
                context, 101, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(title(q))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
            for ((label, answer) in choices(q)) {
                // The data makes each button's intent distinct.
                val intent = Intent(context, AnswerReceiver::class.java)
                    .setData(Uri.Builder().scheme("answer").authority(answer.name).appendPath(q.id).build())
                    .putExtra(AnswerReceiver.EXTRA_ID, q.id)
                    .putExtra(AnswerReceiver.EXTRA_ANSWER, answer.name)
                val pending = PendingIntent.getBroadcast(
                    context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(Notification.Action.Builder(null, label, pending).build())
            }
            manager.notify(q.id, 1, builder.build())
        }
    }

    fun answer(context: Context, id: String, answer: Answer) {
        Settings(context).answer(id, answer)
        context.getSystemService(NotificationManager::class.java).cancel(id, 1)
    }
}

/** Handles the buttons on the notifications. */
class AnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val answer = Answer.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ANSWER) } ?: return
        Questions.answer(context, id, answer)
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_ANSWER = "answer"
    }
}
