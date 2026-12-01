package wrklabs.chess.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import wrklabs.chess.Graph
import wrklabs.chess.settings.PractiseOrder
import wrklabs.chess.ui.theme.Palette

/** "Practise 50", "Practise 12" when fewer are left, or "Practise all" for an endless set. */
fun practiseLabel(count: Int, size: Int) = if (size == 0) "Practise all ${"%,d".format(count)}" else "Practise $count"

/**
 * How practice sets are made, for mistakes and puzzles alike: how many positions in a set (or endless), and in what
 * order the ones due again and the ones never tried come. It applies from the next set.
 */
@Composable
fun PractiseMenu() {
    val c = Palette.colors
    val settings by Graph.settings.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    Box {
        IconTap(Icons.Default.Tune, "Practice sets", { open = true }, Modifier.testTag("practise-menu"))
        DropdownMenu(open, { open = false }) {
            MenuHeading("Positions in a set")
            for (n in PractiseOrder.SIZES) {
                DropdownMenuItem(
                    text = { Choice(PractiseOrder.sizeLabel(n), if (n == 0) "Goes on until you stop" else null, settings.practiseSize == n) },
                    onClick = { Graph.settings.update { copy(practiseSize = n) } },
                    modifier = Modifier.testTag("size-$n"),
                )
            }
            MenuHeading("Order")
            for (o in PractiseOrder.entries) {
                DropdownMenuItem(
                    text = { Choice(o.label, o.hint, settings.practiseOrder == o) },
                    onClick = { Graph.settings.update { copy(practiseOrder = o) } },
                    modifier = Modifier.testTag("order-${o.name}"),
                )
            }
            Text("Applies from the next set.", style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun Choice(label: String, hint: String?, on: Boolean) {
    val c = Palette.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(26.dp)) { if (on) Icon(Icons.Default.Check, null, tint = c.brand, modifier = Modifier.size(18.dp)) }
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.text)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted) }
        }
    }
}

@Composable
private fun MenuHeading(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Palette.colors.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp))
}
