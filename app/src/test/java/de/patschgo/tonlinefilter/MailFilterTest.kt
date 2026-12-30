package de.patschgo.tonlinefilter

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import java.util.Date
import java.util.Properties
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Runs real checks against an in-memory IMAP server, with "the user" moving mails in between. */
class MailFilterTest {

    private val me = "me@t-online.de"
    private val server = GreenMail(ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAP))
    private val session = Session.getInstance(Properties())
    private lateinit var store: IMAPStore
    private var state: TrackerState? = null
    private var counter = 0

    @Before fun start() {
        server.start()
        server.setUser(me, me, "pw")
        store = session.getStore("imap") as IMAPStore
        store.connect("127.0.0.1", server.imap.port, me, "pw")
        store.getFolder(SPAM).create(Folder.HOLDS_MESSAGES)
    }

    @After fun stop() {
        store.close()
        server.stop()
    }

    private fun deliver(from: String, folder: String = "INBOX") {
        val n = ++counter
        val msg = object : MimeMessage(session) {
            override fun updateMessageID() = setHeader("Message-ID", "<$n@test>")
        }
        msg.setFrom(InternetAddress(from))
        msg.setRecipients(Message.RecipientType.TO, me)
        msg.subject = "Mail $n"
        msg.sentDate = Date(1_700_000_000_000L + n * 1000L)
        msg.setText("Hello")
        msg.saveChanges()
        store.getFolder(folder).appendMessages(arrayOf(msg))
    }

    private fun senders(folder: String): List<String> = open(folder) { f ->
        f.messages.map { (it.from[0] as InternetAddress).address }.sorted()
    }

    private fun move(sender: String, from: String, to: String) = open(from) { f ->
        val msgs = f.messages.filter { (it.from[0] as InternetAddress).address == sender }.toTypedArray()
        check(msgs.isNotEmpty())
        f.copyMessages(msgs, store.getFolder(to))
        msgs.forEach { it.setFlag(javax.mail.Flags.Flag.DELETED, true) }
        f.expunge()
    }

    private fun <T> open(name: String, block: (IMAPFolder) -> T): T {
        val f = store.getFolder(name) as IMAPFolder
        f.open(Folder.READ_WRITE)
        try { return block(f) } finally { f.close(false) }
    }

    private fun check(vararg blocked: String): MailFilter.Outcome {
        val rules = SenderRules(blocked.toList(), emptyList())
        // Round trip through text, as in the app.
        val filter = object : MailFilter(me, "pw", rules, SPAM, TrackerState.parse(state?.serialise())) {
            // GreenMail only finds complete sender addresses, not domains as real servers do.
            override fun search(inbox: IMAPFolder, domains: List<String>): Array<Message> = inbox.messages
        }
        val outcome = filter.process(store)
        state = outcome.changes.state
        return outcome
    }

    @Test fun firstCheckOnlyRecords() {
        deliver("a@old.de", SPAM)
        deliver("b@shop.de")
        val c = check().changes
        assertEquals(emptyList<String>(), c.movedToSpam + c.maybeMovedToSpam + c.movedOutOfSpam)
    }

    @Test fun noticesMailMovedToSpam() {
        deliver("b@shop.de")
        deliver("c@other.de")
        check()
        move("b@shop.de", "INBOX", SPAM)
        assertEquals(listOf("b@shop.de"), check().changes.movedToSpam)
        assertEquals(emptyList<String>(), check().changes.movedToSpam)
    }

    @Test fun spamSortedByTheServerIsNotTheUsersDoing() {
        check()
        deliver("x@spam.biz", SPAM)
        deliver("c@other.de")
        val c = check().changes
        assertEquals(emptyList<String>(), c.movedToSpam + c.maybeMovedToSpam)
    }

    @Test fun mailMovedBeforeTheAppSawItIsAMaybe() {
        deliver("c@other.de")
        check()
        deliver("quick@shop.de")
        move("quick@shop.de", "INBOX", SPAM)
        val c = check().changes
        assertEquals(emptyList<String>(), c.movedToSpam)
        assertEquals(listOf("quick@shop.de"), c.maybeMovedToSpam)
        assertEquals(emptyList<String>(), check().changes.maybeMovedToSpam)
    }

    @Test fun ownMovesAreNotLearnedEvenAfterUnblocking() {
        check()
        deliver("bob@hotmail.com")
        assertEquals(1, check("hotmail.com").moved.size)
        assertEquals(listOf("bob@hotmail.com"), senders(SPAM))
        val c = check().changes
        assertEquals(emptyList<String>(), c.movedToSpam + c.maybeMovedToSpam)
    }

    @Test fun rescuedMailIsReportedOnceAndStaysInTheInbox() {
        check()
        deliver("bob@hotmail.com")
        check("hotmail.com")
        move("bob@hotmail.com", SPAM, "INBOX")
        val first = check("hotmail.com")
        assertEquals(listOf("bob@hotmail.com"), first.changes.movedOutOfSpam)
        assertEquals(0, first.moved.size)
        deliver("eve@hotmail.com")
        val second = check("hotmail.com")
        assertEquals(emptyList<String>(), second.changes.movedOutOfSpam)
        assertEquals(1, second.moved.size)
        assertEquals(listOf("bob@hotmail.com"), senders("INBOX"))
    }

    @Test fun rescuedMailPutBackIntoSpamCountsAsMovedAgain() {
        check()
        deliver("a@shop.de")
        check("shop.de")
        move("a@shop.de", SPAM, "INBOX")
        check()
        move("a@shop.de", "INBOX", SPAM)
        val c = check().changes
        assertEquals(listOf("a@shop.de"), c.movedToSpam)
        assertEquals(emptyList<String>(), c.state.rescued)
    }

    @Test fun deletingSpamAsksNothing() {
        check()
        deliver("bob@hotmail.com")
        check("hotmail.com")
        open(SPAM) { f ->
            f.messages.forEach { it.setFlag(javax.mail.Flags.Flag.DELETED, true) }
            f.expunge()
        }
        assertEquals(emptyList<String>(), check("hotmail.com").changes.movedOutOfSpam)
    }

    @Test fun otherAccountStartsAfresh() {
        deliver("b@shop.de")
        check()
        state = state!!.copy(account = "someone@else.de")
        move("b@shop.de", "INBOX", SPAM)
        assertEquals(emptyList<String>(), check().changes.movedToSpam)
    }

    private companion object {
        const val SPAM = "Spamverdacht"
    }
}
