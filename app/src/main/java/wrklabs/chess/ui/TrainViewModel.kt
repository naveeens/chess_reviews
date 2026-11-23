/*
 * Copyright (C) bijoyv9 and contributors (Rookahead, https://github.com/rookahead/rookahead)
 * Copyright (C) 2026 naveen s
 *
 * Derived from Rookahead's src/lib/mistakes.ts (puzzles made from your own mistakes), ported to
 * Kotlin and changed for Android.
 * SPDX-License-Identifier: GPL-3.0-or-later. See NOTICE.
 */
package wrklabs.chess.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.classifier.MoveClassifier
import wrklabs.chess.classifier.ReviewedPosition
import wrklabs.chess.db.CardRepository
import wrklabs.chess.engine.AnalyzeRequest
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.engine.Score
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.ROOT_ID
import kotlinx.coroutines.Job
import wrklabs.chess.db.CardSummary
import wrklabs.chess.db.MistakeCardPuzzle
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.Move
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.Square
import wrklabs.chess.review.ReviewService
import wrklabs.chess.sound.SoundPlayer

sealed class TrainState {
    object Loading : TrainState()
    object AllDone : TrainState()
    data class Question(
        val card: MistakeCardPuzzle,
        val board: ChessBoard,
        val selectedSquare: Square? = null,
        val userPlayedMove: Move? = null,
        val status: CardAnswerStatus = CardAnswerStatus.Unanswered,
        /** "Show best" was tapped on a move that was good but not best. */
        val bestShown: Boolean = false,
        /** What the engine made of the answer, and by how much it fell short of the best. */
        val grade: MoveClass? = null,
        val loss: Double = 0.0,
        /** "Show line": the opponent's best reply is being played (or was), and what it came to. */
        val lineStarted: Boolean = false,
        val lineNote: String? = null,
        /** For a wrong answer, worked out once it is given: the engine's better line, and what followed the move that was played. */
        val bestLine: String? = null,
        val bestScore: Score? = null,
        val playedLine: String? = null,
        /** The moves behind those two texts, so "Show line" plays exactly what the card says: the better line from the card's
         *  position, and what followed the played move (after it). Empty until worked out. */
        val bestMoves: List<String> = emptyList(),
        val playedMoves: List<String> = emptyList(),

        /** Which of the two lines is on the board. */
        val lineOn: LineOn? = null,
        val lastMove: Pair<Square, Square>? = null,
        /** A pawn is on its way to the last rank and the piece to promote to is being asked. */
        val promotion: Pair<Square, Square>? = null,
        /** After the answer: moves of your own on the board, the engine answering each with its best. Nothing here is scored. */
        val playOn: Boolean = false,
        /** The engine is answering your move. */
        val replying: Boolean = false,
        /** The positions with you to move, oldest first, for undo while playing on. */
        val trail: List<Pair<ChessBoard, Pair<Square, Square>?>> = emptyList(),
        /** The engine's view of the position while playing on (from White's side). */
        val playScore: Score? = null,
        /** The board and last move the card had when playing on began, to go back to. */
        val cardBoard: ChessBoard? = null,
        val cardLast: Pair<Square, Square>? = null,
        /** Your last move while playing on, and what the engine made of it: the position it was played in, its grade and what it cost. */
        val verdict: PlayVerdict? = null,
    ) : TrainState() {
        /** The first move of the better line, for the card's title. */
        val bestSan: String? get() = bestMoves.firstOrNull()?.let { ReviewService.sanOf(card.fen, it) }
    }
}

/** What the engine made of one of your moves while playing on. The grade is null while it is still looking. */
data class PlayVerdict(
    val fen: String,
    val move: Move,
    val grade: MoveClass? = null,
    val loss: Double = 0.0,
    val bestSan: String? = null,
    val bestUci: String? = null,
    /** The full card is open, with the lines worked out for it. */
    val open: Boolean = false,
    val bestLine: String? = null,
    val bestScore: Score? = null,
    val playedLine: String? = null,
)

/** The two lines a wrong answer can show on the board. */
enum class LineOn { Best, Played }

enum class CardAnswerStatus {
    Unanswered,
    /** The engine is looking at a move that isn't the stored best. */
    Checking,
    Correct,
    /** A good move, but not the best: nothing is recorded, and you are told there is a better one. */
    Better,
    Wrong
}

/** How an answer other than the stored best move counts. */
enum class Verdict { Solved, Better, Wrong }

/** As good as the best (Best, Brilliant, Great, or too close to tell), a good move that isn't, or not good enough. */
fun verdictFor(cls: MoveClass, loss: Double, checkmate: Boolean): Verdict = when {
    checkmate -> Verdict.Solved
    cls == MoveClass.BEST || cls == MoveClass.BRILLIANT || cls == MoveClass.GREAT || cls == MoveClass.FORCED || loss < SAME_AS_BEST -> Verdict.Solved
    cls == MoveClass.EXCELLENT || cls == MoveClass.GOOD -> Verdict.Better
    else -> Verdict.Wrong
}

/** An answer's verdict, and the class and shortfall behind it. */
data class Judged(val verdict: Verdict, val cls: MoveClass, val loss: Double)

/** How deep, and for how long at most, the engine looks when it judges an answer. */
const val JUDGE_DEPTH = 14
const val JUDGE_MS = 700L

/** Less than this of win chance behind the best move counts as just as good. */
const val SAME_AS_BEST = 0.005

class TrainViewModel(
    private val cardRepository: CardRepository = wrklabs.chess.Graph.cards
) : ViewModel() {

    private val _cards = MutableStateFlow<List<MistakeCardPuzzle>>(emptyList())
    private val _currentIndex = MutableStateFlow(0)

    private val _trainState = MutableStateFlow<TrainState>(TrainState.Loading)
    val trainState: StateFlow<TrainState> = _trainState.asStateFlow()

    private val _summary = MutableStateFlow(CardSummary(0, 0, 0))
    val summary: StateFlow<CardSummary> = _summary.asStateFlow()

    init {
        loadSession()
    }

    fun loadSession() {
        viewModelScope.launch {
            _trainState.value = TrainState.Loading
            _summary.value = cardRepository.getSummary()
            val list = cardRepository.getDueCards()
            _cards.value = list
            _currentIndex.value = 0
            showCurrentCard()
        }
    }

    private fun showCurrentCard() {
        val list = _cards.value
        val idx = _currentIndex.value
        if (list.isEmpty() || idx >= list.size) {
            _trainState.value = TrainState.AllDone
            return
        }
        val card = list[idx]
        val board = ChessBoard.fromFen(card.fen)
        _trainState.value = TrainState.Question(
            card = card,
            board = board,
            selectedSquare = null,
            userPlayedMove = null,
            status = CardAnswerStatus.Unanswered,
            lastMove = card.opponentMove()
        )
    }

    fun onSquareClick(sq: Square) {
        val state = _trainState.value as? TrainState.Question ?: return
        if (state.status != CardAnswerStatus.Unanswered && !state.playOn) return
        if (state.replying) return

        val selected = state.selectedSquare
        if (selected == null) {
            val p = state.board.getPiece(sq)
            if (p != null && p.color == state.board.turn) {
                _trainState.value = state.copy(selectedSquare = sq)
            }
        } else {
            if (selected == sq) {
                _trainState.value = state.copy(selectedSquare = null)
            } else {
                val legal = state.board.legalMoves().find { it.from == selected && it.to == sq }
                if (legal != null) {
                    onMove(selected, sq)
                } else {
                    val p = state.board.getPiece(sq)
                    if (p != null && p.color == state.board.turn) {
                        _trainState.value = state.copy(selectedSquare = sq)
                    } else {
                        _trainState.value = state.copy(selectedSquare = null)
                    }
                }
            }
        }
    }

    private var checkJob: Job? = null

    /** A move from the board: a promotion first asks which piece. */
    fun onMove(from: Square, to: Square) {
        val state = _trainState.value as? TrainState.Question ?: return
        if ((state.status != CardAnswerStatus.Unanswered && !state.playOn) || state.replying) return
        if (promotionMoves(state.board, from, to).isNotEmpty()) {
            _trainState.value = state.copy(selectedSquare = null, promotion = from to to)
            return
        }
        state.board.legalMoves().find { it.from == from && it.to == to }?.let { onUserMove(it) }
    }

    fun choosePromotion(type: PieceType) {
        val state = _trainState.value as? TrainState.Question ?: return
        val (from, to) = state.promotion ?: return
        val move = promotionMoves(state.board, from, to).find { it.promotion == type } ?: return
        _trainState.value = state.copy(promotion = null)
        onUserMove(move)
    }

    fun cancelPromotion() {
        val state = _trainState.value as? TrainState.Question ?: return
        _trainState.value = state.copy(promotion = null)
    }

    fun onUserMove(move: Move) {
        val state = _trainState.value as? TrainState.Question ?: return
        if (state.playOn) { if (!state.replying) playOnMove(state, move); return }
        if (state.status != CardAnswerStatus.Unanswered) return

        val newBoard = state.board.makeMove(move)
        val isBest = move.uci.equals(state.card.bestUci, ignoreCase = true) || move.san.equals(state.card.bestSan, ignoreCase = true)
        val isTheMistake = move.uci.equals(state.card.playedUci, ignoreCase = true)
        if (isBest || isTheMistake) {
            val was = runCatching { MoveClass.valueOf(state.card.cls) }.getOrDefault(MoveClass.MISTAKE)
            finish(state, move, newBoard, if (isBest) Judged(Verdict.Solved, MoveClass.BEST, 0.0) else Judged(Verdict.Wrong, was, (state.card.winBefore - state.card.winAfter) / 100.0))
            return
        }
        // Another move: the engine says whether it is as good, good but not the best, or not good enough.
        _trainState.value = state.copy(board = newBoard, selectedSquare = null, userPlayedMove = move, status = CardAnswerStatus.Checking)
        checkJob?.cancel()
        checkJob = viewModelScope.launch {
            val judged = judge(state.card.fen, move, state.card.bestUci) ?: Judged(Verdict.Wrong, MoveClass.MISTAKE, 0.0)
            val now = _trainState.value as? TrainState.Question
            if (now == null || now.card.id != state.card.id || now.status != CardAnswerStatus.Checking) return@launch
            finish(now, move, newBoard, judged)
        }
    }

    /** What the engine makes of each card's position before the move, worked out once at the depth the answers are judged at. */
    private val bestCache = mutableMapOf<String, ReviewedPosition>()

    /** Positions already looked at the usual depth, so the reply, the score and the verdict on a move share one search. */
    private val looked = mutableMapOf<String, ReviewedPosition>()

    private suspend fun search(fen: String, depth: Int = JUDGE_DEPTH, ms: Long = JUDGE_MS): ReviewedPosition? {
        val usual = depth == JUDGE_DEPTH && ms == JUDGE_MS
        if (usual) looked[fen]?.let { return it }
        return searchPosition(fen, depth, ms)?.also { if (usual) looked[fen] = it }
    }

    /**
     * The engine's view of a move other than the stored best, by the same rules as the review. The position before and the
     * position after are searched here, at the same depth, so the gap is the engine's and not the review's shallower one.
     * Null when it can't say.
     */
    private suspend fun judge(fen: String, move: Move, bestUci: String?): Judged? {
        val (tree, id) = GameTree.create(fen).addMove(ROOT_ID, move.uci) ?: return null
        val parent = tree.nodes.getValue(ROOT_ID)
        val node = tree.nodes.getValue(id)
        val before = bestCache[fen] ?: search(fen)?.let { if (bestUci != null) it.copy(bestMove = bestUci) else it }?.also { bestCache[fen] = it } ?: return null
        val after = search(node.fen) ?: return null
        val review = MoveClassifier.classifyGame(listOf(parent, node), mapOf(parent.fen to before, node.fen to after)).moves[node.id] ?: return null
        return Judged(verdictFor(review.cls, review.loss, node.san?.endsWith("#") == true), review.cls, review.loss)
    }

    private fun finish(state: TrainState.Question, move: Move, board: ChessBoard, judged: Judged) {
        val verdict = judged.verdict
        val status = when (verdict) {
            Verdict.Solved -> CardAnswerStatus.Correct
            Verdict.Better -> CardAnswerStatus.Better
            Verdict.Wrong -> CardAnswerStatus.Wrong
        }
        when (verdict) {
            Verdict.Solved -> SoundPlayer.playSolved()
            Verdict.Better -> SoundPlayer.playMove()
            Verdict.Wrong -> SoundPlayer.playFailed()
        }
        _trainState.value = state.copy(board = board, selectedSquare = null, userPlayedMove = move, status = status, grade = judged.cls, loss = judged.loss)
        // A good move that isn't the best is not an answer yet: the card stays as it was.
        if (verdict == Verdict.Better) return
        if (verdict == Verdict.Wrong) explain(state.card, move)
        viewModelScope.launch {
            cardRepository.recordResult(state.card.id, verdict == Verdict.Solved)
            _summary.value = cardRepository.getSummary()
        }
    }

    private var lineJob: Job? = null
    private var explainJob: Job? = null

    /** After a wrong answer: the engine's better line, and what follows the move that was played, as text for the card. */
    private fun explain(card: MistakeCardPuzzle, move: Move) {
        explainJob?.cancel()
        explainJob = viewModelScope.launch {
            val len = wrklabs.chess.Graph.settings.value.lineLength
            val depth = ShowLine.depthFor(len, JUDGE_DEPTH)
            val ms = ShowLine.msFor(len, JUDGE_MS)
            val mover = if (card.fen.split(" ").getOrNull(1) == "b") PieceColor.BLACK else PieceColor.WHITE
            fun update(change: (TrainState.Question) -> TrainState.Question) {
                val now = _trainState.value as? TrainState.Question
                if (now != null && now.card.id == card.id && now.status == CardAnswerStatus.Wrong) _trainState.value = change(now)
            }
            search(card.fen, depth, ms)?.let { best ->
                val moves = ShowLine.plan(card.fen, best.pv, ShowLine.isMating(best.score, mover), len).map { it.uci }
                update { it.copy(bestLine = ShowLine.sanLine(card.fen, moves), bestScore = best.score, bestMoves = moves) }
            }
            val afterFen = ChessBoard.fromFen(card.fen).makeMove(move).toFen()
            search(afterFen, depth, ms)?.let { after ->
                val rest = ShowLine.plan(afterFen, after.pv, ShowLine.isMating(after.score, mover.opponent()), len).map { it.uci }
                update { it.copy(playedLine = ShowLine.sanLine(card.fen, listOf(move.uci) + rest), playedMoves = rest) }
            }
        }
    }

    /** What followed the move that was played: the engine's best reply to it, played out on the board. */
    fun showLine() = playOut(LineOn.Played)

    /** The engine's better line, played out from the position the answer was asked in. */
    fun showBestLine() = playOut(LineOn.Best)

    private fun playOut(on: LineOn) {
        val state = _trainState.value as? TrainState.Question ?: return
        val move = state.userPlayedMove ?: return
        if (state.status != CardAnswerStatus.Wrong) return
        val card = state.card
        val first = ChessBoard.fromFen(card.fen)
        val start = if (on == LineOn.Best) first else first.makeMove(move)
        val startFen = start.toFen()
        val mover = if (startFen.split(" ").getOrNull(1) == "b") PieceColor.BLACK else PieceColor.WHITE
        _trainState.value = state.copy(
            board = start, selectedSquare = null, lineStarted = true, lineNote = null, lineOn = on,
            lastMove = if (on == LineOn.Played) move.from to move.to else card.opponentMove(),
        )
        lineJob?.cancel()
        lineJob = viewModelScope.launch {
            val len = wrklabs.chess.Graph.settings.value.lineLength
            fun update(change: (TrainState.Question) -> TrainState.Question) {
                val now = _trainState.value as? TrainState.Question
                if (now != null && now.card.id == card.id && now.lineOn == on) _trainState.value = change(now)
            }
            // The moves the card already shows, so the board plays what it says; a search only if they are not worked out yet.
            val stored = if (on == LineOn.Best) state.bestMoves else state.playedMoves
            val ucis = stored.ifEmpty {
                val position = search(startFen, ShowLine.depthFor(len, JUDGE_DEPTH), ShowLine.msFor(len, JUDGE_MS))
                if (position == null) { update { it.copy(lineNote = "The engine had nothing to add here.") }; return@launch }
                ShowLine.plan(startFen, position.pv, ShowLine.isMating(position.score, mover), len).map { it.uci }
            }
            var board = start
            val plan = ShowLine.moves(startFen, ucis)
            for ((i, m) in plan.withIndex()) {
                kotlinx.coroutines.delay(if (i == 0) 500 else ShowLine.PLY_MS)
                if ((_trainState.value as? TrainState.Question)?.lineOn != on) return@launch
                board = board.makeMove(m)
                SoundPlayer.playMove()
                val b = board
                update { it.copy(board = b, lastMove = m.from to m.to) }
            }
        }
    }

    // ── Playing on after an answer ──

    private var playJob: Job? = null

    /**
     * Starts playing on, from the position after a right answer (the engine answers first), or from the card's own position after a wrong
     * one, so the right move can be tried. Only once the card has been answered.
     */
    fun playOn() {
        val state = _trainState.value as? TrainState.Question ?: return
        if (state.playOn || state.status != CardAnswerStatus.Correct && state.status != CardAnswerStatus.Wrong) return
        lineJob?.cancel()
        val start = if (state.status == CardAnswerStatus.Correct) state.board else ChessBoard.fromFen(state.card.fen)
        val last = if (state.status == CardAnswerStatus.Correct) state.lastMove else state.card.opponentMove()
        val base = state.copy(
            playOn = true, board = start, lastMove = last, selectedSquare = null, promotion = null, lineStarted = false, lineOn = null,
            replying = false, trail = emptyList(), playScore = null, verdict = null, cardBoard = state.board, cardLast = state.lastMove,
        )
        _trainState.value = base
        if (start.turn == userSide(state.card)) { reached(base, start, last) } else engineReplies(base, start)
    }

    /** The side the card is asked from. */
    private fun userSide(card: MistakeCardPuzzle) = if (card.fen.split(" ").getOrNull(1) == "b") PieceColor.BLACK else PieceColor.WHITE

    /** A position with you to move is on the board: keep it for undo and ask the engine how it stands. */
    private fun reached(state: TrainState.Question, board: ChessBoard, last: Pair<Square, Square>?) {
        _trainState.value = state.copy(board = board, lastMove = last, replying = false, trail = state.trail + (board to last))
        scorePosition(state.card.id, board)
    }

    private fun scorePosition(cardId: String, board: ChessBoard) {
        scoreJob?.cancel()
        scoreJob = viewModelScope.launch {
            val score = search(board.toFen())?.score
            val now = _trainState.value as? TrainState.Question
            if (now != null && now.card.id == cardId && now.playOn && now.board.toFen() == board.toFen()) _trainState.value = now.copy(playScore = score)
        }
    }

    private var scoreJob: Job? = null

    private fun playOnMove(state: TrainState.Question, move: Move) {
        val board = state.board.makeMove(move)
        SoundPlayer.playMove()
        val fen = state.board.toFen()
        val moved = state.copy(board = board, selectedSquare = null, lastMove = move.from to move.to, replying = true, verdict = PlayVerdict(fen, move))
        _trainState.value = moved
        scorePosition(state.card.id, board)
        engineReplies(moved, board)
        judgeJob?.cancel()
        judgeJob = viewModelScope.launch {
            val judged = judge(fen, move, null)
            val bestUci = bestCache[fen]?.bestMove
            val bestSan = bestUci?.let { ReviewService.sanOf(fen, it) }
            val now = _trainState.value as? TrainState.Question
            val v = now?.verdict
            if (now == null || !now.playOn || v == null || v.fen != fen || v.move != move) return@launch
            _trainState.value = now.copy(verdict = v.copy(grade = judged?.cls ?: MoveClass.GOOD, loss = judged?.loss ?: 0.0, bestSan = bestSan, bestUci = bestUci))
        }
    }

    private var judgeJob: Job? = null

    /** Opens or closes the full move card for your last move, working out its two lines the first time. */
    fun toggleVerdict() {
        val state = _trainState.value as? TrainState.Question ?: return
        val v = state.verdict ?: return
        if (v.grade == null) return
        _trainState.value = state.copy(verdict = v.copy(open = !v.open))
        if (v.open || v.bestLine != null) return
        viewModelScope.launch {
            val len = wrklabs.chess.Graph.settings.value.lineLength
            val depth = ShowLine.depthFor(len, JUDGE_DEPTH)
            val ms = ShowLine.msFor(len, JUDGE_MS)
            val mover = if (v.fen.split(" ").getOrNull(1) == "b") PieceColor.BLACK else PieceColor.WHITE
            fun update(change: (PlayVerdict) -> PlayVerdict) {
                val now = _trainState.value as? TrainState.Question
                val cur = now?.verdict
                if (now != null && cur != null && cur.fen == v.fen && cur.move == v.move) _trainState.value = now.copy(verdict = change(cur))
            }
            search(v.fen, depth, ms)?.let { best -> update { it.copy(bestLine = ShowLine.lineText(v.fen, best.pv, best.score, mover, len), bestScore = best.score) } }
            val after = ChessBoard.fromFen(v.fen).makeMove(v.move).toFen()
            search(after, depth, ms)?.let { a ->
                val rest = ShowLine.plan(after, a.pv, ShowLine.isMating(a.score, mover.opponent()), len).map { it.uci }
                update { it.copy(playedLine = ShowLine.sanLine(v.fen, listOf(v.move.uci) + rest)) }
            }
        }
    }

    /** The engine plays its best move in [board], and it is your turn again; when it has none the line is over. */
    private fun engineReplies(state: TrainState.Question, board: ChessBoard) {
        _trainState.value = state.copy(replying = true)
        playJob?.cancel()
        playJob = viewModelScope.launch {
            val reply = search(board.toFen())?.bestMove?.let { u -> board.legalMoves().firstOrNull { it.uci == u } }
            kotlinx.coroutines.delay(400)
            val now = _trainState.value as? TrainState.Question
            if (now == null || now.card.id != state.card.id || !now.playOn || now.board.toFen() != board.toFen()) return@launch
            if (reply == null) { _trainState.value = now.copy(replying = false); return@launch }
            SoundPlayer.playMove()
            val next = board.makeMove(reply)
            reached(now, next, reply.from to reply.to)
        }
    }

    /** Takes back your last move and the engine's answer to it. */
    fun undoPlayOn() {
        val state = _trainState.value as? TrainState.Question ?: return
        if (!state.playOn || state.replying || state.trail.size < 2) return
        playJob?.cancel(); judgeJob?.cancel()
        val trail = state.trail.dropLast(1)
        val (board, last) = trail.last()
        _trainState.value = state.copy(board = board, lastMove = last, selectedSquare = null, promotion = null, trail = trail, playScore = null, verdict = null)
        scorePosition(state.card.id, board)
    }

    /** Back to the card as it was when playing on began. */
    fun endPlayOn() {
        val state = _trainState.value as? TrainState.Question ?: return
        if (!state.playOn) return
        playJob?.cancel(); scoreJob?.cancel(); judgeJob?.cancel()
        _trainState.value = state.copy(
            playOn = false, replying = false, trail = emptyList(), playScore = null, verdict = null, selectedSquare = null, promotion = null,
            board = state.cardBoard ?: state.board, lastMove = state.cardLast,
        )
    }

    /** "Show best" on a good move that wasn't the best. */
    fun showBest() {
        val state = _trainState.value as? TrainState.Question ?: return
        if (state.status == CardAnswerStatus.Better) _trainState.value = state.copy(bestShown = true)
    }

    fun nextCard() {
        playJob?.cancel(); scoreJob?.cancel(); judgeJob?.cancel()
        checkJob?.cancel()
        lineJob?.cancel()
        explainJob?.cancel()
        _currentIndex.value += 1
        showCurrentCard()
    }

    fun retryCurrentCard() {
        playJob?.cancel(); scoreJob?.cancel()
        checkJob?.cancel()
        lineJob?.cancel()
        explainJob?.cancel()
        val state = _trainState.value as? TrainState.Question ?: return
        val originalBoard = ChessBoard.fromFen(state.card.fen)
        _trainState.value = state.copy(
            board = originalBoard,
            selectedSquare = null,
            userPlayedMove = null,
            status = CardAnswerStatus.Unanswered,
            bestShown = false,
            grade = null,
            loss = 0.0,
            lineStarted = false,
            lineNote = null,
            bestLine = null, bestScore = null, playedLine = null, bestMoves = emptyList(), playedMoves = emptyList(), lineOn = null,
            lastMove = state.card.opponentMove(),
            playOn = false, replying = false, trail = emptyList(), playScore = null, verdict = null, cardBoard = null, cardLast = null,
        )
    }
}

/** The squares of the opponent's move that led to this card's position: what en passant, a check or a recapture hangs on. */
private fun MistakeCardPuzzle.opponentMove(): Pair<Square, Square>? =
    prevUci?.takeIf { it.length >= 4 }?.let { Square.fromName(it.substring(0, 2)) to Square.fromName(it.substring(2, 4)) }

/** What the engine makes of a position: its score, its best move and its line. A mate or a stalemate is answered without a search. */
internal suspend fun searchPosition(fen: String, depth: Int = JUDGE_DEPTH, ms: Long = JUDGE_MS): ReviewedPosition? {
    val board = ChessBoard.fromFen(fen)
    if (board.isCheckmate()) return ReviewedPosition(wrklabs.chess.engine.checkmatedScore(board.turn), null, emptyList())
    if (board.isStalemate()) return ReviewedPosition(Score.Centipawns(0), null, emptyList())
    val result = wrklabs.chess.Graph.engine.analyze(AnalyzeRequest(fen = fen, multiPv = 1, depth = depth, movetime = ms))
    val line = result?.lines?.firstOrNull() ?: return null
    return ReviewedPosition(line.score, result.bestMove ?: line.pv.firstOrNull(), line.pv, null)
}
