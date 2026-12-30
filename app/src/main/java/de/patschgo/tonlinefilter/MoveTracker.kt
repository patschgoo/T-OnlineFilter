package de.patschgo.tonlinefilter

import java.security.MessageDigest

/** One mail as seen in a folder. [key] stays the same when the mail is moved to another folder. */
data class SeenMail(val uid: Long, val key: String, val sender: String)

/** What was in a folder at the last check. [keys] is ordered oldest first. */
data class FolderState(
    val name: String,
    val uidValidity: Long,
    val lastUid: Long,
    val keys: List<String>,
)

/** Result of looking at a folder: its mails that arrived since the last check. */
data class FolderScan(
    val name: String,
    val uidValidity: Long,
    /** The folder's next free UID, or -1 if the server does not say. */
    val uidNext: Long,
    val newMails: List<SeenMail>,
    /** True if there was nothing to compare with, so [newMails] is just the starting point. */
    val baseline: Boolean,
)

/** Remembered between checks. [rescued] are mails the user took out of spam; they are never moved again. */
data class TrackerState(
    val account: String,
    val spam: FolderState,
    val inbox: FolderState,
    val rescued: List<String>,
) {
    /** The app itself moved these mails from the inbox to spam, so that must not look like the user's doing. */
    fun withMovedToSpam(moved: Collection<String>): TrackerState {
        val set = moved.toSet()
        return copy(
            inbox = inbox.copy(keys = inbox.keys.filterNot { it in set }),
            spam = spam.copy(keys = MoveTracker.cap(spam.keys.filterNot { it in set } + set)),
        )
    }

    fun serialise(): String = buildString {
        append(account).append('\n')
        for (f in listOf(spam, inbox)) {
            append(f.name).append('\n')
            append(f.uidValidity).append(' ').append(f.lastUid).append('\n')
            append(f.keys.joinToString(" ")).append('\n')
        }
        append(rescued.joinToString(" "))
    }

    companion object {
        /** Returns null for missing or damaged data; tracking then simply starts afresh. */
        fun parse(text: String?): TrackerState? = runCatching {
            val l = text!!.split('\n')
            fun keys(s: String) = s.split(' ').filter { it.isNotEmpty() }
            fun folder(at: Int): FolderState {
                val (validity, last) = l[at + 1].split(' ').map { it.toLong() }
                return FolderState(l[at], validity, last, keys(l[at + 2]))
            }
            TrackerState(l[0], folder(1), folder(4), keys(l[7]))
        }.getOrNull()
    }
}

/** Works out which mails the user moved into or out of the spam folder between two checks. */
object MoveTracker {

    /** How many mails are remembered per folder. */
    const val MAX_KEYS = 2000

    data class Changes(
        val state: TrackerState,
        /** Senders of mails that were in the inbox before and are now in spam. */
        val movedToSpam: List<String>,
        /**
         * Senders of new spam mails that were never seen in the inbox, although about as many mails
         * came and went there since the last check. Probably moved by the user, but not certain.
         */
        val maybeMovedToSpam: List<String>,
        /** Senders of mails that were in spam before and are now in the inbox. */
        val movedOutOfSpam: List<String>,
    )

    fun compare(old: TrackerState?, account: String, spam: FolderScan, inbox: FolderScan): Changes {
        val previous = old?.takeIf { it.account == account }
        val oldSpam = previous?.spam?.keys.orEmpty().toSet()
        val oldInbox = previous?.inbox?.keys.orEmpty().toSet()
        val comparable = previous != null && !spam.baseline && !inbox.baseline

        val toSpam = mutableListOf<String>()
        val unknown = mutableListOf<String>()
        val outOfSpam = mutableListOf<String>()
        val rescuedNow = mutableListOf<String>()
        if (comparable) {
            for (m in spam.newMails) {
                if (m.key in oldInbox) toSpam += m.sender else if (m.key !in oldSpam) unknown += m.sender
            }
            for (m in inbox.newMails) {
                if (m.key in oldSpam) {
                    outOfSpam += m.sender
                    rescuedNow += m.key
                }
            }
        }

        // UIDs are handed out in order, so a gap means a mail arrived and left again unseen.
        val gone = if (comparable && inbox.uidNext > 0) {
            (inbox.uidNext - 1 - previous!!.inbox.lastUid) - inbox.newMails.count { it.uid < inbox.uidNext }
        } else 0L
        val maybe = if (unknown.isNotEmpty() && unknown.size <= gone) unknown else emptyList()

        val inSpamNow = spam.newMails.map { it.key }.toSet()
        val inInboxNow = inbox.newMails.map { it.key }.toSet()
        val state = TrackerState(
            account = account,
            spam = next(previous?.spam, spam, inInboxNow),
            inbox = next(previous?.inbox, inbox, inSpamNow),
            rescued = cap((previous?.rescued.orEmpty().filterNot { it in inSpamNow } + rescuedNow).distinct()),
        )
        return Changes(state, toSpam.distinct(), maybe.distinct(), outOfSpam.distinct())
    }

    private fun next(old: FolderState?, scan: FolderScan, nowElsewhere: Set<String>): FolderState {
        val base = old?.takeIf { !scan.baseline }
        val fresh = scan.newMails.map { it.key }
        val freshSet = fresh.toSet()
        val kept = base?.keys.orEmpty().filterNot { it in nowElsewhere || it in freshSet }
        val last = maxOf(base?.lastUid ?: 0L, scan.uidNext - 1, scan.newMails.maxOfOrNull { it.uid } ?: 0L)
        return FolderState(scan.name, scan.uidValidity, last, cap((kept + fresh).distinct()))
    }

    fun cap(keys: List<String>): List<String> = keys.takeLast(MAX_KEYS)

    /** A short fingerprint of a mail; the date and sender guard against reused Message-IDs. */
    fun key(messageId: String?, sender: String, dateMillis: Long, subject: String?): String {
        val id = messageId?.trim()?.takeIf { it.isNotEmpty() } ?: subject.orEmpty()
        val hash = MessageDigest.getInstance("SHA-256").digest("$id\n$sender\n$dateMillis".toByteArray())
        return hash.take(8).joinToString("") { "%02x".format(it) }
    }
}
