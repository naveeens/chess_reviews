package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Test
import wrklabs.chess.db.Health
import wrklabs.chess.db.Kind
import wrklabs.chess.db.MistakeEntry
import wrklabs.chess.db.MistakeFilter
import wrklabs.chess.db.MistakeLibrary
import wrklabs.chess.db.MistakeSort
import wrklabs.chess.db.Phase
import wrklabs.chess.settings.mixed
import wrklabs.chess.settings.pick
import wrklabs.chess.ui.dueLabel

class MistakeLibraryTest {
    private val day = 86_400_000L
    private val now = 100 * day

    private fun e(id: String, phase: String = "middlegame", cls: String = "MISTAKE", loss: Double = 10.0, ended: Long = 0, card: Triple<Int, Long, Long?>? = null) =
        MistakeEntry(
            id, 21, cls, phase, "Qxd5", "Nf3", loss, "x", null, ended,
            carded = card != null, box = card?.first ?: 0, due = card?.second ?: 0, last = card?.third, reps = if (card != null) 1 else 0,
        )

    @Test
    fun healthFollowsTheCard() {
        assertEquals(Health.New, e("a").health)
        // Wrong the last time: due at the moment it was answered.
        assertEquals(Health.Weak, e("b", card = Triple(1, now - day, now - day)).health)
        assertEquals(Health.Weak, e("c", card = Triple(0, now, now)).health)
        assertEquals(Health.Okay, e("d", card = Triple(2, now + 3 * day, now)).health)
        assertEquals(Health.Steady, e("e", card = Triple(4, now + 16 * day, now)).health)
        assertEquals(11, e("a").moveNumber)
    }

    @Test
    fun filtersByPhaseKindAndHealth() {
        val all = listOf(e("o", "opening", "BLUNDER"), e("m", "middlegame", "MISS"), e("x", "endgame", "BLUNDER", card = Triple(4, now + 20 * day, now)))
        assertEquals(listOf("o"), MistakeLibrary.filter(all, MistakeFilter(phase = Phase.Opening)).map { it.id })
        assertEquals(setOf("o", "x"), MistakeLibrary.filter(all, MistakeFilter(kind = Kind.Blunder)).map { it.id }.toSet())
        assertEquals(listOf("x"), MistakeLibrary.filter(all, MistakeFilter(kind = Kind.Blunder, health = Health.Steady)).map { it.id })
        assertEquals("Endgame · Blunders · Weak", MistakeFilter(Phase.Endgame, Kind.Blunder, Health.Weak).label)
        assertEquals("All mistakes", MistakeFilter().label)
    }

    @Test
    fun sortsCostliestOrNewest() {
        val all = listOf(e("cheap", loss = 5.0, ended = 3), e("dear", loss = 40.0, ended = 1), e("mid", loss = 20.0, ended = 2))
        assertEquals(listOf("dear", "mid", "cheap"), MistakeLibrary.filter(all, MistakeFilter()).map { it.id })
        assertEquals(listOf("cheap", "mid", "dear"), MistakeLibrary.filter(all, MistakeFilter(sort = MistakeSort.Newest)).map { it.id })
    }

    @Test
    fun aSessionTakesDueThenNewThenAnything() {
        val due = e("due", loss = 1.0, card = Triple(1, now - day, now - 2 * day))
        val older = e("older", loss = 1.0, card = Triple(1, now - 3 * day, now - 4 * day))
        val later = e("later", loss = 50.0, card = Triple(3, now + 5 * day, now))
        val fresh = e("fresh", loss = 30.0)
        val freshDear = e("dear", loss = 60.0)
        val all = listOf(due, later, fresh, older, freshDear)
        // Mixed: due and new by turns, each in its own order.
        assertEquals(listOf("older", "dear", "due", "fresh"), MistakeLibrary.session(all, now))
        // The share of new: none, or all; short of one kind, the other makes up the number.
        assertEquals(listOf("older", "due"), MistakeLibrary.session(all, now, size = 2, newShare = 0))
        assertEquals(listOf("dear", "fresh"), MistakeLibrary.session(all, now, size = 2, newShare = 100))
        assertEquals(listOf("older", "dear", "due", "fresh"), MistakeLibrary.session(all, now, size = 4, newShare = 0))
        assertEquals(listOf("older", "dear"), MistakeLibrary.session(all, now, size = 2))
        // Endless: all of them.
        assertEquals(4, MistakeLibrary.session(all, now, size = 0).size)
        // Nothing due: the first ones as shown.
        assertEquals(listOf("later"), MistakeLibrary.session(listOf(later), now))
    }

    @Test
    fun saysWhenItComesBack() {
        assertEquals("New", dueLabel(e("a"), now))
        assertEquals("Due", dueLabel(e("a", card = Triple(1, now, now)), now))
        assertEquals("Tomorrow", dueLabel(e("a", card = Triple(1, now + day, now)), now))
        assertEquals("In 7 days", dueLabel(e("a", card = Triple(3, now + 7 * day, now)), now))
        assertEquals("In 5 weeks", dueLabel(e("a", card = Triple(5, now + 35 * day, now)), now))
        assertEquals("In 3 months", dueLabel(e("a", card = Triple(6, now + 90 * day, now)), now))
    }

    @Test
    fun mixedAlternatesUntilOneRunsOut() {
        assertEquals(listOf("d1", "n1", "d2", "n2", "n3", "n4"), mixed(listOf("d1", "d2"), listOf("n1", "n2", "n3", "n4")))
        assertEquals(listOf("d1", "n1", "d2", "d3"), mixed(listOf("d1", "d2", "d3"), listOf("n1")))
        assertEquals(listOf("n1"), mixed(emptyList(), listOf("n1")))
    }

    @Test
    fun theSplitTakesItsShareOfTheGoal() {
        val due = (1..20).map { "d$it" }
        val fresh = (1..20).map { "n$it" }
        // 30% of 10 new: 3 new, 7 repeats, by turns.
        assertEquals(listOf("d1", "n1", "d2", "n2", "d3", "n3", "d4", "d5", "d6", "d7"), pick(due, fresh, 10, 30))
        // Rounded: 25% of 10 is 3 new.
        assertEquals(3, pick(due, fresh, 10, 25).count { it.startsWith("n") })
        // Only 2 repeats waiting: 8 new make up the 10.
        assertEquals(8, pick(due.take(2), fresh, 10, 30).count { it.startsWith("n") })
        // Fewer than the goal in all: every one of them.
        assertEquals(5, pick(due.take(2), fresh.take(3), 10, 50).size)
        // Endless: all of them.
        assertEquals(40, pick(due, fresh, 0, 30).size)
    }
}
