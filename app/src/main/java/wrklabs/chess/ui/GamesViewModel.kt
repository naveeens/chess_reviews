package wrklabs.chess.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import wrklabs.chess.Graph
import wrklabs.chess.importer.FetchException
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.importer.ArchiveMemory
import wrklabs.chess.importer.OnlineFetcher

/** A game in the list: what the site said about it, and how it fared in review if it has one. */
data class GameItem(
    val game: ImportedGame,
    /** The user's name on that site. */
    val me: String,
    val accuracy: Double?,
    val reviewed: Boolean,
) {
    val myColorIsWhite get() = !game.black.equals(me, ignoreCase = true)
    val opponent get() = if (myColorIsWhite) game.black else game.white
    val opponentRating get() = if (myColorIsWhite) game.blackRating else game.whiteRating
    val myRating get() = if (myColorIsWhite) game.whiteRating else game.blackRating
    /** How many full moves the game lasted, worked out from its PGN once. */
    val moves: Int by lazy { game.moves ?: countMoves(game.pgn) }
    /** False for a game that ended before a move was made (resigned or aborted at the start): there is nothing to review. */
    val played: Boolean get() = moves > 0
    /** Not reviewed yet, and has moves to review. */
    val toReview: Boolean get() = !reviewed && played

    /** "win", "loss" or "draw" for the user. */
    val outcome: String
        get() = when (game.result) {
            "1-0" -> if (myColorIsWhite) "win" else "loss"
            "0-1" -> if (myColorIsWhite) "loss" else "win"
            "1/2-1/2" -> "draw"
            else -> "draw"
        }
}

data class GamesUiState(
    val items: List<GameItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    /** False until we know what the list is: the saved copy has been read, or a fetch has finished. Until then, an empty list means nothing. */
    val ready: Boolean = false,
    /** What is searched, filtered and sorted. Kept while the app runs, not between launches. */
    val query: GameQuery = GameQuery(),
    /** False while only the newest few games are read, at startup: [items] is not every game yet, [total] is. */
    val complete: Boolean = false,
    /** How many games there are in all, known before they have all been read. */
    val total: Int = 0,
)

class GamesViewModel : ViewModel() {
    private val settings = Graph.settings
    private val kv = Graph.kv
    private val repo = Graph.games
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(GamesUiState())
    val state: StateFlow<GamesUiState> = _state.asStateFlow()

    private var users = settings.value.chesscomUser.trim() to settings.value.lichessUser.trim()
    /** Every game known, by key. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, ImportedGame>()
    /** Each reviewed game's accuracy, by key. */
    private var reviewed: Map<String, Double?> = emptyMap()
    private var fetchedOnce = false
    /** Every game held has been read, not only the newest few. */
    private var complete = false
    /** Until then, how many online games are held: counted, not read. */
    private var held: Int? = null

    init {
        viewModelScope.launch {
            // The home page shows the newest few at once; the rest are read after, which takes a while with thousands.
            val first = Graph.imported.recent(sources(), FIRST)
            if (first.isNotEmpty()) {
                first.forEach { known[it.key] = it }
                held = Graph.imported.count(sources())
                publish()
            }
            loadCache()
            complete = true
            publish()
            if (settings.value.hasAccounts) refresh()
        }
        // A game finished against Maia joins the list.
        viewModelScope.launch { Graph.play.gamesChanged.drop(1).collect { Graph.play.games().forEach { known[it.key] = it }; publish() } }
        // A review saved (by the batch, or a game opened) shows its accuracy in the list.
        viewModelScope.launch { wrklabs.chess.review.ReviewService.saved.collect { publish() } }
        viewModelScope.launch {
            settings.state.collect { s ->
                val now = s.chesscomUser.trim() to s.lichessUser.trim()
                if (now != users) {
                    val before = users
                    users = now
                    // Only the account that changed loses its games: taking one away leaves the other's alone.
                    val keep = keepAfterAccountChange(known.values, before, now).mapTo(HashSet()) { it.key }
                    val gone = known.keys.filter { it !in keep }
                    gone.forEach { known.remove(it) }
                    Graph.imported.delete(gone)
                    // What was remembered of a Chess.com archive goes with the games, or a name added back later would skip its months.
                    if (before.first != now.first) listOf(before.first, now.first).filter { it.isNotEmpty() }.forEach { kv.remove("$MEMORY_PREFIX${it.lowercase()}") }
                    fetchedOnce = false
                    publish()
                    if (s.hasAccounts) refresh()
                }
            }
        }
    }

    fun setQuery(change: GameQuery.() -> GameQuery) { _state.value = _state.value.let { it.copy(query = it.query.change()) } }

    /** Reads the review database again, so accuracies appear after a game is reviewed. */
    fun reload() {
        viewModelScope.launch { publish() }
    }

    /** Gets what's new from the sites: everything the first time, then only games newer than the newest one held. */
    fun refresh() {
        val (chesscom, lichess) = users
        if (chesscom.isEmpty() && lichess.isEmpty() || _state.value.loading) return
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch {
            val errors = mutableListOf<String>()
            fun newest(source: String) = known.values.filter { it.source == source }.maxOfOrNull { it.date } ?: 0L
            // Each month or hundred games shows up in the list as it arrives.
            // Each batch is kept as it comes: only the new games are written, so an interrupted import keeps what it got.
            val take = { batch: List<ImportedGame> ->
                batch.forEach { known[it.key] = it }
                viewModelScope.launch { Graph.imported.put(batch); publish() }
                Unit
            }
            val chesscomSince = newest("chesscom")
            val lichessSince = newest("lichess")
            val jobs = mutableListOf<suspend () -> Unit>()
            if (chesscom.isNotEmpty()) jobs += {
                // A name that is new to this phone has no memory yet; one with games already held was read in full by an older version.
                val memoryKey = "$MEMORY_PREFIX${chesscom.lowercase()}"
                val saved = kv.get(memoryKey)?.let { runCatching { json.decodeFromString(ArchiveMemory.serializer(), it) }.getOrNull() }
                // A memory with no games to go with it is stale (the list was emptied since): start the history again.
                val memory = if (chesscomSince > 0 && saved != null) saved else ArchiveMemory()
                runCatching { OnlineFetcher.fetchChesscomGames(chesscom, chesscomSince, memory, take) { kv.set(memoryKey, json.encodeToString(ArchiveMemory.serializer(), memory)) } }.onFailure { errors += message(it) }
            }
            if (lichess.isNotEmpty()) jobs += {
                runCatching { OnlineFetcher.fetchLichessGames(lichess, lichessSince, take) }.onFailure { errors += message(it) }
            }
            for (job in jobs) job()
            fetchedOnce = true
            publish()
            _state.value = _state.value.copy(loading = false, error = errors.firstOrNull())
        }
    }

    private fun message(e: Throwable) = (e as? FetchException)?.message ?: "Couldn't load your games."

    /** The games the list shows: the accounts given, and the games played here, which need none. */
    private fun sources() = listOfNotNull("chesscom".takeIf { users.first.isNotEmpty() }, "lichess".takeIf { users.second.isNotEmpty() }, wrklabs.chess.play.PlayStore.SOURCE)

    private suspend fun publish() {
        reviewed = repo.accuracies()
        val (chesscom, lichess) = users
        val shown = sources()
        val items = known.values
            .filter { it.source in shown }
            .map { g ->
                val me = when (g.source) { "chesscom" -> chesscom; "lichess" -> lichess; else -> PlayViewModel.ME }
                GameItem(g, me, reviewed[g.key], reviewed.containsKey(g.key))
            }
            .sortedByDescending { it.game.date }
        _state.value = _state.value.copy(
            items = items, ready = items.isNotEmpty() || fetchedOnce || !(chesscom.isNotEmpty() || lichess.isNotEmpty()),
            complete = complete, total = if (!complete && held != null) held!! else items.size,
        )
    }

    private suspend fun loadCache() {
        Graph.imported.all().forEach { known[it.key] = it }
    }

    private companion object {
        /** The games read first, for the home page. */
        const val FIRST = 10
        // v2: the v1 memories could be out of step with the games held (see keepAfterAccountChange), so they are not trusted.
        const val MEMORY_PREFIX = "games.chesscom.archives.v2."
    }
}

/**
 * The games to keep when the accounts change from [before] to [now] (Chess.com name, Lichess name): those of an account whose
 * name is the same. An account that was removed or renamed takes only its own games with it.
 */
internal fun keepAfterAccountChange(games: Collection<ImportedGame>, before: Pair<String, String>, now: Pair<String, String>): List<ImportedGame> =
    games.filter { g ->
        when (g.source) {
            "chesscom" -> before.first == now.first
            "lichess" -> before.second == now.second
            else -> true
        }
    }
