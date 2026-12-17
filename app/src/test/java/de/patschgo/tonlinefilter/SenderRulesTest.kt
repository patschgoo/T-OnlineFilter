package de.patschgo.tonlinefilter

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderRulesTest {

    private val rules = SenderRules(
        blocked = listOf("t-online.de", "@hotmail.com"),
        allowed = listOf("Mum@T-Online.de", "@friends.hotmail.com"),
    )

    @Test fun movesBlockedDomains() {
        assertTrue(rules.shouldMove("spammer@t-online.de"))
        assertTrue(rules.shouldMove("SPAMMER@HOTMAIL.COM"))
        assertTrue(rules.shouldMove("x@mail.t-online.de"))
    }

    @Test fun allowListWins() {
        assertFalse(rules.shouldMove("mum@t-online.de"))
        assertFalse(rules.shouldMove("bob@friends.hotmail.com"))
    }

    @Test fun ignoresOtherDomains() {
        assertFalse(rules.shouldMove("someone@gmail.com"))
        assertFalse(rules.shouldMove("x@not-t-online.de"))
        assertFalse(rules.shouldMove("t-online.de@gmail.com"))
        assertFalse(rules.shouldMove(null))
        assertFalse(rules.shouldMove("broken"))
    }

    @Test fun wildcardDomains() {
        val r = SenderRules(
            blocked = listOf("*.live.de", "@*.live.nl", " *@spam.com "),
            allowed = listOf("@*.good.live.de", "*@ok.live.nl"),
        )
        assertTrue(r.shouldMove("info@llo.live.de"))
        assertTrue(r.shouldMove("x@a.b.live.de"))
        assertTrue(r.shouldMove("x@live.de"))
        assertTrue(r.shouldMove("x@abc.live.nl"))
        assertTrue(r.shouldMove("a@spam.com"))
        assertFalse(r.shouldMove("x@olive.de"))
        assertFalse(r.shouldMove("x@mail.good.live.de"))
        assertFalse(r.shouldMove("x@ok.live.nl"))
        assertTrue(r.blockedDomainList.sorted() == listOf("live.de", "live.nl", "spam.com"))
    }

    @Test fun ignoresBrokenEntries() {
        assertTrue(SenderRules.normaliseDomain("*") == null)
        assertTrue(SenderRules.normaliseDomain("a*b.de") == null)
        assertTrue(SenderRules.normaliseDomain("*.") == null)
    }

    @Test fun parsesLists() {
        val list = SenderRules.parseList(" a.de \n\n b.de, c.de;d.de ")
        assertTrue(list == listOf("a.de", "b.de", "c.de", "d.de"))
    }

    @Test fun rejectsBlockEntriesWithoutDot() {
        val r = SenderRules(blocked = listOf("de", "*.de", "@com", "t-online", "live.de"), allowed = emptyList())
        assertTrue(r.blockedDomainList == listOf("live.de"))
        assertFalse(r.shouldMove("someone@gmail.de"))
        assertTrue(
            SenderRules.invalidBlockedEntries(listOf("de", "live.de", "bad@live.de", "*")) ==
                listOf("de", "bad@live.de", "*")
        )
    }

    @Test fun senderDomainWithTrailingDot() {
        assertTrue(rules.shouldMove("spammer@t-online.de."))
        assertFalse(rules.shouldMove("x@."))
        assertFalse(rules.shouldMove("mum@t-online.de."))
    }

    @Test fun allowListAcceptsAddressInAngleBrackets() {
        val r = SenderRules(blocked = listOf("t-online.de"), allowed = listOf("Mum <mum@t-online.de>", "<dad@t-online.de>"))
        assertFalse(r.shouldMove("mum@t-online.de"))
        assertFalse(r.shouldMove("dad@t-online.de"))
        assertTrue(r.shouldMove("other@t-online.de"))
    }
}
