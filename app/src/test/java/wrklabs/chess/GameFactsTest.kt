package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import wrklabs.chess.importer.PgnParser
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.ROOT_ID
import wrklabs.chess.review.Phase
import wrklabs.chess.review.endedOnTime
import wrklabs.chess.review.parseTimeControl
import wrklabs.chess.review.phaseOf
import wrklabs.chess.review.timeSpent

class GameFactsTest {
    @Test fun startIsOpening() = assertEquals(Phase.OPENING, phaseOf(ChessBoard.DEFAULT_FEN))

    @Test fun developedIsMiddlegame() =
        assertEquals(Phase.MIDDLEGAME, phaseOf("r2q1rk1/pp2bppp/2n1bn2/3p4/3P4/2NBBN2/PP3PPP/R2Q1RK1 w - - 4 11"))

    @Test fun bookKeepsTheOpening() =
        assertEquals(Phase.OPENING, phaseOf("r2q1rk1/pp2bppp/2n1bn2/3p4/3P4/2NBBN2/PP3PPP/R2Q1RK1 w - - 4 11", inBook = true))

    @Test fun fewPiecesIsEndgame() =
        assertEquals(Phase.ENDGAME, phaseOf("8/5pk1/4p1p1/3r4/8/4R1P1/5PK1/8 w - - 0 40"))

    @Test fun queensAndRooksEachIsEndgame() =
        assertEquals(Phase.ENDGAME, phaseOf("3rr1k1/5ppp/8/2q5/8/2Q5/5PPP/3RR1K1 w - - 0 30"))

    @Test fun timeControl() {
        assertEquals(300 to 2, parseTimeControl("300+2"))
        assertEquals(600 to 0, parseTimeControl("600"))
        assertNull(parseTimeControl("-"))
        assertNull(parseTimeControl("1/259200"))
    }

    @Test fun clocksAndTimeSpent() {
        val pgn = """
            [TimeControl "180+2"]

            1. e4 { [%clk 0:03:00] } e5 { [%clk 0:02:58.5] } 2. Nf3 { [%clk 0:02:51] } Nc6 { [%clk 0:02:59] } 1-0
        """.trimIndent()
        val parsed = PgnParser.parse(pgn)
        assertEquals(listOf(180.0, 178.5, 171.0, 179.0), parsed.clocks)
        var tree = GameTree.create(); var id = ROOT_ID
        parsed.moves.forEachIndexed { i, san -> val (t, n) = tree.addMoveBySan(id, san, parsed.clocks[i])!!; tree = t; id = n }
        val line = listOf(tree.nodes.getValue(ROOT_ID)) + tree.getMainLine()
        // e4: 180 - 180 + 2; e5: 180 - 178.5 + 2; Nf3: 180 - 171 + 2; Nc6: 178.5 - 179 + 2.
        assertEquals(listOf(null, 2.0, 3.5, 11.0, 1.5), timeSpent(line, 180, 2))
    }

    @Test fun onTime() {
        assertEquals(true, endedOnTime("Time forfeit"))
        assertEquals(true, endedOnTime("Bob won on time"))
        assertEquals(false, endedOnTime("Game drawn by timeout vs insufficient material"))
        assertEquals(false, endedOnTime("Normal"))
    }
}
