package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.play.PlayGame
import wrklabs.chess.play.Prep
import wrklabs.chess.play.PrepPhase
import wrklabs.chess.play.PrepSystems
import wrklabs.chess.play.Prepper
import wrklabs.chess.training.LessonPgn

class PrepTest {
    private fun moves(vararg ucis: String) = PlayGame.replay(ucis.toList()).moves.also { assertEquals("all legal", ucis.size, it.size) }
    private fun system(key: String) = PrepSystems.all.first { it.key == key }

    /** A lesson of the user's, as White: the Italian, with a branch for Black at move 3. */
    private val italian = Prep(
        "lesson:test#0", "Italian", userWhite = true, yours = true,
        tree = LessonPgn.parseChapter("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 (3... Nf6 4. Ng5) 4. c3 *").tree,
    )

    @Test
    fun everySystemReads() {
        assertEquals(6, PrepSystems.all.size)
        PrepSystems.all.filter { it.tree != null }.forEach { assertTrue(it.title, it.tree!!.nodes.size > 20) }
        PrepSystems.all.filter { it.tree == null }.forEach { p ->
            // Each square of a set-up names a piece and a square, or castling.
            p.setup.forEach { assertTrue("${p.title} $it", it.startsWith("O-O") || Regex("[NBRQK]?[a-h]?[a-h][1-8](:[NBRQK]?[a-h][1-8])?").matches(it)) }
        }
    }

    @Test
    fun aLineIsFollowedUntilSomeoneLeavesIt() {
        val caro = system("sys:caro")
        assertEquals(PrepPhase.On, Prepper.status(caro, moves("e2e4", "c7c6", "d2d4", "d7d5")).phase)
        val off = Prepper.status(caro, moves("e2e4", "c7c6", "d2d4", "d7d5", "f1d3"))
        assertEquals(PrepPhase.LeftByYou, off.phase)
        assertEquals(4, off.plies)
        assertTrue(off.text, off.text.startsWith("You left the line with 3. Bd3"))
        val maia = Prepper.status(caro, moves("e2e4", "e7e5"))
        assertEquals(PrepPhase.LeftByMaia, maia.phase)
        assertTrue(maia.text, maia.text.contains("the line has c6"))
    }

    @Test
    fun leavingYourOwnLineSaysWhatItHas() {
        val s = Prepper.status(italian, moves("e2e4", "e7e5", "b1c3"))
        assertEquals(PrepPhase.LeftByYou, s.phase)
        assertEquals("You left your line with 2. Nc3. It has 2. Nf3.", s.text)
        assertEquals(PrepPhase.Done, Prepper.status(italian, moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "c2c3")).phase)
    }

    @Test
    fun maiaLeansToTheLineButKeepsSomeOfItself() {
        val caro = system("sys:caro")
        val odds = mapOf("c7c6" to 0.05f, "e7e5" to 0.5f, "c7c5" to 0.45f)
        // The first move keeps to the opening.
        val w0 = Prepper.weigh(caro, moves("e2e4"), odds)
        assertEquals(1f, w0.getValue("c7c6"), 1e-4f)
        assertEquals(0f, w0.getValue("e7e5"), 1e-4f)
        // After it, Maia keeps some of itself.
        val later = mapOf("d7d5" to 0.05f, "e7e6" to 0.5f, "g8f6" to 0.45f)
        val w = Prepper.weigh(caro, moves("e2e4", "c7c6", "d2d4"), later)
        assertEquals(0.95f, w.getValue("d7d5"), 1e-4f)
        assertEquals(0.05f * 0.5f / 0.95f, w.getValue("e7e6"), 1e-4f)
        assertEquals(1f, w.values.sum(), 1e-4f)
        // A line move nobody at the rating plays is not forced on Maia.
        val never = mapOf("c7c6" to 0.0001f, "e7e5" to 0.9999f)
        assertEquals(never, Prepper.weigh(caro, moves("e2e4"), never))
        // On the user's turn there is nothing to weigh.
        assertEquals(odds, Prepper.weigh(caro, moves(), odds))
    }

    @Test
    fun theBranchMetLeastComesUpMore() {
        val at = moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4")
        val odds = mapOf("f8c5" to 0.5f, "g8f6" to 0.5f)
        val fresh = Prepper.weigh(italian, at, odds)
        assertEquals(fresh.getValue("f8c5"), fresh.getValue("g8f6"), 1e-4f)
        val bc5 = Prepper.nodeOf(italian, at + moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5").last())!!
        val after = Prepper.weigh(italian, at, odds, mapOf(bc5 to 3))
        assertTrue(after.getValue("g8f6") > after.getValue("f8c5") * 3.9f)
    }

    @Test
    fun aSetUpAimsForItsNextSquares() {
        val london = system("sys:london")
        val start = ChessBoard.fromFen(ChessBoard.DEFAULT_FEN).legalMoves().map { it.uci }.toSet()
        val first = Prepper.lineMoves(london, emptyList(), start, emptyMap())
        // d4 and Nf3; e3 waits for the bishop, which it would shut in.
        assertEquals(setOf("d2d4", "g1f3"), first.keys)
        val after = moves("d2d4", "d7d5")
        val legal = PlayGame.replay(listOf("d2d4", "d7d5")).board.legalMoves().map { it.uci }.toSet()
        val next = Prepper.lineMoves(london, after, legal, emptyMap())
        assertTrue(next.keys.toString(), "c1f4" in next && "g1f3" in next)
        assertFalse("e3 waits for Bf4", "e2e3" in next)
        // Black's move: nothing for Maia, who is White.
        assertTrue(Prepper.lineMoves(london, moves("d2d4"), legal, emptyMap()).isEmpty())
    }

    @Test
    fun aSetUpIsDoneOnceItsPiecesAreOut() {
        val stonewall = system("sys:stonewall")
        val game = moves("d2d4", "d7d5", "e2e3", "g8f6", "f1d3", "e7e6", "f2f4", "c7c5", "g1f3", "b8c6", "c2c3", "f8d6", "b1d2", "e8g8", "e1g1")
        assertEquals(PrepPhase.Done, Prepper.status(stonewall, game).phase)
        assertEquals(PrepPhase.On, Prepper.status(stonewall, game.dropLast(1)).phase)
    }
}
