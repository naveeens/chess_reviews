package wrklabs.chess

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.review.BatchItem
import wrklabs.chess.review.ReviewService
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.settings.ReviewSpeed
import wrklabs.chess.ui.BatchBar
import wrklabs.chess.ui.GameItem
import wrklabs.chess.ui.theme.ChessTheme

/** Games reviewed in a batch: each is saved, the batch waits while it is held, and the bar starts one and says how it went. */
@RunWith(AndroidJUnit4::class)
class BatchReviewRunTest {
    @get:Rule val rule = createComposeRule()
    private var wasPro = false

    @Before fun init() {
        Graph.init(InstrumentationRegistry.getInstrumentation().targetContext)
        // The free reviews of the day are not what is tested here.
        wasPro = Graph.pro.owned.value
        Graph.pro.set(true)
        Graph.batch.cancel(); Graph.batch.dismiss()
    }

    @After fun done() {
        Graph.batch.hold("test", false)
        Graph.batch.cancel(); Graph.batch.dismiss()
        Graph.pro.set(wasPro)
    }

    private fun game(tag: String, pgn: String) =
        ImportedGame("test:batch-$tag-${System.nanoTime()}", "test", "A", "B", 1500, 1500, "1-0", "blitz", "[White \"A\"]\n[Black \"B\"]\n\n$pgn", System.currentTimeMillis())

    private fun saved(key: String) = runBlocking { Graph.games.getGameWithMoves(key) }?.takeIf { (it.first.rules ?: 0) >= ReviewService.VERSION && it.second.isNotEmpty() }

    @Test fun aBatchReviewsEachGameAndWaitsWhileHeld() {
        val a = game("a", "1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0")
        val b = game("b", "1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. Bg5 Be7 1-0")
        val empty = game("c", "1-0")
        // Held from the start, as when a board is open: nothing is reviewed.
        Graph.batch.hold("test", true)
        Graph.batch.add(listOf(a, b, empty).map { BatchItem(it, "A") })
        Thread.sleep(3_000)
        assertTrue(Graph.batch.state.value.held)
        assertEquals(0, Graph.batch.state.value.done)
        // Let go: it goes through all three, the one with no moves passed over.
        Graph.batch.hold("test", false)
        rule.waitUntil(180_000) { Graph.batch.state.value.finishedAt != null }
        val s = Graph.batch.state.value
        assertEquals(listOf(a.key, b.key), s.reviewed)
        assertEquals(1, s.skipped)
        assertNotNull(saved(a.key))
        assertNotNull(saved(b.key))
    }

    @Test fun theBarStartsTheGamesInViewAndSaysHowItWent() {
        val g = game("bar", "1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6 1-0")
        val items = listOf(GameItem(g, "A", null, false))
        rule.setContent { ChessTheme(AppSettings().accent) { androidx.compose.foundation.layout.Column { BatchBar(items, ReviewSpeed.FAST, onMistakes = {}) } } }
        rule.onNodeWithText("Review 1").assertIsDisplayed()
        rule.onNodeWithTag("review-batch").performClick()
        rule.waitUntil(120_000) { Graph.batch.state.value.finishedAt != null }
        rule.onNodeWithText("1 game reviewed").assertIsDisplayed()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(ctx.getExternalFilesDir(null), "batch-done.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertNotNull(saved(g.key))
    }
}
