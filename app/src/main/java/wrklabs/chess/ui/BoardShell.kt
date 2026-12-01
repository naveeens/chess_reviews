package wrklabs.chess.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.engine.Score
import wrklabs.chess.ui.theme.Palette

/*
 * The parts the screens that show a board have in common: review, analysis, a game against the bot and a lesson.
 * Each screen fills in its own middle (a card, a hint, a lesson's notes); the frame around it is the same.
 */

/**
 * The part of a board screen that scrolls, with the footer pinned beneath it: a toolbar ([BoardToolbar]) or a bar of buttons
 * ([ActionBar]). On a phone too short for the board and what goes with it, the body scrolls and the footer stays.
 */
@Composable
fun ColumnScope.BoardBody(spacing: Dp = 0.dp, footer: @Composable () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(spacing), content = body)
    footer()
}

/** Wide enough, and wider than tall, to put a board screen's panel beside the board instead of under it: a tablet or an open foldable on its side, or a desktop window. */
fun isWide(width: Dp, height: Dp) = width >= 600.dp && width > height

/** A board in a pane of its own may take all the height it is given; elsewhere [ChessboardView] keeps to [boardCap]. */
val LocalBoardFits = staticCompositionLocalOf { false }

/** The most of the screen's height a board takes when it shares a column with what goes under it, so the card and buttons still show. */
@Composable
fun boardCap(): Dp = LocalConfiguration.current.screenHeightDp.dp * 0.6f

/**
 * A board screen: the board, the panel that goes with it (a card, the moves, a lesson's notes) and the footer, a toolbar or a bar of buttons.
 * Narrow, they stack as [BoardBody] does, the board and the panel scrolling together above the footer. Wide ([isWide]),
 * the board takes the height of the screen on the left, and the panel scrolls on the right above the footer.
 *
 * [board] puts the board's own modifier on the board, which must be a direct child of the column it is given (the seats and the
 * evaluation bar of [BoardWithSeats] go round it there). [chrome] is roughly how tall those are together, so the board leaves room for them.
 */
@Composable
fun ColumnScope.BoardPanes(
    footer: @Composable () -> Unit,
    spacing: Dp = 0.dp,
    chrome: Dp = 0.dp,
    board: @Composable ColumnScope.(Modifier) -> Unit,
    panel: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        if (!isWide(maxWidth, maxHeight)) {
            Column(Modifier.fillMaxSize()) {
                BoardBody(spacing = spacing, footer = footer) {
                    board(Modifier.fillMaxWidth())
                    panel()
                }
            }
        } else {
            val pane = minOf(maxWidth * 0.6f, maxHeight - chrome).coerceAtLeast(240.dp)
            Row(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBoardFits provides true) {
                    Column(Modifier.width(pane).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        board(Modifier.weight(1f, fill = false).aspectRatio(1f, matchHeightConstraintsFirst = true))
                    }
                }
                Box(Modifier.fillMaxHeight().width(1.dp).background(Palette.colors.border))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(spacing), content = panel)
                    footer()
                }
            }
        }
    }
}

/** How tall the two players' bars and the evaluation bar of [BoardWithSeats] are, about. */
val SEATS_CHROME = 100.dp

/** A list or a form at a width that reads well, in the middle of a wide screen; on a phone it is the whole width. */
@Composable
fun ReadableWidth(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize(), content = content)
    }
}

/** The row of icon buttons at the foot of a board screen, under a hairline. */
@Composable
fun BoardToolbar(content: @Composable RowScope.() -> Unit) {
    Hairline()
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Previous and next move; a long press goes to the start or the end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StepButtons(onPrevious: () -> Unit, onNext: () -> Unit, onFirst: () -> Unit, onLast: () -> Unit) {
    val c = Palette.colors
    Box(Modifier.size(48.dp).clip(CircleShape).combinedClickable(onClick = onPrevious, onLongClick = onFirst), contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.NavigateBefore, "Previous move", tint = c.text, modifier = Modifier.size(28.dp))
    }
    Box(Modifier.size(48.dp).clip(CircleShape).combinedClickable(onClick = onNext, onLongClick = onLast), contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.NavigateNext, "Next move", tint = c.text, modifier = Modifier.size(28.dp))
    }
}

/** One side of the board: who is playing it, and what to show beside the name. */
class Seat(
    val name: String, val rating: Int?, val color: PieceColor,
    val accuracy: Double? = null, val score: String? = null, val material: Int? = null,
    /** A small pill at the end of the bar: whose move it is, or that the bot is thinking. `alert` is a red one, such as "Check". */
    val badge: String? = null, val badgeOn: Boolean = false, val alert: String? = null,
)

/** The evaluation bar under the board: the engine's score, seen from the side at the bottom. */
class EvalBar(val score: Score?, val orientation: PieceColor)

/** The board with a player's bar above and below it, and the evaluation bar between the board and the player at the foot. */
@Composable
fun BoardWithSeats(top: Seat, bottom: Seat, eval: EvalBar? = null, board: @Composable () -> Unit) {
    PlayerBar(top.name, top.rating, top.color, top.accuracy, score = top.score, material = top.material, badge = top.badge, badgeOn = top.badgeOn, alert = top.alert)
    board()
    if (eval != null) EvalStrip(eval.score, eval.orientation)
    PlayerBar(bottom.name, bottom.rating, bottom.color, bottom.accuracy, score = bottom.score, material = bottom.material, badge = bottom.badge, badgeOn = bottom.badgeOn, alert = bottom.alert)
}
