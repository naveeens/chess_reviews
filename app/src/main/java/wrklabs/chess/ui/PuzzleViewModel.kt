package wrklabs.chess.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import wrklabs.chess.db.CardRepository
import wrklabs.chess.db.PuzzleCard
import wrklabs.chess.db.PuzzleRepository
import wrklabs.chess.db.PuzzleSummary
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.Move
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.Square
import wrklabs.chess.sound.SoundPlayer

sealed class PuzzleState {
    object Loading : PuzzleState()
    object AllDone : PuzzleState()
    data class Question(
        val card: PuzzleCard,
        val board: ChessBoard,
        /** Index in the puzzle's line of the move you have to find next. */
        val step: Int,
        val selectedSquare: Square? = null,
        val status: PuzzleStatus = PuzzleStatus.Playing,
        val lastMove: Pair<Square, Square>? = null,
        /** A move was missed on an earlier try: it was counted then, and trying again counts for nothing. */
        val failed: Boolean = false,
        /** The opponent's reply is on its way. */
        val replying: Boolean = false,
        /** The move you got wrong, and the one that was wanted, worked out before "Show line" moves the pieces. */
        val wrongMove: Move? = null,
        val bestSan: String? = null,
        /** "Show line": the opponent's best reply to your move is being played (or was), and what it came to. */
        val lineStarted: Boolean = false,
        val lineNote: String? = null,
        /** For a wrong move, as text for the card: the puzzle's line, what followed the move that was played, and the engine's grade for it. */
        val bestLine: String? = null,
        val playedLine: String? = null,
        /** The moves behind [playedLine], after the wrong move, so "Show line" plays exactly what the card says. */
        val playedMoves: List<String> = emptyList(),
        val grade: wrklabs.chess.classifier.MoveClass? = null,
        val loss: Double = 0.0,
        /** The position the wrong move was made in. */
        val beforeFen: String? = null,
        /** Which of the two lines is on the board. */
        val lineOn: LineOn? = null,
        /** A pawn is on its way to the last rank and the piece to promote to is being asked. */
        val promotion: Pair<Square, Square>? = null,
        /** Back in the set after being missed a few puzzles ago: played as before, not counted again. */
        val again: Boolean = false,
        /** Once solved or missed, the engine's view of the position on the board, for the evaluation bar. */
        val score: wrklabs.chess.engine.Score? = null,
        /** Once solved: the moves you have made on the board since, for taking them back, and the last of them with its grade (null while the engine looks). */
        val freeTrail: List<FreeStep> = emptyList(),
        val freeMove: Move? = null,
        val freeGrade: MoveClass? = null,
    ) : PuzzleState() {
        /** The move the puzzle wants next. */
        val expected: String get() = card.puzzle.moves[step]
        /** Which of your moves this is, counting from 1. */
        val yourMove: Int get() = step / 2 + 1
    }
}

enum class PuzzleStatus { Playing, Solved, Wrong }

class PuzzleViewModel(
    private val puzzles: PuzzleRepository = wrklabs.chess.Graph.puzzles,
    private val cards: CardRepository = wrklabs.chess.Graph.cards,
) : ViewModel() {

    /** The set: each puzzle, and whether it is one missed earlier in the set, coming back. */
    private var queue: List<Pair<PuzzleCard, Boolean>> = emptyList()
    private var index = 0
    private var endless = false

    /** Where the set stands: the place being solved (from 1) and how many places it has, null for an endless set. */
    private val _progress = MutableStateFlow<Pair<Int, Int?>?>(null)
    val progress: StateFlow<Pair<Int, Int?>?> = _progress.asStateFlow()

    private val _state = MutableStateFlow<PuzzleState>(PuzzleState.Loading)
    val state: StateFlow<PuzzleState> = _state.asStateFlow()

    private val _summary = MutableStateFlow(PuzzleSummary(0, 0, 0))
    val summary: StateFlow<PuzzleSummary> = _summary.asStateFlow()

    private var replyJob: Job? = null

    /** The practice going on, by name, or null while the list shows. */
    private val _practising = MutableStateFlow<String?>(null)
    val practising: StateFlow<String?> = _practising.asStateFlow()

    /** Every puzzle of the set with how it is doing, for the list; null while it is read. */
    private val _library = MutableStateFlow<List<wrklabs.chess.db.PuzzleEntry>?>(null)
    val library: StateFlow<List<wrklabs.chess.db.PuzzleEntry>?> = _library.asStateFlow()

    private val _filter = MutableStateFlow(wrklabs.chess.db.PuzzleFilter())
    val filter: StateFlow<wrklabs.chess.db.PuzzleFilter> = _filter.asStateFlow()
    fun setFilter(f: wrklabs.chess.db.PuzzleFilter) { _filter.value = f }

    init {
        loadSession()
    }

    /** Reading a set: a newer one asked for cancels it, so a practice from home is never replaced by the endless one. */
    private var loadJob: Job? = null

    /** Back to the list: what each puzzle is doing read again, and no practice going on. */
    fun loadSession() {
        replyJob?.cancel()
        lineJob?.cancel()
        gradeJob?.cancel()
        loadJob?.cancel()
        _practising.value = null
        _progress.value = null
        loadJob = viewModelScope.launch { _summary.value = puzzles.summary() }
    }

    /** Reads the list: when it opens, not at startup, as it is every puzzle of the set. What was read before shows meanwhile. */
    fun loadLibrary() {
        viewModelScope.launch { _library.value = puzzles.library() }
    }

    /** Practises these puzzles now, due or not, in this order: endless ones go on until you stop. Results count as usual. */
    fun practise(name: String, cards: List<wrklabs.chess.db.PuzzleCard>, endless: Boolean = true) {
        replyJob?.cancel()
        lineJob?.cancel()
        gradeJob?.cancel()
        loadJob?.cancel()
        _practising.value = name
        this.endless = endless
        queue = cards.map { it to false }
        index = 0
        show()
    }

    /** A practice from the home page: up to [size] puzzles, due again and new split as Settings says, one of each in turn, then it ends. */
    fun practiseNext(size: Int) {
        replyJob?.cancel()
        lineJob?.cancel()
        loadJob?.cancel()
        _practising.value = "Practice"
        loadJob = viewModelScope.launch {
            _state.value = PuzzleState.Loading
            _summary.value = puzzles.summary()
            endless = false
            queue = puzzles.session(size, wrklabs.chess.Graph.settings.value.puzzlesNew, near = wrklabs.chess.maia.Human.yourElo()).map { it to false }
            index = 0
            show()
        }
    }

    private fun show() {
        while (index < queue.size) {
            val (card, again) = queue[index]
            // One coming back counts as missed already, so nothing of it is recorded again.
            val q = start(card)?.let { if (again) it.copy(again = true, failed = true) else it }
            if (q != null) {
                _progress.value = (index + 1) to (if (endless) null else queue.size)
                _state.value = q
                return
            }
            index++   // a row whose line doesn't play: skipped
        }
        _progress.value = null
        _state.value = PuzzleState.AllDone
    }

    /** The puzzle as you meet it: the opponent's first move already played. */
    private fun start(card: PuzzleCard): PuzzleState.Question? {
        val board = ChessBoard.fromFen(card.puzzle.fen)
        val first = board.legalMoves().find { it.uci == card.puzzle.moves[0] } ?: return null
        return PuzzleState.Question(card, board.makeMove(first), step = 1, lastMove = first.from to first.to)
    }

    fun onSquareClick(sq: Square) {
        val q = _state.value as? PuzzleState.Question ?: return
        // While solving, and once solved (the board is yours then).
        if (q.status == PuzzleStatus.Wrong || q.replying) return
        val selected = q.selectedSquare
        val own = q.board.getPiece(sq)?.takeIf { it.color == q.board.turn }
        if (selected == null) {
            if (own != null) _state.value = q.copy(selectedSquare = sq)
        } else if (selected == sq) {
            _state.value = q.copy(selectedSquare = null)
        } else if (q.board.legalMoves().any { it.from == selected && it.to == sq }) {
            onDrag(selected, sq)
        } else {
            _state.value = q.copy(selectedSquare = if (own != null) sq else null)
        }
    }

    fun onDrag(from: Square, to: Square) {
        val q = _state.value as? PuzzleState.Question ?: return
        if (q.status == PuzzleStatus.Wrong || q.replying) return
        val candidates = q.board.legalMoves().filter { it.from == from && it.to == to }
        if (promotionMoves(q.board, from, to).isNotEmpty()) {
            _state.value = q.copy(selectedSquare = null, promotion = from to to)
            return
        }
        val move = candidates.firstOrNull() ?: return
        play(q, move)
    }

    fun choosePromotion(type: PieceType) {
        val q = _state.value as? PuzzleState.Question ?: return
        val (from, to) = q.promotion ?: return
        val move = promotionMoves(q.board, from, to).find { it.promotion == type } ?: return
        play(q.copy(promotion = null), move)
    }

    fun cancelPromotion() {
        val q = _state.value as? PuzzleState.Question ?: return
        _state.value = q.copy(promotion = null)
    }

    private fun play(q: PuzzleState.Question, move: Move) {
        if (q.status == PuzzleStatus.Solved) { freeMove(q, move); return }
        val after = q.board.makeMove(move)
        val mates = after.isCheckmate()
        if (move.uci != q.expected && !mates) {
            SoundPlayer.playFailed()
            val len = wrklabs.chess.Graph.settings.value.lineLength
            _state.value = q.copy(
                selectedSquare = null, status = PuzzleStatus.Wrong, failed = true, wrongMove = move, bestSan = q.board.legalMoves().find { it.uci == q.expected }?.san,
                beforeFen = q.board.toFen(), bestLine = ShowLine.sanLine(q.board.toFen(), q.card.puzzle.moves.drop(q.step).take(len)),
            )
            explain(q, move)
            if (!q.failed) record(q, solved = false)
            scoreBoard()
            return
        }
        // Another mate is as good as the one in the line.
        val next = q.step + 1
        val solved = mates || next >= q.card.puzzle.moves.size
        if (solved) {
            SoundPlayer.playSolved()
            solved(q.copy(board = after, step = next, selectedSquare = null, lastMove = move.from to move.to))
            if (!q.failed) record(q, solved = true)
            return
        }
        SoundPlayer.playMove()
        _state.value = q.copy(board = after, step = next, selectedSquare = null, lastMove = move.from to move.to, replying = true)
        replyJob?.cancel()
        replyJob = viewModelScope.launch {
            delay(600)
            val now = _state.value as? PuzzleState.Question ?: return@launch
            if (now.card.puzzle.id != q.card.puzzle.id || !now.replying) return@launch
            val reply = now.board.legalMoves().find { it.uci == now.expected }
            if (reply == null) { solved(now.copy(replying = false)); return@launch }
            SoundPlayer.playMove()
            _state.value = now.copy(board = now.board.makeMove(reply), step = now.step + 1, lastMove = reply.from to reply.to, replying = false)
        }
    }

    /** The puzzle is solved on [q]'s board: from here the board is yours, each move graded on it. */
    private fun solved(q: PuzzleState.Question) {
        _state.value = q.copy(status = PuzzleStatus.Solved, replying = false)
        scoreBoard()
    }

    private var gradeJob: Job? = null

    /** A move on the board once solved: played, and graded on its square when the engine has looked. */
    private fun freeMove(q: PuzzleState.Question, move: Move) {
        val before = q.board
        val board = before.makeMove(move)
        SoundPlayer.playMove()
        _state.value = q.copy(
            board = board, selectedSquare = null, promotion = null, lastMove = move.from to move.to,
            freeTrail = q.freeTrail + FreeStep(before, q.lastMove, q.freeMove, q.freeGrade), freeMove = move, freeGrade = null,
        )
        scoreBoard()
        gradeJob = viewModelScope.launch {
            val cls = gradeMove(before.toFen(), move) ?: return@launch
            val now = _state.value as? PuzzleState.Question ?: return@launch
            if (now.card.puzzle.id == q.card.puzzle.id && now.freeMove == move && now.board.toFen() == board.toFen()) _state.value = now.copy(freeGrade = cls)
        }
    }

    /** Takes back the last move made on the board since it was solved. */
    fun takeBack() {
        val q = _state.value as? PuzzleState.Question ?: return
        val step = q.freeTrail.lastOrNull() ?: return
        _state.value = q.copy(
            board = step.board, lastMove = step.last, freeMove = step.move, freeGrade = step.grade, freeTrail = q.freeTrail.dropLast(1),
            selectedSquare = null, promotion = null,
        )
        scoreBoard()
    }

    private fun record(q: PuzzleState.Question, solved: Boolean) {
        viewModelScope.launch {
            cards.recordResult(PuzzleRepository.cardId(q.card.puzzle.id), solved, kind = "puzzle")
            _summary.value = puzzles.summary()
        }
    }

    private var lineJob: Job? = null
    private var explainJob: Job? = null

    /** After a wrong move: what followed it, and the engine's grade for it, as text for the card. */
    private fun explain(q: PuzzleState.Question, move: Move) {
        explainJob?.cancel()
        explainJob = viewModelScope.launch {
            val len = wrklabs.chess.Graph.settings.value.lineLength
            val depth = ShowLine.depthFor(len, JUDGE_DEPTH)
            val ms = ShowLine.msFor(len, JUDGE_MS)
            val fen = q.board.toFen()
            val afterFen = q.board.makeMove(move).toFen()
            fun update(change: (PuzzleState.Question) -> PuzzleState.Question) {
                val now = _state.value as? PuzzleState.Question
                if (now != null && now.card.puzzle.id == q.card.puzzle.id && now.status == PuzzleStatus.Wrong) _state.value = change(now)
            }
            val after = searchPosition(afterFen, depth, ms) ?: return@launch
            val rest = ShowLine.plan(afterFen, after.pv, ShowLine.isMating(after.score, q.board.turn.opponent()), len).map { it.uci }
            update { it.copy(playedLine = ShowLine.sanLine(fen, listOf(move.uci) + rest), playedMoves = rest) }
            // The grade: the same judgement the review makes, between the position the move was made in and the one it led to.
            val before = searchPosition(fen, depth, ms)?.copy(bestMove = q.expected) ?: return@launch
            val (tree, id) = wrklabs.chess.model.GameTree.create(fen).addMove(wrklabs.chess.model.ROOT_ID, move.uci) ?: return@launch
            val parent = tree.nodes.getValue(wrklabs.chess.model.ROOT_ID)
            val node = tree.nodes.getValue(id)
            val review = wrklabs.chess.classifier.MoveClassifier.classifyGame(listOf(parent, node), mapOf(parent.fen to before, node.fen to after)).moves[node.id] ?: return@launch
            update { it.copy(grade = review.cls, loss = review.loss) }
        }
    }

    /** What followed the wrong move: it is played, then the opponent's best reply to it, as far as the line explains itself. */
    fun showLine() = playOut(LineOn.Played)

    /** The puzzle's own line, played out from the position the wrong move was made in. */
    fun showBestLine() = playOut(LineOn.Best)

    private fun playOut(on: LineOn) {
        val q = _state.value as? PuzzleState.Question ?: return
        val wrong = q.wrongMove ?: return
        if (q.status != PuzzleStatus.Wrong) return
        val before = ChessBoard.fromFen(q.beforeFen ?: return)
        val start = if (on == LineOn.Best) before else before.makeMove(wrong)
        _state.value = q.copy(
            board = start, lineStarted = true, lineNote = null, lineOn = on, lastMove = if (on == LineOn.Played) wrong.from to wrong.to else null, selectedSquare = null,
        )
        scoreBoard()
        if (on == LineOn.Played) SoundPlayer.playMove()
        lineJob?.cancel()
        lineJob = viewModelScope.launch {
            fun update(change: (PuzzleState.Question) -> PuzzleState.Question) {
                val now = _state.value as? PuzzleState.Question
                if (now != null && now.card.puzzle.id == q.card.puzzle.id && now.lineOn == on) _state.value = change(now)
            }
            val len = wrklabs.chess.Graph.settings.value.lineLength
            val moves: List<Move> = if (on == LineOn.Best) {
                // The puzzle's solution, with the opponent's replies in it.
                var b = before
                q.card.puzzle.moves.drop(q.step).take(len).mapNotNull { uci -> b.legalMoves().find { it.uci == uci }?.also { b = b.makeMove(it) } }
            } else {
                // The moves the card already shows; a search only if they are not worked out yet.
                val startFen = start.toFen()
                ShowLine.moves(startFen, q.playedMoves.ifEmpty {
                    val position = searchPosition(startFen, ShowLine.depthFor(len, JUDGE_DEPTH), ShowLine.msFor(len, JUDGE_MS))
                    if (position == null) { update { it.copy(lineNote = "The engine had nothing to add here.") }; return@launch }
                    ShowLine.plan(startFen, position.pv, ShowLine.isMating(position.score, before.turn.opponent()), len).map { it.uci }
                })
            }
            var board = start
            for ((i, move) in moves.withIndex()) {
                delay(if (i == 0) 500 else ShowLine.PLY_MS)
                if ((_state.value as? PuzzleState.Question)?.lineOn != on) return@launch
                board = board.makeMove(move)
                SoundPlayer.playMove()
                val b = board
                update { it.copy(board = b, lastMove = move.from to move.to) }
                // The bar follows the line: each position is scored as it is played.
                scoreBoard()
            }
        }
    }

    private var scoreJob: Job? = null
    /** Positions already scored, so a line played again moves the bar at once. */
    private val scored = HashMap<String, wrklabs.chess.engine.Score>()

    /** Once solved or missed, the engine's view of the position on the board. */
    private fun scoreBoard() {
        val q = _state.value as? PuzzleState.Question ?: return
        if (q.status == PuzzleStatus.Playing) return
        val fen = q.board.toFen()
        scoreJob?.cancel()
        scoreJob = viewModelScope.launch {
            val score = scored[fen] ?: searchPosition(fen)?.score?.also { scored[fen] = it }
            val now = _state.value as? PuzzleState.Question
            if (now != null && now.card.puzzle.id == q.card.puzzle.id && now.board.toFen() == fen) _state.value = now.copy(score = score)
        }
    }

    fun retry() {
        gradeJob?.cancel()
        replyJob?.cancel()
        lineJob?.cancel()
        explainJob?.cancel()
        val q = _state.value as? PuzzleState.Question ?: return
        scoreJob?.cancel()
        _state.value = (start(q.card) ?: return).copy(failed = q.failed, again = q.again)
    }

    fun next() {
        // Missed at the first go: it comes back a few puzzles on, not counted then.
        val q = _state.value as? PuzzleState.Question
        if (q != null && q.failed && !q.again) {
            queue = queue.toMutableList().apply { add(minOf(index + 1 + TrainViewModel.AGAIN_GAP, size), q.card to true) }
        }
        replyJob?.cancel()
        lineJob?.cancel()
        explainJob?.cancel()
        scoreJob?.cancel()
        gradeJob?.cancel()
        index++
        show()
    }
}

/** Lichess tags that say how a puzzle ends, how long it is, what stage of the game it is or where it came from, not what it teaches. */
private val NOT_A_TACTIC = setOf("crushing", "advantage", "equality", "short", "long", "veryLong", "oneMove", "opening", "middlegame", "endgame", "master", "masterVsMaster", "superGM")

/** The tactics people look for first, in the order a puzzle's few tags are worth showing. The rest follow. */
private val TACTIC_ORDER = listOf(
    "mateIn1", "mateIn2", "mateIn3", "mateIn4", "mateIn5", "mate", "smotheredMate", "backRankMate", "anastasiaMate", "arabianMate", "bodenMate", "doubleBishopMate", "hookMate", "dovetailMate",
    "fork", "pin", "skewer", "discoveredAttack", "doubleCheck", "deflection", "attraction", "interference", "clearance", "xRayAttack", "sacrifice", "quietMove",
    "zugzwang", "trappedPiece", "hangingPiece", "capturingDefender", "intermezzo", "defensiveMove", "exposedKing", "kingsideAttack", "queensideAttack",
    "promotion", "underPromotion", "advancedPawn", "enPassant", "castling",
)

/** "advancedPawn" as a person would write it: "Advanced pawn"; "mateIn2" as "Mate in 2". */
internal fun tagWords(tag: String): String = when (tag) {
    "xRayAttack" -> "X-ray attack"
    "attackingF2F7" -> "Attacking f2/f7"
    "morphysMate" -> "Morphy's mate"
    "pillsburysMate" -> "Pillsbury's mate"
    else -> tag.replace(Regex("(?<=[a-z])(?=[A-Z0-9])"), " ").lowercase().replaceFirstChar { it.uppercase() }
}

/** The tactics a solved puzzle was about, in readable words: at most three, the best known first. */
fun puzzleTags(themes: String, max: Int = 3): List<String> =
    themes.split(' ').filter { it.isNotEmpty() && it !in NOT_A_TACTIC }
        .sortedBy { TACTIC_ORDER.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        .take(max).map(::tagWords)
