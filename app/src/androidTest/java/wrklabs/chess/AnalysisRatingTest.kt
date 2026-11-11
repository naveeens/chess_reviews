package wrklabs.chess

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.AnalysisScreen
import wrklabs.chess.ui.AnalysisViewModel
import wrklabs.chess.ui.theme.ChessTheme

/** Maia's rating is chosen in Analysis options, not on a line above the board's moves. */
@RunWith(AndroidJUnit4::class)
class AnalysisRatingTest {
    @get:Rule val rule = createComposeRule()

    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun theRatingIsPickedInTheOptionsAndNoLineSaysHowOftenAMoveIsPlayed() {
        val settings = AppSettings(showHumanMoves = true)
        rule.setContent { ChessTheme(settings.accent) { AnalysisScreen(viewModel<AnalysisViewModel>(), settings) } }
        rule.onNodeWithText("of players rated", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Analysis options…").performClick()
        rule.onNodeWithText("Rating for what people play").assertIsDisplayed()
        rule.onNodeWithContentDescription("Choose the rating").performClick()
        rule.onNodeWithText("1800").assertIsDisplayed()
    }

    @Test fun playFromHereIsInTheMenuAndHandsThePositionToPlay() {
        val settings = AppSettings()
        wrklabs.chess.play.PlayLaunch.request.value = null
        rule.setContent { ChessTheme(settings.accent) { AnalysisScreen(viewModel<AnalysisViewModel>(), settings) } }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Play from here").performClick()
        val request = wrklabs.chess.play.PlayLaunch.request.value
        org.junit.Assert.assertNotNull(request)
        org.junit.Assert.assertEquals(wrklabs.chess.model.ChessBoard.DEFAULT_FEN.substringBefore(' '), request!!.fen.substringBefore(' '))
        wrklabs.chess.play.PlayLaunch.request.value = null
    }
}
