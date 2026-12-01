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
fun TrainScreen(vm: TrainViewModel, puzzles: PuzzleViewModel, settings: AppSettings, onOpenGames: () -> Unit, onDrillOpen: (Boolean) -> Unit = {}, onOpenAnalysis: () -> Unit = {}, onOpenEditor: () -> Unit = {}, onOpenPicture: () -> Unit = {}, onReviewGame: (wrklabs.chess.importer.ImportedGame, String) -> Unit = { _, _ -> }) {
    val state by vm.trainState.collectAsState()
    val summary by vm.summary.collectAsState()
    val c = Palette.colors
    val puzzleSummary by puzzles.summary.collectAsState()
    var drill by rememberSaveable { mutableStateOf<Drill?>(null) }
    // Opening positions that are due again, read each time the hub is shown.
    val lineDue by produceState(0, drill) { value = wrklabs.chess.Graph.cards.getLineSummary().due }
    val practising by vm.practising.collectAsState()
    val progress by vm.progress.collectAsState()
    val puzzleProgress by puzzles.progress.collectAsState()
    // In a set of your mistakes, back goes to the list; from the list, to Train.
    val inSet = drill == Drill.Mistakes && practising != null
    val back: () -> Unit = { if (inSet) { vm.loadSession() } else { drill = null } }
    BackHandler(enabled = drill != null) { back() }
    // Leaving the mistakes drill in the middle of a set: the set is over, and the list is read again.
    var hadDrill by remember { mutableStateOf(false) }
    LaunchedEffect(drill) {
        if (drill != null) hadDrill = true
        else if (hadDrill) { hadDrill = false; if (vm.practising.value != null) vm.loadSession() }
    }
    // A position sent from a review or a lesson opens Play.
    val playRequest by wrklabs.chess.play.PlayLaunch.request.collectAsState()
    LaunchedEffect(playRequest) { if (playRequest != null) drill = Drill.Play }
    // A drill or lesson takes the whole screen; the tab bar comes back with the hub.
    LaunchedEffect(drill != null) { onDrillOpen(drill != null) }
    DisposableEffect(Unit) { onDispose { onDrillOpen(false) } }

    val lessons = remember { LessonChrome() }
    Column(Modifier.fillMaxSize()) {
        val open = drill
        if (open == null) {
            ReadableWidth { TrainHub(summary.due + puzzleSummary.due + lineDue, summary, puzzleSummary, lineDue, onOpen = { drill = it }, onAnalysis = onOpenAnalysis, onEditor = onOpenEditor, onPicture = onOpenPicture, onReload = { vm.loadSession(); puzzles.loadSession() }) }
            return@Column
        }
        // Play draws its own header: none in a game, where the board needs the room.
        if (open != Drill.Play) Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(Icons.AutoMirrored.Filled.ArrowBack, if (inSet) "Back to the list" else "Back to Train", back, size = 44)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(open.title, style = MaterialTheme.typography.headlineSmall, color = c.text, maxLines = 1)
                Text(
                    if (open == Drill.Puzzles) "${puzzleSummary.due} due again · ${"%,d".format(puzzleSummary.total)} puzzles" + (puzzleProgress?.let { (at, of) -> " · " + if (of != null) "$at of $of" else "$at, endless" } ?: " · ${puzzleSummary.learned} learned")
                    else if (open == Drill.Openings) "Lessons with variations"
                    else if (open == Drill.Squares) "Timed sets of ten"
                    else if (open == Drill.Vision) "Attacked, hanging, recall"
                    else if (open == Drill.Notation) "Lines from real puzzles"
                    else practising?.let { it + (progress?.let { (at, of) -> " · " + if (of != null) "$at of $of" else "$at, endless" } ?: "") }
                        ?: "${"%,d".format(summary.due)} due again · ${"%,d".format(summary.total)} positions · ${summary.mastered} learned",
                    style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if ((open == Drill.Mistakes && !inSet) || open == Drill.Puzzles) PractiseMenu()
            if ((open == Drill.Mistakes && !inSet) || open == Drill.Puzzles) IconTap(Icons.Default.Refresh, "Reload", { vm.loadSession(); puzzles.loadSession() })
            if (open == Drill.Openings && lessons.lessonOpen) {
                Segmented(listOf(false to "Learn", true to "Practise"), lessons.practise, { lessons.practise = it }, Modifier.width(176.dp))
            }
        }
        if (open == Drill.Puzzles) { PuzzleSection(puzzles, settings); return@Column }
        if (open == Drill.Openings) { OpeningsSection(settings, lessons); return@Column }
        if (open == Drill.Play) { PlaySection(settings, onBack = { drill = null }, onReview = onReviewGame); return@Column }
        if (open == Drill.Squares) { SquareSection(settings); return@Column }
        if (open == Drill.Vision) { VisionSection(settings); return@Column }
        if (open == Drill.Notation) { NotationSection(settings); return@Column }
        if (practising == null) { MistakeList(vm, onOpenGames); return@Column }
        when (val q = state) {
            is TrainState.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.brand) }
            is TrainState.AllDone -> Box(Modifier.padding(14.dp)) {
                EmptyState(
                    "Set done",
                    "That's every position in \"$practising\". The ones you got wrong come back today; the list shows how each is doing.",
                    action = { RButton("Back to the list", vm::loadSession, style = ButtonStyle.OnCardSoft) },
                )
            }
            is TrainState.Question -> {
                val card = q.card
                val cls = runCatching { MoveClass.valueOf(card.cls) }.getOrNull()
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Find the best move", style = MaterialTheme.typography.titleMedium, color = c.text)
                        Text("You played ${card.playedSan}${cls?.let { " (${it.label})" } ?: ""} vs ${card.opponent}", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
                BoardPanes(footer = {
                // What to do next, pinned at the bottom: Next is always the big one.
                if (q.playOn) ActionBar {
                    RButton("Undo", vm::undoPlayOn, Modifier.weight(1f), style = ButtonStyle.Tonal, enabled = !q.replying && q.trail.size >= 2)
                    RButton("Back to the card", vm::endPlayOn, Modifier.weight(1.4f))
                } else when (q.status) {
                    // Show best plays the best line on the board; Retry starts the card again, not counted.
                    CardAnswerStatus.Better -> ActionBar {
                        RButton("Show best", vm::showBest, Modifier.weight(1f).testTag("show-best"), style = ButtonStyle.Tonal, compact = true)
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), compact = true)
                    }
                    CardAnswerStatus.Correct -> ActionBar {
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Play on", vm::playOn, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowForward, compact = true)
                    }
                    CardAnswerStatus.Wrong -> ActionBar {
                        RButton("Best", vm::showBest, Modifier.weight(1f).testTag("show-best"), style = ButtonStyle.Tonal, compact = true)
                        RButton("Retry", vm::retryCurrentCard, Modifier.weight(1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Play on", vm::playOn, Modifier.weight(1.1f), style = ButtonStyle.Tonal, compact = true)
                        RButton("Next", vm::nextCard, Modifier.weight(1f), compact = true)
                    }
                    else -> Unit
                }
                }, board = { boardModifier ->
                val arrows = remember(q.status, q.bestShown, q.lineStarted, card.bestUci) {
                    if (!q.playOn && !q.lineStarted && (q.status == CardAnswerStatus.Wrong || (q.status == CardAnswerStatus.Better && q.bestShown)) && card.bestUci.length >= 4) {
                        listOf(EngineArrow(Square.fromName(card.bestUci.substring(0, 2)), Square.fromName(card.bestUci.substring(2, 4)), c.win))
                    } else emptyList()
                }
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
                    badge = q.grade?.takeIf { !q.playOn && q.status in setOf(CardAnswerStatus.Correct, CardAnswerStatus.Better, CardAnswerStatus.Wrong) && !q.lineStarted }?.let { cls -> q.userPlayedMove?.let { it.to to cls } },
                    highlightLastMove = q.lastMove != null,
                    onSquareClick = vm::onSquareClick,
                    onMove = vm::onMove,
                )
                q.promotion?.let { PromotionPicker(q.board.turn, vm::choosePromotion, vm::cancelPromotion) }
                // The bar's place is kept from the start, so the board never changes size when it shows.
                if (q.playOn) EvalStrip(q.playScore, ChessBoardTurn.of(card.fen))
                else if (q.answered) EvalStrip(q.score, ChessBoardTurn.of(card.fen))
                else EvalSpace()
                }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (q.playOn) {
                        Text(
                            if (q.replying) "…" else "Playing on. The engine answers with its best move, and none of this is scored.",
                            style = MaterialTheme.typography.titleMedium, color = c.text,
                        )
                        q.verdict?.let { VerdictLine(it, vm::toggleVerdict) }
                    } else when (q.status) {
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
                        CardAnswerStatus.Correct -> MoveCardView(
                            atStart = false,
                            san = q.userPlayedMove?.san,
                            cls = q.grade,
                            lostPercent = null,
                            note = q.lineNote ?: if (q.retry) "That's the move. A retry isn't counted." else "That's the move. You'll see it again ${comesBack(CardRepository.INTERVAL_DAYS[minOf(CardRepository.MAX_BOX, card.box + 1)])}.",
                            // What your mistake in the game led to, beside what follows the right move.
                            best = q.gameLine?.let { LineChoice("In the game · ${card.playedSan}", runCatching { MoveClass.valueOf(card.cls).label }.getOrDefault(""), it, on = q.lineOn == LineOn.Game) },
                            bestPending = q.gameLine == null,
                            played = LineChoice("Yours", "", q.playedLine, on = q.lineOn == LineOn.Played),
                            onBest = vm::showGameLine,
                            onPlayed = vm::showLine,
                            tone = c.win,
                        )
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
                    if (!q.playOn) Box(Modifier.fillMaxWidth().heightIn(min = NOTE_SPACE)) { if (q.answered) NoteBox(card.id) }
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
            EmptyState("Set done", "That's the set. The ones you missed come back today; another set takes the next ones.", action = { RButton("Another set", vm::loadSession, style = ButtonStyle.OnCardSoft) })
        }
        is PuzzleState.Question -> {
            val puzzle = q.card.puzzle
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Find the best move", style = MaterialTheme.typography.titleMedium, color = c.text)
                    val place = if (q.status == PuzzleStatus.Solved) "Solved" else "Move ${minOf(q.yourMove, puzzle.yourMoves)} of ${puzzle.yourMoves}"
                    Text("#${puzzle.seq} · ${puzzle.level} · ${puzzle.rating} · $place", style = MaterialTheme.typography.bodySmall, color = c.muted)
                }
            }
            BoardPanes(footer = {
            when (q.status) {
                PuzzleStatus.Solved -> ActionBar { RButton("Next", vm::next, Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Filled.ArrowForward) }
                PuzzleStatus.Wrong -> ActionBar {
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
                highlightLastMove = q.lastMove != null,
                onSquareClick = vm::onSquareClick,
                onMove = vm::onDrag,
            )
            q.promotion?.let { PromotionPicker(q.board.turn, vm::choosePromotion, vm::cancelPromotion) }
            val facing = if (puzzle.fen.split(" ").getOrNull(1) == "b") wrklabs.chess.engine.PieceColor.WHITE else wrklabs.chess.engine.PieceColor.BLACK
            if (q.status != PuzzleStatus.Playing) EvalStrip(q.score, facing) else EvalSpace()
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
                    PuzzleStatus.Solved -> MoveCardView(
                        atStart = false,
                        san = "Solved" + (puzzleTags(puzzle.themes).takeIf { it.isNotEmpty() }?.let { " · " + it.joinToString(" · ") } ?: ""),
                        cls = null,
                        lostPercent = null,
                        note = q.lineNote ?: if (q.failed) "You missed it on the way, so it comes back today."
                            else "You'll see it again ${comesBack(CardRepository.INTERVAL_DAYS[minOf(CardRepository.MAX_BOX, q.card.box + 1)])}.",
                        // Nothing follows a checkmate.
                        best = if (q.finished) null else q.followLine?.let { LineChoice("What follows", evalLabel(q.followScore), it, on = q.lineOn == LineOn.Follows) },
                        bestPending = !q.finished && q.followLine == null,
                        played = LineChoice("Solution", "", q.solutionLine, on = q.lineOn == LineOn.Solution),
                        onBest = vm::showFollow,
                        onPlayed = vm::showSolution,
                        solved = true,
                        tone = if (q.failed) c.warn else c.win,
                    )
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

/** The kinds of training on offer; each is a card on the Train page and opens its own session. */
enum class Drill(val title: String, val blurb: String) {
    Mistakes("Your mistakes", "Positions from your own games where you went wrong. Find the move you missed."),
    Puzzles("Puzzles", "A bundled set of tactics: new ones and the ones that come back, in sets."),
    Openings("Openings", "Step through opening lessons, with the ideas behind the moves and the lines you will meet."),
    Play("Play", "A game against Maia, a bot that plays the way people of a rating play, mistakes included. Review it afterwards."),
    Squares("Squares", "Find, name and colour squares, knight moves and diagonals, in timed sets of ten. The clock gets shorter as you get them right."),
    Vision("Vision", "Spot attacked and hanging pieces in real positions, and rebuild a position from memory."),
    Notation("Notation", "Read a line in algebraic notation and play it on the board."),
}

/** Train's front page: one card per kind of training, with what is due in each. */
@Composable
private fun TrainHub(due: Int, mistakes: wrklabs.chess.db.CardSummary, puzzles: wrklabs.chess.db.PuzzleSummary, openingsDue: Int, onOpen: (Drill) -> Unit, onAnalysis: () -> Unit, onEditor: () -> Unit, onPicture: () -> Unit, onReload: () -> Unit) {
    val c = Palette.colors
    PageHeader(
        "Train",
        subtitle = if (due > 0) "$due due today" else "Nothing due today",
        actions = { IconTap(Icons.Default.Refresh, "Reload", onReload) },
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Drill.entries.forEach { d ->
            val (n, status) = when (d) {
                Drill.Mistakes -> mistakes.due to "${"%,d".format(mistakes.total)} positions · ${mistakes.mastered} learned"
                Drill.Puzzles -> puzzles.due to "${"%,d".format(puzzles.total)} puzzles · ${puzzles.learned} learned"
                Drill.Openings -> openingsDue to "Lessons with variations"
                Drill.Play -> 0 to "600 to 2600, no clock"
                Drill.Squares -> 0 to "Timed sets of ten"
                Drill.Vision -> 0 to "Attacked, hanging, recall"
                Drill.Notation -> 0 to "Lines from real puzzles"
            }
            RCard(Modifier.fillMaxWidth(), onClick = { onOpen(d) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.title, style = MaterialTheme.typography.titleMedium, color = c.text)
                        Spacer(Modifier.height(2.dp))
                        Text(d.blurb, style = MaterialTheme.typography.bodySmall, color = c.muted)
                        Spacer(Modifier.height(6.dp))
                        Text(status, style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                    if (n > 0) {
                        Text("$n due", style = MaterialTheme.typography.titleSmall, color = c.brand, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        SectionLabel("Tools", Modifier.padding(top = 6.dp))
        for ((title, blurb, open) in listOf(
            Triple("Analysis board", "Move the pieces freely and see what the engine thinks, or load a game or a position.", onAnalysis),
            Triple("Board editor", "Set up any position piece by piece, then analyse it or play it against Maia.", onEditor),
            Triple("Load board from image", "Read a position from a screenshot, a photo or a book diagram, then check it in the editor.", onPicture),
        )) {
            RCard(Modifier.fillMaxWidth(), onClick = open) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = c.text)
                Spacer(Modifier.height(2.dp))
                Text(blurb, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
    }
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

/** What the engine made of your last move while playing on: one line, and the full move card when tapped. */
@Composable
private fun VerdictLine(v: PlayVerdict, onToggle: () -> Unit) {
    val c = Palette.colors
    val grade = v.grade
    if (grade == null) {
        Text("Checking your move…", style = MaterialTheme.typography.bodySmall, color = c.muted)
        return
    }
    val lost = (v.loss * 100).toInt()
    val best = v.bestSan?.takeIf { v.bestUci != v.move.uci && lost >= 1 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle).padding(vertical = 4.dp).testTag("verdict"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClassBadge(grade, 24.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                buildString {
                    append(v.move.san).append(" · ").append(grade.label)
                    if (lost >= 1) append(" · −").append(lost).append("%")
                    if (best != null) append(". Best was ").append(best)
                },
                style = MaterialTheme.typography.bodyMedium, color = c.text, maxLines = 2, modifier = Modifier.weight(1f),
            )
            Icon(if (v.open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (v.open) "Hide details" else "Show details", tint = c.muted)
        }
        if (v.open) MoveCardView(
            atStart = false, san = v.move.san, cls = grade, lostPercent = lost.takeIf { it >= 1 }, note = null,
            best = LineChoice(bestTitle(v.bestSan), evalLabel(v.bestScore), v.bestLine),
            bestPending = v.bestLine == null,
            played = if (lost >= 1) LineChoice("Played", "", v.playedLine) else null,
            onBest = null, onPlayed = {},
        )
    }
}
