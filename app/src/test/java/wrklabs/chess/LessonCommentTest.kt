package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Test
import wrklabs.chess.model.GameTree
import wrklabs.chess.training.LessonPgn

class LessonCommentTest {
    @Test fun aCommentWrittenOnTheBoardIsInTheLessonItBecomes() {
        var (tree, id) = GameTree.create().addMoveBySan("root", "e4")!!
        tree = tree.annotate(id, "Takes the centre and opens lines.")
        val (t2, id2) = tree.addMoveBySan(id, "e5")!!
        val lesson = LessonPgn.parseChapter(t2.toPgn(linkedMapOf("Event" to "Mine", "Learn" to "white", "Result" to "*")))
        val node = lesson.tree.nodes.values.first { it.san == "e4" }
        assertEquals("Takes the centre and opens lines.", node.comment)
        assertEquals(id2.isNotEmpty(), true)
    }
}
