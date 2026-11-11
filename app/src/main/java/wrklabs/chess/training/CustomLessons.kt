/*
 * Copyright (C) 2026 naveen s
 * SPDX-License-Identifier: GPL-3.0-or-later. See NOTICE.
 */
package wrklabs.chess.training

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wrklabs.chess.engine.PieceColor
import java.io.File

/** Lessons the user made: PGN files in the app's own storage, read next to the ones that ship with the app. */
object CustomLessons {
    const val PREFIX = "my-"

    private fun dir(context: Context) = File(context.applicationContext.filesDir, "lessons").apply { mkdirs() }

    fun isCustom(file: String) = file.startsWith(PREFIX)

    /** Files written by the user, oldest first, as (name, text). */
    fun read(context: Context): List<Pair<String, String>> =
        dir(context).listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".pgn") }.orEmpty().sortedBy { it.name }.map { it.name to it.readText() }

    /**
     * Checks [pgn] and keeps it as a lesson. [title] names the first chapter when given, and [side] is who the learner plays
     * in a chapter that does not say. Returns an error message, or null when it was saved.
     */
    suspend fun save(context: Context, pgn: String, title: String, side: PieceColor): String? = withContext(Dispatchers.IO) {
        val chapters = try { LessonPgn.parseAll(pgn) } catch (e: Exception) { return@withContext e.message ?: "That PGN could not be read." }
        if (chapters.isEmpty() || chapters.all { it.tree.nodes.size <= 1 }) return@withContext "No moves found in that."
        val text = chapters.filter { it.tree.nodes.size > 1 }.mapIndexed { i, c ->
            val headers = linkedMapOf<String, String>()
            headers["Event"] = (if (i == 0) title.trim().takeIf { it.isNotEmpty() } else null) ?: c.headers["Event"]?.takeIf { it != "?" && it.isNotBlank() } ?: "My lesson"
            headers["Result"] = "*"
            headers["Learn"] = c.headers["Learn"] ?: if (side == PieceColor.WHITE) "white" else "black"
            c.headers["FEN"]?.let { headers["SetUp"] = "1"; headers["FEN"] = it }
            c.tree.toPgn(headers)
        }.joinToString("\n\n")
        File(dir(context), "$PREFIX${System.currentTimeMillis()}.pgn").writeText(text + "\n")
        LessonLibrary.invalidate()
        null
    }

    suspend fun delete(context: Context, file: String) = withContext(Dispatchers.IO) {
        if (isCustom(file)) File(dir(context), file).delete()
        LessonLibrary.invalidate()
    }
}
