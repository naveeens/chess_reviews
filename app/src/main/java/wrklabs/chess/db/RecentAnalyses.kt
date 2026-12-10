package wrklabs.chess.db

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.ROOT_ID

/**
 * An analysis board as it was left: every move and side line with their notes, the move on show and which way the board faced,
 * and the names of the game it came from. Saved as it changes, so a phone that clears the app away loses nothing.
 */
@Serializable
data class SavedAnalysis(
    val id: String,
    val tree: GameTree,
    val at: String = ROOT_ID,
    val whiteBelow: Boolean = true,
    /** Moves the engine added to show a line, still taken away once you leave them. */
    val engineIds: Set<String> = emptySet(),
    val white: String? = null,
    val black: String? = null,
    val whiteRating: Int? = null,
    val blackRating: Int? = null,
    val result: String? = null,
    val savedAt: Long = 0,
) {
    /** The position on show. */
    val fen: String get() = (tree.nodes[at] ?: tree.nodes.getValue(ROOT_ID)).fen
}

/** The last [MAX] analysis boards, newest first, and whether the board was open when the app last went away. */
class RecentAnalyses(private val kv: KeyValue) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SavedAnalysis.serializer())

    suspend fun all(): List<SavedAnalysis> =
        kv.get(KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    /** Keeps [a] first, in place of an earlier save of the same board; the oldest falls off past [MAX]. */
    suspend fun put(a: SavedAnalysis) = lock.withLock {
        kv.set(KEY, json.encodeToString(serializer, (listOf(a) + all().filter { it.id != a.id }).take(MAX)))
    }

    suspend fun remove(id: String) = lock.withLock {
        val left = all().filter { it.id != id }
        if (left.isEmpty()) kv.remove(KEY) else kv.set(KEY, json.encodeToString(serializer, left))
    }

    /** The board is on screen (or was closed with back): on reopening the app it comes back only if it was. */
    suspend fun setOpen(open: Boolean) = if (open) kv.set(OPEN_KEY, "1") else kv.remove(OPEN_KEY)

    suspend fun wasOpen(): Boolean = kv.get(OPEN_KEY) != null

    companion object {
        const val KEY = "analysis.recent.v1"
        const val OPEN_KEY = "analysis.open"
        const val MAX = 10

        /** An empty board at the start with nothing written on it isn't worth a place in the list. */
        fun worthKeeping(tree: GameTree): Boolean {
            val root = tree.nodes[ROOT_ID] ?: return false
            return tree.nodes.size > 1 || root.fen != ChessBoard.DEFAULT_FEN || !root.comment.isNullOrBlank()
        }
    }
}
