package wrklabs.chess

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The notes on cards: kept per card, cleared when blank, and not lost when a result is recorded. */
@RunWith(AndroidJUnit4::class)
class NoteTest {
    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun aNoteIsKeptChangedAndRemoved() { runBlocking {
        val cards = Graph.cards
        val id = "note-test#1"
        cards.setNote(id, "")
        assertEquals("", cards.note(id))
        cards.setNote(id, "Look for the fork first")
        assertEquals("Look for the fork first", cards.note(id))
        cards.setNote(id, "Check the back rank")
        assertEquals("Check the back rank", cards.note(id))
        cards.setNote(id, "   ")
        assertEquals("", cards.note(id))
    } }

    @Test fun aResultDoesNotWipeTheNote() { runBlocking {
        val cards = Graph.cards
        val id = "note-test#2"
        cards.setNote(id, "Mind the pin")
        cards.recordResult(id, solved = false)
        cards.recordResult(id, solved = true)
        assertEquals("Mind the pin", cards.note(id))
        cards.setNote(id, "")
    } }
}
