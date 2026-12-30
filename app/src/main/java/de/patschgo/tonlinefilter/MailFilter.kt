package de.patschgo.tonlinefilter

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import java.util.Locale
import java.util.Properties
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.search.AndTerm
import javax.mail.search.FlagTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.NotTerm
import javax.mail.search.OrTerm
import javax.mail.search.SearchTerm

/** Connects to the T-Online IMAP server and moves mail from blocked senders to the spam folder. */
open class MailFilter(
    private val email: String,
    private val password: String,
    private val rules: SenderRules,
    private val spamFolderName: String,
    private val tracked: TrackerState? = null,
) {

    /** [changes] holds what the user moved since the last check, and the state to remember. */
    data class Outcome(val moved: List<String>, val spamFolder: String, val changes: MoveTracker.Changes)

    fun run(): Outcome {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", HOST)
            put("mail.imaps.port", PORT.toString())
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "20000")
            put("mail.imaps.timeout", "60000")
            put("mail.imaps.writetimeout", "60000")
        }
        val session = Session.getInstance(props)
        val store = session.getStore("imaps") as IMAPStore
        store.connect(HOST, PORT, email, password)
        try {
            return process(store)
        } finally {
            runCatching { store.close() }
        }
    }

    /** Does one check on a connected [store]. */
    internal fun process(store: IMAPStore): Outcome {
        val spam = findSpamFolder(store) as IMAPFolder
        val known = tracked?.takeIf { it.account == account }
        spam.open(Folder.READ_ONLY)
        val spamScan = try {
            scan(spam, known?.spam)
        } finally {
            runCatching { if (spam.isOpen) spam.close(false) }
        }

        val inbox = store.getFolder("INBOX") as IMAPFolder
        inbox.open(Folder.READ_WRITE)
        try {
            val changes = MoveTracker.compare(known, account, spamScan, scan(inbox, known?.inbox))
            val rescued = changes.state.rescued.toSet()
            val nothing = Outcome(emptyList(), spam.fullName, changes)

            val domains = rules.blockedDomainList
            if (domains.isEmpty()) return nothing

            // Server-side search narrows the inbox down; the exact check happens below.
            val candidates = search(inbox, domains)
            if (candidates.isEmpty()) return nothing

            inbox.fetch(candidates, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) })

            val toMove = mutableListOf<Message>()
            val movedKeys = mutableListOf<String>()
            val described = mutableListOf<String>()
            for (msg in candidates) {
                // A malformed header must not stop the whole run.
                val from = runCatching { msg.from?.firstOrNull() as? InternetAddress }.getOrNull() ?: continue
                if (rules.shouldMove(from.address)) {
                    val key = keyOf(msg)
                    // The user took this mail out of spam, so it stays in the inbox.
                    if (key in rescued) continue
                    toMove += msg
                    movedKeys += key
                    val subject = runCatching { msg.subject }.getOrNull().orEmpty()
                    described += "${clean(from.address, 254)}: ${clean(subject, 200)}"
                }
            }
            if (toMove.isEmpty()) return nothing

            val msgs = toMove.toTypedArray()
            if (store.hasCapability("MOVE")) {
                inbox.moveMessages(msgs, spam)
            } else {
                inbox.copyMessages(msgs, spam)
                inbox.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
                // Only remove our own messages. A plain EXPUNGE would also wipe out any other
                // inbox mail that a different mail program had marked as deleted, so without
                // UIDPLUS the originals are just left marked (they are skipped next time).
                if (store.hasCapability("UIDPLUS")) inbox.expunge(msgs)
            }
            return Outcome(
                described, spam.fullName,
                changes.copy(state = changes.state.withMovedToSpam(movedKeys))
            )
        } finally {
            // Never let a failing close hide the real error.
            runCatching { if (inbox.isOpen) inbox.close(false) }
        }
    }

    /** Finds mails that may come from [domains]; may return too many. Replaced in tests. */
    internal open fun search(inbox: IMAPFolder, domains: List<String>): Array<Message> {
        val fromTerms: Array<SearchTerm> = domains.map { FromStringTerm(it) }.toTypedArray()
        val fromTerm: SearchTerm = if (fromTerms.size == 1) fromTerms[0] else OrTerm(fromTerms)
        val notDeleted = NotTerm(FlagTerm(Flags(Flags.Flag.DELETED), true))
        return inbox.search(AndTerm(fromTerm, notDeleted))
    }

    private val account: String get() = email.trim().lowercase(Locale.ROOT)

    /** Lists the mails that are new in [folder] since [before]; only their envelopes are downloaded. */
    private fun scan(folder: IMAPFolder, before: FolderState?): FolderScan {
        val validity = folder.uidValidity
        val baseline = before == null || before.name != folder.fullName || before.uidValidity != validity
        val count = folder.messageCount
        val messages: List<Message> = when {
            count == 0 -> emptyList()
            baseline -> folder.getMessages(maxOf(1, count - MoveTracker.MAX_KEYS + 1), count).toList()
            // The server answers with the last mail even if it is older, so filter again below.
            else -> folder.getMessagesByUID(before!!.lastUid + 1, UIDFolder.LASTUID)
                .filter { it != null && folder.getUID(it) > before.lastUid }
        }
        val uidNext = folder.uidNext
        folder.fetch(messages.toTypedArray(), FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(UIDFolder.FetchProfileItem.UID)
        })
        val mails = messages.map { SeenMail(folder.getUID(it), keyOf(it), senderOf(it)) }
        return FolderScan(folder.fullName, validity, uidNext, mails, baseline)
    }

    private fun senderOf(msg: Message): String =
        runCatching { (msg.from?.firstOrNull() as? InternetAddress)?.address }.getOrNull().orEmpty()

    private fun keyOf(msg: Message): String = MoveTracker.key(
        runCatching { (msg as? MimeMessage)?.messageID }.getOrNull(),
        senderOf(msg).lowercase(Locale.ROOT),
        runCatching { msg.sentDate?.time }.getOrNull() ?: 0L,
        runCatching { msg.subject }.getOrNull(),
    )

    private fun findSpamFolder(store: IMAPStore): Folder {
        if (spamFolderName.isNotBlank()) {
            if (spamFolderName.equals("INBOX", ignoreCase = true)) {
                throw IllegalStateException("The spam folder cannot be the inbox.")
            }
            val f = store.getFolder(spamFolderName)
            if (f.exists()) return f
            throw IllegalStateException("Spam folder \"$spamFolderName\" not found. Folders: ${folderNames(store)}")
        }
        val all = store.defaultFolder.list("*")
        // Prefer the folder the server marks as junk (RFC 6154).
        all.firstOrNull { f -> (f as? IMAPFolder)?.attributes?.any { it.equals("\\Junk", true) } == true }
            ?.let { return it }
        // Otherwise look for a usual name, preferring top-level folders over nested ones.
        val usable = all.filter { f ->
            (f as? IMAPFolder)?.attributes?.none { it.equals("\\Noselect", true) } ?: true
        }.sortedBy { it.fullName.count { c -> c == '/' || c == '.' } }
        for (name in SPAM_NAMES) {
            usable.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
        }
        throw IllegalStateException(
            "Could not find the spam folder. Enter its name in the settings. Folders: ${folderNames(store)}"
        )
    }

    /** Removes line breaks and other control characters from mail data and caps its length. */
    private fun clean(text: String, max: Int): String {
        val oneLine = text.replace(Regex("\\p{Cntrl}+"), " ").trim()
        return if (oneLine.length > max) oneLine.take(max) + "…" else oneLine
    }

    private fun folderNames(store: IMAPStore): String =
        runCatching { store.defaultFolder.list("*").joinToString { it.fullName } }.getOrDefault("?")

    companion object {
        const val HOST = "secureimap.t-online.de"
        const val PORT = 993
        val SPAM_NAMES = listOf("Spamverdacht", "Spam", "Junk", "Junk-E-Mail", "Junk E-Mail", "Junk Mail")
    }
}
