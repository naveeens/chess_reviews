package wrklabs.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import wrklabs.chess.db.PuzzleEntry
import wrklabs.chess.db.PuzzleFilter
import wrklabs.chess.db.PuzzleLibrary
import wrklabs.chess.db.PuzzleRange
import wrklabs.chess.db.PuzzleSort
import wrklabs.chess.ui.theme.Palette

private fun count(n: Int) = "%,d".format(n)

/** "Mate in 2", "Fork", "Rook endgame": a theme as a filter's name. */
internal fun themeLabel(theme: String): String = tagWords(theme)

/**
 * The puzzle set, all of it, like your mistakes: filter by theme, rating and how each is doing, sort, and practise what
 * the view holds, or one puzzle from the list. Themes are named here because you pick them; a puzzle doesn't say its own
 * until it is solved.
 */
@Composable
fun PuzzleList(vm: PuzzleViewModel) {
    val c = Palette.colors
    // Read each time the list opens, and coming back to it from a practice, so it shows the answers just given.
    LaunchedEffect(Unit) { vm.loadLibrary() }
    val all = vm.library.collectAsState().value
    val f by vm.filter.collectAsState()
    val settings by wrklabs.chess.Graph.settings.state.collectAsState()
    if (all == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.brand) }; return }
    val you = settings.rating
    val now = remember(all) { System.currentTimeMillis() }
    val themes = remember(all) { PuzzleLibrary.themes(all) }
    val shown = remember(all, f, you) { PuzzleLibrary.filter(all, f, you, now) }
    // The health bar shows the theme and ratings picked, whatever health is picked, so its parts stay where they are.
    val scope = remember(all, f.theme, f.range, you) { all.filter { PuzzleLibrary.matches(it, f.copy(health = null), you) } }
    val health = remember(scope) { PuzzleLibrary.counts(scope) }
    val practice = remember(shown) { PuzzleLibrary.session(shown, now) }
    val waiting = remember(shown) { shown.count { it.isDueAgain(now) || !it.carded } }
    fun n(g: PuzzleFilter) = all.count { PuzzleLibrary.matches(it, g, you) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val list = rememberLazyListState()
        LaunchedEffect(f) { list.scrollToItem(0) }
        LazyColumn(Modifier.widthIn(max = 1040.dp).fillMaxSize().testTag("puzzle-list"), state = list, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp)) {
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) {
                    Pills(
                        PuzzleRange.entries.map { r ->
                            r to (if (r == PuzzleRange.Near) "Near you ${you - PuzzleLibrary.NEAR}–${you + PuzzleLibrary.NEAR}" else r.label) + " (${count(n(f.copy(range = r)))})"
                        },
                        f.range, { vm.setFilter(f.copy(range = it)) }, Modifier.testTag("range-filter"),
                    )
                    Pills(
                        listOf<Pair<String?, String>>(null to "Any theme") + themes.map { it to "${themeLabel(it)} (${count(n(f.copy(theme = it)))})" },
                        f.theme, { vm.setFilter(f.copy(theme = it)) }, Modifier.testTag("theme-filter"),
                    )
                    HealthPanel(health, f.health) { vm.setFilter(f.copy(health = if (f.health == it) null else it)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RButton(
                            when { shown.isEmpty() -> "Nothing here"; waiting > 0 -> practiseLabel(practice.size); else -> practiseLabel(practice.size) + " anyway" },
                            { vm.practise(nameOf(f), practice.map { it.card() }) },
                            Modifier.testTag("practise-puzzles"), enabled = practice.isNotEmpty(),
                        )
                        Spacer(Modifier.weight(1f))
                    }
                    Segmented(PuzzleSort.entries.map { it to it.label }, f.sort, { vm.setFilter(f.copy(sort = it)) }, Modifier.fillMaxWidth().testTag("puzzle-sort"))
                    Text(
                        "${count(shown.size)} ${if (shown.size == 1) "puzzle" else "puzzles"} · ${if (waiting > 0) "${count(waiting)} due or new" else "none due"}",
                        style = MaterialTheme.typography.bodySmall, color = c.muted,
                    )
                }
            }
            if (shown.isEmpty()) item(key = "none") {
                Text("No puzzles match. Pick another theme, rating or health.", style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.padding(vertical = 20.dp))
            }
            items(shown, key = { it.puzzle.id }) { e ->
                PuzzleRow(e, now) { vm.practise("Puzzle #${e.puzzle.seq}", listOf(e.card()), endless = false) }
            }
        }
    }
}

/** "Forks · Near you", for the practice's name. */
private fun nameOf(f: PuzzleFilter): String =
    listOfNotNull(f.theme?.let(::themeLabel), f.range.label.takeIf { f.range != PuzzleRange.Any }, f.health?.label).joinToString(" · ").ifEmpty { "All puzzles" }

/** A puzzle in the list: its rating and number, how long it is and where in a game, and when it is due. Not its themes. */
@Composable
private fun PuzzleRow(e: PuzzleEntry, now: Long, onClick: () -> Unit) {
    val c = Palette.colors
    val p = e.puzzle
    Column {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp).testTag("puzzle-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(healthColor(e.health)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(p.rating.toString(), style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.SemiBold)
                    Text("  #${p.seq}", style = MaterialTheme.typography.bodySmall, color = c.muted)
                }
                val phase = listOf("opening", "middlegame", "endgame").firstOrNull { it in e.themes }?.replaceFirstChar { it.uppercase() }
                Text(
                    listOfNotNull(p.level.replaceFirstChar { it.uppercase() }, phase, "${p.yourMoves} ${if (p.yourMoves == 1) "move" else "moves"}").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(dueText(e, now), style = MaterialTheme.typography.labelMedium, color = if (e.isDueAgain(now)) c.brand else c.muted, modifier = Modifier.width(78.dp))
        }
        Hairline(Modifier.padding(horizontal = 8.dp))
    }
}

/** "New", "Due", "Tomorrow", "In 5 days"…, as for your mistakes. */
private fun dueText(e: PuzzleEntry, now: Long): String {
    if (!e.carded) return "New"
    if (e.due <= now) return "Due"
    val days = ((e.due - now + wrklabs.chess.db.CardRepository.DAY_MS - 1) / wrklabs.chess.db.CardRepository.DAY_MS).toInt()
    return when {
        days <= 1 -> "Tomorrow"
        days < 14 -> "In $days days"
        days < 60 -> "In ${(days + 3) / 7} weeks"
        else -> "In ${(days + 15) / 30} months"
    }
}
