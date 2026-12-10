package wrklabs.chess.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import wrklabs.chess.Graph
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.classifier.MoveClassifier
import wrklabs.chess.classifier.Opening
import wrklabs.chess.classifier.ReviewedPosition
import wrklabs.chess.db.RecentAnalyses
import wrklabs.chess.db.SavedAnalysis
import wrklabs.chess.engine.AnalyzeRequest
import wrklabs.chess.engine.EngineLine
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.engine.Score
import wrklabs.chess.engine.checkmatedScore
import wrklabs.chess.importer.PgnParser
import wrklabs.chess.model.*
import wrklabs.chess.review.GameInfo
import wrklabs.chess.maia.Human
import wrklabs.chess.maia.HumanMove
import wrklabs.chess.maia.MaiaEncoder
import wrklabs.chess.sound.SoundPlayer

/** A move players of the rating choose, and the share of them who do. */
data class HumanChoice(val uci: String, val san: String, val share: Float)

/**
 * Maia's view of [fen]: the three moves most players of [elo] choose from here ([next]), and, when a move led here, how often
 * it was played ([playedShare], by players rated [playedElo]) and the three moves people choose instead of it ([instead]).
 */
data class HumanInfo(
    val fen: String, val elo: Int, val next: List<HumanChoice>,
    val playedSan: String? = null, val playedUci: String? = null, val playedShare: Float? = null, val playedElo: Int? = null,
    val instead: List<HumanChoice> = emptyList(),
)

data class AnalysisUiState(
    /** The game the position came from, when it came from one: for the names, ratings and result on the bars. */
    val info: GameInfo? = null,
    val tree: GameTree = GameTree.create(),
    val currentNodeId: String = ROOT_ID,
    val selectedSquare: Square? = null,
    /** A pawn is on its way to the last rank and the piece to promote to is being asked. */
    val promotion: Pair<Square, Square>? = null,
    val orientation: PieceColor = PieceColor.WHITE,
    val lines: List<EngineLine> = emptyList(),
    val liveDepth: Int = 0,
    val opening: Opening? = null,
    /** What the opponent would play if it were their move here (UCI), when threat arrows are on. */
    val threat: String? = null,
    /** The marks of the moves the engine has looked at, when move feedback is on. */
    val grades: Map<String, MoveClass> = emptyMap(),
    /** The last evaluation, kept while the engine works on the new position so the bar doesn't flash to 0.0. */
    val staleScore: Score? = null,
    /** Moves the engine added to show something ("Show line"): taken away again once you leave them. */
    val engineIds: Set<String> = emptySet(),
    /** "Show line": the move being explained, and what the engine's line came to (null while it plays out). */
    val lineFrom: String? = null,
    val lineNote: String? = null,
    /** "Opponent replies": the engine is working out its answer to your move. */
    val thinking: Boolean = false,
    /** What players of a rating do in the position on the board, and how often they play the move that led to it (Maia). */
    val human: HumanInfo? = null,
    /** A rating chosen for Maia's numbers; null takes the rating of whoever is to move in the game. */
    val ratingPick: Int? = null,
) {
    val currentNode: MoveNode get() = tree.nodes[currentNodeId] ?: tree.nodes.getValue(ROOT_ID)
    val board: ChessBoard get() = ChessBoard.fromFen(currentNode.fen)
    val legalMoves: List<Move> get() = selectedSquare?.let { sq -> board.legalMoves().filter { it.from == sq } } ?: emptyList()
    val lastMove: Pair<Square, Square>?
        get() = currentNode.let { n -> if (n.from != null && n.to != null) Square.fromName(n.from) to Square.fromName(n.to) else null }

    /** The line being looked at: from the start to here, then on along the main continuation. */
    val line: List<MoveNode>
        get() {
            val path = mutableListOf<MoveNode>()
            var n: MoveNode? = currentNode
            while (n != null && n.id != ROOT_ID) { path.add(0, n); n = n.parentId?.let { tree.nodes[it] } }
            var next = currentNode.children.firstOrNull()?.let { tree.nodes[it] }
            while (next != null) { path += next; next = next.children.firstOrNull()?.let { tree.nodes[it] } }
            return path
        }

    val isCheckmate: Boolean get() = currentNode.san?.endsWith("#") == true
    val matedColor: PieceColor? get() = if (isCheckmate) (if (currentNode.ply % 2 == 1) PieceColor.BLACK else PieceColor.WHITE) else null
    val score: Score? get() = if (isCheckmate) checkmatedScore(matedColor ?: PieceColor.WHITE) else lines.firstOrNull()?.score ?: staleScore

    /** The result to show on the bars: the game's, or the one a checkmate on the board settles. */
    val result: String?
        get() = when (matedColor) {
            PieceColor.BLACK -> "1-0"
            PieceColor.WHITE -> "0-1"
            else -> info?.result
        }
}

/** The analysis board: any position, the engine's lines for it, and your own moves. Reviewing a game is its own screen. */
class AnalysisViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = Graph.settings
    private val engine = Graph.engine
    private val service = Graph.reviews

    private val _state = MutableStateFlow(AnalysisUiState())
    val state: StateFlow<AnalysisUiState> = _state.asStateFlow()
    val engineStatus = engine.status

    private var liveJob: Job? = null
    private var lineJob: Job? = null
    private var replyJob: Job? = null
    private var active = true
    private var humanJob: Job? = null
    /** The rating to ask Maia about when the position has no game with ratings: the user's own, once it is known. */
    private var defaultElo = 1500
    private val humanCache = java.util.concurrent.ConcurrentHashMap<String, Map<String, Float>>()
    private var book: wrklabs.chess.classifier.OpeningsBook? = null
    private val recent = Graph.recentAnalyses
    /** Which saved board this is: a new one for each position opened or new board, the saved one's when one is reopened. */
    private var sessionId = newSessionId()
    private val _saved = MutableStateFlow<List<SavedAnalysis>>(emptyList())
    /** The other boards analysed lately, newest first (read with [loadRecent]). */
    val saved: StateFlow<List<SavedAnalysis>> = _saved.asStateFlow()

    init {
        viewModelScope.launch {
            defaultElo = Human.yourElo()
            loadHuman()
        }
        viewModelScope.launch {
            // The board as it was last left, unless something else was opened meanwhile.
            val untouched = sessionId
            recent.all().firstOrNull()?.let { if (sessionId == untouched) restore(it) }
            book = service.openings()
            _state.update { it.copy(opening = book?.openingOf(listOf(it.currentNode))) }
            engine.start()
            live()
        }
        // Saved a second after it settles, and at once when the app goes to the background (saveNow).
        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            state.map { Snapshot(it.tree, it.currentNodeId, it.orientation, it.engineIds, it.info) }
                .distinctUntilChanged().drop(1).debounce(SAVE_AFTER_MS).collect { save() }
        }
    }

    private data class Snapshot(val tree: GameTree, val at: String, val orientation: PieceColor, val engineIds: Set<String>, val info: GameInfo?)

    // ── Saved boards ──

    /** Saves the board now, on a scope of its own so it finishes even as the app goes away. */
    fun saveNow() { saveScope.launch { save() } }

    private suspend fun save() {
        val s = _state.value
        if (!RecentAnalyses.worthKeeping(s.tree)) return
        val info = s.info
        recent.put(
            SavedAnalysis(
                sessionId, s.tree, s.currentNodeId, s.orientation == PieceColor.WHITE, s.engineIds,
                info?.white, info?.black, info?.whiteRating, info?.blackRating, info?.result, System.currentTimeMillis(),
            ),
        )
    }

    fun loadRecent() { viewModelScope.launch { _saved.value = recent.all().filter { it.id != sessionId } } }

    /** Opens a saved board as it was left; the board on show now is saved first. */
    fun openSaved(a: SavedAnalysis) {
        viewModelScope.launch { save(); restore(a) }
    }

    fun forget(id: String) {
        _saved.value = _saved.value.filter { it.id != id }
        viewModelScope.launch { recent.remove(id) }
    }

    private fun restore(a: SavedAnalysis) {
        if (a.tree.nodes[ROOT_ID] == null) return
        sessionId = a.id
        val info = if (a.white != null || a.black != null)
            GameInfo("saved", "saved", a.white.orEmpty(), a.black.orEmpty(), a.whiteRating, a.blackRating, a.result ?: "*", "", a.savedAt) else null
        replyJob?.cancel(); lineJob?.cancel()
        _state.value = AnalysisUiState(info = info, tree = a.tree, orientation = if (a.whiteBelow) PieceColor.WHITE else PieceColor.BLACK, engineIds = a.engineIds)
        goTo(a.tree, if (a.at in a.tree.nodes) a.at else ROOT_ID, quiet = true)
    }

    /** A new position on the board: it gets a place of its own among the saved ones. */
    private fun fresh() { sessionId = newSessionId() }

    /** The screen is on or off: off, the engine is left alone (a review may be using it). */
    fun setActive(on: Boolean) {
        active = on
        if (on) live() else liveJob?.cancel()
    }

    // ── What is on the board ──

    /** Pasted PGN text. */
    fun openPgn(pgn: String): Boolean {
        val parsed = PgnParser.parse(pgn)
        if (parsed.moves.isEmpty()) return false
        var tree = GameTree.create()
        var id = ROOT_ID
        for (san in parsed.moves) {
            val (t, n) = tree.addMoveBySan(id, san) ?: break
            tree = t
            id = n
        }
        val me = listOf(settings.value.chesscomUser, settings.value.lichessUser).filter { it.isNotBlank() }
        val color = when {
            me.any { it.equals(parsed.white, true) } -> PieceColor.WHITE
            me.any { it.equals(parsed.black, true) } -> PieceColor.BLACK
            else -> null
        }
        fresh()
        val info = GameInfo("pgn", "pgn", parsed.white, parsed.black, parsed.whiteElo, parsed.blackElo, parsed.result, "", System.currentTimeMillis(), color, pgn)
        replyJob?.cancel(); lineJob?.cancel(); _state.value = AnalysisUiState(info = info, tree = tree, orientation = color ?: PieceColor.WHITE)
        goTo(tree, id, quiet = true)
        return true
    }

    /** A position reached by `ucis` from the start, as when the review screen hands one over. */
    fun openLine(info: GameInfo?, ucis: List<String>, orientation: PieceColor) {
        fresh()
        var tree = GameTree.create()
        var id = ROOT_ID
        for (uci in ucis) {
            val (t, n) = tree.addMove(id, uci) ?: break
            tree = t
            id = n
        }
        replyJob?.cancel(); lineJob?.cancel(); _state.value = AnalysisUiState(info = info, tree = tree, orientation = orientation)
        goTo(tree, id, quiet = true)
    }

    /** A position typed or pasted in as FEN. False when it isn't a position the board can hold. */
    fun openFen(text: String, orientation: PieceColor = PieceColor.WHITE): Boolean {
        val fen = text.trim().replace("\\s+".toRegex(), " ")
        val ranks = fen.substringBefore(' ').split('/')
        val sane = ranks.size == 8 && ranks.all { r -> r.sumOf { ch -> if (ch.isDigit()) ch.digitToInt() else if (ch.isLetter()) 1 else 99 } == 8 }
        if (!sane) return false
        val board = try { ChessBoard.fromFen(fen) } catch (e: Exception) { return false }
        val kings = (0 until 64).mapNotNull { board.getPiece(Square.fromIndex(it)) }.filter { it.type == PieceType.KING }
        if (kings.count { it.color == PieceColor.WHITE } != 1 || kings.count { it.color == PieceColor.BLACK } != 1) return false
        val tree = GameTree.create(board.toFen())
        fresh()
        replyJob?.cancel(); lineJob?.cancel(); _state.value = AnalysisUiState(tree = tree, orientation = orientation)
        goTo(tree, ROOT_ID, quiet = true)
        return true
    }

    /** The position on the board. */
    fun fen(): String = _state.value.currentNode.fen

    /** The game with every variation, as PGN text. */
    fun pgn(): String {
        val s = _state.value
        val headers = linkedMapOf<String, String>()
        s.info?.let { headers["White"] = it.white; headers["Black"] = it.black; headers["Result"] = it.result }
        val start = s.tree.nodes.getValue(ROOT_ID).fen
        if (start != ChessBoard.DEFAULT_FEN) { headers["SetUp"] = "1"; headers["FEN"] = start }
        return s.tree.toPgn(headers)
    }

    /** Sets your note on the move on show, or on the starting position at the root (empty clears it). It goes into the PGN with the rest of the game. */
    fun setComment(text: String) {
        _state.update { st ->
            val n = st.currentNode
            st.copy(tree = st.tree.annotate(n.id, text.trim().replace("}", "").ifEmpty { null }, n.nags, n.arrows, n.marks))
        }
    }

    /** The engine was switched on or off, or asked for another number of lines. */
    fun restartEngine() {
        if (settings.value.analysisEngine) live() else { liveJob?.cancel(); _state.update { it.copy(lines = emptyList(), liveDepth = 0, threat = null) } }
    }

    fun reset() {
        fresh()
        replyJob?.cancel(); lineJob?.cancel(); _state.value = AnalysisUiState()
        goTo(_state.value.tree, ROOT_ID, quiet = true)
    }

    // ── Live engine ──

    /** What the engine last made of each position it has searched, and how deep: the marks are worked out from these. */
    private val evals = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, ReviewedPosition>>()

    private fun live() {
        liveJob?.cancel()
        if (!active || !settings.value.analysisEngine || _state.value.lineFrom != null || _state.value.thinking) return
        val fen = _state.value.currentNode.fen
        val board = ChessBoard.fromFen(fen)
        if (board.isCheckmate() || board.isStalemate()) {
            _state.update { it.copy(lines = emptyList(), liveDepth = 0, threat = null, staleScore = Score.Centipawns(0)) }
            // Nothing to search, but the move that got here is still graded: mate or stalemate is known without the engine.
            val ended = ReviewedPosition(if (board.isCheckmate()) checkmatedScore(board.turn) else Score.Centipawns(0), null, emptyList())
            evals[fen] = Int.MAX_VALUE to ended
            if (settings.value.moveFeedback) grade(fen)
            return
        }
        val cfg = settings.value
        liveJob = viewModelScope.launch {
            // The threat: the best move for the side that isn't to move, were it to move. Not when in check.
            if (cfg.threatArrows && !board.isCheck()) {
                val parts = fen.split(" ").toMutableList()
                if (parts.size >= 2) {
                    parts[1] = if (parts[1] == "w") "b" else "w"
                    if (parts.size > 3) parts[3] = "-"
                    val result = engine.analyze(AnalyzeRequest(fen = parts.joinToString(" "), multiPv = 1, depth = 12, movetime = THREAT_MS))
                    val move = result?.bestMove?.takeIf { it.length >= 4 }
                    _state.update { if (it.currentNode.fen == fen) it.copy(threat = move) else it }
                }
            }
            val result = engine.analyze(
                AnalyzeRequest(
                    fen = fen, multiPv = LINES, depth = cfg.reviewSpeed.liveDepth,
                    onUpdate = { result ->
                        _state.update { if (it.currentNode.fen == fen) it.copy(lines = result.lines, liveDepth = result.depth) else it }
                        remember(fen, result)
                    },
                ),
            )
            if (result != null) remember(fen, result)
        }
    }

    /** Keeps what the engine found for a position and, with move feedback on, marks the moves into and out of it. */
    private fun remember(fen: String, result: wrklabs.chess.engine.AnalysisResult) {
        val top = result.lines.firstOrNull() ?: return
        evals[fen] = result.depth to ReviewedPosition(top.score, top.pv.firstOrNull(), top.pv, result.lines.getOrNull(1)?.score)
        if (settings.value.moveFeedback && result.depth >= GRADE_DEPTH) grade(fen)
    }

    private fun grade(fen: String) {
        val s = _state.value
        val book = book
        val marks = mutableMapOf<String, MoveClass>()
        for (node in s.tree.nodes.values) {
            val parent = node.parentId?.let { s.tree.nodes[it] } ?: continue
            if (node.uci == null || (node.fen != fen && parent.fen != fen)) continue
            val before = evals[parent.fen]?.takeIf { it.first >= GRADE_DEPTH }?.second ?: continue
            val after = evals[node.fen]?.takeIf { it.first >= GRADE_DEPTH }?.second ?: continue
            val review = MoveClassifier.classifyGame(listOf(parent, node), mapOf(parent.fen to before, node.fen to after)) { f -> book != null && book.isBook(f) && book.isBook(parent.fen) }
            review.moves[node.id]?.let { marks[node.id] = it.cls }
        }
        if (marks.isNotEmpty()) _state.update { it.copy(grades = it.grades + marks) }
    }

    // ── Board ──

    fun onSquareClick(sq: Square) {
        val s = _state.value
        val board = s.board
        val from = s.selectedSquare
        val own = board.getPiece(sq)?.takeIf { it.color == board.turn }
        when {
            from == null -> if (own != null) _state.update { it.copy(selectedSquare = sq) }
            from == sq -> _state.update { it.copy(selectedSquare = null) }
            else -> {
                val move = board.legalMoves().find { it.from == from && it.to == sq }
                when {
                    move != null -> tryPlay(from, sq, move.promotion)
                    own != null -> _state.update { it.copy(selectedSquare = sq) }
                    else -> _state.update { it.copy(selectedSquare = null) }
                }
            }
        }
    }

    /** A move of yours: a promotion first asks which piece. */
    private fun tryPlay(from: Square, to: Square, promotion: PieceType?) {
        if (promotionMoves(_state.value.board, from, to).isNotEmpty()) {
            _state.update { it.copy(selectedSquare = null, promotion = from to to) }
        } else play(from, to, promotion)
    }

    fun choosePromotion(type: PieceType) {
        val (from, to) = _state.value.promotion ?: return
        _state.update { it.copy(promotion = null) }
        play(from, to, type)
    }

    fun cancelPromotion() = _state.update { it.copy(promotion = null) }

    fun onDrag(from: Square, to: Square) {
        val move = _state.value.board.legalMoves().find { it.from == from && it.to == to }
        if (move != null) tryPlay(from, to, move.promotion) else _state.update { it.copy(selectedSquare = null) }
    }

    private fun play(from: Square, to: Square, promotion: PieceType?) {
        val s = _state.value
        val board = s.board
        val promo = promotion ?: if (board.getPiece(from)?.type == PieceType.PAWN && (to.rank == 7 || to.rank == 0)) PieceType.QUEEN else null
        val (tree, id) = s.tree.addMove(s.currentNodeId, "${from.name}${to.name}${promo?.char ?: ""}") ?: return
        takeOver(tree, id)
        goTo(tree, id)
        replyIfAsked()
    }

    /** With "Opponent replies" on, the engine answers a move of the side towards you with the other side's; moving the far side's pieces is you exploring. */
    private fun replyIfAsked() {
        val cfg = settings.value
        if (!cfg.opponentReply || !cfg.analysisEngine || !active) return
        val s = _state.value
        val board = s.board
        if (board.isCheckmate() || board.isStalemate() || board.turn == s.orientation) return
        liveJob?.cancel()
        val startId = s.currentNodeId
        val fen = s.currentNode.fen
        _state.update { it.copy(thinking = true, lines = emptyList(), threat = null, liveDepth = 0) }
        replyJob?.cancel()
        replyJob = viewModelScope.launch {
            val result = engine.analyze(AnalyzeRequest(fen = fen, multiPv = 1, movetime = REPLY_MS))
            // The search for the reply also says how your move stands, so it is kept for the marks.
            result?.let { remember(fen, it) }
            val best = result?.bestMove
            val now = _state.value
            if (best != null && now.currentNodeId == startId && now.thinking) {
                val added = now.tree.addMove(startId, best)
                if (added != null) { goTo(added.first, added.second, fromReply = true); return@launch }
            }
            _state.update { if (it.thinking) it.copy(thinking = false) else it }
            live()
        }
    }

    /** Plays a run of engine moves from the current position, as when a line is tapped. */
    fun playLine(ucis: List<String>) {
        var tree = _state.value.tree
        var id = _state.value.currentNodeId
        for (uci in ucis) {
            val (t, n) = tree.addMove(id, uci) ?: break
            tree = t
            id = n
        }
        if (id != _state.value.currentNodeId) { takeOver(tree, id); goTo(tree, id) }
    }

    /** A move of yours from one of the engine's lines makes that line your own. */
    private fun takeOver(tree: GameTree, id: String) {
        _state.update { it.copy(engineIds = it.engineIds - pathTo(tree, id).toSet(), lineFrom = null, lineNote = null) }
    }

    /** The sound of the move that led to `node`: on the way forward, on the way back, and for a move you play. */
    private fun sound(node: MoveNode) {
        if (!settings.value.sound || node.san.isNullOrEmpty()) return
        val san = node.san
        when {
            san.endsWith("#") -> SoundPlayer.playGameEnd()
            san.endsWith("+") -> SoundPlayer.playCheck()
            san.contains('x') -> SoundPlayer.playCapture()
            san.startsWith("O-O") -> SoundPlayer.playCastle()
            else -> SoundPlayer.playMove()
        }
    }

    // ── Moving about ──

    fun select(nodeId: String) = goTo(_state.value.tree, nodeId)

    private fun goTo(tree: GameTree, nodeId: String, quiet: Boolean = false, keepLine: Boolean = false, fromReply: Boolean = false) {
        // Going anywhere else drops a reply that is still being worked out.
        if (!fromReply) replyJob?.cancel()
        // The moves the engine added are taken away once you leave them; yours stay.
        val kept = withoutEngine(tree, _state.value.engineIds, nodeId)
        val node = kept.nodes[nodeId] ?: return
        val path = pathTo(kept, nodeId).asReversed().mapNotNull { kept.nodes[it] }
        val prev = _state.value.currentNodeId
        _state.update {
            it.copy(
                tree = kept, currentNodeId = nodeId, selectedSquare = null, thinking = false,
                engineIds = it.engineIds.filter { id -> id in kept.nodes }.toSet(),
                lineFrom = if (keepLine || nodeId in it.engineIds) it.lineFrom else null,
                lineNote = if (keepLine || nodeId in it.engineIds) it.lineNote else null,
                staleScore = if (prev == nodeId) it.staleScore else (it.lines.firstOrNull()?.score ?: it.staleScore),
                lines = if (prev == nodeId) it.lines else emptyList(), threat = if (prev == nodeId) it.threat else null, liveDepth = 0,
                opening = book?.openingOf(path),
            )
        }
        if (!quiet && nodeId != prev) sound(node)
        loadHuman()
        // While a line is being shown the engine is left alone: the line is what is being looked at.
        if (_state.value.lineFrom == null) live()
    }

    /** The rating of whoever is to move in [turn]'s position: the game's, when it has one, else the default. */
    private fun eloFor(turn: PieceColor): Int {
        _state.value.ratingPick?.let { return Human.clampElo(it) }
        val info = _state.value.info
        return Human.clampElo(if (turn == PieceColor.WHITE) info?.whiteRating else info?.blackRating, defaultElo)
    }

    private suspend fun humanMoves(fens: List<String>, elo: Int): Map<String, Float>? {
        val key = "$elo|${fens.last()}"
        humanCache[key]?.let { return it }
        val probs = runCatching { Graph.maia.predict(fens.takeLast(MaiaEncoder.HISTORY), elo) }.getOrNull() ?: return null
        if (humanCache.size > 400) humanCache.clear()
        return probs.also { humanCache[key] = it }
    }

    /** Asks Maia what players of the rating play here, and how they would have played the position before the move that led here. A few milliseconds. */
    fun loadHuman() {
        humanJob?.cancel()
        if (!settings.value.showHumanMoves) { _state.update { it.copy(human = null) }; return }
        val s = _state.value
        val node = s.currentNode
        val board = ChessBoard.fromFen(node.fen)
        val fens = pathTo(s.tree, node.id).asReversed().mapNotNull { s.tree.nodes[it]?.fen }
        humanJob = viewModelScope.launch {
            fun top3(b: ChessBoard, probs: Map<String, Float>) =
                b.legalMoves().mapNotNull { m -> probs[m.uci]?.let { HumanChoice(m.uci, m.san, it) } }.sortedByDescending { it.share }.take(3)
            // From here: nothing to say once the game is over.
            val elo = eloFor(board.turn)
            val next = if (board.isCheckmate() || board.isStalemate()) emptyList() else humanMoves(fens, elo)?.let { top3(board, it) } ?: return@launch
            // Instead of the move that led here: what people at the rating of the one who made it choose in the position before.
            var info = HumanInfo(node.fen, elo, next)
            val uci = node.uci
            if (uci != null && fens.size >= 2) {
                val before = fens.dropLast(1)
                val parent = ChessBoard.fromFen(before.last())
                val pElo = eloFor(parent.turn)
                val pp = humanMoves(before, pElo)
                if (pp != null) info = info.copy(playedSan = node.san, playedUci = uci, playedShare = pp[uci] ?: 0f, playedElo = pElo, instead = top3(parent, pp))
            }
            if (info.next.isEmpty() && info.instead.isEmpty()) { _state.update { if (it.currentNodeId == node.id) it.copy(human = null) else it }; return@launch }
            _state.update { if (it.currentNodeId == node.id) it.copy(human = info) else it }
        }
    }

    /** Shows Maia's numbers for players of [elo]; null goes back to the rating of the game's players. */
    fun pickRating(elo: Int?) {
        _state.update { it.copy(ratingPick = elo) }
        loadHuman()
    }

    /** Takes back the move that led here and plays [uci] in its place, as a variation. */
    fun playInstead(uci: String) {
        val parent = _state.value.currentNode.parentId ?: return
        select(parent)
        playLine(listOf(uci))
    }

    fun first() = select(ROOT_ID)
    fun previous() { _state.value.currentNode.parentId?.let(::select) }
    fun next() { _state.value.currentNode.children.firstOrNull()?.let(::select) }
    fun last() {
        var n = _state.value.currentNode
        while (true) n = n.children.firstOrNull()?.let { _state.value.tree.nodes[it] } ?: break
        select(n.id)
    }

    companion object {
        /** How long the engine looks for a threat. */
        const val THREAT_MS = 250L
        /** A position has to be searched this deep before a move into or out of it is marked. */
        const val GRADE_DEPTH = 10
        /** The engine lines shown above the board. */
        const val LINES = 2
        /** How long the engine thinks over its reply to your move. */
        const val REPLY_MS = 500L
        /** How long the board has to stay still before it is saved. */
        const val SAVE_AFTER_MS = 1000L
        private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private fun newSessionId() = "a-" + System.currentTimeMillis() + "-" + (0..9999).random()
    }

    fun flip() {
        _state.update { it.copy(orientation = it.orientation.opponent()) }
    }
}
