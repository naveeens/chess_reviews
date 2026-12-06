package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wrklabs.chess.db.MoveRecord
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.review.BatchItem
import wrklabs.chess.review.BatchReviewer
import wrklabs.chess.review.BatchState
import wrklabs.chess.ui.duration
import wrklabs.chess.ui.reviewSummary

class BatchReviewTest {
    private fun item(key: String, auto: Boolean = false) =
        BatchItem(ImportedGame(key, "test", "A", "B", 1500, 1500, "1-0", "blitz", "1. e4 e5 *", 0L), "A", auto)

    @Test fun theStateKnowsWhatIsLeftAndWhatWaits() {
        val s = BatchState(items = listOf(item("a"), item("b"), item("c")), done = 1, progress = 0.5f)
        assertTrue(s.active && s.running)
        assertEquals(2, s.remaining)
        assertEquals("b", s.current?.game?.key)
        assertFalse(s.waiting("a"))                 // done already
        assertTrue(s.waiting("b") && s.waiting("c"))
        // Before a game is timed the guess is used; after, the games' own times: 1.5 games left at 10 s.
        assertEquals(15_000L, s.etaMs(10_000L))
        assertEquals(30_000L, s.copy(gameMs = listOf(20_000L)).etaMs(10_000L))
        assertFalse(s.copy(paused = true).running)
        assertFalse(s.copy(held = true).running)
        assertFalse(s.copy(limitUntil = 1L).running)
        assertFalse(s.copy(finishedAt = 1L).active)
    }

    @Test fun onlyGamesQueuedByThemselvesAreQuiet() {
        assertTrue(BatchState(items = listOf(item("a", auto = true))).quiet)
        assertFalse(BatchState(items = listOf(item("a", auto = true), item("b"))).quiet)
        assertFalse(BatchState().quiet)
    }

    @Test fun theMainlineStartsAtTheStartOrTheSetUpPosition() {
        assertEquals(5, BatchReviewer.mainlineOf("1. e4 e5 2. Nf3 Nc6 *").size)
        assertEquals(1, BatchReviewer.mainlineOf("*").size)
        val fen = "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1"
        val line = BatchReviewer.mainlineOf("[SetUp \"1\"]\n[FEN \"$fen\"]\n\n1. e4 *")
        assertEquals(fen, line.first().fen)
        assertEquals(2, line.size)
    }

    @Test fun aReviewInALineCountsOnlyYourSide() {
        fun m(i: Int, cls: String, fen: String) = MoveRecord("k", i, cls, 50.0, 50.0, "middlegame", "P", fen = fen)
        val moves = listOf(
            m(1, "BEST", "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"),
            m(2, "BLUNDER", "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"),
            m(3, "MISTAKE", "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"),
            m(5, "MISS", "rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 0 3"),
        )
        assertEquals("Accuracy 84 · 1 mistake, 1 miss · the first at move 2", reviewSummary(83.6, moves, PieceColor.WHITE))
        assertEquals("1 blunder · the first at move 1", reviewSummary(null, moves, PieceColor.BLACK))
        assertEquals("Accuracy 90 · no mistakes", reviewSummary(90.0, moves.take(1), PieceColor.WHITE))
    }

    @Test fun durationsReadPlainly() {
        assertEquals("under a minute", duration(20_000))
        assertEquals("4 min", duration(4 * 60_000))
        assertEquals("1 h 05 min", duration(65 * 60_000))
    }
}
