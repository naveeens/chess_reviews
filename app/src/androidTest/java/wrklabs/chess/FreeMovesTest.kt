package wrklabs.chess

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.model.PieceType
import wrklabs.chess.model.Square
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.PuzzleState
import wrklabs.chess.ui.PuzzleStatus
import wrklabs.chess.ui.PuzzleViewModel
import wrklabs.chess.ui.TrainScreen
import wrklabs.chess.ui.theme.ChessTheme

/** Once a puzzle is solved the board is yours: a move for either side is played, graded on its square, and taken back with ←. */
@RunWith(AndroidJUnit4::class)
class FreeMovesTest {
    @get:Rule val rule = createComposeRule()

    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun aSolvedPuzzleTakesFreeMovesAndGradesThem() {
        val settings = AppSettings()
        lateinit var puzzles: PuzzleViewModel
        rule.setContent { ChessTheme(settings.accent) { puzzles = viewModel(); TrainScreen(viewModel(), puzzles, settings, viewModel(), onOpenGames = {}, onOpenSettings = {}) } }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Puzzles").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Puzzles", useUnmergedTree = true)[0].performClick()
        // Puzzles opens on the list: practise what it shows.
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("practise-puzzles").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("practise-puzzles").performClick()
        fun q() = puzzles.state.value as? PuzzleState.Question
        rule.waitUntil(20_000) { q()?.status == PuzzleStatus.Playing }
        // Play the puzzle's own moves until it is solved; skip one that ends in mate, where no move is left to try.
        while (true) {
            while (q()?.status != PuzzleStatus.Solved) {
                rule.waitUntil(10_000) { q()?.let { it.status == PuzzleStatus.Solved || !it.replying } == true }
                val x = q()!!
                if (x.status == PuzzleStatus.Solved) break
                val u = x.expected
                rule.runOnIdle { puzzles.onDrag(Square.fromName(u.substring(0, 2)), Square.fromName(u.substring(2, 4))) }
                if (u.length == 5) rule.runOnIdle { puzzles.choosePromotion(PieceType.QUEEN) }
                rule.waitForIdle()
            }
            if (q()!!.board.legalMoves().isNotEmpty()) break
            rule.runOnIdle { puzzles.next() }
            rule.waitUntil(20_000) { q()?.status == PuzzleStatus.Playing }
        }
        rule.onNodeWithTag("solved").assertExists()
        rule.onNodeWithContentDescription("Take back").assertIsNotEnabled()
        val solvedFen = q()!!.board.toFen()

        // A move for whichever side is to move: played, then graded.
        val move = q()!!.board.legalMoves().first()
        rule.runOnIdle { puzzles.onDrag(move.from, move.to) }
        if (move.promotion != null) rule.runOnIdle { puzzles.choosePromotion(PieceType.QUEEN) }
        rule.waitUntil(5_000) { q()?.freeMove != null }
        rule.waitUntil(60_000) { q()?.freeGrade != null }
        rule.onNodeWithContentDescription("Take back").assertIsEnabled()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(ctx.getExternalFilesDir(null), "free.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }

        // ← goes back to the solved position.
        rule.onNodeWithContentDescription("Take back").performClick()
        rule.waitForIdle()
        assertEquals(solvedFen, q()!!.board.toFen())
        assertNull(q()!!.freeMove)
        assertEquals(PuzzleStatus.Solved, q()!!.status)
    }
}
