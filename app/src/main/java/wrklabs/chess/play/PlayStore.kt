package wrklabs.chess.play

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import wrklabs.chess.db.KeyValue
import wrklabs.chess.importer.ImportedGame

/** Where the games played here are kept: the imported table, as source [PlayStore.SOURCE]. */
interface PlayedGames {
    /** Every game played here, newest first, read for the list (without its PGN). */
    suspend fun played(): List<ImportedGame>
    suspend fun putPlayed(g: ImportedGame)
    suspend fun clearPlayed()
}

/** A game in progress, as kept between launches so it can be continued. */
@Serializable
data class PlayRecord(
    val startFen: String,
    val ucis: List<String>,
    val userWhite: Boolean,
    val botElo: Int,
    val userElo: Int,
    val startedAt: Long,
    val takebacks: Int = 0,
    val hints: Int = 0,
    /** Whether the level moves with the result of this game. */
    val auto: Boolean = false,
    /** The opening Maia keeps to, by its [Prep.key]. */
    val prep: String? = null,
)

/** How one finished game went for the user. [result] is "win", "loss" or "draw". */
@Serializable
data class PlayResult(val at: Long, val botElo: Int, val userElo: Int, val result: String, val userWhite: Boolean, val hints: Int = 0, val takebacks: Int = 0, val prep: String? = null,
    /** Whether it moved your rating, and to what. */
    val rated: Boolean = false, val ratingAfter: Int? = null)

/** What Play remembers: the game in progress, how past games went, and the finished games for the list. */
class PlayStore(private val kv: KeyValue, private val shelf: PlayedGames? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _gamesChanged = MutableStateFlow(0)
    /** Counts every finished game added, so the Games list knows to look again. */
    val gamesChanged: StateFlow<Int> = _gamesChanged.asStateFlow()

    suspend fun active(): PlayRecord? = kv.get(ACTIVE)?.let { runCatching { json.decodeFromString(PlayRecord.serializer(), it) }.getOrNull() }
    suspend fun saveActive(r: PlayRecord) = kv.set(ACTIVE, json.encodeToString(PlayRecord.serializer(), r))
    suspend fun clearActive() = kv.remove(ACTIVE)

    suspend fun results(): List<PlayResult> = kv.get(RESULTS)?.let { runCatching { json.decodeFromString(ListSerializer(PlayResult.serializer()), it) }.getOrNull() }.orEmpty()
    suspend fun addResult(r: PlayResult) = kv.set(RESULTS, json.encodeToString(ListSerializer(PlayResult.serializer()), (results() + r).takeLast(MAX_RESULTS)))

    /** Forgets everything (for tests, and a future "reset my record"). */
    suspend fun clearAll() { listOf(ACTIVE, RESULTS, LEVEL, SEEN).forEach { kv.remove(it) }; shelf?.clearPlayed() }


    /** How often each line of each prep has come up, by prep key and then node id, so Maia can steer to the ones met least. */
    suspend fun seen(prep: String): Map<String, Int> = allSeen()[prep].orEmpty()
    suspend fun markSeen(prep: String, node: String) {
        val all = allSeen().toMutableMap()
        val mine = all[prep].orEmpty().toMutableMap()
        mine[node] = (mine[node] ?: 0) + 1
        all[prep] = mine
        kv.set(SEEN, json.encodeToString(SEEN_SERIALIZER, all))
    }
    private suspend fun allSeen(): Map<String, Map<String, Int>> = kv.get(SEEN)?.let { runCatching { json.decodeFromString(SEEN_SERIALIZER, it) }.getOrNull() }.orEmpty()

    /** The games played here, every one of them: they are rows of the imported table, not a list kept in kv. */
    suspend fun games(): List<ImportedGame> = shelf?.played().orEmpty()
    suspend fun addGame(g: ImportedGame) {
        shelf?.putPlayed(g)
        _gamesChanged.value++
    }

    companion object {
        private const val ACTIVE = "play.active.v1"
        private const val RESULTS = "play.results.v1"
        private const val LEVEL = "play.level.v1"
        /** Until database version 7 the games played here were a JSON list under this key, the newest 500. */
        const val OLD_GAMES = "play.games.v1"
        /** Their source in the imported table. */
        const val SOURCE = "play"
        private const val SEEN = "play.prep.seen.v1"
        private val SEEN_SERIALIZER = kotlinx.serialization.serializer<Map<String, Map<String, Int>>>()
        const val MAX_RESULTS = 200

        /** "W3 L2 D1" for the latest [n] results. */
        fun record(results: List<PlayResult>, n: Int = 10): String {
            val last = results.takeLast(n)
            val w = last.count { it.result == "win" }; val l = last.count { it.result == "loss" }; val d = last.count { it.result == "draw" }
            return "W$w L$l D$d"
        }
    }
}
