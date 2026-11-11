package wrklabs.chess

import org.junit.Assert.*
import org.junit.Test
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.engine.Score
import wrklabs.chess.play.MoveCheck

class MoveCheckTest {
    private fun cp(v: Int) = Score.Centipawns(v)

    @Test fun scoresAreShownFromYourSide() {
        assertTrue(MoveCheck.textFor(cp(30), PieceColor.WHITE).startsWith("+"))
        assertTrue(MoveCheck.textFor(cp(30), PieceColor.BLACK).startsWith("−"))
    }
}
