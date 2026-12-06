package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import wrklabs.chess.db.Puzzle
import wrklabs.chess.model.ChessBoard
import java.io.File

class PuzzleSetTest {
    private val puzzles: List<Puzzle> by lazy {
        File("src/main/assets/puzzles.csv").readLines().drop(1).map { Puzzle.parse(it) ?: error("bad row: $it") }
    }

    @Test
    fun theSetSpreadsOverTheRatingsAndKeepsTheFirstThousand() {
        // tools/puzzles/select.py: the first set's 1000 under their numbers, then about 250 a 100 points from 600 to 2600.
        assertTrue(puzzles.size in 4000..6000)
        assertEquals(puzzles.size, puzzles.map { it.id }.toSet().size)
        assertEquals((1..puzzles.size).toList(), puzzles.map { it.seq })
        assertTrue(puzzles.take(1000).all { it.rating >= 1800 })
        assertTrue(puzzles.all { it.rating in 600..2700 })
        assertTrue(puzzles.count { it.rating < 1200 } >= 1000)
        // The level says how hard, by rating.
        for (p in puzzles) assertEquals(p.id, if (p.rating < 1200) "easy" else if (p.rating < 1800) "medium" else "hard", p.level)
    }

    @Test
    fun everyLinePlaysOutAndEndsOnYourMove() {
        for (p in puzzles) {
            assertTrue("${p.id}: a line ends on your move", p.moves.size % 2 == 0 && p.yourMoves >= 1)
            var board = ChessBoard.fromFen(p.fen)
            for (uci in p.moves) {
                val move = board.legalMoves().find { it.uci == uci }
                assertNotNull("${p.id}: $uci is not legal in ${board.toFen()}", move)
                board = board.makeMove(move!!)
            }
        }
    }

    @Test
    fun aRowIsParsedAndABadOneIsNot() {
        val p = Puzzle.parse("1,easy,9sSDa,r1rq4/pp2ppkp/3p1np1/4P3/1Pb5/2N5/P2QBPPP/1R3RK1 b - - 0 16,c4e2 e5f6 e7f6 c3e2,1800,advantage intermezzo,https://lichess.org/3vYyPxUj/black#32")!!
        assertEquals(listOf("c4e2", "e5f6", "e7f6", "c3e2"), p.moves)
        assertEquals(2, p.yourMoves)
        assertEquals(null, Puzzle.parse("not,a,row"))
    }
}
