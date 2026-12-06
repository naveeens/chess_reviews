package wrklabs.chess.play

import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.Move
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.ROOT_ID
import wrklabs.chess.training.LessonEntry
import wrklabs.chess.training.LessonPgn

/**
 * An opening Maia keeps to in a game, so the user can practise against it. Either a [tree] of lines (an opening line, or one of the
 * defences Maia knows) or a [setup], the squares a system puts its pieces on in about the order it does, with the moves to
 * get there left to Maia. [userWhite] is the side the user plays. [yours] is set for the opening lines (shipped or saved), where
 * leaving the line is worth a word.
 */
data class Prep(
    val key: String,
    val title: String,
    val userWhite: Boolean,
    val tree: GameTree? = null,
    val setup: List<String> = emptyList(),
    val yours: Boolean = false,
    /** A line of what it is, for the setup screen. */
    val about: String = "",
) {
    /**
     * This opening with the user on the [white] side. A tree plays as it is from either side. A set-up turned round is the
     * user's to play, so Maia has no squares to aim for and answers from the book.
     */
    fun playedAs(white: Boolean): Prep = when {
        white == userWhite -> this
        tree != null && yours -> copy(userWhite = white)
        tree != null -> copy(userWhite = white, about = "You play the $title; Maia keeps to its lines, now and then to other book moves.")
        else -> copy(userWhite = white, setup = emptyList(), about = "You play the $title; Maia answers with book moves.")
    }

    val startFen: String get() = tree?.nodes?.get(ROOT_ID)?.fen ?: ChessBoard.DEFAULT_FEN
    val userColor: PieceColor get() = if (userWhite) PieceColor.WHITE else PieceColor.BLACK
    val botColor: PieceColor get() = userColor.opponent()

    companion object {
        const val LESSON = "lesson:"

        fun of(entry: LessonEntry) = Prep(
            LESSON + entry.key, entry.title, entry.side == PieceColor.WHITE, tree = entry.chapter.tree, yours = true,
            about = "Maia keeps to the line, now and then to other book moves in the same opening, leaning to what you have met least.",
        )
    }
}

/** The opening book, as the prep sees it: whether a position is in it, and what it is called. */
class Theory(val isBook: (String) -> Boolean, val nameAt: (String) -> String?)

enum class PrepPhase { On, Done, LeftByYou, LeftByMaia }

/** Where a game is with its prep: still on it, at the end of it, or off it, after how many moves, and a line saying so. */
data class PrepStatus(val phase: PrepPhase, val plies: Int, val text: String) {
    val on: Boolean get() = phase == PrepPhase.On
}

/**
 * How Maia keeps to a [Prep]. Natural: where the prep has moves for Maia, Maia's own odds for them are raised so they take
 * [SHARE] of the choice between them, and the rest of its moves the remainder, the way a real opponent mostly plays what
 * it knows (its first move always keeps to it). A move Maia thinks next to nobody at its rating would play (under [PLAUSIBLE] together) is not forced on it.
 */
object Prepper {
    const val SHARE = 0.95f
    const val PLAUSIBLE = 0.001f
    /** A set-up is aimed for in the opening only: after this many moves Maia plays on its own. */
    const val SETUP_PLIES = 24
    /** How many of a set-up's squares, the next ones in its order, Maia aims for at a time. */
    const val SETUP_WINDOW = 4
    /** A move from the book beside a line's own: wanted at this weight, against 1 for a line move not yet met. */
    const val THEORY_WEIGHT = 0.5f
    /** And only one that at least this share of players at Maia's rating would play, so the book's oddities stay out. */
    const val THEORY_MIN = 0.05f

    /** Where [moves] (from the prep's start) leave the game with [prep]. */
    fun status(prep: Prep, moves: List<Move>): PrepStatus {
        // A set-up the user plays has nothing to report.
        if (prep.tree == null && prep.setup.isEmpty()) return PrepStatus(PrepPhase.Done, moves.size, "")
        val tree = prep.tree ?: return setupStatus(prep, moves)
        var node = tree.nodes.getValue(ROOT_ID)
        for ((i, m) in moves.withIndex()) {
            val next = node.children.mapNotNull { tree.nodes[it] }.firstOrNull { it.uci == m.uci }
            if (next == null) {
                val board = ChessBoard.fromFen(node.fen)
                val bysUser = board.turn == prep.userColor
                val expected = node.children.mapNotNull { tree.nodes[it]?.san }
                val at = label(node.fen, m.san)
                val text = when {
                    !bysUser -> "Maia left the line with $at${if (expected.isEmpty()) "" else " (the line has ${expected.joinToString(" or ")})"}."
                    prep.yours && expected.isNotEmpty() -> "You left your line with $at. It has ${expected.joinToString(" or ") { label(node.fen, it) }}."
                    else -> "You left the line with $at. Maia plays on its own now."
                }
                return PrepStatus(if (bysUser) PrepPhase.LeftByYou else PrepPhase.LeftByMaia, i, text)
            }
            node = next
        }
        return if (node.children.isEmpty() && moves.isNotEmpty()) PrepStatus(PrepPhase.Done, moves.size, "The line is over. Maia plays on its own now.")
        else PrepStatus(PrepPhase.On, moves.size, if (moves.isEmpty()) "In prep: ${prep.title}." else "In prep: ${prep.title}, ${moveCount(moves.size)} in.")
    }

    /** The node of [prep]'s tree that [moves] lead to, or null when they leave it. */
    fun nodeOf(prep: Prep, moves: List<Move>): String? {
        val tree = prep.tree ?: return null
        var node = tree.nodes.getValue(ROOT_ID)
        for (m in moves) node = node.children.mapNotNull { tree.nodes[it] }.firstOrNull { it.uci == m.uci } ?: return null
        return node.id
    }

    /** Maia's odds for its move after [moves], shifted towards the prep. [probs] are Maia's, by uci; [seen] counts how often each line has come up. */
    fun weigh(prep: Prep, moves: List<Move>, probs: Map<String, Float>, seen: Map<String, Int> = emptyMap(), theory: Theory? = null): Map<String, Float> {
        val line = lineMoves(prep, moves, probs.keys, seen, theory, probs)
        if (line.isEmpty()) return probs
        val inLine = line.keys.sumOf { (probs[it] ?: 0f).toDouble() }.toFloat()
        if (inLine < PLAUSIBLE) return probs
        // Within the line, the ones met least come up more; Maia's odds still decide between the rest.
        val weights = line.mapValues { (u, w) -> (probs[u] ?: 0f) * w }
        val wSum = weights.values.sum().takeIf { it > 0f } ?: return probs
        // Maia's first move always keeps to it: a London that opens 1. e4 is no practice for the London.
        val first = moves.size < 2
        val share = if (first) 1f else maxOf(inLine, SHARE)
        val rest = 1f - inLine
        return probs.mapValues { (u, p) -> if (u in line) weights.getValue(u) / wSum * share else if (rest > 0f) p / rest * (1f - share) else 0f }
    }

    /**
     * The prep's moves for Maia now, as uci to a weight for the ones met less; empty when it has none (the user's turn, off
     * the line and out of the book, the set-up done). [legal] are the moves there are.
     * With [theory], a line also lets Maia play the book's other moves in the same opening, where enough players ([probs])
     * would, and keeps it to the book once it has left the line.
     */
    internal fun lineMoves(
        prep: Prep, moves: List<Move>, legal: Set<String>, seen: Map<String, Int>,
        theory: Theory? = null, probs: Map<String, Float> = emptyMap(),
    ): Map<String, Float> {
        val fens = fensOf(prep.startFen, moves) ?: return emptyMap()
        val board = ChessBoard.fromFen(fens.last())
        if (board.turn != prep.botColor) return emptyMap()
        val tree = prep.tree
        if (tree != null) {
            val node = nodeOf(prep, moves)?.let { tree.nodes[it] }
            val own = node?.children.orEmpty().mapNotNull { tree.nodes[it] }.filter { it.uci in legal }.associate { it.uci!! to 1f / (1 + (seen[it.id] ?: 0)) }
            if (theory == null || moves.size >= SETUP_PLIES) return own
            // The openings a book move may lead to: in the line, the ones the line goes on to (so after 1.e4 e5 an Italian
            // stays an Italian, not any King's Pawn Game); off it, the one the game is in.
            val here = fens.asReversed().firstNotNullOfOrNull { theory.nameAt(it) }?.let(::familyOf)
            val families = if (node != null) descendants(tree, node.id).mapNotNull { theory.nameAt(it.fen)?.let(::familyOf) }.toSet().ifEmpty { setOfNotNull(here) }
                else if (theory.isBook(fens.last())) setOfNotNull(here) else emptySet()
            if (families.isEmpty()) return own
            val more = board.legalMoves().filter { m ->
                m.uci in legal && m.uci !in own && (probs[m.uci] ?: 0f) >= THEORY_MIN &&
                    board.makeMove(m).toFen().let { f -> theory.isBook(f) && (theory.nameAt(f)?.let(::familyOf) ?: here) in families }
            }.associate { it.uci to THEORY_WEIGHT }
            return own + more
        }
        if (moves.size >= SETUP_PLIES) return emptyMap()
        // A set-up the user plays: Maia answers with the book's moves in the opening the game is in.
        if (prep.setup.isEmpty()) {
            if (theory == null || !theory.isBook(fens.last())) return emptyMap()
            val here = fens.asReversed().firstNotNullOfOrNull { theory.nameAt(it) }?.let(::familyOf) ?: return emptyMap()
            return board.legalMoves().filter { m ->
                m.uci in legal && (probs[m.uci] ?: 0f) >= THEORY_MIN &&
                    board.makeMove(m).toFen().let { f -> theory.isBook(f) && (theory.nameAt(f)?.let(::familyOf) ?: here) == here }
            }.associate { it.uci to 1f }
        }
        val todo = prep.setup.filterNot { item -> fens.any { placed(item, ChessBoard.fromFen(it), prep.botColor) } }.take(Prepper.SETUP_WINDOW).filter { item -> after(item)?.let { first -> fens.any { placed(first, ChessBoard.fromFen(it), prep.botColor) } } ?: true }
        if (todo.isEmpty()) return emptyMap()
        return board.legalMoves().filter { it.uci in legal && todo.any { item -> reaches(item, board, it) } }.associate { it.uci to 1f }
    }

    private fun setupStatus(prep: Prep, moves: List<Move>): PrepStatus {
        val fens = fensOf(prep.startFen, moves) ?: return PrepStatus(PrepPhase.Done, 0, "")
        val done = prep.setup.count { item -> fens.any { placed(item, ChessBoard.fromFen(it), prep.botColor) } }
        return when {
            done == prep.setup.size -> PrepStatus(PrepPhase.Done, moves.size, "Maia's ${prep.title} is set up. It plays on its own now.")
            moves.size >= SETUP_PLIES -> PrepStatus(PrepPhase.Done, moves.size, "Out of the opening: Maia plays on its own now (${done} of ${prep.setup.size} of its set-up in place).")
            else -> PrepStatus(PrepPhase.On, moves.size, "Maia aims for the ${prep.title}: $done of ${prep.setup.size} in place.")
        }
    }

    /** Whether the set-up square [item] ("Nf3", "e3", "O-O") holds its piece of [color] on [board]. */
    internal fun placed(entry: String, board: ChessBoard, color: PieceColor): Boolean {
        val item = entry.substringBefore(':')
        if (item == "O-O" || item == "O-O-O") {
            val rank = if (color == PieceColor.WHITE) 1 else 8
            val file = if (item == "O-O") 'g' else 'c'
            val k = board.getPiece(sq("$file$rank")) ?: return false
            return k.type == PieceType.KING && k.color == color
        }
        val p = board.getPiece(sq(item.takeLast(2))) ?: return false
        return p.color == color && p.type == typeOf(item)
    }

    /** Whether [move] on [board] puts the piece of [item] on its square. */
    internal fun reaches(entry: String, board: ChessBoard, move: Move): Boolean {
        val item = entry.substringBefore(':')
        val piece = board.getPiece(move.from) ?: return false
        if (item == "O-O" || item == "O-O-O") return piece.type == PieceType.KING && move.to.name.first() == (if (item == "O-O") 'g' else 'c') && kotlin.math.abs(move.to.name.first() - move.from.name.first()) == 2
        // The file a piece comes from, where the set-up names it: "Nbd2".
        val from = item.drop(1).dropLast(2).singleOrNull()?.takeIf { it in 'a'..'h' && item.first().isUpperCase() }
        return piece.type == typeOf(item) && move.to.name == item.takeLast(2) && (from == null || move.from.name.first() == from)
    }

    /** The square that must be taken first, where the order matters: "e3:Bf4" waits for the bishop, which e3 would shut in. */
    private fun after(entry: String): String? = entry.substringAfter(':', "").takeIf { it.isNotEmpty() }

    private fun typeOf(item: String): PieceType = when (item.first()) {
        'N' -> PieceType.KNIGHT; 'B' -> PieceType.BISHOP; 'R' -> PieceType.ROOK; 'Q' -> PieceType.QUEEN; 'K' -> PieceType.KING
        else -> PieceType.PAWN
    }

    private fun sq(name: String) = wrklabs.chess.model.Square.fromName(name)

    private fun descendants(tree: wrklabs.chess.model.GameTree, id: String): List<wrklabs.chess.model.MoveNode> {
        val out = mutableListOf<wrklabs.chess.model.MoveNode>()
        val stack = ArrayDeque(tree.nodes[id]?.children.orEmpty())
        while (stack.isNotEmpty()) tree.nodes[stack.removeLast()]?.let { out += it; stack.addAll(it.children) }
        return out
    }

    /** "Italian Game" from "C53 Italian Game: Classical Variation". */
    internal fun familyOf(name: String): String = name.substringAfter(' ').substringBefore(':').trim()

    private fun fensOf(start: String, moves: List<Move>): List<String>? {
        val out = mutableListOf(start)
        var b = ChessBoard.fromFen(start)
        for (m in moves) {
            val legal = b.legalMoves().firstOrNull { it.uci == m.uci } ?: return null
            b = b.makeMove(legal); out += b.toFen()
        }
        return out
    }

    /** "6. Nf3" or "5... Nf6", for the move [san] made in the position [fen]. */
    private fun label(fen: String, san: String): String {
        val b = ChessBoard.fromFen(fen)
        return if (b.turn == PieceColor.WHITE) "${b.fullmoveNumber}. $san" else "${b.fullmoveNumber}... $san"
    }

    private fun moveCount(plies: Int): String { val n = (plies + 1) / 2; return "$n move${if (n == 1) "" else "s"}" }
}

/** The systems Maia can be asked to play, beside the opening lines. */
object PrepSystems {
    val all: List<Prep> by lazy {
        listOf(
            Prep("sys:london", "London System", userWhite = false, setup = listOf("d4", "Bf4", "e3:Bf4", "Nf3", "c3", "Nbd2", "Bd3", "h3", "O-O"),
                about = "Maia plays White: d4, Bf4, e3, c3, Nbd2, Bd3, in the order its moves allow."),
            Prep("sys:colle", "Colle System", userWhite = false, setup = listOf("d4", "Nf3", "e3", "Bd3", "c3", "Nbd2", "O-O", "Re1", "e4"),
                about = "Maia plays White: d4, Nf3, e3, Bd3, c3, Nbd2, castles, then e4."),
            Prep("sys:stonewall", "Stonewall Attack", userWhite = false, setup = listOf("d4", "e3", "Bd3", "f4", "Nf3:f4", "c3", "Nbd2", "O-O"),
                about = "Maia plays White: pawns on c3, d4, e3, f4, the bishop on d3."),
            Prep("sys:kid", "King's Indian set-up", userWhite = true, setup = listOf("Nf6", "g6", "Bg7", "d6", "O-O", "e5"),
                about = "Maia plays Black: Nf6, g6, Bg7, d6, castles, then e5, against whatever you open with."),
            tree("sys:caro", "Caro-Kann", CARO, "Maia plays Black: the Caro-Kann against 1. e4, the Slav against 1. d4."),
            tree("sys:sicilian-e6", "Sicilian with …e6", SICILIAN_E6, "Maia plays Black: 1... c5 and 2... e6, into the Taimanov and the Kan."),
        )
    }

    private fun tree(key: String, title: String, pgn: String, about: String) =
        Prep(key, title, userWhite = true, tree = LessonPgn.parseChapter(pgn).tree, about = about)

    private const val CARO = """1. e4 (1. d4 d5 2. c4 (2. Nf3 Nf6 3. c4 c6) 2... c6 3. Nf3 (3. Nc3 Nf6) 3... Nf6) (1. c4 c6 2. e4 d5) (1. Nf3 d5 2. g3 c6) 1... c6 2. d4 (2. Nc3 d5 3. Nf3 (3. d4 dxe4 4. Nxe4 Bf5) 3... Bg4 4. h3 Bxf3 5. Qxf3 e6) (2. c4 d5 3. exd5 cxd5 4. cxd5 Nf6) (2. d3 d5 3. Nd2 e5 4. Ngf3 Bd6) 2... d5 3. e5 (3. Nc3 dxe4 4. Nxe4 Bf5 5. Ng3 Bg6 6. h4 h6 7. Nf3 Nd7) (3. Nd2 dxe4 4. Nxe4 Bf5 5. Ng3 Bg6) (3. exd5 cxd5 4. Bd3 (4. c4 Nf6 5. Nc3 e6) 4... Nc6 5. c3 Nf6 6. Bf4 Bg4) (3. f3 e6 4. Nc3 Bb4) 3... Bf5 4. Nf3 (4. Nc3 e6 5. g4 Bg6 6. Nge2 c5) (4. h4 h5 5. c4 e6) 4... e6 5. Be2 c5 6. Be3 Nd7 *"""

    private const val SICILIAN_E6 = """1. e4 c5 2. Nf3 (2. Nc3 e6 3. Nf3 (3. g3 d5) 3... Nc6 4. d4 cxd4 5. Nxd4 Qc7) (2. c3 d5 3. exd5 Qxd5 4. d4 Nf6 5. Nf3 e6) (2. d4 cxd4 3. c3 d3) (2. Bc4 e6 3. Nc3 a6) 2... e6 3. d4 (3. Nc3 Nc6 4. d4 cxd4 5. Nxd4 Qc7) (3. c3 d5 4. exd5 exd5) (3. d3 Nc6 4. g3 d5) (3. b3 Nc6) 3... cxd4 4. Nxd4 Nc6 (4... a6 5. Bd3 Nf6 6. O-O Qc7) 5. Nc3 (5. Nb5 d6 6. c4 Nf6) 5... Qc7 6. Be2 a6 7. O-O Nf6 *"""
}
