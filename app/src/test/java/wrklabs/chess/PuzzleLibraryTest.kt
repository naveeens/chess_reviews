package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wrklabs.chess.db.Health
import wrklabs.chess.db.Puzzle
import wrklabs.chess.db.PuzzleEntry
import wrklabs.chess.db.PuzzleFilter
import wrklabs.chess.db.PuzzleLibrary
import wrklabs.chess.db.PuzzleRange
import wrklabs.chess.db.PuzzleSort
import java.io.File

class PuzzleLibraryTest {
    private val now = 1_000_000L

    private fun e(seq: Int, rating: Int, themes: String, carded: Boolean = false, box: Int = 1, due: Long = 0, last: Long? = null) =
        PuzzleEntry(Puzzle("p$seq", seq, "x", "fen", listOf("a", "b"), rating, themes, "url"), carded, box, due, last)

    private val set = listOf(
        e(1, 1500, "fork middlegame"),                                   // new, at your rating
        e(2, 1650, "pin endgame"),                                       // new, 150 off
        e(3, 900, "fork mateIn1 oneMove"),                               // new, easy
        e(4, 1450, "fork", carded = true, due = now - 10, last = now - 100),   // due again
        e(5, 1520, "pin", carded = true, due = now + 99_999, last = now - 5), // coming back later
        e(6, 2100, "skewer", carded = true, box = 0, due = now - 5, last = now - 5), // wrong last time
    )

    @Test fun nearYouIsTwoHundredEitherSide() {
        val near = set.filter { PuzzleLibrary.matches(it, PuzzleFilter(), 1500) }.map { it.puzzle.seq }
        assertEquals(listOf(1, 2, 4, 5), near)
        assertEquals(listOf(3), set.filter { PuzzleLibrary.matches(it, PuzzleFilter(range = PuzzleRange.Easy), 1500) }.map { it.puzzle.seq })
        assertEquals(6, set.count { PuzzleLibrary.matches(it, PuzzleFilter(range = PuzzleRange.Any), 1500) })
    }

    @Test fun aThemeAndAHealthNarrowIt() {
        val forks = PuzzleFilter(theme = "fork", range = PuzzleRange.Any)
        assertEquals(listOf(1, 3, 4), set.filter { PuzzleLibrary.matches(it, forks, 1500) }.map { it.puzzle.seq })
        val weak = PuzzleFilter(range = PuzzleRange.Any, health = Health.Weak)
        assertEquals(listOf(6), set.filter { PuzzleLibrary.matches(it, weak, 1500) }.map { it.puzzle.seq })
        assertEquals(Health.New, set[0].health)
        assertEquals(Health.Okay, set[4].health)
    }

    @Test fun dueFirstThenNewNearestThenTheRest() {
        val shown = PuzzleLibrary.filter(set, PuzzleFilter(range = PuzzleRange.Any), 1500, now)
        assertEquals(listOf(4, 6, 1, 2, 3, 5), shown.map { it.puzzle.seq })
        val byRating = PuzzleLibrary.filter(set, PuzzleFilter(range = PuzzleRange.Any, sort = PuzzleSort.Rating), 1500, now)
        assertEquals(listOf(900, 1450, 1500, 1520, 1650, 2100), byRating.map { it.puzzle.rating })
        // Random is the same order each time.
        val r = PuzzleFilter(range = PuzzleRange.Any, sort = PuzzleSort.Random)
        assertEquals(PuzzleLibrary.filter(set, r, 1500, now), PuzzleLibrary.filter(set, r, 1500, now))
    }

    @Test fun aPracticeTakesWhatIsDueAndNewElseEverythingShown() {
        val shown = PuzzleLibrary.filter(set, PuzzleFilter(range = PuzzleRange.Any), 1500, now)
        assertEquals(listOf(4, 1, 6, 2, 3), PuzzleLibrary.session(shown, now).map { it.puzzle.seq })
        val later = listOf(set[4])
        assertEquals(later, PuzzleLibrary.session(later, now))
        assertFalse(set[4].card().isNew)
        assertTrue(set[0].card().isNew)
    }

    @Test fun theBundledSetFillsEveryFilterThemeButOne() {
        val all = File("src/main/assets/puzzles.csv").readLines().drop(1).map { PuzzleEntry(Puzzle.parse(it)!!) }
        val themes = PuzzleLibrary.themes(all)
        assertEquals(PuzzleLibrary.FILTER_THEMES - "smotheredMate", themes)
        // Near 1500 there is plenty to do.
        assertTrue(all.count { PuzzleLibrary.matches(it, PuzzleFilter(), 1500) } > 800)
    }
}
