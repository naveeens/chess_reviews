/*
 * Copyright (C) bijoyv9 and contributors (Rookahead, https://github.com/rookahead/rookahead)
 * Copyright (C) 2026 naveen s
 *
 * Train screen for the mistake puzzles derived from Rookahead's src/lib/mistakes.ts.
 * SPDX-License-Identifier: GPL-3.0-or-later. See NOTICE.
 */
package wrklabs.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import wrklabs.chess.db.CardRepository
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.model.Square
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.theme.Display
import wrklabs.chess.ui.theme.Palette

@Composable
fun TrainScreen(vm: TrainViewModel, puzzles: PuzzleViewModel, settings: AppSettings, games: GamesViewModel, onOpenGames: () -> Unit, onOpenSettings: () -> Unit, onDrillOpen: (Boolean) -> Unit = {}, onOpenAnalysis: () -> Unit = {}, onOpenEditor: () -> Unit = {}, onOpenPicture: () -> Unit = {}, onOpenInsights: () -> Unit = {}, onReviewGame: (wrklabs.chess.importer.ImportedGame, String) -> Unit = { _, _ -> }) {
    val state by vm.trainState.collectAsState()
    val summary by vm.summary.collectAsState()
    val c = Palette.colors
    val puzzleSummary by puzzles.summary.collectAsState()
    var drill by rememberSaveable { mutableStateOf<Drill?>(null) }
    val practising by vm.practising.collectAsState()
    val progress by vm.progress.collectAsState()
    val puzzleProgress by puzzles.progress.collectAsState()
    val puzzlePractising by puzzles.practising.collectAsState()
    // In a set of your mistakes or puzzles, back goes to the list; from the list, to Train.
    val inSet = (drill == Drill.Mistakes && practising != null) || (drill == Drill.Puzzles && puzzlePractising != null)
    val back: () -> Unit = { if (inSet) { if (drill == Drill.Puzzles) puzzles.loadSession() else vm.loadSession() } else { drill = null } }
    BackHandler(enabled = drill != null) { back() }
    // Leaving the mistakes drill in the middle of a set: the set is over, and the list is read again.
    var hadDrill by remember { mutableStateOf(false) }
    LaunchedEffect(drill) {
        if (drill != null) hadDrill = true
        else if (hadDrill) { hadDrill = false; if (vm.practising.value != null) vm.loadSession() }
    }
    // The home page's counts are read again each time it shows.
    LaunchedEffect(drill == null) { if (drill == null) { vm.loadSession(); puzzles.loadSession() } }
    // A position sent from a review or the analysis board opens Play.
    val playRequest by wrklabs.chess.play.PlayLaunch.request.collectAsState()
    LaunchedEffect(playRequest) { if (playRequest != null) drill = Drill.Play }
    val drillRequest by wrklabs.chess.play.DrillLaunch.request.collectAsState()
    LaunchedEffect(drillRequest) { drillRequest?.let { drill = it; wrklabs.chess.play.DrillLaunch.request.value = null } }
    // A set of positions sent from Insights: practised in Your mistakes, after the home page has read its counts.
    val practiseRequest by wrklabs.chess.play.DrillLaunch.practise.collectAsState()
    LaunchedEffect(practiseRequest) {
        practiseRequest?.let { (name, ids) ->
            wrklabs.chess.play.DrillLaunch.practise.value = null
            vm.practise(name, ids)
            drill = Drill.Mistakes
        }
    }
    // A drill takes the whole screen; the tab bar comes back with the hub.
    LaunchedEffect(drill != null) { onDrillOpen(drill != null) }
    // The batch review waits while a drill grades on the engine.
    val engineDrill = inSet
    DisposableEffect(engineDrill) {
        wrklabs.chess.Graph.batch.hold("drill", engineDrill)
        onDispose { wrklabs.chess.Graph.batch.hold("drill", false) }
    }
    DisposableEffect(Unit) { onDispose { onDrillOpen(false) } }

    // A drill opening or closing fades through, like the pages.
    androidx.compose.animation.AnimatedContent(drill, transitionSpec = { fadeThrough() }, label = "drill") { open ->
    Column(Modifier.fillMaxSize()) {
        if (open == null) {
            HomeScreen(
                games, settings, summary, puzzleSummary,
                HomeActions(
                    onDrill = { drill = it },
                    onPractise = { d, n -> if (d == Drill.Mistakes) vm.practiseNext(n) else puzzles.practiseNext(n); drill = d },
                    onReview = { onReviewGame(it.game, it.me) }, onAllGames = onOpenGames, onSettings = onOpenSettings,
                    onAnalysis = onOpenAnalysis, onEditor = onOpenEditor, onPicture = onOpenPicture, onInsights = onOpenInsights,
                ),
            )
            return@Column
        }
        // Play draws its own header, a slimmer one in a game.
        if (open != Drill.Play) Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(Icons.AutoMirrored.Filled.ArrowBack, if (inSet) "Back to the list" else "Back to home", back, size = 44)
            Text(open.title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.headlineSmall, color = c.text, maxLines = 1)
            // A practice that ends shows how far in it is, "3/30", at the right; an endless one shows nothing.
            val count = (if (open == Drill.Mistakes) progress else if (open == Drill.Puzzles) puzzleProgress else null)?.let { (at, of) -> of?.let { "$at/$it" } }
            if (count != null) Text(count, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium, color = c.muted)
            // A practice that ends is left as it is: no order to change, nothing to reload.
            val listing = (open == Drill.Mistakes || open == Drill.Puzzles) && !inSet
            if (listing) IconTap(Icons.Default.Refresh, "Reload", { vm.loadSession(); puzzles.loadSession(); vm.loadLibrary(); puzzles.loadLibrary() })
        }
        if (open == Drill.Puzzles) { if (puzzlePractising == null) PuzzleList(puzzles) else PuzzleSection(puzzles, settings); return@Column }
        if (open == Drill.Play) { PlaySection(settings, onBack = { drill = null }, onReview = onReviewGame); return@Column }
        if (open == Drill.Squares) { SquareSection(settings); return@Column }
        if (open == Drill.Vision) { VisionSection(settings); return@Column }
        if (open == Drill.Notation) { NotationSection(settings); return@Column }
        if (practising == null) { MistakeList(vm, onOpenGames); return@Column }
        when (val q = state) {
            is TrainState.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.brand) }
            is TrainState.AllDone -> Box(Modifier.padding(14.dp)) {
                EmptyState(
                    "All done",
                    "That's every position in \"$practising\". The ones you got wrong come back today; the list shows how each is doing.",
                    action = { RButton("Back to the list", vm::loadSession, style = ButtonStyle.OnCardSoft) },
                )
            }
            is TrainState.Question -> {
                val card = q.card
                val cls = runCatching { MoveClass.valueOf(card.cls) }.getOrNull()
                val solved = q.status == CardAnswerStatus.Correct
                DrillHeader("You played ${card.playedSan}${cls?.let { " (${it.label})" } ?: ""} vs ${card.opponent}", solved)
                // Solved: the board is the analysis board, your move on it and the game's move beside it.
                val me = ChessBoardTurn.of(card.fen)
                val mistakeSeats = remember(card.id) { if (me == wrklabs.chess.engine.PieceColor.WHITE) "You" to card.opponent else card.opponent to "You" }
                BoardPanes(chrome = SEATS_CHROME, footer = {
                // What to do next, pinned at the bottom: Next is always the big one.
                when (q.status) {
                    // Show best plays the best line on the board; Retry starts the card again, not counted.
                    CardAnswerStatus.Better -> DrillBar {
                        RButton("Show best", vm::showBest, Modifier.weight(1f).testTag("show-best"), style = ButtonStyle.Tonal, compact = true)
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), compact = true)
                    }
                    CardAnswerStatus.Correct -> DrillBar {
                        TakeBack(vm::takeBack, q.freeTrail.isNotEmpty())
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowForward, compact = true)
                    }
                    CardAnswerStatus.Wrong -> DrillBar {
                        RButton("Best", vm::showBest, Modifier.weight(1f).testTag("show-best"), style = ButtonStyle.Tonal, compact = true)
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), compact = true)
                    }
                    else -> Unit
                }
                }, board = { boardModifier ->
                val arrows = remember(q.status, q.bestShown, q.lineStarted, card.bestUci) {
                    if (!q.lineStarted && (q.status == CardAnswerStatus.Wrong || (q.status == CardAnswerStatus.Better && q.bestShown)) && card.bestUci.length >= 4) {
                        listOf(EngineArrow(Square.fromName(card.bestUci.substring(0, 2)), Square.fromName(card.bestUci.substring(2, 4)), c.win))
                    } else emptyList()
                }
                BoardWithSeats(drillSeat(mistakeSeats, me.opponent(), q.board, settings), drillSeat(mistakeSeats, me, q.board, settings)) {
                ChessboardView(
                    modifier = boardModifier,
                    board = q.board,
                    colors = settings.boardTheme.colors(),
                    orientation = ChessBoardTurn.of(card.fen),
                    selectedSquare = q.selectedSquare,
                    legalMoves = if (q.selectedSquare != null) q.board.legalMoves().filter { it.from == q.selectedSquare } else emptyList(),
                    arrows = arrows,
                    coordinates = settings.coordinates,
                    showLegalMoves = settings.showLegalMoves,
                    lastMove = q.lastMove,
                    // What the answer was: its class on the square it went to, until the line of "Show line" moves the pieces.
                    badge = if (q.freeMove != null) q.freeGrade?.let { q.freeMove.to to it } else q.grade?.takeIf { q.status in setOf(CardAnswerStatus.Correct, CardAnswerStatus.Better, CardAnswerStatus.Wrong) && !q.lineStarted }?.let { cls -> q.userPlayedMove?.let { it.to to cls } },
                    highlightLastMove = q.lastMove != null,
                    onSquareClick = vm::onSquareClick,
                    onMove = vm::onMove,
                )
                q.promotion?.let { PromotionPicker(q.board.turn, vm::choosePromotion, vm::cancelPromotion) }
                // The bar's place is kept from the start, so the board never changes size when it shows.
                if (q.answered) EvalStrip(q.score, ChessBoardTurn.of(card.fen))
                else EvalSpace()
                }
                }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (q.status) {
                        // A card as tall as the answer's comes before it, so nothing moves when the answer comes.
                        CardAnswerStatus.Unanswered -> PromptCard(
                            if (q.again) "Back again" else "Your move",
                            if (q.again) "You missed this one a few positions ago. Find the move; this go isn't counted."
                            else if (q.retry) "Again, from the start. This go isn't counted." else "Find the move you missed in the game, and play it on the board.",
                        )
                        CardAnswerStatus.Checking -> PromptCard("Checking your move…", "The engine is looking at ${q.userPlayedMove?.san ?: "it"}.", busy = true)
                        CardAnswerStatus.Better -> MoveCardView(
                            atStart = false,
                            san = q.userPlayedMove?.san,
                            cls = q.grade,
                            lostPercent = (q.loss * 100).toInt().takeIf { it >= 1 },
                            note = q.lineNote ?: if (q.bestShown) "Best was ${card.bestSan}. This card isn't counted yet." else "Good, but there's a better one. Retry, or see it. Not counted yet.",
                            // The better line only once asked for, so trying again still means something.
                            best = if (q.bestShown) q.bestLine?.let { LineChoice(bestTitle(q.bestSan ?: card.bestSan), evalLabel(q.bestScore), it, on = q.lineOn == LineOn.Best) } else null,
                            bestPending = q.bestShown && q.bestLine == null,
                            played = LineChoice("Yours", "", q.playedLine, on = q.lineOn == LineOn.Played),
                            onBest = vm::showBestLine,
                            onPlayed = vm::showLine,
                            tone = c.warn,
                        )
                        // Right: no card. The board is yours, each move graded on it.
                        CardAnswerStatus.Correct -> Unit
                        CardAnswerStatus.Wrong -> MoveCardView(
                            atStart = false,
                            san = q.userPlayedMove?.san?.ifEmpty { null } ?: card.playedSan,
                            cls = q.grade,
                            lostPercent = (q.loss * 100).toInt().takeIf { it >= 1 },
                            note = q.lineNote ?: if (q.retry) "Not that one. This go isn't counted." else "Not the move. It comes back today.",
                            best = q.bestLine?.let { LineChoice(bestTitle(q.bestSan), evalLabel(q.bestScore), it, on = q.lineOn == LineOn.Best) },
                            bestPending = q.bestLine == null,
                            played = LineChoice("Played", "", q.playedLine, on = q.lineOn == LineOn.Played),
                            onBest = vm::showBestLine,
                            onPlayed = vm::showLine,
                            tone = c.danger,
                        )
                    }
                    // The note's place is kept from the start, so what is below doesn't jump when it comes.
                    // The line being played out, move by move, the one on the board picked out.
                    Box(Modifier.fillMaxWidth().heightIn(min = NOTE_SPACE)) { if (q.answered) NoteBox(card.id) }
                }
                }
            }
        }
    }
    }
}

/** The side to move in a FEN, as the way to face the board. */
private object ChessBoardTurn {
    fun of(fen: String) = if (fen.split(" ").getOrNull(1) == "b") wrklabs.chess.engine.PieceColor.BLACK else wrklabs.chess.engine.PieceColor.WHITE
}

/** When a card comes back, from the days it waits. */
private fun comesBack(days: Int) = when (days) {
    0 -> "today"
    1 -> "tomorrow"
    else -> "in $days days"
}

/** Puzzles: the lines of the bundled set, one move of yours at a time, the opponent answering in between. */
@Composable
private fun ColumnScope.PuzzleSection(vm: PuzzleViewModel, settings: AppSettings) {
    val state by vm.state.collectAsState()
    val c = Palette.colors
    when (val q = state) {
        is PuzzleState.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.brand) }
        is PuzzleState.AllDone -> Box(Modifier.padding(14.dp)) {
            EmptyState("All done", "That's every puzzle in this practice. The ones you missed come back today.", action = { RButton("Back to the list", vm::loadSession, style = ButtonStyle.OnCardSoft) })
        }
        is PuzzleState.Question -> {
            val puzzle = q.card.puzzle
            val solved = q.status == PuzzleStatus.Solved
            val tags = puzzleTags(puzzle.themes)
            DrillHeader(
                if (solved) "#${puzzle.seq} · ${puzzle.level} · ${puzzle.rating}" + (tags.takeIf { it.isNotEmpty() }?.let { " · " + it.joinToString(" · ") } ?: "")
                else "#${puzzle.seq} · ${puzzle.level} · ${puzzle.rating} · Move ${minOf(q.yourMove, puzzle.yourMoves)} of ${puzzle.yourMoves}",
                solved,
            )
            // Yours is the side the opponent's first move left to move.
            val facing = if (puzzle.fen.split(" ").getOrNull(1) == "b") wrklabs.chess.engine.PieceColor.WHITE else wrklabs.chess.engine.PieceColor.BLACK
            BoardPanes(chrome = SEATS_CHROME, footer = {
            when (q.status) {
                PuzzleStatus.Solved -> DrillBar {
                    TakeBack(vm::takeBack, q.freeTrail.isNotEmpty())
                    RButton("Next", vm::next, Modifier.weight(2f), icon = Icons.AutoMirrored.Filled.ArrowForward, compact = true)
                }
                PuzzleStatus.Wrong -> DrillBar {
                    RButton("Show best", vm::showBestLine, Modifier.weight(1f).testTag("show-best"), style = ButtonStyle.Tonal, compact = true)
                    RButton("Retry", vm::retry, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                    RButton("Next", vm::next, Modifier.weight(1f), compact = true)
                }
                else -> Unit
            }
            }, board = { boardModifier ->
            val arrows = remember(q.status, q.step, q.lineStarted) {
                if (q.status == PuzzleStatus.Wrong && !q.lineStarted && q.expected.length >= 4) {
                    listOf(EngineArrow(Square.fromName(q.expected.substring(0, 2)), Square.fromName(q.expected.substring(2, 4)), c.win))
                } else emptyList()
            }
            BoardWithSeats(drillSeat("White" to "Black", facing.opponent(), q.board, settings), drillSeat("White" to "Black", facing, q.board, settings)) {
            ChessboardView(
                modifier = boardModifier,
                board = q.board,
                colors = settings.boardTheme.colors(),
                // Yours is the side the opponent's first move left to move.
                orientation = if (puzzle.fen.split(" ").getOrNull(1) == "b") wrklabs.chess.engine.PieceColor.WHITE else wrklabs.chess.engine.PieceColor.BLACK,
                selectedSquare = q.selectedSquare,
                legalMoves = if (q.selectedSquare != null) q.board.legalMoves().filter { it.from == q.selectedSquare } else emptyList(),
                arrows = arrows,
                coordinates = settings.coordinates,
                showLegalMoves = settings.showLegalMoves,
                lastMove = q.lastMove,
                badge = q.freeMove?.let { m -> q.freeGrade?.let { m.to to it } },
                highlightLastMove = q.lastMove != null,
                onSquareClick = vm::onSquareClick,
                onMove = vm::onDrag,
            )
            q.promotion?.let { PromotionPicker(q.board.turn, vm::choosePromotion, vm::cancelPromotion) }
            if (q.status != PuzzleStatus.Playing) EvalStrip(q.score, facing) else EvalSpace()
            }
            }) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (q.status) {
                    PuzzleStatus.Playing -> when {
                        q.replying -> PromptCard("Their reply…", "Your move was right. The puzzle answers.", busy = true)
                        q.again && q.step <= 1 -> PromptCard("Back again", "You missed this one a few puzzles ago. Find the move; this go isn't counted.")
                        q.failed && q.step <= 1 -> PromptCard("Your move", "Again, from the start. This go isn't counted.")
                        q.step > 1 -> PromptCard("Right. Your move again", "Move ${minOf(q.yourMove, puzzle.yourMoves)} of ${puzzle.yourMoves}: keep going.")
                        else -> PromptCard("Your move", "Find the best move and play it on the board.")
                    }
                    // Solved: no card. The board is yours, each move graded on it.
                    PuzzleStatus.Solved -> Unit
                    PuzzleStatus.Wrong -> MoveCardView(
                        atStart = false,
                        san = q.wrongMove?.san?.ifEmpty { null },
                        cls = q.grade,
                        lostPercent = (q.loss * 100).toInt().takeIf { it >= 1 },
                        note = q.lineNote ?: if (q.again) "Not that one. This go isn't counted." else "Not the move. It comes back today.",
                        best = LineChoice(bestTitle(q.bestSan), "", q.bestLine, on = q.lineOn == LineOn.Best),
                        bestPending = false,
                        played = LineChoice("Played", "", q.playedLine, on = q.lineOn == LineOn.Played),
                        onBest = vm::showBestLine,
                        onPlayed = vm::showLine,
                        tone = c.danger,
                    )
                }
                Box(Modifier.fillMaxWidth().heightIn(min = NOTE_SPACE)) { if (q.status != PuzzleStatus.Playing) NoteBox(wrklabs.chess.db.PuzzleRepository.cardId(puzzle.id)) }
            }
            }
        }
    }
}

/** The kinds of training on offer; each is a card on the home page and opens its own session. */
enum class Drill(val title: String, val blurb: String) {
    Mistakes("Your mistakes", "Positions from your own games where you went wrong. Find the move you missed."),
    Puzzles("Puzzles", "A bundled set of tactics: new ones and the ones that come back, in sets."),
    Play("Play", "A game against Maia, a bot that plays the way people of a rating play, mistakes included. Review it afterwards."),
    Squares("Squares", "Find, name and colour squares, knight moves and diagonals. No clock; stop when you like."),
    Vision("Vision", "Spot attacked and hanging pieces in real positions, and rebuild a position from memory."),
    Notation("Notation", "Read a line in algebraic notation and play it on the board."),
}

/** The note box's height, kept for it before it shows. */
private val NOTE_SPACE = 64.dp

/** Where the [EvalStrip] goes, kept empty and as tall until it shows, so the board above it never changes size. */
@Composable
private fun EvalSpace() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).height(16.dp))
}

/** A box for your own note on a card: what you learned from it. It is saved as you type and comes back with the card. */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@Composable
internal fun NoteBox(id: String, modifier: Modifier = Modifier) {
    var text by remember(id) { mutableStateOf<String?>(null) }
    var saved by remember(id) { mutableStateOf("") }
    LaunchedEffect(id) { val n = wrklabs.chess.Graph.cards.note(id); saved = n; text = n }
    val shown = text ?: return
    LaunchedEffect(shown) {
        if (shown == saved) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { wrklabs.chess.Graph.cards.setNote(id, shown) }
        saved = shown
    }
    // Leaving the card inside the delay must not lose what was typed.
    val latest by rememberUpdatedState(shown)
    val latestSaved by rememberUpdatedState(saved)
    DisposableEffect(id) { onDispose { if (latest != latestSaved) kotlinx.coroutines.GlobalScope.launch { wrklabs.chess.Graph.cards.setNote(id, latest) } } }
    OutlinedTextField(
        value = shown, onValueChange = { text = it },
        label = { Text("Your note") }, placeholder = { Text("What did you learn from this?") },
        modifier = modifier.fillMaxWidth().testTag("note"),
    )
}

/** A drill's header: what to do, a line or two on where the position is from, and a check once it is solved. */
@Composable
private fun DrillHeader(about: String, solved: Boolean) {
    val c = Palette.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Find the best move", style = MaterialTheme.typography.titleMedium, color = c.text)
            Text(about, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (solved) Icon(Icons.Default.CheckCircle, "Solved", Modifier.padding(start = 10.dp).size(32.dp).testTag("solved"), tint = c.win)
    }
}

/** A player's row over or under a drill's board: White's name first in [names], and the material count when that is on. */
private fun drillSeat(names: Pair<String, String>, color: wrklabs.chess.engine.PieceColor, board: wrklabs.chess.model.ChessBoard, settings: AppSettings) =
    Seat(if (color == wrklabs.chess.engine.PieceColor.WHITE) names.first else names.second, null, color, material = if (settings.showMaterial) materialDiff(board, color) else null)

/** The buttons under a drill's board: as [ActionBar], without the rule above them, all of one height. */
@Composable
private fun DrillBar(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** ←: takes back the last move made on the board since the position was solved. */
@Composable
private fun RowScope.TakeBack(onClick: () -> Unit, enabled: Boolean) {
    RButton(
        "", onClick, Modifier.weight(0.6f).fillMaxHeight().semantics { contentDescription = "Take back" },
        style = ButtonStyle.Tonal, icon = Icons.AutoMirrored.Filled.ArrowBack, enabled = enabled, compact = true,
    )
}
