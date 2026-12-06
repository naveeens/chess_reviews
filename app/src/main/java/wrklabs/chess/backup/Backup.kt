package wrklabs.chess.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import wrklabs.chess.db.AppDatabaseHelper
import wrklabs.chess.training.CustomLessons
import wrklabs.chess.training.LessonLibrary
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a backup holds, from its manifest. */
data class BackupInfo(val platform: String, val exportedAt: Long, val dbVersion: Int, val games: Int, val cards: Int, val lessons: Int)

/**
 * Everything the app keeps, in one zip that the desktop app and the Android app both write and read: the database (games,
 * reviews, mistakes and puzzles with their cards, notes, games against Maia), the settings, and the opening lines you saved.
 * Importing one replaces what is here; what was here is kept first, in [previous], so it can be put back.
 *
 * The same file in both apps.
 */
object Backup {
    const val FORMAT = 1
    private const val APP = "chess-reviews"
    private const val MANIFEST = "manifest.json"
    private const val SETTINGS = "settings.json"
    private const val DB = "chess_reviews.db"
    private const val WAL = "chess_reviews.db-wal"
    private const val LESSONS = "lessons/"
    private val lessonName = Regex("""my-[A-Za-z0-9._-]{1,80}\.pgn""")

    /**
     * The tables each database version added, so a backup from a newer app can still be read by an older one: a version
     * this app doesn't have only added tables it never reads, and they are dropped. A version not listed can't be read.
     */
    private val ADDED_TABLES = mapOf(5 to listOf("answer"), 6 to listOf("imported"), 7 to emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    /** The data as it was before the last import, kept so the import can be undone. */
    fun previous(context: Context) = File(context.filesDir, "backups/before-import.zip")

    fun suggestedName(now: Long = System.currentTimeMillis()): String =
        "chess-reviews-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))}.zip"

    /** Writes the backup to [out]. Call off the main thread. */
    fun export(context: Context, platform: String, settings: Map<String, Any>, out: OutputStream): BackupInfo {
        val db = AppDatabaseHelper.getInstance(context).writableDatabase
        // Everything written so far into the main file, so the file alone is the whole database.
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        val games = count(db, "game")
        val cards = count(db, "card")
        val dbFile = context.getDatabasePath(AppDatabaseHelper.DATABASE_NAME)
        val lessons = lessonFiles(context)
        val info = BackupInfo(platform, System.currentTimeMillis(), AppDatabaseHelper.DATABASE_VERSION, games, cards, lessons.size)
        ZipOutputStream(out.buffered()).use { zip ->
            fun put(name: String, write: (OutputStream) -> Unit) { zip.putNextEntry(ZipEntry(name)); write(zip); zip.closeEntry() }
            put(MANIFEST) { it.write(manifest(info).toString().toByteArray()) }
            put(SETTINGS) { it.write(settingsJson(settings).toString().toByteArray()) }
            put(DB) { o -> dbFile.inputStream().use { it.copyTo(o) } }
            // Whatever was written while the file was copied: SQLite reads it back into the database on opening.
            val wal = File(dbFile.path + "-wal")
            if (wal.length() > 0) put(WAL) { o -> wal.inputStream().use { it.copyTo(o) } }
            for (f in lessons) put(LESSONS + f.name) { o -> f.inputStream().use { it.copyTo(o) } }
        }
        return info
    }

    /** A backup read and checked, ready to be put in place with [apply]. */
    class Staged internal constructor(val info: BackupInfo, internal val dir: File, internal val settings: Map<String, Any>) {
        fun discard() { dir.deleteRecursively() }
    }

    /**
     * Unpacks [input] and checks it: a backup of this app, its database readable here (one from a newer app has the
     * tables this one doesn't know dropped). Nothing here is changed yet. Throws [IllegalArgumentException] with a
     * message to show when it can't be used. Call off the main thread.
     */
    fun stage(context: Context, input: InputStream): Staged {
        val dir = File(context.filesDir, "import-tmp").apply { deleteRecursively(); mkdirs() }
        try {
            var manifest: JsonObject? = null
            var settings: Map<String, Any> = emptyMap()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    when {
                        e.isDirectory -> {}
                        name == MANIFEST -> manifest = runCatching { json.parseToJsonElement(zip.readBytes().decodeToString()).jsonObject }.getOrNull()
                        name == SETTINGS -> settings = runCatching { readSettings(zip.readBytes().decodeToString()) }.getOrDefault(emptyMap())
                        name == DB || name == WAL -> File(dir, name).outputStream().use { zip.copyTo(it) }
                        // Only saved lines by their own kind of name: nothing in a zip can write anywhere else.
                        name.startsWith(LESSONS) && lessonName.matches(name.removePrefix(LESSONS)) ->
                            File(dir, name).apply { parentFile?.mkdirs() }.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
            val m = manifest ?: throw IllegalArgumentException("That isn't a Chess Reviews backup.")
            if (m["app"]?.jsonPrimitive?.content != APP) throw IllegalArgumentException("That isn't a Chess Reviews backup.")
            if ((m["format"]?.jsonPrimitive?.intOrNull ?: 0) > FORMAT) throw IllegalArgumentException("That backup was made by a newer version of the app. Update this one first.")
            val dbFile = File(dir, DB)
            if (!dbFile.exists()) throw IllegalArgumentException("That backup has no database in it.")
            val (games, cards) = prepareDatabase(dbFile)
            val lessons = File(dir, LESSONS).listFiles().orEmpty().size
            val info = BackupInfo(
                platform = m["platform"]?.jsonPrimitive?.content ?: "?",
                exportedAt = m["exported"]?.jsonPrimitive?.longOrNull ?: 0L,
                dbVersion = m["db"]?.jsonPrimitive?.intOrNull ?: 0,
                games = games, cards = cards, lessons = lessons,
            )
            return Staged(info, dir, settings)
        } catch (e: Exception) {
            dir.deleteRecursively()
            if (e is IllegalArgumentException) throw e
            throw IllegalArgumentException("That backup couldn't be read: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    /**
     * Puts a staged backup in place of what is here, keeping what was here in [previous] first. The database is closed
     * for it, so the app should restart right after. [restoreSettings] writes the backup's settings.
     */
    fun apply(context: Context, staged: Staged, platform: String, currentSettings: Map<String, Any>, restoreSettings: (Map<String, Any>) -> Unit) {
        // What is here now, first, so the import can be undone.
        val keep = previous(context).apply { parentFile?.mkdirs() }
        val tmp = File(keep.path + ".tmp")
        tmp.outputStream().use { export(context, platform, currentSettings, it) }
        tmp.renameTo(keep)

        AppDatabaseHelper.getInstance(context).close()
        val target = context.getDatabasePath(AppDatabaseHelper.DATABASE_NAME)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) File(target.path + suffix).delete()
        File(staged.dir, DB).copyTo(target, overwrite = true)

        val lessonDir = File(context.filesDir, "lessons").apply { mkdirs() }
        lessonFiles(context).forEach { it.delete() }
        File(staged.dir, LESSONS).listFiles().orEmpty().forEach { it.copyTo(File(lessonDir, it.name), overwrite = true) }
        LessonLibrary.invalidate()

        if (staged.settings.isNotEmpty()) restoreSettings(staged.settings)
        staged.discard()
    }

    /** Checks the unpacked database and makes it one this app opens: returns its games and cards. */
    private fun prepareDatabase(file: File): Pair<Int, Int> {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
            if (!tables.containsAll(listOf("kv", "game", "move", "card"))) throw IllegalArgumentException("That backup's database is missing its tables.")
            val mine = AppDatabaseHelper.DATABASE_VERSION
            val theirs = db.version
            if (theirs > mine) {
                for (v in mine + 1..theirs) {
                    val added = ADDED_TABLES[v] ?: throw IllegalArgumentException("That backup was made by a newer version of the app. Update this one first.")
                    added.forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
                }
                db.version = mine
            }
            val games = count(db, "game")
            val cards = count(db, "card")
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            return games to cards
        } finally {
            db.close()
            File(file.path + "-wal").delete()
            File(file.path + "-shm").delete()
        }
    }

    private fun count(db: SQLiteDatabase, table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    private fun lessonFiles(context: Context): List<File> =
        File(context.filesDir, "lessons").listFiles { f -> CustomLessons.isCustom(f.name) && f.name.endsWith(".pgn") }.orEmpty().sortedBy { it.name }

    private fun manifest(info: BackupInfo) = buildJsonObject {
        put("app", APP); put("format", FORMAT); put("platform", info.platform); put("exported", info.exportedAt); put("db", info.dbVersion)
        put("games", info.games); put("cards", info.cards); put("lessons", info.lessons)
    }

    private fun settingsJson(settings: Map<String, Any>) = JsonObject(settings.mapValues { (_, v) ->
        when (v) { is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }
    })

    /** Settings as their types: true/false, a whole number, or text. */
    internal fun readSettings(text: String): Map<String, Any> = json.parseToJsonElement(text).jsonObject.mapNotNull { (k, e) ->
        val p = e as? JsonPrimitive ?: return@mapNotNull null
        val v: Any = when {
            p.isString -> p.content
            p.booleanOrNull != null -> p.booleanOrNull!!
            p.intOrNull != null -> p.int
            else -> return@mapNotNull null
        }
        k to v
    }.toMap()
}
