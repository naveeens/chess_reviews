package wrklabs.chess.ui

import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.classifier.MoveClassifier
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.Move
import wrklabs.chess.model.ROOT_ID
import wrklabs.chess.model.Square

/**
 * After a drill is solved the board is yours: any move, for either side, each graded on its square. One of these is kept
 * for every move made, to take it back: the position before it, and the move and grade that were on show then.
 */
data class FreeStep(val board: ChessBoard, val last: Pair<Square, Square>?, val move: Move?, val grade: MoveClass?)

/** The grade of [move] played in [fen], as the review grades it: the positions before and after it are searched. Null if the engine has nothing to say. */
internal suspend fun gradeMove(fen: String, move: Move): MoveClass? {
    val (tree, id) = GameTree.create(fen).addMove(ROOT_ID, move.uci) ?: return null
    val parent = tree.nodes.getValue(ROOT_ID)
    val node = tree.nodes.getValue(id)
    val before = searchPosition(fen) ?: return null
    val after = searchPosition(node.fen) ?: return null
    return MoveClassifier.classifyGame(listOf(parent, node), mapOf(parent.fen to before, node.fen to after)).moves[node.id]?.cls
}
