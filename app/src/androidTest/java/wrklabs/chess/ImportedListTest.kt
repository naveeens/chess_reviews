package wrklabs.chess

import android.content.ContentValues
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import wrklabs.chess.db.AppDatabaseHelper
import wrklabs.chess.db.ImportedRepository
import wrklabs.chess.importer.ImportedGame

/** The games list reads games without their PGN, with how many moves each lasted; the PGN is read by key when a game opens. */
@RunWith(AndroidJUnit4::class)
class ImportedListTest {
    private val pgn = "[Event \"Test\"]\n[White \"a\"]\n[Black \"b\"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 1-0\n"
    private fun game(key: String, date: Long, pgn: String = this.pgn) = ImportedGame(key, "lichess", "a", "b", 1500, 1500, "1-0", "blitz", pgn, date)

    @Before fun init() { Graph.init(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Test fun theListHasNoPgnButItsMovesAndThePgnComesByKey() = runBlocking {
        val repo = Graph.imported
        repo.delete(listOf("t-1", "t-2", "t-3"))
        repo.put(listOf(game("t-1", 1L), game("t-2", 2L)))
        val listed = repo.all().filter { it.key.startsWith("t-") }
        assertEquals(listOf("t-2", "t-1"), listed.map { it.key })
        assertTrue(listed.all { it.pgn.isEmpty() && it.moves == 3 })
        assertEquals(pgn, repo.pgn("t-1"))
        assertNull(repo.pgn("t-none"))
        // A listed game written back is left alone: its PGN is kept.
        repo.put(listed)
        assertEquals(pgn, repo.pgn("t-2"))
        repo.delete(listOf("t-1", "t-2"))
    }

    @Test fun theUpgradeCountsTheMovesOfGamesAlreadyHeld() = runBlocking {
        val db = AppDatabaseHelper.getInstance(InstrumentationRegistry.getInstrumentation().targetContext).writableDatabase
        db.insertWithOnConflict("imported", null, ContentValues().apply {
            put("key", "t-3"); put("source", "lichess"); put("white", "a"); put("black", "b"); put("result", "1-0")
            put("time_class", "blitz"); put("pgn", pgn); put("date", 3L); putNull("moves")
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        ImportedRepository.fillMoves(db)
        assertEquals(3, Graph.imported.all().first { it.key == "t-3" }.moves)
        Graph.imported.delete(listOf("t-3"))
    }

    @Test fun maiaGamesMoveFromKvToTheTableAndNewOnesGoThere() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = AppDatabaseHelper.getInstance(ctx).writableDatabase
        Graph.play.clearAll()
        // As kept until version 7: a JSON list in kv.
        val old = listOf(game("play:1", 10L).copy(source = "play"), game("play:2", 20L).copy(source = "play"))
        val json = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ImportedGame.serializer()), old)
        db.insertWithOnConflict("kv", null, ContentValues().apply { put("key", wrklabs.chess.play.PlayStore.OLD_GAMES); put("value", json) }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        ImportedRepository.moveMaiaFromKv(db)
        assertNull(Graph.kv.get(wrklabs.chess.play.PlayStore.OLD_GAMES))
        assertEquals(listOf("play:2", "play:1"), Graph.play.games().map { it.key })
        assertEquals(3, Graph.play.games().first().moves)
        assertEquals(pgn, Graph.imported.pgn("play:1"))
        // A new game goes to the table; clearing takes them all.
        Graph.play.addGame(game("play:3", 30L).copy(source = "play"))
        assertEquals(3, Graph.play.games().size)
        Graph.play.clearAll()
        assertTrue(Graph.play.games().isEmpty())
    }
}
