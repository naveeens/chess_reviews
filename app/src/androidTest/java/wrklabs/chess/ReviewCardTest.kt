package wrklabs.chess

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.classifier.MoveClass
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.ReviewScreen
import wrklabs.chess.ui.ReviewViewModel
import wrklabs.chess.ui.theme.ChessTheme

@RunWith(AndroidJUnit4::class)
class ReviewCardTest {
    @get:Rule val rule = createComposeRule()

    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun aBlunderCardOffersTheBestLineAndTheLineThatFollowedWhatWasPlayed() {
        val pgn = "[Event \"t\"]\n[White \"A\"]\n[Black \"B\"]\n[Result \"1-0\"]\n\n1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0"
        val game = ImportedGame("test:card", "test", "A", "B", 1500, 1500, "1-0", "casual", pgn, System.currentTimeMillis())
        lateinit var vm: ReviewViewModel
        val settings = AppSettings()
        rule.setContent {
            ChessTheme(settings.accent) {
                vm = viewModel()
                ReviewScreen(vm, settings, onBack = {}, onAnalyseFromHere = {})
            }
        }
        rule.runOnIdle { vm.open(game, "B") }
        rule.waitUntil(120_000) { vm.state.value.report != null && !vm.state.value.reviewing }
        rule.runOnIdle { vm.showBoard(); vm.seekToPly(6) }                  // 3... Nf6??
        rule.waitUntil(30_000) { rule.onAllNodesWithContentDescription("Play this line").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(30_000) { rule.onAllNodesWithText("3… Nf6 4. Qxf7#", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Show line").assertDoesNotExist()
        // The better line's title names its move.
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Best · ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Resume is a button in the toolbar: dim until there is a line to come back from, then it takes you back to the game.
        rule.onNodeWithContentDescription("Resume the game").assertIsNotEnabled()
        rule.runOnIdle { vm.showLine() }
        rule.waitUntil(30_000) { vm.state.value.canResume }
        rule.onNodeWithContentDescription("Resume the game").assertIsEnabled().performClick()
        rule.waitUntil(10_000) { !vm.state.value.canResume }
    }

    @Test fun aMoveThatWasFineStillShowsTheLineThatFollowsIt() {
        val pgn = "[Event \"t\"]\n[White \"A\"]\n[Black \"B\"]\n[Result \"*\"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. d3 h6 5. h3 a6 6. a3 d6 7. Nc3 Be7 *"
        val game = ImportedGame("test:fine", "test", "A", "B", 1500, 1500, "*", "casual", pgn, System.currentTimeMillis())
        lateinit var vm: ReviewViewModel
        val settings = AppSettings()
        rule.setContent {
            ChessTheme(settings.accent) {
                vm = viewModel()
                ReviewScreen(vm, settings, onBack = {}, onAnalyseFromHere = {})
            }
        }
        rule.runOnIdle { vm.open(game, "B") }
        rule.waitUntil(120_000) { vm.state.value.report != null && !vm.state.value.reviewing }
        // A move out of the book that did not go wrong: before, only mistakes had a line.
        val fine = vm.state.value.report!!.moves.values.filter { it.cls !in setOf(MoveClass.BOOK, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER) }.minByOrNull { it.ply }
        assertTrue("the game has a move that was fine and out of the book", fine != null)
        rule.runOnIdle { vm.showBoard(); vm.seekToPly(fine!!.ply) }
        rule.waitUntil(30_000) { vm.state.value.playedLineFor == fine!!.nodeId }
        rule.onNodeWithContentDescription("Play this line").assertExists()
        // "Show line" plays the very moves the card shows, without a new search.
        val shown = vm.state.value.playedMoves
        assertTrue(shown.isNotEmpty())
        rule.runOnIdle { vm.showLine() }
        rule.waitUntil(30_000) { vm.state.value.currentNode.ply == fine!!.ply + shown.size }
        val path = generateSequence(vm.state.value.currentNode) { n -> n.parentId?.let { vm.state.value.tree.nodes[it] } }.take(shown.size).map { it.uci }.toList().reversed()
        assertEquals(shown, path)
    }

    @Test fun aBookMoveHasNoLine() {
        val pgn = "[Event \"t\"]\n[White \"A\"]\n[Black \"B\"]\n[Result \"*\"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. d3 h6 5. h3 a6 6. a3 d6 7. Nc3 Be7 *"
        val game = ImportedGame("test:book", "test", "A", "B", 1500, 1500, "*", "casual", pgn, System.currentTimeMillis())
        lateinit var vm: ReviewViewModel
        val settings = AppSettings()
        rule.setContent {
            ChessTheme(settings.accent) {
                vm = viewModel()
                ReviewScreen(vm, settings, onBack = {}, onAnalyseFromHere = {})
            }
        }
        rule.runOnIdle { vm.open(game, "B") }
        rule.waitUntil(120_000) { vm.state.value.report != null && !vm.state.value.reviewing }
        val book = vm.state.value.report!!.moves.values.first { it.cls == MoveClass.BOOK }
        rule.runOnIdle { vm.showBoard(); vm.seekToPly(book.ply) }
        rule.waitForIdle()
        Thread.sleep(3_000)
        rule.onNodeWithContentDescription("Play this line").assertDoesNotExist()
    }
}
