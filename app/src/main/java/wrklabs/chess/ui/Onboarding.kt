package wrklabs.chess.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.settings.PRACTISE_LENGTHS
import wrklabs.chess.settings.RATINGS
import wrklabs.chess.settings.SettingsStore
import wrklabs.chess.ui.theme.Display
import wrklabs.chess.ui.theme.Palette
import kotlin.math.roundToInt

/**
 * The first launch: what the app is for, your usernames, your rating and your daily goal, a screen each. Every screen can
 * be skipped, and all of it can be changed later in Settings.
 */
@Composable
fun OnboardingScreen(settings: AppSettings, store: SettingsStore, onDone: () -> Unit) {
    val c = Palette.colors
    var page by rememberSaveable { mutableIntStateOf(0) }
    val last = 3
    val finish = { store.update { copy(onboarded = true) }; onDone() }
    Column(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Chess Reviews", Modifier.weight(1f), fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = c.text)
            if (page < last) Text(
                "Skip", style = MaterialTheme.typography.labelLarge, color = c.muted,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = finish).padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        AnimatedContent(page, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { fadeThrough() }, label = "onboarding") { p ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (p) {
                    0 -> {
                        Heading("Get better from your own games")
                        Point("Review", "Bring in your games from Chess.com or Lichess. The engine marks the moves where you went wrong.")
                        Point("Practise", "Those moves come back as puzzles of your own, and as bundled puzzles, until they stick.")
                        Point("Play", "Play Maia, a bot that plays like people at your rating, mistakes and all.")
                    }
                    1 -> {
                        Heading("Your games")
                        Body("Your username on either site, or both. Your public games come in; there is nothing to sign in to. You can add them later in Settings.")
                        UsernameField("Chess.com", settings.chesscomUser) { v -> store.update { copy(chesscomUser = v) } }
                        UsernameField("Lichess", settings.lichessUser) { v -> store.update { copy(lichessUser = v) } }
                    }
                    2 -> {
                        Heading("Your rating")
                        Body("Maia plays at your rating, and it goes up or down as you win or lose against it. Roughly is fine to start; your online rating will do.")
                        RatingSetting(settings.rating) { r -> store.update { copy(rating = r) } }
                    }
                    else -> {
                        Heading("Your daily goal")
                        Body("How many of your mistakes, and how many puzzles, to practise each day. The home page counts down what is left.")
                        GoalSetting(settings.practiseLength) { n -> store.update { copy(practiseLength = n) } }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 0..last) Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == page) c.brand else c.border))
            }
            if (page > 0) RButton("Back", { page-- }, style = ButtonStyle.Ghost)
            Spacer(Modifier.width(8.dp))
            RButton(if (page == last) "Start" else "Next", { if (page == last) finish() else page++ })
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp, color = Palette.colors.text)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.colors.muted)

@Composable
private fun Point(title: String, text: String) = Column {
    Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.colors.text)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.colors.muted)
}

/** Your rating, set by hand in hundreds from 600 to 2600; games against Maia then move it by any amount. */
@Composable
fun RatingSetting(rating: Int, onChange: (Int) -> Unit) {
    val c = Palette.colors
    var value by remember(rating) { mutableFloatStateOf(rating.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Your rating", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.text)
        Text("${value.roundToInt()}", style = MaterialTheme.typography.titleMedium, color = c.text)
    }
    Slider(
        value = value, onValueChange = { value = it }, onValueChangeFinished = { onChange(value.roundToInt()) },
        valueRange = RATINGS.first.toFloat()..RATINGS.last.toFloat(), steps = (RATINGS.last - RATINGS.first) / RATINGS.step - 1,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The daily goal, 15 to 200 in fives. Moved freely, kept when let go. */
@Composable
fun GoalSetting(goal: Int, onChange: (Int) -> Unit) {
    val c = Palette.colors
    var value by remember(goal) { mutableFloatStateOf(goal.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Daily goal", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.text)
        Text("${value.roundToInt()} a day", style = MaterialTheme.typography.titleMedium, color = c.text)
    }
    Slider(
        value = value, onValueChange = { value = it }, onValueChangeFinished = { onChange(value.roundToInt()) },
        valueRange = PRACTISE_LENGTHS.first.toFloat()..PRACTISE_LENGTHS.last.toFloat(), steps = (PRACTISE_LENGTHS.last - PRACTISE_LENGTHS.first) / PRACTISE_LENGTHS.step - 1,
        modifier = Modifier.fillMaxWidth(),
    )
}
