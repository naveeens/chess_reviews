package wrklabs.chess

import org.junit.Assert.*
import org.junit.Test
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.ui.*

class GameQueryTest {
    private val now = 1_800_000_000_000L
    private val day = GameQuery.DAY_MS

    private fun item(
        key: String, opp: String, mineWhite: Boolean = true, result: String = "1-0", myR: Int? = 1500, oppR: Int? = 1500,
        time: String = "blitz", source: String = "lichess", ageDays: Int = 1, accuracy: Double? = null, reviewed: Boolean = accuracy != null,
    ): GameItem {
        val white = if (mineWhite) "me" else opp; val black = if (mineWhite) opp else "me"
        val g = ImportedGame(key, source, white, black, if (mineWhite) myR else oppR, if (mineWhite) oppR else myR, result, time, "1. e4 *", now - ageDays * day)
        return GameItem(g, "me", accuracy, reviewed)
    }

    private val games = listOf(
        item("a", "Alice", result = "1-0", oppR = 1700, time = "blitz", ageDays = 2, accuracy = 90.0),
        item("b", "bob", mineWhite = false, result = "1-0", oppR = 1300, time = "bullet", ageDays = 10, accuracy = 70.0),   // I was Black and lost
        item("c", "Carol", result = "1/2-1/2", oppR = 1500, time = "rapid", source = "chesscom", ageDays = 40),
        item("d", "alice2", result = "0-1", oppR = 1900, time = "daily", source = "chesscom", ageDays = 400, accuracy = 55.0),
        item("e", "Maia", result = "1-0", oppR = 1400, time = "casual", source = "play", ageDays = 0, myR = 1500),
        item("f", "Frank", result = "1-0", oppR = null, time = "ultraBullet", ageDays = 5),
    )
    private fun keys(q: GameQuery) = q.apply(games, now).map { it.game.key }

    @Test fun noQueryShowsEverythingNewestFirst() = assertEquals(listOf("e", "a", "f", "b", "c", "d"), keys(GameQuery()))

    @Test fun searchMatchesPartOfTheOpponentsNameWithoutCase() {
        assertEquals(listOf("a", "d"), keys(GameQuery(search = " ALIC ")))
        assertTrue(keys(GameQuery(search = "zzz")).isEmpty())
    }

    @Test fun resultIsRelativeToMyColour() {
        assertEquals(listOf("e", "a", "f"), keys(GameQuery(result = ResultFilter.Won)))
        assertEquals(listOf("b", "d"), keys(GameQuery(result = ResultFilter.Lost)))     // b: 1-0 with me as Black
        assertEquals(listOf("c"), keys(GameQuery(result = ResultFilter.Drawn)))
    }

    @Test fun colourTimeSourceAndReviewedFilters() {
        assertEquals(listOf("b"), keys(GameQuery(colour = ColourFilter.Black)))
        assertEquals(listOf("f", "b"), keys(GameQuery(time = TimeGroup.Bullet)))          // ultraBullet counts as bullet
        assertEquals(listOf("d"), keys(GameQuery(time = TimeGroup.Classical)))            // daily counts as classical
        assertEquals(listOf("e"), keys(GameQuery(source = SourceFilter.Played)))
        assertEquals(listOf("c", "d"), keys(GameQuery(source = SourceFilter.ChessCom)))
        assertEquals(listOf("a", "b", "d"), keys(GameQuery(reviewed = ReviewedFilter.Reviewed)))
        assertEquals(listOf("e", "f", "c"), keys(GameQuery(reviewed = ReviewedFilter.NotYet)))
    }

    @Test fun dateFiltersAreRollingPeriods() {
        assertEquals(listOf("e", "a", "f"), keys(GameQuery(date = DateFilter.Week)))
        assertEquals(listOf("e", "a", "f", "b"), keys(GameQuery(date = DateFilter.Month)))
        assertEquals(listOf("e", "a", "f", "b", "c"), keys(GameQuery(date = DateFilter.Year)))
    }

    @Test fun opponentRatedAboveOrBelowMeLeavesOutGamesWithoutRatings() {
        assertEquals(listOf("a", "d"), keys(GameQuery(opponent = OpponentFilter.Stronger)))
        assertEquals(listOf("e", "b"), keys(GameQuery(opponent = OpponentFilter.Weaker)))
    }

    @Test fun filtersCombine() {
        assertEquals(listOf("a"), keys(GameQuery(search = "alice", result = ResultFilter.Won, time = TimeGroup.Blitz)))
        assertEquals(1, GameQuery(search = "x", result = ResultFilter.Won).filtersOn)
        assertTrue(GameQuery(search = "x").active); assertFalse(GameQuery().active)
        assertFalse(GameQuery(search = "x", result = ResultFilter.Won, sort = GameSort.Oldest).cleared().active)
        assertEquals(GameSort.Oldest, GameQuery(sort = GameSort.Oldest).cleared().sort)   // clearing keeps the order
    }

    @Test fun sortsPutGamesWithoutTheSortedValueLast() {
        assertEquals(listOf("d", "c", "b", "f", "a", "e"), keys(GameQuery(sort = GameSort.Oldest)))
        assertEquals(listOf("a", "b", "d", "e", "f", "c"), keys(GameQuery(sort = GameSort.BestAccuracy)))
        assertEquals(listOf("d", "b", "a", "e", "f", "c"), keys(GameQuery(sort = GameSort.WorstAccuracy)))
        assertEquals(listOf("d", "a", "c", "e", "b", "f"), keys(GameQuery(sort = GameSort.HighestOpponent)))
        assertEquals(listOf("b", "e", "c", "a", "d", "f"), keys(GameQuery(sort = GameSort.LowestOpponent)))
        assertEquals(listOf("d", "a", "c", "e", "b", "f"), keys(GameQuery(sort = GameSort.ToughestForMe)))
    }

    @Test fun theSummaryCountsWhatIsShown() {
        assertEquals("No games", summaryOf(emptyList()))
        assertEquals("1 game · 1 won · 0 lost · 0 drawn · accuracy 90%", summaryOf(listOf(games[0])))
        val all = summaryOf(games)
        assertTrue(all, all.startsWith("6 games · 3 won · 2 lost · 1 drawn"))
        assertTrue(all, all.endsWith("accuracy 71%"))     // (90 + 70 + 55) / 3
    }

    @Test fun timeGroupsCoverWhatTheSitesSend() {
        assertEquals(TimeGroup.Rapid, TimeGroup.of("rapid")); assertEquals(TimeGroup.Rapid, TimeGroup.of("something new"))
        assertEquals(TimeGroup.Classical, TimeGroup.of("correspondence")); assertEquals(TimeGroup.Casual, TimeGroup.of("casual"))
    }

    @Test fun countsFullMovesOfTheMainLineOnly() {
        val pgn = """[Event "Live"]
[White "a"]
[Black "b"]

1. e4 { [%clk 0:03:00] } 1... e5 { [%clk 0:02:59] } 2. Nf3 $1 Nc6 (2... d6 3. d4) 3. Bb5 a6 {A comment (with brackets) 4. O-O}
4. O-O Nf6 5. Qxf7+?? Kxf7 6. Bc4+ d5 7. exd5 1-0"""
        assertEquals(7, countMoves(pgn))          // 13 plies: White's 7th counts
        assertEquals(1, countMoves("1. e4 *"))
        assertEquals(0, countMoves("[Event \"x\"]\n\n*"))
        assertEquals(2, countMoves("1. e4 e5 2. e8=Q+ 0-0 1/2-1/2"))
    }

    @Test fun lengthFilterAndSorts() {
        fun long(key: String, moves: Int) = item(key, key).let { GameItem(it.game.copy(pgn = (1..moves).joinToString(" ") { n -> "$n. Nf3 Nf6" } + " *"), "me", null, false) }
        val list = listOf(long("s", 20), long("m", 21), long("l", 60), long("v", 61), long("t", 3))
        fun k(q: GameQuery) = q.apply(list, now).map { it.game.key }
        assertEquals(setOf("s", "t"), k(GameQuery(length = LengthFilter.Short)).toSet())
        assertEquals(listOf("m"), k(GameQuery(length = LengthFilter.Medium)))
        assertEquals(listOf("l"), k(GameQuery(length = LengthFilter.Long)))
        assertEquals(listOf("v"), k(GameQuery(length = LengthFilter.VeryLong)))
        assertEquals(listOf("v", "l", "m", "s", "t"), k(GameQuery(sort = GameSort.Longest)))
        assertEquals(listOf("t", "s", "m", "l", "v"), k(GameQuery(sort = GameSort.Shortest)))
        assertEquals(1, GameQuery(length = LengthFilter.Long).filtersOn)
        assertNull(GameQuery(length = LengthFilter.Long).cleared().length)
    }

    @Test fun gamesWithNoMovesAreNotOfferedForReview() {
        // A Chess.com game resigned before the first move: tags, then just the result.
        val empty = item("e", "e").let { GameItem(it.game.copy(pgn = "[Event \"Live Chess\"]\n[Result \"0-1\"]\n\n0-1\n"), "me", null, false) }
        val played = item("p", "p").let { GameItem(it.game.copy(pgn = "1. e4 e5 0-1"), "me", null, false) }
        assertEquals(0, empty.moves)
        assertTrue(!empty.played && !empty.toReview)
        assertTrue(played.toReview)
        assertEquals(listOf("p"), GameQuery(reviewed = ReviewedFilter.NotYet).apply(listOf(empty, played), now).map { it.game.key })
        assertEquals(emptyList<String>(), GameQuery(reviewed = ReviewedFilter.Reviewed).apply(listOf(empty, played), now).map { it.game.key })
    }
}
