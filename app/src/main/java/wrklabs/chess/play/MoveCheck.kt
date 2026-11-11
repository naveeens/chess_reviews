package wrklabs.chess.play

import wrklabs.chess.engine.PieceColor
import wrklabs.chess.engine.Score
import wrklabs.chess.engine.format

/** Scores written for a player. */
object MoveCheck {
    /** A score from [side]'s point of view, as text: "+0.3", "-1.2", "Mate in 3". */
    fun textFor(score: Score, side: PieceColor): String {
        val sign = if (side == PieceColor.WHITE) 1 else -1
        return when (score) {
            is Score.Centipawns -> Score.Centipawns(score.value * sign).format()
            is Score.Mate -> Score.Mate(score.value * sign, score.matedColor).format()
        }
    }
}
