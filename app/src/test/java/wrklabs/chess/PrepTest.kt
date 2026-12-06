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

    // ── Book moves beside a line's own ──

    private val theory: wrklabs.chess.play.Theory by lazy {
        val data = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<wrklabs.chess.classifier.BookData>(java.io.File("src/main/assets/openings.json").readText())
        fun key(fen: String) = fen.split(' ').take(3).joinToString(" ")
        wrklabs.chess.play.Theory({ data.positions.containsKey(key(it)) }, { f -> data.positions[key(f)]?.takeIf { it >= 0 }?.let { data.names[it] } })
    }
    private fun everyMove(at: List<wrklabs.chess.model.Move>): Map<String, Float> {
        val b = PlayGame.replay(at.map { it.uci }).board
        return b.legalMoves().associate { it.uci to 0.1f }
    }

    @Test
    fun maiasFirstMoveIsTheLinesEvenWithTheBook() {
        val asBlack = italian.copy(userWhite = false)
        val w = Prepper.lineMoves(asBlack, moves(), everyMove(moves()).keys, emptyMap(), theory, everyMove(moves()))
        assertEquals(setOf("e2e4"), w.keys)
    }

    @Test
    fun theBookAddsMovesOfTheSameOpeningOnly() {
        // Maia is Black after 3.Bc4: the line has Bc5 and Nf6; the book adds other Italian moves, like the Hungarian 3...Be7.
        val at = moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4")
        val w = Prepper.lineMoves(italian, at, everyMove(at).keys, emptyMap(), theory, everyMove(at))
        assertEquals(1f, w["f8c5"]); assertEquals(1f, w["g8f6"])
        assertEquals(Prepper.THEORY_WEIGHT, w["f8e7"])
        assertTrue(w.keys.all { u -> val f = PlayGame.replay(at.map { it.uci } + u).board.toFen(); theory.isBook(f) })
        // Maia as White after 2...Nc6: the Ruy Lopez and the Scotch are other openings, not the Italian.
        val asBlack = italian.copy(userWhite = false)
        val at2 = moves("e2e4", "e7e5", "g1f3", "b8c6")
        val w2 = Prepper.lineMoves(asBlack, at2, everyMove(at2).keys, emptyMap(), theory, everyMove(at2))
        assertTrue(w2.toString(), "f1c4" in w2)
        assertFalse(w2.toString(), "f1b5" in w2 || "d2d4" in w2)
        // After 1.e4 e5 the book has 2.Qh5, a King's Pawn Game; this line goes on to the Italian, so it is not one of them.
        val at3 = moves("e2e4", "e7e5")
        val w3 = Prepper.lineMoves(asBlack, at3, everyMove(at3).keys, emptyMap(), theory, everyMove(at3))
        assertFalse(w3.toString(), "d1h5" in w3)
    }

    @Test
    fun aMoveFewWouldPlayIsNotAdded() {
        val at = moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4")
        val odds = everyMove(at).mapValues { (u, _) -> if (u == "f8e7") 0.01f else 0.1f }
        assertFalse("f8e7" in Prepper.lineMoves(italian, at, odds.keys, emptyMap(), theory, odds))
    }

    @Test
    fun offTheLineMaiaKeepsToTheBook() {
        // The user leaves the line with 4.d3; Maia's answers are all book moves in the Italian.
        val at = moves("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3")
        val w = Prepper.lineMoves(italian, at, everyMove(at).keys, emptyMap(), theory, everyMove(at))
        assertTrue(w.toString(), w.isNotEmpty())
        assertTrue(w.keys.all { u -> theory.isBook(PlayGame.replay(at.map { it.uci } + u).board.toFen()) })
    }

    @Test
    fun aSystemTurnedRoundIsYoursAndMaiaAnswersFromTheBook() {
        val london = system("sys:london").playedAs(true)
        assertTrue(london.userWhite); assertTrue(london.setup.isEmpty())
        assertEquals("", Prepper.status(london, moves("d2d4")).text)
        // After 1.d4 d5 2.Bf4 Maia, now Black, plays book moves only.
        val at = moves("d2d4", "d7d5", "c1f4")
        val w = Prepper.lineMoves(london, at, everyMove(at).keys, emptyMap(), theory, everyMove(at))
        assertTrue(w.toString(), w.isNotEmpty())
        assertTrue(w.keys.all { u -> theory.isBook(PlayGame.replay(at.map { it.uci } + u).board.toFen()) })
        // The same side as usual leaves it as it was.
        assertEquals(system("sys:london"), system("sys:london").playedAs(false))
    }

    @Test
    fun aTreeSystemTurnedRoundKeepsItsMoves() {
        val caro = PrepSystems.all.first { it.tree != null }
        val turned = caro.playedAs(!caro.userWhite)
        assertEquals(caro.tree, turned.tree)
        assertEquals(!caro.userWhite, turned.userWhite)
    }
}
