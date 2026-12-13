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
        blocked.mapNotNull { normaliseDomain(it) }.toSet()

    private val allowedAddresses: Set<String>
    private val allowedDomains: Set<String>

    init {
        val cleaned = allowed.map { it.trim().lowercase(Locale.ROOT).removePrefix("*") }.filter { it.isNotEmpty() }
        allowedAddresses = cleaned.filter { it.indexOf('@') > 0 }.toSet()
        allowedDomains = cleaned.filter { it.indexOf('@') <= 0 }.mapNotNull { normaliseDomain(it) }.toSet()
    }

    val blockedDomainList: List<String> get() = blockedDomains.toList()

    fun shouldMove(address: String?): Boolean {
        val addr = address?.trim()?.lowercase(Locale.ROOT) ?: return false
        val at = addr.lastIndexOf('@')
        if (at <= 0 || at == addr.length - 1) return false
        val domain = addr.substring(at + 1)
        if (addr in allowedAddresses) return false
        if (allowedDomains.any { domainMatches(domain, it) }) return false
        return blockedDomains.any { domainMatches(domain, it) }
    }

    companion object {
        fun normaliseDomain(raw: String): String? {
            // Accepts "live.de", "@live.de", "*.live.de", "@*.live.de" and "*@live.de".
            val d = raw.trim().lowercase(Locale.ROOT)
                .removePrefix("*").removePrefix("@").removePrefix("*")
                .trim('.')
            if (d.isEmpty() || d.contains('*') || d.contains('@')) return null
            return d
        }

        fun domainMatches(domain: String, rule: String): Boolean =
            domain == rule || domain.endsWith(".$rule")

        /** Splits a text field into entries: one per line, commas and semicolons also accepted. */
        fun parseList(text: String): List<String> =
            text.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
