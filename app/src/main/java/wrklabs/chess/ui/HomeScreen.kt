package wrklabs.chess.ui

import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.material.icons.filled.PhotoCamera

import androidx.compose.material.icons.filled.Edit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.model.Piece
import wrklabs.chess.model.PieceType
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.theme.Display
import wrklabs.chess.ui.theme.Palette

/** What the home screen can open. */
class HomeActions(
    val onDrill: (Drill) -> Unit,
    /** Starts a practice of so many in [Drill.Mistakes] or [Drill.Puzzles]: what is left of today's goal. */
    val onPractise: (Drill, Int) -> Unit,
    val onReview: (GameItem) -> Unit,
    val onAllGames: () -> Unit,
    val onSettings: () -> Unit,
    val onAnalysis: () -> Unit,
    val onEditor: () -> Unit,
    val onPicture: () -> Unit,
    val onInsights: () -> Unit = {},
)

/**
 * The app's one page: cards of different widths for your mistakes, puzzles, a game against Maia,
 * the analysis board and your recent games. The drills that are not about your own games wait in a row at the foot.
 */
@Composable
fun HomeScreen(
    games: GamesViewModel,
    settings: AppSettings,
    mistakes: wrklabs.chess.db.CardSummary,
    puzzles: wrklabs.chess.db.PuzzleSummary,
    actions: HomeActions,
) {
    val c = Palette.colors
    val state by games.state.collectAsState()
    val recent = remember(state.items) { state.items.sortedByDescending { it.game.date } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Chess Reviews", fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, color = c.text)
                }
                IconTap(Icons.Default.Settings, "Settings", actions.onSettings, size = 44)
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp), color = c.brand, trackColor = c.field)
            val gap = 10.dp
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), contentAlignment = Alignment.TopCenter) {
                if (!wide) {
                    Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            MistakesCard(mistakes, settings.practiseLength, actions, Modifier.weight(1f).fillMaxHeight())
                            PuzzlesCard(puzzles, settings.practiseLength, actions, Modifier.weight(1f).fillMaxHeight())
                        }
                        GamesSection(recent.take(3), settings, state, games::refresh, actions)
                        InsightsCard(state.items, actions)
                        DrillsCard(actions)
                        ToolsRow(actions, gap)
                    }
                } else {
                    Row(Modifier.widthIn(max = 1280.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                            GamesSection(recent.take(5), settings, state, games::refresh, actions)
                            InsightsCard(state.items, actions)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                MistakesCard(mistakes, settings.practiseLength, actions, Modifier.weight(1f).fillMaxHeight())
                                PuzzlesCard(puzzles, settings.practiseLength, actions, Modifier.weight(1f).fillMaxHeight())
                            }
                            DrillsCard(actions)
                            ToolsRow(actions, gap)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        // Play and the board stay at the foot while the page scrolls above them.
        // No line above them: the page fades out as it scrolls under, drawn over the foot of the page without taking room.
        Box(Modifier.fillMaxWidth().height(0.dp).wrapContentHeight(Alignment.Bottom, unbounded = true).height(24.dp).background(Brush.verticalGradient(listOf(Color.Transparent, c.bg))))
        Box(Modifier.fillMaxWidth().background(c.bg).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = if (wide) 1280.dp else 640.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlayCard(actions, Modifier.weight(3f).fillMaxHeight())
                BoardCard(actions, Modifier.weight(1f).fillMaxHeight())
            }
        }
        }
    }
}

private val TileShape = RoundedCornerShape(20.dp)

/** A card on the home page. */
@Composable
private fun Tile(modifier: Modifier = Modifier, color: Color = Palette.colors.card, onClick: (() -> Unit)? = null, padding: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(TileShape).background(color).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(padding),
        content = content,
    )
}

/** Your recent games, or, before there are any, what to do about it: add a username, try again, or wait for the first import. */
@Composable
private fun GamesSection(items: List<GameItem>, settings: AppSettings, games: GamesUiState, onRetry: () -> Unit, actions: HomeActions) {
    if (items.isNotEmpty()) { RecentGamesCard(items, games.total, actions); return }
    val c = Palette.colors
    Tile(Modifier.fillMaxWidth().testTag("no-games")) {
        if (!settings.hasAccounts) {
            Text("Bring in your games", style = MaterialTheme.typography.titleMedium, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text("Add your Chess.com or Lichess username and your recent games show up here, ready to review.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            Spacer(Modifier.height(12.dp))
            RButton("Add username", actions.onSettings, icon = Icons.Default.Settings, compact = true)
        } else if (games.error != null && !games.loading) {
            Text(games.error, style = MaterialTheme.typography.titleMedium, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text("Check the username in Settings, or try again.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RButton("Try again", onRetry, compact = true)
                RButton("Settings", actions.onSettings, style = ButtonStyle.Tonal, compact = true)
            }
        } else {
            val waiting = games.loading || !games.ready
            Text(if (waiting) "Bringing in your games…" else "No games yet", style = MaterialTheme.typography.titleMedium, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text(if (waiting) "Your recent games will be here in a moment." else "Play a game on Chess.com or Lichess, or against Maia, and it shows up here.", style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}

/** Your own mistakes, a card like the puzzles' beside it. */
@Composable
private fun MistakesCard(s: wrklabs.chess.db.CardSummary, length: Int, actions: HomeActions, modifier: Modifier) {
    val c = Palette.colors
    Tile(modifier.testTag("home-mistakes"), onClick = { actions.onDrill(Drill.Mistakes) }) {
        CardTitle("Your mistakes", c.text)
        Spacer(Modifier.height(4.dp))
        if (s.total == 0) Text("Review a game and the moves you missed turn up here.", style = MaterialTheme.typography.bodySmall, color = c.muted)
        else {
            PractiseLink(length - s.today, s.due + s.fresh, c.brand) { actions.onPractise(Drill.Mistakes, it) }
        }
    }
}

@Composable
private fun PuzzlesCard(s: wrklabs.chess.db.PuzzleSummary, length: Int, actions: HomeActions, modifier: Modifier) {
    val c = Palette.colors
    Tile(modifier, onClick = { actions.onDrill(Drill.Puzzles) }) {
        CardTitle("Puzzles", c.text)
        PractiseLink(length - s.today, s.due + s.fresh, c.brand) { actions.onPractise(Drill.Puzzles, it) }
    }
}

/**
 * The daily goal at a card's foot. [left] is what is left of it today, [waiting] how many there are to practise:
 * "Practise 18" starts a practice of that many, due and new in turn; once the goal is met, "Done for today".
 */
@Composable
private fun ColumnScope.PractiseLink(left: Int, waiting: Int, color: androidx.compose.ui.graphics.Color, onClick: (Int) -> Unit) {
    val n = minOf(left, waiting)
    if (left > 0 && n <= 0) return
    Spacer(Modifier.weight(1f).heightIn(min = 2.dp))
    if (left <= 0) {
        Text("Done for today ✓", Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
        return
    }
    Text(
        "Practise $n", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color,
        modifier = Modifier.offset(x = (-8).dp).clip(RoundedCornerShape(10.dp)).clickable { onClick(n) }.padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** A card's name, with an arrow to say the card opens something. */
@Composable
private fun CardTitle(text: String, color: androidx.compose.ui.graphics.Color) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1)
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = color, modifier = Modifier.size(18.dp))
    }

@Composable
private fun PlayCard(actions: HomeActions, modifier: Modifier) {
    val c = Palette.colors
    Tile(modifier.heightIn(min = 56.dp), onClick = { actions.onDrill(Drill.Play) }, padding = 8.dp) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.cardHigh), contentAlignment = Alignment.Center) {
                Image(ImageVector.vectorResource(pieceDrawableRes(Piece(PieceType.KNIGHT, PieceColor.WHITE))), null, Modifier.size(28.dp))
            }
            Column {
                Text("Play Maia", style = MaterialTheme.typography.titleSmall, color = c.text)
                Text("A bot that plays like people", style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BoardCard(actions: HomeActions, modifier: Modifier) {
    val c = Palette.colors
    Tile(modifier.heightIn(min = 56.dp), color = c.cardHigh, onClick = actions.onAnalysis, padding = 6.dp) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.GridOn, null, tint = c.text, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text("Board", style = MaterialTheme.typography.labelMedium, color = c.text)
        }
    }
}

/** The way to Insights, with your accuracy over the last 30 days to say what is there. Not shown before there are games. */
@Composable
private fun InsightsCard(items: List<GameItem>, actions: HomeActions) {
    if (items.isEmpty()) return
    val c = Palette.colors
    val line = remember(items) {
        val since = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        val recent = items.filter { it.game.date >= since }.mapNotNull { it.accuracy }
        when {
            recent.isNotEmpty() -> "Accuracy %.1f over the last 30 days, in %d reviewed %s.".format(recent.average(), recent.size, if (recent.size == 1) "game" else "games")
            items.any { it.reviewed } -> "Where your points go: by phase, piece, clock and opening."
            else -> "Review a few games to see where your points go."
        }
    }
    Tile(Modifier.fillMaxWidth().testTag("home-insights"), onClick = actions.onInsights) {
        CardTitle("Insights", c.text)
        Spacer(Modifier.height(4.dp))
        Text(line, style = MaterialTheme.typography.bodySmall, color = c.muted)
    }
}

/** A few games after the latest, and the way to all of them. */
@Composable
private fun RecentGamesCard(items: List<GameItem>, total: Int, actions: HomeActions) {
    val c = Palette.colors
    // The same rows as the Games page, under a heading that leads there.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Games", style = MaterialTheme.typography.titleSmall, color = c.text, modifier = Modifier.weight(1f))
            Text(
                "All %,d ›".format(total), style = MaterialTheme.typography.labelLarge, color = c.brand,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = actions.onAllGames).padding(horizontal = 10.dp, vertical = 8.dp).testTag("all-games"),
            )
        }
        items.forEach { item -> GameRow(item) { actions.onReview(item) } }
    }
}

/** The drills that are not about your own games, as chips in one card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrillsCard(actions: HomeActions) {
    val c = Palette.colors
    Tile(Modifier.fillMaxWidth()) {
        Text("Drills", style = MaterialTheme.typography.titleMedium, color = c.text)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, open) in listOf(
                "Squares" to { actions.onDrill(Drill.Squares) },
                "Vision" to { actions.onDrill(Drill.Vision) },
                "Notation" to { actions.onDrill(Drill.Notation) },
            )) {
                Text(
                    label, style = MaterialTheme.typography.bodyMedium, color = c.text,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(c.cardHigh).clickable(onClick = open).padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** The two ways to put a position on the board: set it up by hand, or read it from a picture. */
@Composable
private fun ToolsRow(actions: HomeActions, gap: Dp) =
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
        ToolTile(Icons.Default.Edit, "Set up a position", actions.onEditor, Modifier.weight(1f).fillMaxHeight())
        ToolTile(Icons.Default.PhotoCamera, "Board from a picture", actions.onPicture, Modifier.weight(1f).fillMaxHeight())
    }

@Composable
private fun ToolTile(icon: ImageVector, title: String, onClick: () -> Unit, modifier: Modifier) {
    val c = Palette.colors
    Tile(modifier, onClick = onClick) {
        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = c.brand, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.text)
        }
    }
}
