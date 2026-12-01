/*
 * Copyright (C) bijoyv9 and contributors (Rookahead, https://github.com/rookahead/rookahead)
 * Copyright (C) 2026 naveen s
 *
 * Storage for the mistake puzzles derived from Rookahead's src/lib/mistakes.ts.
 * SPDX-License-Identifier: GPL-3.0-or-later. See NOTICE.
 */
package wrklabs.chess.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MistakeCardPuzzle(
    val id: String,
    val gameKey: String,
    val moveIndex: Int,
    val fen: String,
    val playedUci: String,
    val playedSan: String,
    val bestUci: String,
    val bestSan: String,
    val cls: String,
    val winBefore: Double,
    val winAfter: Double,
    val loss: Double,
    val opponent: String,
    val opening: String?,
    val box: Int,
    val due: Long,
    val reps: Int,
    val lapses: Int,
    /** The opponent's move that led to this position, when the game has it. */
    val prevUci: String? = null
)

class CardRepository(private val dbHelper: AppDatabaseHelper) {

    companion object {
        val INTERVAL_DAYS = intArrayOf(0, 1, 3, 7, 16, 35, 90)
        val MAX_BOX = INTERVAL_DAYS.size - 1
        const val DAY_MS = 86400000L
    }

    suspend fun getDueCards(now: Long = System.currentTimeMillis(), limit: Int = 20): List<MistakeCardPuzzle> = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        val list = mutableListOf<MistakeCardPuzzle>()

        val sql = """
            SELECT 
                c.id, c.box, c.due, c.reps, c.lapses,
                m.game_key, m.i, m.cls, m.win_before, m.win_after, m.fen, m.uci, m.san, m.best, m.best_san,
                g.opponent, g.opening_name, pm.uci AS prev_uci
            FROM card c
            JOIN move m ON m.game_key || '#' || m.i = c.id
            JOIN game g ON g.key = m.game_key
            LEFT JOIN move pm ON pm.game_key = m.game_key AND pm.i = m.i - 1
            WHERE c.due <= ?
              AND ((g.color = 'white' AND m.i % 2 = 1) OR (g.color = 'black' AND m.i % 2 = 0))
            ORDER BY c.due ASC, (m.win_before - m.win_after) DESC
            LIMIT ?
        """.trimIndent()

        db.rawQuery(sql, arrayOf(now.toString(), limit.toString())).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readCardPuzzle(cursor))
            }
        }

        // If there are fewer than limit due cards, fetch uncarded mistakes to introduce as new cards
        if (list.size < limit) {
            val needed = limit - list.size
            val freshSql = """
                SELECT 
                    m.game_key || '#' || m.i AS id, 0 AS box, ? AS due, 0 AS reps, 0 AS lapses,
                    m.game_key, m.i, m.cls, m.win_before, m.win_after, m.fen, m.uci, m.san, m.best, m.best_san,
                    g.opponent, g.opening_name, pm.uci AS prev_uci
                FROM move m
                JOIN game g ON g.key = m.game_key
                LEFT JOIN move pm ON pm.game_key = m.game_key AND pm.i = m.i - 1
                LEFT JOIN card c ON c.id = (m.game_key || '#' || m.i)
                WHERE c.id IS NULL
                  AND m.cls IN ('BLUNDER', 'MISTAKE', 'MISS', 'INACCURACY')
                  AND ((g.color = 'white' AND m.i % 2 = 1) OR (g.color = 'black' AND m.i % 2 = 0))
                  AND m.fen IS NOT NULL
                  AND m.best IS NOT NULL
                ORDER BY (m.win_before - m.win_after) DESC
                LIMIT ?
            """.trimIndent()

            db.rawQuery(freshSql, arrayOf(now.toString(), needed.toString())).use { cursor ->
                while (cursor.moveToNext()) {
                    list.add(readCardPuzzle(cursor))
                }
            }
        }

        list
    }

    /**
     * The moves with these ids ("gameKey#i") as cards, in the order given, due or not: a set picked elsewhere (Insights)
     * to practise now. Moves with no position or best move are left out.
     */
    suspend fun getCards(ids: List<String>, now: Long = System.currentTimeMillis()): List<MistakeCardPuzzle> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val db = dbHelper.readableDatabase
        val found = HashMap<String, MistakeCardPuzzle>()
        // In chunks, under SQLite's limit on bound values.
        for (chunk in ids.distinct().chunked(400)) {
            val sql = """
                SELECT
                    m.game_key || '#' || m.i AS id, coalesce(c.box, 0) AS box, coalesce(c.due, ?) AS due,
                    coalesce(c.reps, 0) AS reps, coalesce(c.lapses, 0) AS lapses,
                    m.game_key, m.i, m.cls, m.win_before, m.win_after, m.fen, m.uci, m.san, m.best, m.best_san,
                    g.opponent, g.opening_name, pm.uci AS prev_uci
                FROM move m
                JOIN game g ON g.key = m.game_key
                LEFT JOIN move pm ON pm.game_key = m.game_key AND pm.i = m.i - 1
                LEFT JOIN card c ON c.id = (m.game_key || '#' || m.i)
                WHERE (m.game_key || '#' || m.i) IN (${chunk.joinToString(",") { "?" }})
                  AND m.fen IS NOT NULL AND m.best IS NOT NULL
            """.trimIndent()
            db.rawQuery(sql, arrayOf(now.toString()) + chunk.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) readCardPuzzle(cursor).let { found[it.id] = it }
            }
        }
        ids.distinct().mapNotNull { found[it] }
    }

    suspend fun recordResult(id: String, solved: Boolean, now: Long = System.currentTimeMillis(), kind: String = "mistake") = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        var currentBox = 0
        var currentReps = 0
        var currentLapses = 0
        var added = now

        db.query("card", arrayOf("box", "reps", "lapses", "added"), "id = ?", arrayOf(id), null, null, null).use { cursor ->
            if (cursor.moveToNext()) {
                currentBox = cursor.getInt(0)
                currentReps = cursor.getInt(1)
                currentLapses = cursor.getInt(2)
                added = cursor.getLong(3)
            }
        }

        val newBox = if (solved) {
            minOf(MAX_BOX, currentBox + 1)
        } else {
            maxOf(0, currentBox - 2)
        }

        val newDue = if (solved) {
            now + INTERVAL_DAYS[newBox] * DAY_MS
        } else {
            now
        }

        val newReps = currentReps + 1
        val newLapses = if (solved) currentLapses else currentLapses + 1

        val values = ContentValues().apply {
            put("id", id)
            put("kind", kind)
            put("box", newBox)
            put("due", newDue)
            put("reps", newReps)
            put("lapses", newLapses)
            put("last", now)
            put("added", added)
        }

        db.insertWithOnConflict("card", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** The note written on a card or puzzle, or empty. */
    suspend fun note(id: String): String = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.query("note", arrayOf("text"), "id = ?", arrayOf(id), null, null, null).use { if (it.moveToNext()) it.getString(0) else "" }
    }

    /** Keeps [text] as the note on [id]; a blank note is removed. */
    suspend fun setNote(id: String, text: String, now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        if (text.isBlank()) db.delete("note", "id = ?", arrayOf(id))
        else db.insertWithOnConflict("note", null, ContentValues().apply { put("id", id); put("text", text); put("updated", now) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun getSummary(now: Long = System.currentTimeMillis()): CardSummary = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        // Every mistake of the user's own that can be practised, the practised ones due again now, and the ones learned.
        db.rawQuery(
            """
            SELECT
                count(*) AS total,
                coalesce(sum(case when c.id IS NOT NULL AND c.due <= ? then 1 else 0 end), 0) AS due,
                coalesce(sum(case when c.box >= 4 then 1 else 0 end), 0) AS mastered
            FROM move m
            JOIN game g ON g.key = m.game_key
            LEFT JOIN card c ON c.id = (m.game_key || '#' || m.i)
            WHERE m.cls IN ('BLUNDER', 'MISTAKE', 'MISS', 'INACCURACY')
              AND m.fen IS NOT NULL AND m.best IS NOT NULL
              AND ((g.color = 'white' AND m.i % 2 = 1) OR (g.color = 'black' AND m.i % 2 = 0))
            """.trimIndent(),
            arrayOf(now.toString()),
        ).use { cursor ->
            if (cursor.moveToNext()) CardSummary(total = cursor.getInt(0), due = cursor.getInt(1), mastered = cursor.getInt(2))
            else CardSummary(0, 0, 0)
        }
    }

    /** Every mistake of yours that can be practised, with its card when it has one: the list on Your mistakes. */
    suspend fun getLibrary(): List<MistakeEntry> = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT m.game_key || '#' || m.i, m.i, m.cls, m.phase, m.san, coalesce(m.best_san, m.best), m.win_before - m.win_after,
                   g.opponent, g.opening_name, g.ended_at, c.id IS NOT NULL, coalesce(c.box, 0), coalesce(c.due, 0), c.last, coalesce(c.reps, 0),
                   coalesce(c.lapses, 0)
            FROM move m
            JOIN game g ON g.key = m.game_key
            LEFT JOIN card c ON c.id = (m.game_key || '#' || m.i)
            WHERE m.cls IN ('BLUNDER', 'MISTAKE', 'MISS', 'INACCURACY')
              AND m.fen IS NOT NULL AND m.best IS NOT NULL
              AND ((g.color = 'white' AND m.i % 2 = 1) OR (g.color = 'black' AND m.i % 2 = 0))
            """.trimIndent(),
            emptyArray(),
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    MistakeEntry(
                        id = c.getString(0), moveIndex = c.getInt(1), cls = c.getString(2), phase = c.getString(3),
                        san = c.getString(4) ?: "", bestSan = c.getString(5) ?: "", loss = maxOf(0.0, c.getDouble(6)),
                        opponent = c.getString(7) ?: "", opening = c.getString(8), endedAt = c.getLong(9),
                        carded = c.getInt(10) != 0, box = c.getInt(11), due = c.getLong(12),
                        last = if (c.isNull(13)) null else c.getLong(13), reps = c.getInt(14), lapses = c.getInt(15),
                    )
                )
            }
        }
    }

    /** Opening positions you got wrong and are due again, oldest first. */
    suspend fun getDueLines(now: Long = System.currentTimeMillis(), limit: Int = 20): List<DueLine> = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.query("card", arrayOf("id", "box", "due", "lapses"), "kind = 'line' AND due <= ?", arrayOf(now.toString()), null, null, "due ASC", limit.toString()).use { c ->
            buildList { while (c.moveToNext()) add(DueLine(c.getString(0), c.getInt(1), c.getLong(2), c.getInt(3))) }
        }
    }

    suspend fun getLineSummary(now: Long = System.currentTimeMillis()): LineSummary = withContext(Dispatchers.IO) {
        dbHelper.readableDatabase.rawQuery(
            "SELECT count(*), coalesce(sum(case when due <= ? then 1 else 0 end), 0), coalesce(sum(case when box >= 4 then 1 else 0 end), 0) FROM card WHERE kind = 'line'",
            arrayOf(now.toString()),
        ).use { c -> if (c.moveToNext()) LineSummary(c.getInt(0), c.getInt(1), c.getInt(2)) else LineSummary(0, 0, 0) }
    }

    /**
     * A position from an opening lesson, got right or wrong at the first try. A wrong one makes a card that is due now;
     * a right one only counts toward a card that already exists, so lines you know never turn into cards.
     */
    suspend fun recordLine(id: String, solved: Boolean, now: Long = System.currentTimeMillis()) {
        if (solved) {
            val known = withContext(Dispatchers.IO) { dbHelper.readableDatabase.query("card", arrayOf("id"), "id = ?", arrayOf(id), null, null, null).use { it.moveToNext() } }
            if (!known) return
        }
        recordResult(id, solved, now, kind = "line")
    }

    private fun readCardPuzzle(cursor: Cursor): MistakeCardPuzzle {
        val winBefore = cursor.getDouble(cursor.getColumnIndexOrThrow("win_before"))
        val winAfter = cursor.getDouble(cursor.getColumnIndexOrThrow("win_after"))
        return MistakeCardPuzzle(
            id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
            gameKey = cursor.getString(cursor.getColumnIndexOrThrow("game_key")),
            moveIndex = cursor.getInt(cursor.getColumnIndexOrThrow("i")),
            fen = cursor.getString(cursor.getColumnIndexOrThrow("fen")),
            playedUci = cursor.getString(cursor.getColumnIndexOrThrow("uci")) ?: "",
            playedSan = cursor.getString(cursor.getColumnIndexOrThrow("san")) ?: "",
            bestUci = cursor.getString(cursor.getColumnIndexOrThrow("best")) ?: "",
            bestSan = cursor.getString(cursor.getColumnIndexOrThrow("best_san")) ?: cursor.getString(cursor.getColumnIndexOrThrow("best")) ?: "",
            cls = cursor.getString(cursor.getColumnIndexOrThrow("cls")),
            winBefore = winBefore,
            winAfter = winAfter,
            loss = maxOf(0.0, winBefore - winAfter),
            opponent = cursor.getString(cursor.getColumnIndexOrThrow("opponent")),
            opening = cursor.getString(cursor.getColumnIndexOrThrow("opening_name")),
            box = cursor.getInt(cursor.getColumnIndexOrThrow("box")),
            due = cursor.getLong(cursor.getColumnIndexOrThrow("due")),
            reps = cursor.getInt(cursor.getColumnIndexOrThrow("reps")),
            lapses = cursor.getInt(cursor.getColumnIndexOrThrow("lapses")),
            prevUci = cursor.getString(cursor.getColumnIndexOrThrow("prev_uci"))
        )
    }
}

data class CardSummary(
    val total: Int,
    val due: Int,
    val mastered: Int
)

data class DueLine(val id: String, val box: Int, val due: Long, val lapses: Int)

data class LineSummary(val total: Int, val due: Int, val learned: Int)
