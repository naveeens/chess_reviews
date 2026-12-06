package wrklabs.chess

import org.junit.Assert.*
import org.junit.Test
import wrklabs.chess.maia.Human
import wrklabs.chess.maia.HumanMove

class HumanTest {
    private fun h(played: Float, top: Float) = HumanMove(1500, played, "g1f3", top)

    @Test fun anyMoveCanBeDescribedWhateverItsGrade() {
        assertEquals("The most common move at 1500 (41%)", Human.describe(h(0.41f, 0.41f), "Nf3"))
        assertEquals("12% play this at 1500 · 41% play Nf3", Human.describe(h(0.12f, 0.41f), "Nf3"))
    }

    @Test fun ratingsAreHeldInsideWhatTheModelKnows() {
        assertEquals(600, Human.clampElo(300))
        assertEquals(2600, Human.clampElo(3200))
        assertEquals(1500, Human.clampElo(null))
        assertEquals(1234, Human.clampElo(null, 1234))
        assertEquals(1800, Human.clampElo(1800))
    }
}
