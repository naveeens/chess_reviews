package wrklabs.chess.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import wrklabs.chess.importer.ImportedGame

/** The games brought in from Chess.com and Lichess, a row each: a new game is one insert, not the whole list written again. */
class ImportedRepository(private val dbHelper: AppDatabaseHelper) : wrklabs.chess.play.PlayedGames {

    /**
     * Every game, for the list: without its PGN, which is most of what is held and only needed once a game is opened
     * ([pgn] reads it then). Each says how many moves it lasted instead.
     */
    suspend fun all(): List<ImportedGame> = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.query("imported", LIST_COLUMNS, null, null, null, null, "date DESC").use { c ->
            buildList { while (c.moveToNext()) add(read(c)) }
        }
    }

    /** The newest [n] games of these [sources]: enough for the home page while the rest are read. */
    suspend fun recent(sources: Collection<String>, n: Int): List<ImportedGame> = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext emptyList()
        dbHelper.readableDatabase.query("imported", LIST_COLUMNS, "source IN (${sources.joinToString { "?" }})", sources.toTypedArray(), null, null, "date DESC", "$n").use { c ->
            buildList { while (c.moveToNext()) add(read(c)) }
        }
    }

    /** How many games of these [sources] are held, without reading them. */
    suspend fun count(sources: Collection<String>): Int = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext 0
        android.database.DatabaseUtils.queryNumEntries(dbHelper.readableDatabase, "imported", "source IN (${sources.joinToString { "?" }})", sources.toTypedArray()).toInt()
    }

    override suspend fun played(): List<ImportedGame> = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.query("imported", LIST_COLUMNS, "source = ?", arrayOf(wrklabs.chess.play.PlayStore.SOURCE), null, null, "date DESC").use { c ->
            buildList { while (c.moveToNext()) add(read(c)) }
        }
    }

    override suspend fun putPlayed(g: ImportedGame) = put(listOf(g))

    override suspend fun clearPlayed() { withContext(Dispatchers.IO) { dbHelper.writableDatabase.delete("imported", "source = ?", arrayOf(wrklabs.chess.play.PlayStore.SOURCE)) } }

    /** A game's PGN, for a game read for the list without it; null when it isn't held. */
    suspend fun pgn(key: String): String? = withContext(Dispatchers.IO) { pgnNow(key) }

    /** The same, on the calling thread: one row by its key, quick enough for opening a game. */
    fun pgnNow(key: String): String? =
        dbHelper.readableDatabase.query("imported", arrayOf("pgn"), "key = ?", arrayOf(key), null, null, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Adds games, or replaces ones already held with the same key, in one transaction. */
    suspend fun put(games: Collection<ImportedGame>) = withContext(Dispatchers.IO) {
        // A game read for the list has no PGN: written back, it would lose the one held.
        val whole = games.filter { it.pgn.isNotEmpty() }
        if (whole.isEmpty()) return@withContext
        insert(dbHelper.writableDatabase, whole)
    }

    suspend fun delete(keys: Collection<String>) = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            keys.forEach { db.delete("imported", "key = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun read(c: Cursor) = ImportedGame(
        key = c.getString(c.getColumnIndexOrThrow("key")),
        source = c.getString(c.getColumnIndexOrThrow("source")),
        white = c.getString(c.getColumnIndexOrThrow("white")),
        black = c.getString(c.getColumnIndexOrThrow("black")),
        whiteRating = c.getColumnIndexOrThrow("white_rating").let { if (c.isNull(it)) null else c.getInt(it) },
        blackRating = c.getColumnIndexOrThrow("black_rating").let { if (c.isNull(it)) null else c.getInt(it) },
        result = c.getString(c.getColumnIndexOrThrow("result")),
        timeClass = c.getString(c.getColumnIndexOrThrow("time_class")),
        pgn = c.getColumnIndex("pgn").let { if (it < 0) "" else c.getString(it) },
        date = c.getLong(c.getColumnIndexOrThrow("date")),
        moves = c.getColumnIndex("moves").let { if (it < 0 || c.isNull(it)) null else c.getInt(it) },
    )

    companion object {
        /** What the list reads of a game: all but the PGN. */
        private val LIST_COLUMNS = arrayOf("key", "source", "white", "black", "white_rating", "black_rating", "result", "time_class", "date", "moves")

        /** Part of the upgrade to version 7: the games played against Maia, a JSON list in kv until then, become rows too. */
        fun moveMaiaFromKv(db: SQLiteDatabase) {
            val key = wrklabs.chess.play.PlayStore.OLD_GAMES
            val text = db.query("kv", arrayOf("value"), "key = ?", arrayOf(key), null, null, null).use { if (it.moveToFirst()) it.getString(0) else null } ?: return
            val games = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(ImportedGame.serializer()), text) }.getOrNull().orEmpty()
            insert(db, games)
            db.delete("kv", "key = ?", arrayOf(key))
        }

        /** Part of the upgrade to version 7: each game's number of moves, counted once from its PGN. */
        fun fillMoves(db: SQLiteDatabase) {
            val counts = db.query("imported", arrayOf("key", "pgn"), "moves IS NULL", null, null, null, null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0) to wrklabs.chess.ui.countMoves(c.getString(1))) }
            }
            val v = ContentValues()
            for ((key, n) in counts) { v.clear(); v.put("moves", n); db.update("imported", v, "key = ?", arrayOf(key)) }
        }

        private const val CHUNKS_KEY = "games.imported.v2.chunks"
        private const val CHUNK_PREFIX = "games.imported.v2."

        private fun insert(db: SQLiteDatabase, games: Collection<ImportedGame>) {
            db.beginTransaction()
            try {
                val v = ContentValues()
                for (g in games) {
                    v.clear()
                    v.put("key", g.key); v.put("source", g.source); v.put("white", g.white); v.put("black", g.black)
                    v.put("white_rating", g.whiteRating); v.put("black_rating", g.blackRating)
                    v.put("result", g.result); v.put("time_class", g.timeClass); v.put("pgn", g.pgn); v.put("date", g.date)
                    v.put("moves", g.moves ?: wrklabs.chess.ui.countMoves(g.pgn))
                    db.insertWithOnConflict("imported", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }

        /** Part of the upgrade to version 6: the games kept as JSON chunks in kv become rows, and the chunks go. */
        fun moveFromKv(db: SQLiteDatabase) {
            val json = Json { ignoreUnknownKeys = true }
            val serializer = ListSerializer(ImportedGame.serializer())
            db.query("kv", arrayOf("value"), "key LIKE ? AND key != ?", arrayOf("$CHUNK_PREFIX%", CHUNKS_KEY), null, null, null).use { c ->
                while (c.moveToNext()) {
                    val games = runCatching { json.decodeFromString(serializer, c.getString(0)) }.getOrNull() ?: continue
                    insert(db, games)
                }
            }
            db.delete("kv", "key LIKE ?", arrayOf("$CHUNK_PREFIX%"))
        }
    }
}
