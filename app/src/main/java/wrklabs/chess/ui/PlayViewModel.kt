package wrklabs.chess.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wrklabs.chess.Graph
import wrklabs.chess.engine.AnalyzeRequest
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.maia.Human
import wrklabs.chess.maia.MaiaBot
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.Move
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.Square
import kotlinx.coroutines.ensureActive
import wrklabs.chess.engine.Score
import wrklabs.chess.review.ReviewService
import wrklabs.chess.play.*
import wrklabs.chess.sound.SoundPlayer
import wrklabs.chess.training.CustomLessons
import wrklabs.chess.training.LessonLibrary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

enum class SideChoice(val label: String) { White("White"), Black("Black"), Random("Random") }

/** One of the moves people of the user's rating play here, for the hint. */
data class HintLine(val san: String, val from: Square, val to: Square, val share: Float)

enum class HintKind { People, Best }

/** The engine's best move here, with its evaluation from your side: "+0.30". */
data class BestHint(val san: String, val from: Square, val to: Square, val eval: String)

/** A game that has ended: how it went, what to say about it, and the game ready to be reviewed. */
data class Finished(
    val game: ImportedGame, val result: String, val title: String, val levelNote: String?,
    /** How the game went with its prep: "You left your line with 6. Nc3. It has 6. Nf3." */
    val prepNote: String? = null,
    /** The game's review in a line once saved: "Accuracy 84 · 1 mistake · the first at move 14". */
    val review: String? = null,
)

data class PlayUi(
    val inGame: Boolean = false,
    val loaded: Boolean = false,
    // The setup.
    val botElo: Int = 1500,
    val auto: Boolean = true,
    val side: SideChoice = SideChoice.White,
    val userElo: Int = 1500,
    val results: List<PlayResult> = emptyList(),
    /** A game left unfinished, which can be continued. */
    val resume: PlayRecord? = null,
    /** A position to play from instead of the usual start, with where it came from. */
    val custom: PlayRequest? = null,
    /** The openings Maia can keep to: its systems and the opening lines. */
    val preps: List<Prep> = emptyList(),
    /** The one chosen (for the game, the one it is played with), by key; null for none. */
    val prepKey: String? = null,
    // The game.
    val game: PlayGame = PlayGame.start(),
    val startedAt: Long = 0,
    val userWhite: Boolean = true,
    val flipped: Boolean = false,
    /** The position being looked at instead of the live one: how many moves in. */
    val viewPly: Int? = null,
    val selected: Square? = null,
    val promotion: Pair<Square, Square>? = null,
    val thinking: Boolean = false,
    val hints: List<HintLine>? = null,
    val hintsUsed: Int = 0,
    val hintKind: HintKind = HintKind.People,
    val best: List<BestHint>? = null,
    val bestLoading: Boolean = false,
    val takebacks: Int = 0,
    /** How many moves a takeback has put back that can be played again. */
    val redoable: Int = 0,
    /** Something the bot did that deserves a line: "Maia declines the draw". */
    val notice: String? = null,
    val finished: Finished? = null,
) {
    val userColor get() = if (userWhite) PieceColor.WHITE else PieceColor.BLACK
    val botColor get() = userColor.opponent()
    val live get() = viewPly == null
    val myTurn get() = game.end == null && game.turn == userColor
    /** Whether the board takes moves from you now. */
    val canMove get() = myTurn && live
    /** The level the bot plays at, as the setup shows it. */
    val autoOn get() = auto && custom == null
    val prep: Prep? get() = prepKey?.let { k -> preps.firstOrNull { it.key == k } }
    /** The prep of the game on the board: none if the game did not start where the prep does. */
    val gamePrep: Prep? get() = prep?.takeIf { it.startFen == game.startFen }?.let { p -> p.playedAs(userWhite) }
    /** How the user has done in games with the chosen prep: "W2 L1 D0", or null before the first. */
    val prepRecord: String? get() = prepKey?.let { k -> results.filter { it.prep == k }.takeIf { it.isNotEmpty() }?.let { PlayStore.record(it, it.size) } }
}

/**
 * Play against Maia. All the state is here, not in the composables, so a handler never works from an old copy of the game;
 * the game in progress is also written to storage after every move, to be continued later.
 */
class PlayViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val store = Graph.play
    private val maia = Graph.maia
    private val reviews = Graph.reviews
    private val settings = Graph.settings
    private var bgJob: Job? = null
    private var bestJob: Job? = null
    private val _state = MutableStateFlow(PlayUi())
    val state: StateFlow<PlayUi> = _state.asStateFlow()
    private val random = Random(System.nanoTime())
    private var botJob: Job? = null
    /** The moves of the last takeback, oldest first, for redo; any new move forgets them. */
    private var redoUcis: List<String> = emptyList()
    /** The bot's own outlook on each of its turns, for deciding whether to resign. */
    private val botOutlooks = mutableListOf<Outlook>()
    private val loadJob = viewModelScope.launch { load() }

    private suspend fun load() {
        val userElo = Human.yourElo()
        _state.update { it.copy(userElo = userElo, botElo = if (it.auto) AutoLevel.snap(userElo) else it.botElo, results = store.results(), resume = if (it.inGame) null else store.active(), loaded = true) }
        refreshPreps()
    }

    /** Reads the opening lines again, so one saved since shows in the list. */
    private suspend fun refreshPreps() {
        val lessons = runCatching { LessonLibrary.load(app) }.getOrDefault(emptyList()).map(Prep::of)
        _state.update { it.copy(preps = PrepSystems.all + lessons) }
    }

    // ── Setup ──

    fun setElo(elo: Int) = _state.update { it.copy(botElo = elo, auto = false) }
    fun setAuto(on: Boolean) = viewModelScope.launch {
        loadJob.join()
        _state.update { it.copy(auto = on, botElo = if (on) AutoLevel.snap(it.userElo) else it.botElo) }
    }
    fun setSide(side: SideChoice) = _state.update { it.copy(side = side) }
    fun clearCustom() = _state.update { it.copy(custom = null) }
    /** The opening Maia keeps to; it sets the side the user plays, and the start of the game. */
    /** Deletes a line you saved (the whole file it came in) and goes back to no opening. */
    fun deletePrep(key: String) {
        val file = key.removePrefix(Prep.LESSON).substringBefore('#')
        viewModelScope.launch { CustomLessons.delete(app, file); setPrep(null); refreshPreps() }
    }

    /** Picks the opening; a line starts on the side it was written for, which can then be changed. */
    fun setPrep(key: String?) = _state.update { s ->
        val p = key?.let { k -> s.preps.firstOrNull { it.key == k } }
        s.copy(prepKey = key, custom = if (key != null) null else s.custom, side = if (p != null) (if (p.userWhite) SideChoice.White else SideChoice.Black) else s.side)
    }

    /** A position asked for from a review or the analysis board: the setup shows it and waits for Start. */
    fun prepare(request: PlayRequest) {
        if (request.prep != null) {
            _state.update { it.copy(inGame = false, custom = null, prepKey = request.prep, botElo = request.botElo?.let(AutoLevel::snap) ?: it.botElo) }
            viewModelScope.launch { refreshPreps() }
            return
        }
        val toMove = ChessBoard.fromFen(request.fen).turn == PieceColor.WHITE
        _state.update {
            it.copy(
                inGame = false, custom = request,
                side = when (request.userWhite ?: toMove) { true -> SideChoice.White; false -> SideChoice.Black },
                botElo = request.botElo?.let(AutoLevel::snap) ?: it.botElo,
                auto = false, prepKey = null,
            )
        }
    }

    fun start() {
        viewModelScope.launch {
            loadJob.join()
            val s = _state.value
            val prep = s.prep
            // Any opening can be played from either side.
            val userWhite = when (s.side) { SideChoice.White -> true; SideChoice.Black -> false; SideChoice.Random -> random.nextBoolean() }
            val fen = prep?.startFen ?: s.custom?.fen ?: ChessBoard.DEFAULT_FEN
            begin(PlayRecord(fen, emptyList(), userWhite, s.botElo, s.userElo, System.currentTimeMillis(), auto = s.autoOn, prep = prep?.key))
        }
    }

    fun continueGame() { _state.value.resume?.let(::begin) }
    fun discardSaved() { _state.update { it.copy(resume = null) }; viewModelScope.launch { store.clearActive() } }

    private fun begin(rec: PlayRecord) {
        botJob?.cancel()
        botOutlooks.clear()
        _state.update {
            it.copy(
                inGame = true, resume = null, game = PlayGame.replay(rec.ucis, fen = rec.startFen), startedAt = rec.startedAt, userWhite = rec.userWhite,
                botElo = rec.botElo, userElo = rec.userElo, auto = rec.auto, flipped = false, viewPly = null, selected = null, promotion = null,
                thinking = false, hints = null, best = null, bestLoading = false, hintsUsed = rec.hints, takebacks = rec.takebacks, notice = null, finished = null,
                prepKey = rec.prep,
            )
        }
        afterChange()
    }

    /** Back to the setup, once the game is over (or abandoned: it stays saved to continue). */
    fun leave() {
        botJob?.cancel(); bgJob?.cancel(); bestJob?.cancel()
        _state.update { it.copy(inGame = false, thinking = false, viewPly = null, finished = null, custom = null) }
        viewModelScope.launch {
            val userElo = Human.yourElo()
            _state.update { it.copy(resume = store.active(), results = store.results(), userElo = userElo, botElo = if (it.auto) AutoLevel.snap(userElo) else it.botElo) }
            refreshPreps()
        }
    }

    // ── Moves ──

    fun click(sq: Square) {
        val s = _state.value
        if (!s.canMove) return
        val b = s.game.board
        val from = s.selected
        val own = b.getPiece(sq)?.takeIf { it.color == s.userColor }
        when {
            from == null -> if (own != null) _state.update { it.copy(selected = sq) }
            from == sq -> _state.update { it.copy(selected = null) }
            b.legalMoves().any { it.from == from && it.to == sq } -> attempt(from, sq)
            own != null -> _state.update { it.copy(selected = sq) }
            else -> _state.update { it.copy(selected = null) }
        }
    }

    fun attempt(from: Square, to: Square) {
        val s = _state.value
        if (!s.canMove) return
        when {
            promotionMoves(s.game.board, from, to).isNotEmpty() -> _state.update { it.copy(selected = null, promotion = from to to) }
            s.game.board.legalMoves().any { it.from == from && it.to == to } -> play(from, to, null)
            else -> _state.update { it.copy(selected = null) }
        }
    }

    fun choosePromotion(type: PieceType) {
        val (from, to) = _state.value.promotion ?: return
        play(from, to, type)
    }
    fun cancelPromotion() = _state.update { it.copy(promotion = null) }

    private fun play(from: Square, to: Square, promo: PieceType?) {
        val s = _state.value
        val move = s.game.board.legalMoves().firstOrNull { it.from == from && it.to == to && it.promotion == promo } ?: return
        val next = s.game.play(move) ?: return
        commit(next, s.game, move)
    }

    /** The engine looks at each position of the game, newest first, for the review and for the checks: cheap when it has seen one before. */
    private fun startBackground() {
        bgJob?.cancel()
        val cfg = settings.value
        if (!cfg.analyseWhilePlaying) return
        val g = _state.value.game
        val fens = (0..g.moves.size).map { g.fenAt(it) }.reversed().distinct()
        bgJob = viewModelScope.launch {
            for (f in fens) {
                ensureActive()
                runCatching { reviews.position(f, cfg.reviewSpeed.depth, cfg.reviewSpeed.moveMs) }
            }
        }
    }

    /** Puts [next] on the board in place of [before]; [move] is the one just made, for the sound. */
    private fun commit(next: PlayGame, before: PlayGame, move: Move?, notice: String? = null) {
        redoUcis = emptyList()
        _state.update { it.copy(redoable = 0, game = next, selected = null, promotion = null, hints = null, best = null, viewPly = null, thinking = false, notice = notice) }
        if (move != null) sound(before, move)
        afterChange()
    }

    private fun sound(before: PlayGame, move: Move) {
        val capture = move.san.contains('x')
        if (move.san.endsWith("#")) SoundPlayer.playGameEnd() else if (capture) SoundPlayer.playCapture() else SoundPlayer.playMove()
    }

    /** What follows any change to the game: save it, and see to the end of it or to the bot's move. */
    private fun afterChange() {
        val s = _state.value
        val end = s.game.end
        startBackground()
        if (end != null) { finish(s, end); return }
        persist(s)
        if (s.game.turn == s.botColor) startBot()
    }

    private fun persist(s: PlayUi) {
        // A game with no move yet is not worth coming back to: drop any older save instead of keeping an empty one.
        if (s.game.ucis.isEmpty()) { viewModelScope.launch { store.clearActive() }; return }
        val rec = PlayRecord(s.game.startFen, s.game.ucis, s.userWhite, s.botElo, s.userElo, s.startedAt, s.takebacks, s.hintsUsed, s.auto, s.prepKey)
        viewModelScope.launch { store.saveActive(rec) }
    }

    /** The opening book, for the moves Maia may play beside a line's. */
    private suspend fun theory(): Theory = wrklabs.chess.classifier.OpeningsBook.load(app).let { b -> Theory(b::isBook, b::nameAt) }

    private fun startBot() {
        botJob?.cancel()
        _state.update { it.copy(thinking = true) }
        botJob = viewModelScope.launch {
            delay(350)
            val s = _state.value
            val g = s.game
            val pred = runCatching { maia.predictFull(g.fens.takeLast(MAIA_HISTORY), s.botElo, s.userElo) }.getOrNull()
            if (_state.value.game !== g) return@launch               // the game moved on (a takeback) while it thought
            if (pred != null) {
                botOutlooks += pred.outlook
                if (BotMind.resigns(botOutlooks, g.moves.size, s.botElo)) { commit(g.resign(s.botColor), g, null, "Maia resigns."); return@launch }
            }
            // With a prep, Maia's odds lean to its moves; without Maia's odds, the prep's moves are still played.
            val prep = s.gamePrep
            val odds = pred?.moves ?: if (prep != null) g.board.legalMoves().associate { it.uci to 1f } else null
            val weighed = if (prep != null && odds != null) Prepper.weigh(prep, g.moves, odds, store.seen(prep.key), theory()) else odds
            if (_state.value.game !== g) return@launch
            val uci = weighed?.let { MaiaBot.sample(it, random) } ?: g.board.legalMoves().randomOrNull(random)?.uci ?: return@launch
            val move = g.board.legalMoves().firstOrNull { it.uci == uci } ?: return@launch
            val next = g.play(move) ?: return@launch
            commit(next, g, move)
            // The line it went down, counted, so the next game goes down another.
            if (prep?.tree != null) Prepper.nodeOf(prep, next.moves)?.let { store.markSeen(prep.key, it) }
        }
    }

    // ── The things to do in a game ──

    fun flip() = _state.update { it.copy(flipped = !it.flipped) }

    /** Takes back your last move, and the bot's answer to it if it has made one, so it is your turn again. */
    fun takeback() {
        val s = _state.value
        if (s.game.end != null || s.game.moves.isEmpty()) return
        val plies = if (s.game.turn == s.userColor) 2 else 1
        val back = s.game.takeback(plies)
        if (back.turn != s.userColor || back.moves.size == s.game.moves.size) return   // nothing of yours to take back
        botJob?.cancel()
        botOutlooks.clear()
        redoUcis = s.game.ucis.drop(back.moves.size)
        _state.update { it.copy(redoable = redoUcis.size, game = back, takebacks = it.takebacks + 1, selected = null, promotion = null, hints = null, best = null, viewPly = null, thinking = false, notice = null) }
        persist(_state.value)
    }

    /** Plays again the moves the last takeback put back, and the bot answers if it is its turn. */
    fun redo() {
        val s = _state.value
        if (redoUcis.isEmpty() || s.game.end != null) return
        var g = s.game
        for (uci in redoUcis) g = g.playUci(uci) ?: return
        redoUcis = emptyList()
        botJob?.cancel()
        _state.update { it.copy(game = g, redoable = 0, selected = null, promotion = null, hints = null, best = null, viewPly = null, thinking = false, notice = null) }
        afterChange()
    }

    /** Looks at an earlier position: [ply] moves in. The game itself waits. */
    fun view(ply: Int?) = _state.update { it.copy(viewPly = ply?.takeIf { p -> p < it.game.moves.size }, selected = null, promotion = null) }
    fun viewPrevious() { val s = _state.value; view(((s.viewPly ?: s.game.moves.size) - 1).coerceAtLeast(0)) }
    fun viewNext() { val s = _state.value; s.viewPly?.let { view(it + 1) } }

    /** What players of your rating play here: the three most common moves. */
    fun hint() {
        val s = _state.value
        if (!s.canMove) return
        viewModelScope.launch {
            val g = s.game
            val pred = runCatching { maia.predictFull(g.fens.takeLast(MAIA_HISTORY), s.userElo, s.botElo) }.getOrNull() ?: return@launch
            val top = g.board.legalMoves().mapNotNull { m -> pred.moves[m.uci]?.let { m to it } }.sortedByDescending { it.second }.take(3)
            val lines = top.map { (m, p) -> HintLine(m.san, m.from, m.to, p) }
            _state.update { if (it.game === g) it.copy(hints = lines, best = null, hintsUsed = it.hintsUsed + 1) else it }
            if (_state.value.hintKind == HintKind.Best) loadBest()
        }
    }

    /** Switches the hint between what people play and what the engine would. */
    fun setHintKind(kind: HintKind) {
        _state.update { it.copy(hintKind = kind) }
        if (kind == HintKind.Best && _state.value.best == null) loadBest()
    }

    private fun loadBest() {
        val s = _state.value
        val g = s.game
        bestJob?.cancel()
        bgJob?.cancel()
        _state.update { it.copy(bestLoading = true) }
        bestJob = viewModelScope.launch {
            val fen = g.fenAt(g.moves.size)
            val found = runCatching { Graph.engine.analyze(AnalyzeRequest(fen = fen, multiPv = 2, depth = BEST_DEPTH, movetime = BEST_MS)) }.getOrNull()
            val legal = g.board.legalMoves()
            val hint = found?.lines.orEmpty().mapNotNull { l ->
                val move = l.pv.firstOrNull()?.let { uci -> legal.firstOrNull { it.uci == uci } } ?: return@mapNotNull null
                BestHint(move.san, move.from, move.to, MoveCheck.textFor(l.score, s.userColor))
            }.ifEmpty { null }
            _state.update { if (it.game === g) it.copy(best = hint, bestLoading = false) else it }
            startBackground()
        }
    }

    fun resign() { val s = _state.value; if (s.game.end == null) commit(s.game.resign(s.userColor), s.game, null) }

    /** Offers a draw: the bot takes it if it does not think it is better. */
    fun offerDraw() {
        val s = _state.value
        if (!s.canMove) return
        viewModelScope.launch {
            val g = s.game
            val pred = runCatching { maia.predictFull(g.fens.takeLast(MAIA_HISTORY), s.userElo, s.botElo) }.getOrNull()
            val mine = pred?.outlook ?: return@launch
            // The outlook is the user's, who is to move; the bot's is the other way round.
            val bots = Outlook(win = mine.loss, draw = mine.draw, loss = mine.win)
            if (_state.value.game !== g) return@launch
            if (BotMind.acceptsDraw(bots, g.moves.size)) commit(g.agreeDraw(), g, null, "Maia accepts the draw.")
            else _state.update { it.copy(notice = "Maia declines the draw.") }
        }
    }

    // ── The end ──

    private var recorded: Long? = null

    private fun finish(s: PlayUi, end: GameEnd) {
        botJob?.cancel()
        val g = s.game
        val result = when { end.draw -> "draw"; end.winner == s.userColor -> "win"; else -> "loss" }
        val white = if (s.userWhite) ME else BOT
        val black = if (s.userWhite) BOT else ME
        val date = Date(s.startedAt)
        val prep = s.gamePrep
        val status = prep?.let { Prepper.status(it, g.moves) }
        val event = if (prep != null) "Prep game against $BOT ${s.botElo}: ${prep.title}" else "Casual game against $BOT ${s.botElo}"
        val pgn = g.pgn(
            white, black, if (s.userWhite) s.userElo else s.botElo, if (s.userWhite) s.botElo else s.userElo, SimpleDateFormat("yyyy.MM.dd", Locale.US).format(date), event,
            extra = listOfNotNull(prep?.let { "Prep" to it.title }),
        )
        val prepNote = if (prep != null && status != null) (if (status.on) "The game ended while still in the ${prep.title}." else if (prep.tree == null) status.text else null) else null
        val game = ImportedGame("play:${s.startedAt}", "play", white, black, if (s.userWhite) s.userElo else s.botElo, if (s.userWhite) s.botElo else s.userElo, end.result, "casual", pgn, System.currentTimeMillis())
        val counts = g.startFen == ChessBoard.DEFAULT_FEN
        val firstTime = recorded != s.startedAt
        viewModelScope.launch {
            var note: String? = null
            if (firstTime) {
                recorded = s.startedAt
                store.addGame(game)
                if (counts && g.moves.isNotEmpty()) {
                    val why = unratedBecause(s)
                    var after: Int? = null
                    if (why == null) {
                        val before = Human.yourElo()
                        val played = store.results().count { it.rated }
                        after = AutoLevel.rate(before, s.botElo, result, played)
                        settings.update { copy(rating = after) }
                        val d = after - before
                        note = "Rated · $before → $after (${if (d >= 0) "+" else "−"}${kotlin.math.abs(d)})"
                    } else note = "Not rated: $why."
                    store.addResult(PlayResult(s.startedAt, s.botElo, s.userElo, result, s.userWhite, s.hintsUsed, s.takebacks, s.prepKey, rated = why == null, ratingAfter = after))
                } else if (!counts) note = "Not rated: it did not start from the usual position."
                store.clearActive()
            }
            val results = store.results()
            _state.update { it.copy(finished = Finished(game, result, resultTitle(end, s.userColor), note, prepNote), results = results) }
            // The game is over: reviewed by itself with the batch, which waited while it was on (see the hold in GamePane).
            if (firstTime && g.moves.isNotEmpty() && settings.value.reviewPlayed) Graph.batch.add(listOf(wrklabs.chess.review.BatchItem(game, ME, auto = true)))
            awaitReview(game.key, s.userColor)
        }
    }

    private var reviewWait: kotlinx.coroutines.Job? = null

    /** Puts the review of [key] in a line on the finished game, as soon as it is saved (by the batch, or opened by hand). */
    private fun awaitReview(key: String, user: PieceColor) {
        reviewWait?.cancel()
        reviewWait = viewModelScope.launch {
            // Listening before looking, so a review saved in between is not missed.
            val saved = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { wrklabs.chess.review.ReviewService.saved.first { it == key } }
            val line = reviewLine(key, user) ?: run { saved.await(); reviewLine(key, user) }
            saved.cancel()
            line ?: return@launch
            _state.update { st -> st.finished?.takeIf { it.game.key == key }?.let { st.copy(finished = it.copy(review = line)) } ?: st }
        }
    }

    private suspend fun reviewLine(key: String, user: PieceColor): String? {
        val (game, moves) = Graph.games.getGameWithMoves(key) ?: return null
        if ((game.rules ?: 0) < wrklabs.chess.review.ReviewService.VERSION || moves.isEmpty()) return null
        return reviewSummary(game.accuracy, moves, user)
    }

    /** Why a finished game does not move your rating, or null when it does. */
    private fun unratedBecause(s: PlayUi): String? = when {
        !s.auto -> "you chose Maia's level"
        s.prepKey != null -> "it was played with an opening"
        s.hintsUsed > 0 -> "you used a hint"
        s.takebacks > 0 -> "you took a move back"
        else -> null
    }

    companion object {
        const val BOT = "Maia"
        const val ME = "You"
        private const val MAIA_HISTORY = 8
        private const val BEST_DEPTH = 16
        private const val BEST_MS = 800L
    }
}

fun resultTitle(end: GameEnd, user: PieceColor): String {
    val how = end.reason.text
    return when {
        end.reason == EndReason.Agreement -> "Draw by agreement"
        end.draw -> "Draw by $how"
        end.winner == user -> if (end.reason == EndReason.Resignation) "Maia resigned. You won" else "You won by $how"
        else -> if (end.reason == EndReason.Resignation) "You resigned" else "You lost by $how"
    }
}

/** A reviewed game in a line, for the user's side: "Accuracy 84 · 1 mistake, 1 blunder · the first at move 14". */
fun reviewSummary(accuracy: Double?, moves: List<wrklabs.chess.db.MoveRecord>, user: PieceColor): String {
    val mine = moves.filter { m -> m.fen?.split(' ')?.getOrNull(1)?.let { (it == "w") == (user == PieceColor.WHITE) } ?: false }.sortedBy { it.i }
    val worst = mine.filter { it.cls == "MISTAKE" || it.cls == "MISS" || it.cls == "BLUNDER" }
    fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
    val kinds = listOfNotNull(
        worst.count { it.cls == "MISTAKE" }.takeIf { it > 0 }?.let { count(it, "mistake", "mistakes") },
        worst.count { it.cls == "MISS" }.takeIf { it > 0 }?.let { count(it, "miss", "misses") },
        worst.count { it.cls == "BLUNDER" }.takeIf { it > 0 }?.let { count(it, "blunder", "blunders") },
    )
    val first = worst.firstOrNull()?.fen?.split(' ')?.getOrNull(5)?.let { "the first at move $it" }
    return listOfNotNull(
        accuracy?.let { "Accuracy ${kotlin.math.round(it).toInt()}" },
        if (kinds.isEmpty()) "no mistakes" else kinds.joinToString(", "),
        first,
    ).joinToString(" · ")
}
