package wrklabs.chess.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

/** A puzzle from the bundled set: the position before the opponent's move, and the line that follows it. */
data class Puzzle(
    val id: String,
    val seq: Int,
    val level: String,
    val fen: String,
    /** The opponent's move first, then yours, then theirs, and so on, ending on yours. */
    val moves: List<String>,
    val rating: Int,
    val themes: String,
    val gameUrl: String,
) {
    /** How many moves you make. */
    val yourMoves: Int get() = moves.size / 2

    companion object {
        /** One row of the bundled file: Seq,Level,PuzzleId,FEN,Moves,Rating,Themes,GameUrl. Null when it isn't one. */
        fun parse(line: String): Puzzle? {
            val f = line.trim().split(',')
            if (f.size < 8) return null
            val moves = f[4].split(' ').filter { it.isNotEmpty() }
            val seq = f[0].toIntOrNull() ?: return null
            val rating = f[5].toIntOrNull() ?: return null
            if (moves.size < 2) return null
            return Puzzle(id = f[2], seq = seq, level = f[1], fen = f[3], moves = moves, rating = rating, themes = f[6], gameUrl = f[7])
        }
    }
}

/** A puzzle as it comes up: new (box 0) or one of the ones due again. */
data class PuzzleCard(val puzzle: Puzzle, val box: Int, val isNew: Boolean)

data class PuzzleSummary(val total: Int, val due: Int, val learned: Int, /** Never tried yet. */ val fresh: Int = 0, /** Done today, toward the daily goal. */ val today: Int = 0)

class PuzzleRepository(private val dbHelper: AppDatabaseHelper, private val context: Context) {

    companion object {
        private const val ASSET = "puzzles.csv"
        /** Which bundled set the table holds; a larger set in a new version of the app is loaded over it. */
        private const val SET = 2
        private const val SET_KEY = "puzzles.set"

        fun cardId(puzzleId: String) = "puzzle#$puzzleId"

        private fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /**
     * Loads the bundled set the first time, and again when the app brings a new one. Puzzles keep their ids from set to
     * set, so what was practised carries over; a puzzle already here is written again (its level may have changed).
     */
    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val loaded = db.rawQuery("SELECT value FROM kv WHERE key = ?", arrayOf(SET_KEY)).use { if (it.moveToNext()) it.getString(0).toIntOrNull() else null }
        val has = db.rawQuery("SELECT count(*) FROM puzzle", null).use { it.moveToNext() && it.getInt(0) > 0 }
        // The first set was loaded before the set had a number.
        if ((loaded ?: if (has) 1 else 0) >= SET) return@withContext
        val puzzles = context.assets.open(ASSET).bufferedReader().useLines { lines -> lines.drop(1).mapNotNull(Puzzle::parse).toList() }
        db.beginTransaction()
        try {
            for (p in puzzles) {
                db.insertWithOnConflict("puzzle", null, ContentValues().apply {
                    put("id", p.id); put("seq", p.seq); put("level", p.level); put("fen", p.fen); put("moves", p.moves.joinToString(" "))
                    put("rating", p.rating); put("themes", p.themes); put("game_url", p.gameUrl)
                }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.insertWithOnConflict("kv", null, ContentValues().apply { put("key", SET_KEY); put("value", SET.toString()) }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * A set: the puzzles due again (soonest first) and the ones never tried (nearest [near] first), one of each in turn,
     * [size] of them (0: all, for an endless set) with [newShare] percent new.
     */
    suspend fun session(
        size: Int = 50, newShare: Int = 50,
        now: Long = System.currentTimeMillis(),
        /** New puzzles come nearest this rating first (yours); null keeps the set's order. */
        near: Int? = null,
    ): List<PuzzleCard> = withContext(Dispatchers.IO) {
        ensureSeeded()
        val db = dbHelper.readableDatabase
        val due = db.rawQuery(
            """
            SELECT p.id, p.seq, p.level, p.fen, p.moves, p.rating, p.themes, p.game_url, c.box
            FROM card c JOIN puzzle p ON c.id = 'puzzle#' || p.id
            WHERE c.kind = 'puzzle' AND c.due <= ?
            ORDER BY c.due ASC, p.seq ASC
            """.trimIndent(),
            arrayOf(now.toString()),
        ).use { buildList { while (it.moveToNext()) add(read(it, isNew = false)) } }
        val fresh = db.rawQuery(
            """
            SELECT p.id, p.seq, p.level, p.fen, p.moves, p.rating, p.themes, p.game_url, 0 AS box
            FROM puzzle p LEFT JOIN card c ON c.id = 'puzzle#' || p.id
            WHERE c.id IS NULL
            ORDER BY ${if (near != null) "abs(p.rating - $near) ASC, " else ""}p.seq ASC
            ${if (size > 0) "LIMIT $size" else ""}
            """.trimIndent(),
            emptyArray(),
        ).use { buildList { while (it.moveToNext()) add(read(it, isNew = true)) } }
        wrklabs.chess.settings.pick(due, fresh, size, newShare)
    }

    /** Every puzzle of the set, with its card once it has been tried, in the set's order: for the list. */
    suspend fun library(): List<PuzzleEntry> = withContext(Dispatchers.IO) {
        ensureSeeded()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT p.id, p.seq, p.level, p.fen, p.moves, p.rating, p.themes, p.game_url, c.box, c.due, c.last, c.id IS NOT NULL
            FROM puzzle p LEFT JOIN card c ON c.id = 'puzzle#' || p.id
            ORDER BY p.seq ASC
            """.trimIndent(),
            emptyArray(),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val puzzle = Puzzle(
                        id = c.getString(0), seq = c.getInt(1), level = c.getString(2), fen = c.getString(3),
                        moves = c.getString(4).split(' ').filter { it.isNotEmpty() }, rating = c.getInt(5), themes = c.getString(6), gameUrl = c.getString(7),
                    )
                    val carded = c.getInt(11) == 1
                    add(PuzzleEntry(puzzle, carded, if (carded) c.getInt(8) else 0, if (carded) c.getLong(9) else 0L, if (carded && !c.isNull(10)) c.getLong(10) else null))
                }
            }
        }
    }

    suspend fun summary(now: Long = System.currentTimeMillis()): PuzzleSummary = withContext(Dispatchers.IO) {
        ensureSeeded()
        val db = dbHelper.readableDatabase
        val total = db.rawQuery("SELECT count(*) FROM puzzle", null).use { if (it.moveToNext()) it.getInt(0) else 0 }
        val back = db.rawQuery("SELECT count(*) FROM card WHERE kind = 'puzzle' AND due <= ?", arrayOf(now.toString())).use { if (it.moveToNext()) it.getInt(0) else 0 }
        val learned = db.rawQuery("SELECT count(*) FROM card WHERE kind = 'puzzle' AND box >= 4", null).use { if (it.moveToNext()) it.getInt(0) else 0 }
        val seen = db.rawQuery("SELECT count(*) FROM card WHERE kind = 'puzzle'", null).use { if (it.moveToNext()) it.getInt(0) else 0 }
        PuzzleSummary(total = total, due = back, learned = learned, fresh = maxOf(0, total - seen), today = countToday(db, "puzzle", now))
    }

    private fun read(c: Cursor, isNew: Boolean) = PuzzleCard(
        Puzzle(
            id = c.getString(0), seq = c.getInt(1), level = c.getString(2), fen = c.getString(3),
            moves = c.getString(4).split(' ').filter { it.isNotEmpty() }, rating = c.getInt(5), themes = c.getString(6), gameUrl = c.getString(7),
        ),
        box = c.getInt(8), isNew = isNew,
    )
}
