package wrklabs.chess

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wrklabs.chess.db.KeyValue
import wrklabs.chess.db.RecentAnalyses
import wrklabs.chess.db.SavedAnalysis
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.ROOT_ID

class RecentAnalysesTest {
    private class MemKv : KeyValue {
        val map = mutableMapOf<String, String>()
        override suspend fun get(key: String) = map[key]
        override suspend fun set(key: String, value: String) { map[key] = value }
        override suspend fun remove(key: String) { map.remove(key) }
    }

    private fun line(vararg ucis: String): Pair<GameTree, String> {
        var tree = GameTree.create(); var id = ROOT_ID
        for (u in ucis) { val (t, n) = tree.addMove(id, u)!!; tree = t; id = n }
        return tree to id
    }

    @Test fun aBoardComesBackAsItWasLeftWithItsSideLinesAndNotes() = runBlocking {
        val store = RecentAnalyses(MemKv())
        var (tree, at) = line("e2e4", "e7e5", "g1f3")
        val side = tree.addMove(tree.nodes.getValue(at).parentId!!, "f2f4")!!
        tree = side.first.annotate(side.second, "The King's Gambit")
        store.put(SavedAnalysis("a", tree, at, whiteBelow = false, white = "me", black = "you", savedAt = 5))
        val back = store.all().single()
        assertEquals(tree, back.tree)
        assertEquals(at, back.at)
        assertFalse(back.whiteBelow)
        assertEquals("The King's Gambit", back.tree.nodes.getValue(side.second).comment)
        assertEquals("me", back.white)
    }

    @Test fun theSameBoardKeepsOnePlaceAndOnlyTheLastTenStay() = runBlocking {
        val store = RecentAnalyses(MemKv())
        val (tree, at) = line("d2d4")
        for (i in 1..12) store.put(SavedAnalysis("b$i", tree, at, savedAt = i.toLong()))
        store.put(SavedAnalysis("b5", tree, ROOT_ID, savedAt = 99))
        val all = store.all()
        assertEquals(RecentAnalyses.MAX, all.size)
        assertEquals("b5", all.first().id)
        assertEquals(1, all.count { it.id == "b5" })
        assertEquals(listOf("b12", "b11", "b10", "b9", "b8", "b7", "b6", "b4", "b3"), all.drop(1).map { it.id })
        store.remove("b5")
        assertEquals(RecentAnalyses.MAX - 1, store.all().size)
    }

    @Test fun anEmptyStartingBoardIsNotKept() {
        assertFalse(RecentAnalyses.worthKeeping(GameTree.create()))
        assertTrue(RecentAnalyses.worthKeeping(line("e2e4").first))
        assertTrue(RecentAnalyses.worthKeeping(GameTree.create("4k3/8/8/8/8/8/8/4K2R w K - 0 1")))
    }

    @Test fun theOpenMarkIsKeptUntilBack() = runBlocking {
        val store = RecentAnalyses(MemKv())
        assertFalse(store.wasOpen())
        store.setOpen(true); assertTrue(store.wasOpen())
        store.setOpen(false); assertFalse(store.wasOpen())
    }
}
