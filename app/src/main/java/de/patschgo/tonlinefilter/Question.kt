package de.patschgo.tonlinefilter

import java.util.Locale

/** Something the app wants to tell or ask the user after a mail was moved into or out of spam. */
data class Question(val kind: Kind, val domain: String, val senders: List<String>) {

    enum class Kind {
        /** [domain] was added to the block list; can be undone. */
        ADDED,

        /** Should [domain] be added to the block list? */
        BLOCK,

        /** A mail was taken out of spam: should [domain] be unblocked? */
        UNBLOCK,
    }

    val id: String get() = "$kind/$domain"

    /** False once the question no longer makes sense, e.g. because the user edited the lists. */
    fun stillOpen(rules: SenderRules): Boolean = when (kind) {
        Kind.ADDED -> rules.isBlocked(domain)
        Kind.BLOCK -> !rules.isBlocked(domain)
        Kind.UNBLOCK -> senders.any { rules.shouldMove(it) }
    }

    companion object {
        private const val MAX_SENDERS = 20
        private const val MAX_QUESTIONS = 50

        /** Adds [q]; a question about the same domain is merged, a contradicting one replaced. */
        fun add(list: List<Question>, q: Question): List<Question> {
            val same = list.firstOrNull { it.id == q.id }
            val merged = if (same == null) q else
                q.copy(senders = (same.senders + q.senders).distinct().takeLast(MAX_SENDERS))
            return (list.filterNot { it.domain == q.domain } + merged).takeLast(MAX_QUESTIONS)
        }

        fun serialise(list: List<Question>): String =
            list.joinToString("\n") { "${it.kind}\t${it.domain}\t${it.senders.joinToString(" ")}" }

        fun parse(text: String): List<Question> = text.lines().mapNotNull { line ->
            runCatching {
                val (kind, domain, senders) = line.split('\t')
                Question(Kind.valueOf(kind), domain, senders.split(' ').filter { it.isNotEmpty() })
            }.getOrNull()
        }
    }
}

/** Turns the moves found by [MoveTracker] into new blocked domains and questions. */
object Learner {

    data class Result(val addDomains: List<String>, val questions: List<Question>)

    /** Domains shared by millions of ordinary people: never blocked without asking. */
    private val SHARED = setOf(
        "t-online.de", "magenta.de", "gmail.com", "googlemail.com", "outlook.com", "outlook.de",
        "hotmail.com", "hotmail.de", "live.com", "live.de", "msn.com", "yahoo.com", "yahoo.de",
        "ymail.com", "gmx.de", "gmx.net", "gmx.com", "gmx.at", "gmx.ch", "web.de", "freenet.de",
        "icloud.com", "me.com", "mac.com", "aol.com", "aol.de", "arcor.de", "vodafone.de", "1und1.de",
        "online.de", "posteo.de", "mailbox.org", "proton.me", "protonmail.com", "mail.de", "email.de",
        "bluewin.ch", "a1.net", "chello.at",
    )

    /** Endings such as co.uk: blocking one would block a whole country's companies. */
    private val PUBLIC_ENDING = Regex("(co|com|org|net|gov|ac|edu|or|ne)\\.[a-z]{2}")

    private val ADDRESS = Regex("[^\\s,;<>@\\p{Cntrl}]+@[\\p{L}\\p{N}-]+(\\.[\\p{L}\\p{N}-]+)+")

    fun learn(
        rules: SenderRules,
        ownAddress: String,
        declined: Set<String>,
        movedToSpam: List<String>,
        maybeMovedToSpam: List<String>,
        movedOutOfSpam: List<String>,
    ): Result {
        val add = linkedSetOf<String>()
        val questions = mutableListOf<Question>()
        val ownDomain = domainOf(ownAddress)

        fun consider(sender: String, certain: Boolean) {
            val address = usable(sender) ?: return
            val domain = domainOf(address)
            if (rules.isBlocked(domain) || rules.isAllowed(address) || domain in add) return
            if (certain && domain !in SHARED && domain != ownDomain && !PUBLIC_ENDING.matches(domain)) {
                add += domain
                questions += Question(Question.Kind.ADDED, domain, listOf(address))
            } else if (domain !in declined) {
                questions += Question(Question.Kind.BLOCK, domain, listOf(address))
            }
        }
        movedToSpam.forEach { consider(it, certain = true) }
        maybeMovedToSpam.forEach { consider(it, certain = false) }

        for (sender in movedOutOfSpam) {
            val address = usable(sender) ?: continue
            if (rules.shouldMove(address)) {
                questions += Question(Question.Kind.UNBLOCK, domainOf(address), listOf(address))
            }
        }
        return Result(add.toList(), questions)
    }

    /** Sender addresses come from strangers; anything odd is ignored rather than put in a list. */
    private fun usable(sender: String): String? =
        sender.trim().lowercase(Locale.ROOT).trimEnd('.').takeIf { it.length <= 254 && ADDRESS.matches(it) }

    private fun domainOf(address: String) = address.substringAfterLast('@').lowercase(Locale.ROOT)
}
