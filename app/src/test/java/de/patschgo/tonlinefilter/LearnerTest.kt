package de.patschgo.tonlinefilter

import de.patschgo.tonlinefilter.Question.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnerTest {

    private fun rules(vararg blocked: String, allowed: List<String> = emptyList()) =
        SenderRules(blocked.toList(), allowed)

    private fun learn(
        rules: SenderRules = rules(),
        declined: Set<String> = emptySet(),
        moved: List<String> = emptyList(),
        maybe: List<String> = emptyList(),
        out: List<String> = emptyList(),
    ) = Learner.learn(rules, "me@my-own.de", declined, moved, maybe, out)

    @Test fun addsNewDomain() {
        val r = learn(moved = listOf("News@Shop.de", "other@shop.de"))
        assertEquals(listOf("shop.de"), r.addDomains)
        assertEquals(listOf(Question(Kind.ADDED, "shop.de", listOf("news@shop.de"))), r.questions)
    }

    @Test fun asksForSharedAndOwnDomains() {
        val r = learn(moved = listOf("a@gmail.com", "b@my-own.de", "c@co.uk"))
        assertEquals(emptyList<String>(), r.addDomains)
        assertEquals(listOf("gmail.com", "my-own.de", "co.uk"), r.questions.map { it.domain })
        assertTrue(r.questions.all { it.kind == Kind.BLOCK })
    }

    @Test fun asksWhenNotCertainUnlessDeclinedBefore() {
        assertEquals(Kind.BLOCK, learn(maybe = listOf("a@shop.de")).questions.single().kind)
        assertEquals(0, learn(maybe = listOf("a@shop.de"), declined = setOf("shop.de")).questions.size)
    }

    @Test fun ignoresBlockedAllowedAndOddSenders() {
        val r = learn(
            rules("live.de", allowed = listOf("mum@family.de")),
            moved = listOf("x@mail.live.de", "mum@family.de", "", "a@b", "a@[1.2.3.4]", "a@x.de,y.de", "a b@x.de"),
        )
        assertEquals(Learner.Result(emptyList(), emptyList()), r)
    }

    @Test fun asksToUnblockOnlyWhenTheBlockListWasTheReason() {
        val r = learn(rules("live.de"), out = listOf("a@mail.live.de", "b@shop.de"))
        assertEquals(listOf(Question(Kind.UNBLOCK, "mail.live.de", listOf("a@mail.live.de"))), r.questions)
    }

    @Test fun questionsMergeCloseAndSurviveStorage() {
        var list = listOf(Question(Kind.ADDED, "shop.de", listOf("a@shop.de")))
        list = Question.add(list, Question(Kind.UNBLOCK, "shop.de", listOf("a@shop.de")))
        list = Question.add(list, Question(Kind.UNBLOCK, "shop.de", listOf("b@shop.de")))
        assertEquals(listOf(Question(Kind.UNBLOCK, "shop.de", listOf("a@shop.de", "b@shop.de"))), list)
        assertEquals(list, Question.parse(Question.serialise(list)))
        assertTrue(list[0].stillOpen(rules("shop.de")))
        assertFalse(list[0].stillOpen(rules()))
        assertFalse(list[0].stillOpen(rules("shop.de", allowed = listOf("@shop.de"))))
    }

    @Test fun findsEntriesToRemove() {
        val list = listOf("*.live.de", "shop.de", "@mail.live.de")
        assertEquals(listOf("*.live.de", "@mail.live.de"), SenderRules.entriesBlocking(list, "mail.live.de"))
        assertEquals(listOf("*.live.de"), SenderRules.entriesBlocking(list, "live.de"))
    }

    @Test fun mergeKeepsUnsavedEditsAndBackgroundChanges() {
        val old = listOf("a.de", "b.de")
        assertEquals(listOf("a.de", "c.de"), SenderRules.merge(old, old, listOf("a.de", "c.de")))
        assertEquals(
            listOf("a.de", "typed.de", "c.de"),
            SenderRules.merge(listOf("a.de", "b.de", "typed.de"), old, listOf("a.de", "c.de"))
        )
    }

    @Test fun damagedStateIsIgnored() {
        assertNull(TrackerState.parse(null))
        assertNull(TrackerState.parse("rubbish"))
    }
}
