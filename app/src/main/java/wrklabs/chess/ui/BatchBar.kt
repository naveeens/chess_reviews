package wrklabs.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import wrklabs.chess.Graph
import wrklabs.chess.billing.ReviewQuota
import wrklabs.chess.review.BatchItem
import wrklabs.chess.review.BatchState
import wrklabs.chess.settings.ReviewSpeed
import wrklabs.chess.ui.theme.Palette
import java.text.DateFormat
import java.util.Date

/** About how long the engine takes over a game at each speed, before the batch has timed any. */
private fun ReviewSpeed.gameMs(): Long = when (this) {
    ReviewSpeed.FAST -> 15_000L
    ReviewSpeed.BALANCED -> 35_000L
    ReviewSpeed.DEEP -> 90_000L
}

/**
 * The batch review at the foot of Games. With no batch: "Review 12", the games in view not reviewed yet, newest first.
 * While one runs: how far, about how long is left, pause and stop. Once done: how it went, and the way to the mistakes.
 * Nothing shows when there is nothing to review.
 */
@Composable
fun BatchBar(visible: List<GameItem>, speed: ReviewSpeed, onMistakes: () -> Unit) {
    val batch = Graph.batch
    val s by batch.state.collectAsState()
    val pro by Graph.pro.owned.collectAsState()
    // What is left of the free reviews today, read again as reviews are saved.
    var freeLeft by remember { mutableStateOf<Int?>(null) }
    var freeAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(pro, s.done, s.finishedAt, s.limitUntil) {
        if (pro) { freeLeft = null; freeAt = null; return@LaunchedEffect }
        val times = Graph.games.reviewTimesSince(System.currentTimeMillis() - ReviewQuota.DAY_MS)
        freeLeft = (ReviewQuota.FREE_PER_DAY - times.size).coerceAtLeast(0)
        freeAt = ReviewQuota.nextFreeAt(times)
    }
    val todo = remember(visible, s.items, s.done) { visible.filter { it.toReview && !s.waiting(it.game.key) }.sortedByDescending { it.game.date } }
    val userBatch = s.items.isNotEmpty() && !s.quiet

    val c = Palette.colors
    @Composable
    fun Bar(progress: Float?, content: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().testTag("batch-bar")) {
        // No line above it: the list fades out as it scrolls under, as on the home page.
        Box(Modifier.fillMaxWidth().height(0.dp).wrapContentHeight(Alignment.Bottom, unbounded = true).height(24.dp).background(Brush.verticalGradient(listOf(Color.Transparent, c.bg))))
        Column(Modifier.fillMaxWidth().background(c.bg).padding(horizontal = 14.dp, vertical = 8.dp)) {
            if (progress != null) LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).height(3.dp), color = c.brand, trackColor = c.field, drawStopIndicator = {},
            )
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
    @Composable
    fun RowScope.Lines(title: String, detail: String?) = Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    fun clock(at: Long?) = at?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) }

    when {
        // Done: how it went, and where the mistakes went.
        userBatch && s.finishedAt != null -> Bar(null) {
            val parts = listOfNotNull(
                s.skipped.takeIf { it > 0 }?.let { "$it already done" },
                s.failed.size.takeIf { it > 0 }?.let { "$it failed" },
            )
            Lines("${s.reviewed.size} ${if (s.reviewed.size == 1) "game" else "games"} reviewed", parts.joinToString(" · ").ifEmpty { "Mistakes ready to practise" })
            if (s.reviewed.isNotEmpty()) RButton("Your mistakes", { batch.dismiss(); onMistakes() }, icon = Icons.AutoMirrored.Filled.ArrowForward, compact = true)
            IconTap(Icons.Default.Close, "Dismiss", batch::dismiss, size = 40)
        }
        userBatch && s.active -> Bar(if (s.running) (s.done + s.progress) / s.items.size else null) {
            val left = "${s.remaining} of ${s.items.size} left"
            when {
                s.limitUntil != null -> Lines("Daily limit reached", listOfNotNull(left, clock(s.limitUntil)?.let { "more at $it" }).joinToString(" · "))
                s.paused -> Lines("Review paused", left)
                s.held -> Lines("Review waits while the board is open", left)
                else -> Lines(
                    "Reviewing ${s.done + 1} of ${s.items.size}",
                    "about ${duration(s.etaMs(speed.gameMs()))} left",
                )
            }
            if (s.paused || s.limitUntil != null) RButton("Resume", batch::resume, icon = Icons.Default.PlayArrow, compact = true, enabled = s.limitUntil == null || pro || (freeLeft ?: 0) > 0)
            else IconTap(Icons.Default.Pause, "Pause", batch::pause, size = 40)
            RButton("Stop", batch::cancel, style = ButtonStyle.Ghost, compact = true)
        }
        todo.isNotEmpty() -> Bar(null) {
            val n = if (pro) todo.size else minOf(todo.size, freeLeft ?: todo.size)
            if (n == 0) {
                Lines("Daily limit reached", clock(freeAt)?.let { "More reviews at $it" })
                return@Bar
            }
            Lines(
                if (n < todo.size) "$n of ${todo.size} today" else "${todo.size} not reviewed",
                "about ${duration(speed.gameMs() * n)} at ${speed.label}",
            )
            RButton(
                "Review $n", { batch.add(todo.take(n).map { BatchItem(it.game, it.me) }) },
                Modifier.testTag("review-batch"), icon = Icons.Default.PlayArrow,
            )
        }
    }
}

/** "4 min", "1 h 05 min", "under a minute". */
internal fun duration(ms: Long): String {
    val min = (ms + 30_000) / 60_000
    return when {
        min < 1 -> "under a minute"
        min < 60 -> "$min min"
        else -> "%d h %02d min".format(min / 60, min % 60)
    }
}

/** Where a game stands in the batch: "Reviewing 40%", "Queued", or null when it isn't in one. */
internal fun batchStatus(item: GameItem, s: BatchState): String? = when {
    item.reviewed || !s.waiting(item.game.key) -> null
    s.current?.game?.key == item.game.key && s.running -> "Reviewing ${(s.progress * 100).toInt()}%"
    else -> "Queued"
}
