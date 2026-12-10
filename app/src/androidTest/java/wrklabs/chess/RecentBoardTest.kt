package wrklabs.chess

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.ui.AnalysisViewModel

/** A board left on the analysis screen comes back in a new view model, as after the app was cleared away. */
@RunWith(AndroidJUnit4::class)
class RecentBoardTest {
    @Test fun theBoardComesBackAfterTheAppIsGone() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as Application
        Graph.init(app)
        val first = arrayOfNulls<AnalysisViewModel>(1)
        inst.runOnMainSync {
            first[0] = AnalysisViewModel(app).also { it.openLine(null, listOf("e2e4", "c7c5", "g1f3"), PieceColor.BLACK) }
        }
        val fen = first[0]!!.fen()
        val start = System.currentTimeMillis()
        while (Graph.recentAnalyses.all().firstOrNull()?.fen != fen && System.currentTimeMillis() - start < 5000) Thread.sleep(100)
        assertEquals(fen, Graph.recentAnalyses.all().first().fen)

        val second = arrayOfNulls<AnalysisViewModel>(1)
        inst.runOnMainSync { second[0] = AnalysisViewModel(app) }
        val t = System.currentTimeMillis()
        while (second[0]!!.fen() != fen && System.currentTimeMillis() - t < 5000) Thread.sleep(100)
        assertEquals(fen, second[0]!!.fen())
        assertEquals(PieceColor.BLACK, second[0]!!.state.value.orientation)
        assertEquals(3, second[0]!!.state.value.tree.nodes.size - 1)
    }
}
