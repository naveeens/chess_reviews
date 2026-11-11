package wrklabs.chess

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.training.CustomLessons
import wrklabs.chess.training.LessonLibrary

@RunWith(AndroidJUnit4::class)
class CustomLessonTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun aSavedLessonIsOnTheShelfWithItsVariationsUntilDeleted() = runBlocking {
        val before = LessonLibrary.load(context).size
        val err = CustomLessons.save(context, "1. d4 d5 2. c4 e6 (2... c6 3. Nf3) 3. Nc3 *", "My Queen's Gambit", PieceColor.BLACK)
        assertNull(err)
        val mine = LessonLibrary.load(context).filter { it.custom }
        assertEquals(before + 1, LessonLibrary.load(context).size)
        val l = mine.single { it.title == "My Queen's Gambit" }
        assertEquals(PieceColor.BLACK, l.side)
        assertEquals(2, l.lines)
        CustomLessons.delete(context, l.file)
        assertEquals(before, LessonLibrary.load(context).size)
    }

    @Test fun nonsenseAndIllegalMovesAreRefused() = runBlocking {
        assertNotNull(CustomLessons.save(context, "hello there", "", PieceColor.WHITE))
        assertNotNull(CustomLessons.save(context, "1. e4 e5 2. Qh5 Qh4 3. Kd4 *", "", PieceColor.WHITE))
    }
}
