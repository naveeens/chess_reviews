package wrklabs.chess.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.*
import android.widget.Toast
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import wrklabs.chess.Graph
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.ui.theme.Mono
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import wrklabs.chess.engine.format
import androidx.compose.ui.unit.sp
import wrklabs.chess.engine.EngineLine
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.ROOT_ID
import wrklabs.chess.model.Square
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.theme.Palette

/** The analysis board: move the pieces, see what the engine thinks. Reviewing a game is the review screen. */
@Composable
fun AnalysisScreen(vm: AnalysisViewModel, settings: AppSettings, onBack: () -> Unit = {}, onEdit: (String) -> Unit = {}) {
    val s by vm.state.collectAsState()
    val engineStatus by vm.engineStatus.collectAsState()
    var loadPgn by remember { mutableStateOf(false) }
    var saveLesson by remember { mutableStateOf(false) }
    var commenting by remember { mutableStateOf(false) }
    var loadFen by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var recentOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(settings.analysisEngine, settings.threatArrows, settings.moveFeedback) { vm.restartEngine() }
    LaunchedEffect(settings.showHumanMoves) { vm.loadHuman() }
    val c = Palette.colors
    val info = s.info
    val board = remember(s.currentNode.fen) { s.board }
    val legalMoves = remember(board, s.selectedSquare) { s.legalMoves }
    val grade = if (settings.moveFeedback && settings.analysisEngine) s.grades[s.currentNodeId] else null
    val bottomColor = s.orientation
    val topColor = bottomColor.opponent()
    fun name(color: PieceColor) = info?.let { if (color == PieceColor.WHITE) it.white else it.black } ?: if (color == PieceColor.WHITE) "White" else "Black"
    fun rating(color: PieceColor) = info?.let { if (color == PieceColor.WHITE) it.whiteRating else it.blackRating }
    fun score(color: PieceColor) = scoreOf(color, s.result)
    fun seat(color: PieceColor) = Seat(name(color), rating(color), color, null, score(color), if (settings.showMaterial) materialDiff(board, color) else null)

    // Under the move strip: what people play, or the engine's lines. Either one alone when the other is switched off.
    val canSwitch = settings.analysisEngine && settings.showHumanMoves
    val showPeople = if (!settings.showHumanMoves) false else if (!settings.analysisEngine) true else settings.peopleLines
    Box(Modifier.fillMaxSize()) {
        val showBar = settings.analysisEngine && settings.showEvalBar
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTap(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, size = 44)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("Analysis board", style = MaterialTheme.typography.headlineSmall, color = c.text, maxLines = 1)
                    info?.let { Text("${it.white} vs ${it.black}", style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            val footer = @Composable { AnalysisToolbar(vm, onOptions = { options = true }, onLoadPgn = { loadPgn = true }, onLoadFen = { loadFen = true }, onCopyFen = { copyText(context, "FEN", vm.fen()) }, onCopyPgn = { copyText(context, "PGN", vm.pgn()) }, onSaveLesson = { saveLesson = true }, onComment = { commenting = true }, onEdit = { onEdit(vm.fen()) }, canPlay = board.legalMoves().isNotEmpty(), onPlay = { wrklabs.chess.play.PlayLaunch.request.value = wrklabs.chess.play.PlayRequest(vm.fen(), null, null, "A position from the analysis board") }, onRecent = { vm.loadRecent(); recentOpen = true }) }
            // The board and what goes with it scroll on a phone too short for them; the toolbar stays. On a wide screen they go beside the board.
            BoardPanes(footer = footer, chrome = SEATS_CHROME, board = { boardModifier ->
            BoardWithSeats(seat(topColor), seat(bottomColor), if (showBar) EvalBar(s.score, s.orientation) else null) {
            Box(boardModifier) {
                ChessboardView(
                    modifier = Modifier.fillMaxWidth(),
                    board = board,
                    colors = settings.boardTheme.colors(),
                    orientation = s.orientation,
                    lastMove = s.lastMove,
                    selectedSquare = s.selectedSquare,
                    legalMoves = legalMoves,
                    arrows = (if (settings.showArrows) arrowsFor(s.lines) else emptyList()) + (if (settings.threatArrows && settings.analysisEngine) threatArrow(s.threat) else emptyList()),
                    badge = grade?.let { cls -> s.lastMove?.let { it.second to cls } },
                    mated = remember(board, s.matedColor) { s.matedColor?.let { mc -> (0 until 64).map { Square.fromIndex(it) }.firstOrNull { sq -> board.getPiece(sq)?.let { it.type == PieceType.KING && it.color == mc } == true } } },
                    coordinates = settings.coordinates,
                    highlightLastMove = settings.highlightLastMove,
                    showLegalMoves = settings.showLegalMoves,
                    onSquareClick = vm::onSquareClick,
                    onMove = vm::onDrag,
                )
            }
            }
            s.promotion?.let { PromotionPicker(board.turn, vm::choosePromotion, vm::cancelPromotion) }
            }) {
            MoveStrip(s.line, s.currentNodeId, null, vm::select, extraGrades = if (settings.moveFeedback && settings.analysisEngine) s.grades else emptyMap(), alternatives = { n -> n.parentId?.let { s.tree.nodes[it] }?.children.orEmpty().filter { it != n.id }.mapNotNull { s.tree.nodes[it] } })
            // What you wrote about this move; a tap edits it.
            s.currentNode.comment?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.fillMaxWidth().clickable { commenting = true }.padding(horizontal = 16.dp, vertical = 6.dp).testTag("moveComment")) }
            // A card under it with a tab for each: the engine's lines, or what people of a rating do. Either one alone when the other is off.
            if (canSwitch) Segmented(
                listOf(false to "Engine", true to "People"), showPeople,
                { people -> Graph.settings.update { copy(peopleLines = people) } },
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("analysisTabs"),
            )
            // The block keeps one height either way.
            if (showPeople) {
                HumanRows(s.human?.takeIf { it.fen == s.currentNode.fen }, onNext = { uci -> vm.playLine(listOf(uci)) }, onInstead = vm::playInstead)
            } else if (settings.analysisEngine) {
                // The engine's two best lines: a tap anywhere on a row plays its first move.
                EngineRows(s.lines, s.currentNode.fen, engineStatus, note = if (s.lineFrom != null) s.lineNote else if (s.thinking) "The engine is replying…" else null) { uci -> vm.playLine(listOf(uci)) }
            } else Text("The engine is off. Turn it on in Analysis options.", style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }

    if (options) BoardOptions(settings, s.ratingPick, s.human?.elo, vm::pickRating, onDismiss = { options = false })
    if (loadFen) LoadFenDialog(onDismiss = { loadFen = false }, onLoad = { text -> vm.openFen(text).also { if (it) loadFen = false } })
    if (commenting) CommentDialog(s.currentNode.comment.orEmpty(), s.currentNodeId == ROOT_ID, { commenting = false }, vm::setComment)
    if (saveLesson) LineDialog(vm.pgn(), s.orientation, { saveLesson = false }, { Toast.makeText(context, "Saved. Pick it in Play, under Opening.", Toast.LENGTH_LONG).show() })
    if (recentOpen) RecentSheet(vm, settings, onDismiss = { recentOpen = false })
    if (loadPgn) LoadPgnDialog(onDismiss = { loadPgn = false }, onLoad = { text -> vm.openPgn(text).also { if (it) loadPgn = false } })
}

private fun threatArrow(uci: String?): List<EngineArrow> =
    if (uci == null || uci.length < 4) emptyList() else listOf(EngineArrow(Square.fromName(uci.substring(0, 2)), Square.fromName(uci.substring(2, 4)), color = Color(0xFFE5484D)))

private fun arrowsFor(lines: List<EngineLine>): List<EngineArrow> {
    val first = lines.firstOrNull()?.pv?.firstOrNull()?.takeIf { it.length >= 4 } ?: return emptyList()
    return listOf(EngineArrow(Square.fromName(first.substring(0, 2)), Square.fromName(first.substring(2, 4))))
}

@Composable
private fun CommentDialog(initial: String, atStart: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val c = Palette.colors
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.cardHigh,
        title = { Text(if (atStart) "Comment on this position" else "Comment on this move", style = MaterialTheme.typography.titleLarge) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(140.dp), placeholder = { Text(if (atStart) "What the position is about, who is to play…" else "Why this move, what to watch for…") }) },
        confirmButton = { TextButton({ onSave(text); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LoadPgnDialog(onDismiss: () -> Unit, onLoad: (String) -> Boolean) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val c = Palette.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.cardHigh,
        title = { Text("Load a game", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text("Paste the game's PGN.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it; failed = false }, Modifier.fillMaxWidth().height(180.dp), isError = failed, placeholder = { Text("1. e4 e5 2. Nf3 …") })
                if (failed) Text("No moves found in that.", color = c.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = { TextButton({ failed = !onLoad(text) }, enabled = text.isNotBlank()) { Text("Load") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

internal fun copyText(context: Context, label: String, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoardOptions(settings: AppSettings, ratingPick: Int?, shownElo: Int?, onPickRating: (Int?) -> Unit, onDismiss: () -> Unit) {
    val c = Palette.colors
    val store = Graph.settings
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.cardHigh, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Analysis options", style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.padding(bottom = 6.dp))
            Toggle("Engine", settings.analysisEngine) { v -> store.update { copy(analysisEngine = v) } }
            Toggle("Best-move arrow", settings.showArrows) { v -> store.update { copy(showArrows = v) } }
            Toggle("Threat arrows", settings.threatArrows) { v -> store.update { copy(threatArrows = v) } }
            Toggle("Move feedback", settings.moveFeedback) { v -> store.update { copy(moveFeedback = v) } }
            Toggle("Evaluation bar", settings.showEvalBar) { v -> store.update { copy(showEvalBar = v) } }
            Toggle("Opponent replies", settings.opponentReply) { v -> store.update { copy(opponentReply = v) } }
            Toggle("What people play (Maia)", settings.showHumanMoves) { v -> store.update { copy(showHumanMoves = v) } }
            // The strength Maia plays at: the players' own ratings, or a level picked here.
            if (settings.showHumanMoves) Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Rating for what people play", style = MaterialTheme.typography.bodyLarge, color = c.text)
                    Text(if (ratingPick == null) "The players' own ratings" else "Every move, at $ratingPick", style = MaterialTheme.typography.bodySmall, color = c.muted)
                }
                RatingChip(ratingPick, shownElo, onPickRating)
            }
        }
    }
}

@Composable
private fun LoadFenDialog(onDismiss: () -> Unit, onLoad: (String) -> Boolean) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val c = Palette.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.cardHigh,
        title = { Text("Set up a position", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text("Paste the position's FEN.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it; failed = false }, Modifier.fillMaxWidth(), isError = failed, placeholder = { Text("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1") })
                if (failed) Text("That isn't a position the board can hold.", color = c.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = { TextButton({ failed = !onLoad(text) }, enabled = text.isNotBlank()) { Text("Set up") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** The rating Maia's numbers are for. A tap opens the levels; "From the game" goes back to the players' own ratings. */
@Composable
internal fun RatingChip(pick: Int?, shownElo: Int?, onPick: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val c = Palette.colors
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(if (pick != null) c.brandCard else c.card).clickable { open = true }.padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                (pick ?: shownElo)?.toString() ?: "Rating", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                color = if (pick != null) c.brandCardText else c.text, maxLines = 1,
            )
            Icon(Icons.Default.ArrowDropDown, "Choose the rating", Modifier.size(18.dp), tint = if (pick != null) c.brandCardText else c.muted)
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("From the game", fontWeight = if (pick == null) FontWeight.Bold else FontWeight.Normal) }, onClick = { open = false; onPick(null) })
            for (elo in listOf(800, 1000, 1200, 1400, 1600, 1800, 2000, 2200, 2400)) {
                DropdownMenuItem(text = { Text("$elo", fontWeight = if (pick == elo) FontWeight.Bold else FontWeight.Normal) }, onClick = { open = false; onPick(elo) })
            }
        }
    }
}

/** What players of a rating choose instead of the move just played, and what they choose from here. A tap on one plays it. */
@Composable
private fun HumanRows(h: HumanInfo?, onNext: (String) -> Unit, onInstead: (String) -> Unit) {
    val c = Palette.colors
    // Always as tall as when it is full, so the screen does not jump as the answer arrives.
    Column(Modifier.fillMaxWidth().heightIn(min = BLOCK_HEIGHT).padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (h?.playedSan != null) HumanRow("Prev", h.instead, h.playedUci, onInstead)
        else if (h == null) Text("What people play", style = MaterialTheme.typography.labelMedium, color = c.muted)
        if (h != null && h.next.isNotEmpty()) HumanRow("Next", h.next, null, onNext)
    }
}

/** The block under the move strip is this tall whether it shows the engine's lines or what people play. */
private val BLOCK_HEIGHT = 108.dp

@Composable
private fun HumanRow(label: String, moves: List<HumanChoice>, highlight: String?, onTap: (String) -> Unit) {
    val c = Palette.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.muted, modifier = Modifier.width(52.dp), maxLines = 1)
        for (m in moves) {
            val played = m.uci == highlight
            Row(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(if (played) c.brandCard else c.card).clickable { onTap(m.uci) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(m.san, style = MaterialTheme.typography.labelLarge, color = if (played) c.brandCardText else c.text, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(wrklabs.chess.maia.Human.share(m.share), fontFamily = Mono, fontSize = 12.sp, color = if (played) c.brandCardText else c.muted, maxLines = 1)
            }
        }
        // Keeps the chips the same width when there are fewer than three.
        repeat(3 - moves.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** The engine's best two lines, each a row that plays its first move when tapped. */
@Composable
private fun EngineRows(lines: List<EngineLine>, fen: String, status: wrklabs.chess.engine.EngineStatus, note: String?, onPlay: (String) -> Unit) {
    val c = Palette.colors
    Column(Modifier.fillMaxWidth().heightIn(min = BLOCK_HEIGHT).padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (status is wrklabs.chess.engine.EngineStatus.Error) {
            Box(Modifier.fillMaxWidth().height(94.dp).clip(RoundedCornerShape(12.dp)).background(c.danger.copy(alpha = 0.16f)).padding(12.dp)) {
                Text(status.message, color = c.danger, style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }
        for (i in 0 until AnalysisViewModel.LINES) {
            val line = lines.getOrNull(i)
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(c.card)
                    .then(if (note == null && line?.pv?.firstOrNull() != null) Modifier.clickable { onPlay(line.pv.first()) } else Modifier)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (note != null) {
                    // While "Show line" plays its line the engine is paused: its words take the first row.
                    if (i == 0) Text(note, style = MaterialTheme.typography.bodyMedium, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else if (line == null) {
                    Text(if (i == 0) (if (status is wrklabs.chess.engine.EngineStatus.Ready) "Thinking…" else "Starting the engine…") else "", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                } else {
                    Text(
                        line.score.format(), fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 13.sp,
                        modifier = Modifier.width(58.dp).clip(RoundedCornerShape(7.dp)).background(c.field).padding(vertical = 4.dp),
                        color = c.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    val moves = remember(fen, line.pv) { pvToMoves(fen, line.pv, 6) }
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            moves.forEachIndexed { j, m ->
                                if (j > 0) append("  ")
                                if (m.number != null) withStyle(androidx.compose.ui.text.SpanStyle(color = c.muted)) { append(m.number + " ") }
                                withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = if (j == 0) FontWeight.Bold else FontWeight.Normal)) { append(m.san) }
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The bar under the board: the menu, flip, back and forward (a long press on either goes to the start or the end). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AnalysisToolbar(vm: AnalysisViewModel, onOptions: () -> Unit, onLoadPgn: () -> Unit, onLoadFen: () -> Unit, onCopyFen: () -> Unit, onCopyPgn: () -> Unit, onSaveLesson: () -> Unit, onComment: () -> Unit, onEdit: () -> Unit, canPlay: Boolean, onPlay: () -> Unit, onRecent: () -> Unit) {
    val c = Palette.colors
    var menu by remember { mutableStateOf(false) }
    BoardToolbar {
        Box {
            IconTap(Icons.Default.Menu, "Menu", { menu = true }, size = 48)
            DropdownMenu(menu, { menu = false }, containerColor = c.cardHigh) {
                DropdownMenuItem(text = { Text("Analysis options…") }, leadingIcon = { Icon(Icons.Default.Tune, null) }, onClick = { menu = false; onOptions() })
                DropdownMenuItem(text = { Text("Recent boards…") }, leadingIcon = { Icon(Icons.Default.History, null) }, onClick = { menu = false; onRecent() })
                DropdownMenuItem(text = { Text("Load PGN…") }, leadingIcon = { Icon(Icons.Default.UploadFile, null) }, onClick = { menu = false; onLoadPgn() })
                DropdownMenuItem(text = { Text("Play from here") }, leadingIcon = { Icon(Icons.Default.PlayArrow, null) }, enabled = canPlay, onClick = { menu = false; onPlay() })
                DropdownMenuItem(text = { Text("Edit this position…") }, leadingIcon = { Icon(Icons.Default.GridOn, null) }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text("Set up from FEN…") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; onLoadFen() })
                DropdownMenuItem(text = { Text("Copy FEN") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; onCopyFen() })
                DropdownMenuItem(text = { Text("Copy PGN") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; onCopyPgn() })
                DropdownMenuItem(text = { Text("Save as an opening line…") }, leadingIcon = { Icon(Icons.Default.School, null) }, onClick = { menu = false; onSaveLesson() })
                DropdownMenuItem(text = { Text("New board") }, leadingIcon = { Icon(Icons.Default.Refresh, null) }, onClick = { menu = false; vm.reset() })
            }
        }
        IconTap(Icons.Default.SwapVert, "Flip board", vm::flip, size = 48)
        IconTap(Icons.Default.ChatBubbleOutline, "Comment", onComment, size = 48)
        StepButtons(vm::previous, vm::next, vm::first, vm::last)
    }
}

/** The boards analysed lately: tap one to go back to it as it was left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecentSheet(vm: AnalysisViewModel, settings: AppSettings, onDismiss: () -> Unit) {
    val c = Palette.colors
    val saved by vm.saved.collectAsState()
    val now = remember { System.currentTimeMillis() }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.cardHigh, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
            Text("Recent boards", style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            Text("The last ${wrklabs.chess.db.RecentAnalyses.MAX} boards you analysed, kept as you left them.", style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
            if (saved.isEmpty()) Text("Nothing else yet.", style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.padding(4.dp))
            saved.forEach { a ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.openSaved(a); onDismiss() }.padding(horizontal = 4.dp, vertical = 8.dp).testTag("recent-board"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val board = remember(a.fen) { wrklabs.chess.model.ChessBoard.fromFen(a.fen) }
                    ChessboardView(
                        board = board, colors = settings.boardTheme.colors(), modifier = Modifier.size(64.dp),
                        orientation = if (a.whiteBelow) PieceColor.WHITE else PieceColor.BLACK,
                        coordinates = false, highlightLastMove = false, showLegalMoves = false, interactive = false,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(recentTitle(a), style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(recentMove(a), agoText(now - a.savedAt)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1)
                    }
                    IconTap(Icons.Default.Close, "Forget this board", { vm.forget(a.id) }, size = 40)
                }
            }
        }
    }
}

/** "Hikaru – Magnus", or what kind of board it was. */
private fun recentTitle(a: wrklabs.chess.db.SavedAnalysis): String = when {
    !a.white.isNullOrBlank() || !a.black.isNullOrBlank() -> "${a.white.orEmpty().ifBlank { "White" }} – ${a.black.orEmpty().ifBlank { "Black" }}"
    a.tree.nodes[ROOT_ID]?.fen != wrklabs.chess.model.ChessBoard.DEFAULT_FEN -> "A set-up position"
    else -> openingMoves(a).ifEmpty { "From the start" }
}

/** The first moves on the way to the move on show: "1. e4 c5 2. Nf3…". */
private fun openingMoves(a: wrklabs.chess.db.SavedAnalysis): String {
    val path = pathTo(a.tree, a.at).asReversed().mapNotNull { a.tree.nodes[it] }.filter { it.san != null }
    val shown = path.take(6).joinToString(" ") { n -> if (n.ply % 2 == 1) "${(n.ply + 1) / 2}. ${n.san}" else n.san!! }
    return if (path.size > 6) "$shown…" else shown
}

/** The move on show, "12. Nf3" or "12… Nf6", or "Start". */
private fun recentMove(a: wrklabs.chess.db.SavedAnalysis): String {
    val n = a.tree.nodes[a.at] ?: return "Start"
    val san = n.san ?: return "Start"
    val number = (n.ply + 1) / 2
    return if (n.ply % 2 == 1) "$number. $san" else "$number… $san"
}

/** "just now", "5 min ago", "3 h ago", "2 days ago". */
internal fun agoText(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 60 * 24 -> "${min / 60} h ago"
        else -> "${min / (60 * 24)} day${if (min / (60 * 24) == 1L) "" else "s"} ago"
    }
}
