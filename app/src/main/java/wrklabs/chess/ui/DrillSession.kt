package wrklabs.chess.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import wrklabs.chess.ui.theme.Palette

enum class SetPhase { Idle, Asking, Revealing }

/**
 * A drill with no clock and no end: one question after another until you stop. A wrong answer shows the right one until you
 * tap Next. Nothing is kept: the count of right answers is for this run only.
 * The state lives here, not in the composable, so that callbacks never read a stale copy.
 */
class DrillSession<T>(private val make: () -> T) {
    var phase by mutableStateOf(SetPhase.Idle)
        private set
    var current by mutableStateOf<T?>(null)
        private set
    /** Counts every question shown, so a drill can reset what it holds even if the next one looks the same. */
    var token by mutableIntStateOf(0)
        private set
    var right by mutableIntStateOf(0)
        private set
    var answered by mutableIntStateOf(0)
        private set

    fun start() {
        right = 0; answered = 0
        advance()
    }

    private fun advance() {
        current = make()
        token++
        phase = SetPhase.Asking
    }

    /** An answer to the question on the board. A wrong one holds the screen to show the right answer. */
    fun answer(isRight: Boolean) {
        if (phase != SetPhase.Asking) return
        answered++
        if (isRight) { right++; advance() } else phase = SetPhase.Revealing
    }

    /** Leaves the answer card for the next question. */
    fun next() { if (phase == SetPhase.Revealing) advance() }

    /** Ends the run and goes back to the drill's options. */
    fun stop() { phase = SetPhase.Idle; current = null }
}

/** The line above the board while a run goes on: how many right so far, and Stop. */
@Composable
fun <T> DrillSession<T>.Progress() {
    val c = Palette.colors
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (answered == 0) "No clock. Stop when you like." else "$right right of $answered",
            Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.muted,
        )
        Text(
            "Stop", style = MaterialTheme.typography.labelLarge, color = c.brand,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = ::stop).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

/** What to say after a miss, above the answer itself. */
const val MISS_LINE = "Not quite"

/**
 * The screen before a run: what the drill is, the options, and Start pinned at the foot.
 * There is no board here; it comes when the first question does.
 */
@Composable
fun <T> ColumnScope.SetupScreen(
    session: DrillSession<T>, title: String?, blurb: String, howTo: String,
    options: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = Palette.colors
    var showHow by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleLarge, color = c.text, fontWeight = FontWeight.Bold)
        Text(blurb, style = MaterialTheme.typography.bodyMedium, color = c.muted)
        if (options != null) RCard(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = options) }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { showHow = !showHow }.padding(vertical = 4.dp)) {
            Row {
                Text("How it works", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = c.text)
                Text(if (showHow) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = c.muted)
            }
            if (showHow) Text(howTo, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
    RButton("Start", session::start, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp))
}
