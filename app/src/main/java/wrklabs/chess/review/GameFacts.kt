package wrklabs.chess.review

import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.MoveNode
import wrklabs.chess.model.PieceType

/** The stage of the game a position is in, as saved with each reviewed move. */
enum class Phase(val key: String) { OPENING("opening"), MIDDLEGAME("middlegame"), ENDGAME("endgame") }

/**
 * The phase of a position, from what is on the board (after the idea of Lichess's divider):
 * an endgame once six or fewer pieces other than kings and pawns are left; the opening while the book still knows
 * the position, or early on while both back ranks are still mostly full and few pieces have gone; else the middlegame.
 */
fun phaseOf(fen: String, inBook: Boolean = false): Phase {
    val board = ChessBoard.fromFen(fen)
    var pieces = 0
    var whiteBack = 0
    var blackBack = 0
    for (rank in 0 until 8) for (file in 0 until 8) {
        val p = board.getPiece(file, rank) ?: continue
        if (p.type != PieceType.PAWN && p.type != PieceType.KING) pieces++
        if (p.type != PieceType.PAWN) {
            if (rank == 0 && p.color == PieceColor.WHITE) whiteBack++
            if (rank == 7 && p.color == PieceColor.BLACK) blackBack++
        }
    }
    if (pieces <= 6) return Phase.ENDGAME
    if (inBook) return Phase.OPENING
    val ply = wrklabs.chess.model.GameTree.plyFromFen(fen)
    // Developed: fewer than five pieces left on either back rank, or the first exchanges of pieces made.
    return if (ply <= 30 && pieces > 10 && whiteBack >= 5 && blackBack >= 5) Phase.OPENING else Phase.MIDDLEGAME
}

/** A PGN TimeControl, "300+2", as the base and the increment in seconds; null for "-" or a correspondence "1/259200". */
fun parseTimeControl(tc: String?): Pair<Int, Int>? {
    val m = Regex("""^(\d+)(?:\+(\d+))?$""").matchEntire(tc?.trim() ?: return null) ?: return null
    return m.groupValues[1].toInt() to (m.groupValues[2].toIntOrNull() ?: 0)
}

/**
 * How long each move of [mainline] took, in seconds, from the clocks after the moves: the mover's clock before it,
 * less the clock after it, plus the increment. The first move of each side counts from [base]. Null where a clock is missing.
 * Index i is the move mainline[i] (index 0, the start, is always null).
 */
fun timeSpent(mainline: List<MoveNode>, base: Int?, inc: Int): List<Double?> = mainline.indices.map { i ->
    if (i == 0) return@map null
    val now = mainline[i].clock ?: return@map null
    val before = if (i - 2 >= 1) mainline[i - 2].clock else base?.toDouble()
    before?.let { (it - now + inc).coerceAtLeast(0.0) }
}

/** Whether the game ended on time, from its Termination header ("Time forfeit", "won on time"). */
fun endedOnTime(termination: String?): Boolean = termination?.contains("time", ignoreCase = true) == true &&
    !termination.contains("insufficient", ignoreCase = true)

/** A game's moves as a tree, from its PGN: from a set-up position when it says so, with the clock after each move. */
fun gameTree(pgn: String): wrklabs.chess.model.GameTree {
    val parsed = wrklabs.chess.importer.PgnParser.parse(pgn)
    var tree = wrklabs.chess.model.GameTree.create(parsed.headers["FEN"]?.takeIf { parsed.headers["SetUp"] == "1" } ?: ChessBoard.DEFAULT_FEN)
    var id = wrklabs.chess.model.ROOT_ID
    for ((i, san) in parsed.moves.withIndex()) {
        val (t, n) = tree.addMoveBySan(id, san, parsed.clocks.getOrNull(i)) ?: break
        tree = t
        id = n
    }
    return tree
}

/** The start and the game's moves, as the review goes through them. */
fun mainlineOf(tree: wrklabs.chess.model.GameTree): List<MoveNode> = listOf(tree.nodes.getValue(wrklabs.chess.model.ROOT_ID)) + tree.getMainLine()
