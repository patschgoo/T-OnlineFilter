package de.patschgo.tonlinefilter

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import java.util.Properties
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.search.AndTerm
import javax.mail.search.FlagTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.NotTerm
import javax.mail.search.OrTerm
import javax.mail.search.SearchTerm

/** Connects to the T-Online IMAP server and moves mail from blocked senders to the spam folder. */
class MailFilter(
    private val email: String,
    private val password: String,
    private val rules: SenderRules,
    private val spamFolderName: String,
) {

    data class Outcome(val moved: List<String>, val spamFolder: String)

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
            val spam = findSpamFolder(store)
            val inbox = store.getFolder("INBOX") as IMAPFolder
            inbox.open(Folder.READ_WRITE)
            try {
                val domains = rules.blockedDomainList
                if (domains.isEmpty()) return Outcome(emptyList(), spam.fullName)

                // Server-side search narrows the inbox down; the exact check happens below.
                val fromTerms: Array<SearchTerm> = domains.map { FromStringTerm(it) }.toTypedArray()
                val fromTerm: SearchTerm = if (fromTerms.size == 1) fromTerms[0] else OrTerm(fromTerms)
                val notDeleted = NotTerm(FlagTerm(Flags(Flags.Flag.DELETED), true))
                val candidates = inbox.search(AndTerm(fromTerm, notDeleted))
                if (candidates.isEmpty()) return Outcome(emptyList(), spam.fullName)

                inbox.fetch(candidates, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) })

                val toMove = mutableListOf<Message>()
                val described = mutableListOf<String>()
                for (msg in candidates) {
                    // A malformed header must not stop the whole run.
                    val from = runCatching { msg.from?.firstOrNull() as? InternetAddress }.getOrNull() ?: continue
                    if (rules.shouldMove(from.address)) {
                        toMove += msg
                        val subject = runCatching { msg.subject }.getOrNull().orEmpty()
                        described += "${clean(from.address, 254)}: ${clean(subject, 200)}"
                    }
                }
                if (toMove.isEmpty()) return Outcome(emptyList(), spam.fullName)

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
                return Outcome(described, spam.fullName)
            } finally {
                // Never let a failing close hide the real error.
                runCatching { if (inbox.isOpen) inbox.close(false) }
            }
        } finally {
            runCatching { store.close() }
        }
    }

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
