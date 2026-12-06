package wrklabs.chess

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.PuzzleState
import wrklabs.chess.ui.PuzzleViewModel
import wrklabs.chess.ui.TrainScreen
import wrklabs.chess.ui.theme.ChessTheme

/** Puzzles opens on its list: a theme picked narrows it, Practise plays those, and back comes to the list again. */
@RunWith(AndroidJUnit4::class)
class PuzzleListTest {
    @get:Rule val rule = createComposeRule()

    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    private fun shot(name: String) {
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(ctx.getExternalFilesDir(null), "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun aThemeNarrowsTheListAndItsPuzzlesArePractised() {
        val settings = AppSettings()
        lateinit var puzzles: PuzzleViewModel
        rule.setContent { ChessTheme(settings.accent) { puzzles = viewModel(); TrainScreen(viewModel(), puzzles, settings, viewModel(), onOpenGames = {}, onOpenSettings = {}) } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Puzzles").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Puzzles", useUnmergedTree = true)[0].performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("puzzle-row").fetchSemanticsNodes().isNotEmpty() }
        assertNull(puzzles.practising.value)
        shot("puzzle-list")

        // Forks only: every puzzle in the practice is a fork near your rating.
        rule.onNodeWithText("Fork (", substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("fork", puzzles.filter.value.theme)
        shot("puzzle-list-forks")
        rule.onNodeWithTag("practise-puzzles").performClick()
        rule.waitUntil(10_000) { puzzles.state.value is PuzzleState.Question && puzzles.practising.value != null }
        val q = puzzles.state.value as PuzzleState.Question
        assertTrue(q.card.puzzle.themes, "fork" in q.card.puzzle.themes.split(' '))
        val you = Graph.settings.value.rating
        assertTrue("${q.card.puzzle.rating} near $you", kotlin.math.abs(q.card.puzzle.rating - you) <= 200)
        assertTrue(puzzles.practising.value!!.startsWith("Fork"))

        // Back: the list again, with its filter kept.
        rule.onNodeWithContentDescription("Back to the list").performClick()
        rule.waitUntil(10_000) { puzzles.practising.value == null && rule.onAllNodesWithTag("puzzle-row").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("fork", puzzles.filter.value.theme)
        rule.onNodeWithTag("puzzle-list").assertExists()
    }
}

