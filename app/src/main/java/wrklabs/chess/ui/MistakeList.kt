package wrklabs.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.db.Health
import wrklabs.chess.db.Kind
import wrklabs.chess.db.MistakeEntry
import wrklabs.chess.db.MistakeFilter
import wrklabs.chess.db.MistakeLibrary
import wrklabs.chess.db.MistakeSort
import wrklabs.chess.db.Phase
import wrklabs.chess.ui.theme.Palette

@Composable
internal fun healthColor(h: Health): Color = Palette.colors.let { c ->
    when (h) { Health.New -> c.muted.copy(alpha = 0.45f); Health.Weak -> c.danger; Health.Okay -> c.warn; Health.Steady -> c.win }
}

private fun count(n: Int) = "%,d".format(n)

/**
 * Your mistakes, all of them, crds-style: filter by phase, kind and how each is doing, see the whole set's health at a
 * glance, and practise what is due in the view, or one position from the list.
 */
@Composable
fun MistakeList(vm: TrainViewModel, onOpenGames: () -> Unit) {
    val c = Palette.colors
    // Read each time the list opens, and coming back to it from a practice, so it shows the answers just given.
    LaunchedEffect(Unit) { vm.loadLibrary() }
    val all = vm.library.collectAsState().value
    val f by vm.filter.collectAsState()
    if (all == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.brand) }; return }
    if (all.isEmpty()) {
        Box(Modifier.padding(14.dp)) {
            EmptyState("No mistakes yet", "Review a few of your games and the moves you got wrong turn up here as puzzles.", action = { RButton("Your games", onOpenGames, style = ButtonStyle.OnCard) })
        }
        return
    }
    val now = remember(all) { System.currentTimeMillis() }
    val shown = remember(all, f) { MistakeLibrary.filter(all, f) }
    // The health bar shows the phase and kind picked, whatever health is picked, so its parts stay where they are.
    val scope = remember(all, f.phase, f.kind) { all.filter { MistakeLibrary.matches(it, f.copy(health = null)) } }
    val health = remember(scope) { MistakeLibrary.counts(scope) }
    val due = remember(shown) { shown.count { it.isDue(now) } }
    fun n(g: MistakeFilter) = all.count { MistakeLibrary.matches(it, g) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val list = rememberLazyListState()
        LaunchedEffect(f) { list.scrollToItem(0) }
        LazyColumn(Modifier.widthIn(max = 1040.dp).fillMaxSize().testTag("mistake-list"), state = list, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp)) {
            item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) {
                    // On a phone four options with their counts don't fit side by side: a row of pills that scrolls.
                    Pills(
                        listOf<Pair<Phase?, String>>(null to "All (${count(n(f.copy(phase = null)))})") + Phase.entries.map { it to "${it.label} (${count(n(f.copy(phase = it)))})" },
                        f.phase, { vm.setFilter(f.copy(phase = it)) }, Modifier.testTag("phase-filter"),
                    )
                    Pills(
                        listOf<Pair<Kind?, String>>(null to "Any kind") + Kind.entries.map { it to "${it.plural} (${count(n(f.copy(kind = it)))})" },
                        f.kind, { vm.setFilter(f.copy(kind = it)) }, Modifier.testTag("kind-filter"),
                    )
                    HealthPanel(health, f.health) { vm.setFilter(f.copy(health = if (f.health == it) null else it)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val settings by wrklabs.chess.Graph.settings.state.collectAsState()
                        val practiseIds = remember(shown) { MistakeLibrary.session(shown, now, 0) }
                        val ids = practiseIds
                        RButton(
                            when { shown.isEmpty() -> "Nothing here"; due > 0 -> practiseLabel(ids.size); else -> practiseLabel(ids.size) + " anyway" },
                            { vm.practise(f.label, ids, endless = true) },
                            Modifier.testTag("practise-view"), enabled = ids.isNotEmpty(),
                        )
                        Spacer(Modifier.weight(1f))
                        Segmented(MistakeSort.entries.map { it to it.label }, f.sort, { vm.setFilter(f.copy(sort = it)) }, Modifier.width(200.dp))
                    }
                    Text(
                        "${count(shown.size)} ${if (shown.size == 1) "position" else "positions"} · ${if (due > 0) "${count(due)} due, new ones included" else "none due"}",
                        style = MaterialTheme.typography.bodySmall, color = c.muted,
                    )
                }
            }
            if (shown.isEmpty()) item(key = "none") {
                Text("No mistakes match. Pick another phase, kind or health.", style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.padding(vertical = 20.dp))
            }
            items(shown, key = { it.id }) { e ->
                MistakeRow(e, now) { vm.practise("Move ${e.moveNumber} vs ${e.opponent}", listOf(e.id)) }
            }
        }
    }
}

/** The set's health as one bar, and under it the four kinds, each a filter (picked again to clear it). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HealthPanel(counts: Map<Health, Int>, picked: Health?, onPick: (Health) -> Unit) {
    val c = Palette.colors
    val total = counts.values.sum().coerceAtLeast(1)
    RCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.field)) {
            for (h in Health.entries) {
                val n = counts[h] ?: 0
                // Even one card in thousands gets a sliver, so it can be seen at all.
                if (n > 0) Box(Modifier.weight(maxOf(n.toFloat() / total, 0.006f)).fillMaxHeight().background(healthColor(h)))
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (h in Health.entries) {
                val on = picked == h
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) c.cardHigh else Color.Transparent).clickable { onPick(h) }
                        .padding(horizontal = 10.dp, vertical = 6.dp).testTag("health-${h.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(healthColor(h)))
                    Spacer(Modifier.width(7.dp))
                    Text("${count(counts[h] ?: 0)} ${h.label.lowercase()}", style = MaterialTheme.typography.labelLarge, color = if (on || picked == null) c.text else c.muted)
                }
            }
        }
        Text(
                when (picked) {
                    Health.New -> "Never practised"
                    Health.Weak -> "Wrong the last time"
                    Health.Okay -> "Right, coming back within a week or two"
                    Health.Steady -> "Learned: next one 16 days or more away"
                    null -> "Pick one to see only those"
                },
                style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(start = 10.dp, top = 4.dp),
            )
    }
}

@Composable
internal fun MistakeRow(e: MistakeEntry, now: Long, note: String? = null, onClick: () -> Unit) {
    val c = Palette.colors
    val cls = runCatching { MoveClass.valueOf(e.cls) }.getOrNull()
    Column {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(healthColor(e.health)))
            Spacer(Modifier.width(12.dp))
            if (cls != null) ClassBadge(cls, 22.dp) else Spacer(Modifier.width(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${e.moveNumber}${if (e.white) "." else "…"} ${e.san}", style = MaterialTheme.typography.titleSmall, color = c.text, fontWeight = FontWeight.SemiBold)
                    Text("  best ${e.bestSan}", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                }
                Text(
                    listOfNotNull(Phase.entries.firstOrNull { it.key == e.phase }?.label, "vs ${e.opponent}", e.opening).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text("−${e.loss.toInt()}%", style = monoStyle(), color = c.muted, modifier = Modifier.width(44.dp))
            Text(note ?: dueLabel(e, now), style = MaterialTheme.typography.labelMedium, color = if (note == null && e.carded && e.due <= now) c.brand else c.muted, modifier = Modifier.width(78.dp))
        }
        Hairline(Modifier.padding(horizontal = 8.dp))
    }
}

/** "New", "Due", "Tomorrow", "In 5 days", "In 3 weeks". */
internal fun dueLabel(e: MistakeEntry, now: Long): String {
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

/** A row of pills, one picked, that scrolls sideways when it is wider than the screen. */
@Composable
internal fun <T> Pills(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = Palette.colors
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            val on = value == selected
            Text(
                label,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) c.brand else c.field).clickable { onSelect(value) }.padding(horizontal = 14.dp, vertical = 9.dp),
                style = MaterialTheme.typography.labelLarge, color = if (on) c.brandInk else c.text, maxLines = 1,
            )
        }
    }
}
