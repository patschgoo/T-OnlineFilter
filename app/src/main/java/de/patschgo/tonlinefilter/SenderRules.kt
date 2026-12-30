package de.patschgo.tonlinefilter

import java.util.Locale

/**
 * Decides whether a sender address should be moved to spam.
 *
 * Blocked entries are domains ("live.de", "@live.de" or the wildcard form "*.live.de").
 * Every form matches the domain itself and all of its subdomains, so "live.de" and "*.live.de"
 * both catch info@llo.live.de and x@a.b.live.de.
 * Allow-list entries are either full addresses ("mum@t-online.de") or domains
 * ("@example.de", "@*.example.de", "*@example.de"), with the same subdomain matching.
 * The allow-list always wins.
 */
class SenderRules(blocked: Collection<String>, allowed: Collection<String>) {

    private val blockedDomains: Set<String> =
        blocked.mapNotNull { normaliseBlockedDomain(it) }.toSet()

    private val allowedAddresses: Set<String>
    private val allowedDomains: Set<String>

    init {
        val cleaned = allowed
            .map { it.trim().lowercase(Locale.ROOT).removePrefix("*") }
            .map { entry ->
                // "Mum <mum@x.de>" or "<mum@x.de>": keep only the address.
                val open = entry.lastIndexOf('<')
                val close = entry.lastIndexOf('>')
                if (open >= 0 && close > open) entry.substring(open + 1, close).trim() else entry
            }
            .filter { it.isNotEmpty() }
        allowedAddresses = cleaned.filter { it.indexOf('@') > 0 }.toSet()
        allowedDomains = cleaned.filter { it.indexOf('@') <= 0 }.mapNotNull { normaliseDomain(it) }.toSet()
    }

    val blockedDomainList: List<String> get() = blockedDomains.toList()

    fun shouldMove(address: String?): Boolean {
        val addr = address?.trim()?.lowercase(Locale.ROOT) ?: return false
        val at = addr.lastIndexOf('@')
        if (at <= 0 || at == addr.length - 1) return false
        val domain = addr.substring(at + 1).trimEnd('.')
        if (domain.isEmpty()) return false
        if (addr.substring(0, at + 1) + domain in allowedAddresses) return false
        if (allowedDomains.any { domainMatches(domain, it) }) return false
        return isBlocked(domain)
    }

    /** True if [domain] is covered by the block list (ignoring the allow-list). */
    fun isBlocked(domain: String): Boolean = blockedDomains.any { domainMatches(domain, it) }

    /** True if the allow-list covers this plain lower-case address. */
    fun isAllowed(address: String): Boolean =
        address in allowedAddresses ||
            allowedDomains.any { domainMatches(address.substringAfterLast('@'), it) }

    companion object {
        fun normaliseDomain(raw: String): String? {
            // Accepts "live.de", "@live.de", "*.live.de", "@*.live.de" and "*@live.de".
            val d = raw.trim().lowercase(Locale.ROOT)
                .removePrefix("*").removePrefix("@").removePrefix("*")
                .trim('.')
            if (d.isEmpty() || d.contains('*') || d.contains('@')) return null
            return d
        }

        /**
         * Like [normaliseDomain], but also refuses entries without a dot ("de", "*.de", "t-online"),
         * because one such typo in the block list would move almost every mail.
         */
        fun normaliseBlockedDomain(raw: String): String? =
            normaliseDomain(raw)?.takeIf { it.contains('.') }

        /** Block-list entries that will be ignored, so the app can point them out. */
        fun invalidBlockedEntries(entries: Collection<String>): List<String> =
            entries.filter { normaliseBlockedDomain(it) == null }

        fun domainMatches(domain: String, rule: String): Boolean =
            domain == rule || domain.endsWith(".$rule")

        /** The entries in [blocked] that cause [domain] to be blocked. */
        fun entriesBlocking(blocked: List<String>, domain: String): List<String> =
            blocked.filter { e -> normaliseBlockedDomain(e)?.let { domainMatches(domain, it) } == true }

        /**
         * Applies the change from [old] to [new] to [edited], so that a domain added in the
         * background is not lost when the user saves a text field that was filled before.
         */
        fun merge(edited: List<String>, old: List<String>, new: List<String>): List<String> =
            if (edited == old) new
            else edited.filterNot { it in old && it !in new } + new.filter { it !in old && it !in edited }

        /** Splits a text field into entries: one per line, commas and semicolons also accepted. */
        fun parseList(text: String): List<String> =
            text.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
