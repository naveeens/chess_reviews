package wrklabs.chess.review

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import wrklabs.chess.billing.ReviewQuota
import wrklabs.chess.db.GameRepository
import wrklabs.chess.db.KeyValue
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.importer.ImportedGame
import wrklabs.chess.importer.PgnParser
import wrklabs.chess.model.ChessBoard
import wrklabs.chess.model.GameTree
import wrklabs.chess.model.MoveNode
import wrklabs.chess.model.ROOT_ID
import wrklabs.chess.settings.AppSettings

/** A game waiting in the batch, and the user's name on its site (which side is theirs). */
@Serializable
data class BatchItem(
    val game: ImportedGame,
    val me: String,
    /** Queued by itself when a game against Maia ended: no notice of its own once done. */
    val auto: Boolean = false,
)

/** The games of the last batch to finish, for Insights to show on their own. */
@Serializable
data class LastBatch(val keys: List<String>, val finishedAt: Long)

data class BatchState(
    /** The whole batch, in order: those before [done] are finished. */
    val items: List<BatchItem> = emptyList(),
    val done: Int = 0,
    /** Games the engine couldn't review, by key, with why. */
    val failed: Map<String, String> = emptyMap(),
    /** Already reviewed when their turn came, or with no moves, so passed over. */
    val skipped: Int = 0,
    /** Paused by the user, or left unfinished when the app last closed. */
    val paused: Boolean = false,
    /** How far through the game being reviewed now, 0 to 1. */
    val progress: Float = 0f,
    /** How long each game the engine did took, for the time left. */
    val gameMs: List<Long> = emptyList(),
    /** Set once every game is done. */
    val finishedAt: Long? = null,
    /** The games reviewed in this batch. */
    val reviewed: List<String> = emptyList(),
    /** Waiting while a screen uses the engine (a board, a drill, a game against Maia); not the user's pause. */
    val held: Boolean = false,
    /** The free reviews of the day are used up: waiting until this time. */
    val limitUntil: Long? = null,
) {
    /** Only games queued by themselves: nothing to report once done. */
    val quiet: Boolean get() = items.isNotEmpty() && items.all { it.auto }
    val current: BatchItem? get() = items.getOrNull(done)
    val active: Boolean get() = items.isNotEmpty() && finishedAt == null
    val remaining: Int get() = (items.size - done).coerceAtLeast(0)
    /** The engine is on a game of the batch right now. */
    val running: Boolean get() = active && !paused && !held && limitUntil == null
    fun waiting(key: String): Boolean = active && items.drop(done).any { it.game.key == key }

    /** About how long the rest will take, from the games done so far, else from [perGameMs]. */
    fun etaMs(perGameMs: Long): Long {
        val each = if (gameMs.isEmpty()) perGameMs.toDouble() else gameMs.takeLast(10).average()
        return (each * remaining - each * progress).toLong().coerceAtLeast(0)
    }
}

/**
 * Reviews many games one after another, away from any screen, on the app's one engine. A phone has no cores to spare
 * for a second one, so the batch waits while a screen that uses the engine is open ([hold]) and carries on after; the
 * game it was on starts again, quickly, from the positions the engine has just looked at.
 *
 * The games still to do are saved, so a batch left unfinished when the app closes is offered again, paused, next time.
 */
class BatchReviewer(
    private val games: GameRepository,
    private val kv: KeyValue,
    private val settings: () -> AppSettings,
    private val pro: () -> Boolean,
    /** The app's review service: a game against Maia finds the positions looked at while it was played in its cache. */
    private val service: () -> ReviewService,
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var job: Job? = null
    private val json = Json { ignoreUnknownKeys = true }
    /** Who is holding the batch: each screen that uses the engine, by name. */
    private val holders = mutableSetOf<String>()

    private val _state = MutableStateFlow(BatchState())
    val state: StateFlow<BatchState> = _state.asStateFlow()

    init {
        scope.launch {
            val pending = kv.get(PENDING)?.let { runCatching { json.decodeFromString(ListSerializer(BatchItem.serializer()), it) }.getOrNull() }
            if (!pending.isNullOrEmpty() && !_state.value.active) {
                // A game against Maia left in the queue goes on by itself; one picked by the user waits to be resumed.
                _state.update { BatchState(items = pending, paused = pending.any { p -> !p.auto }, held = it.held) }
                run()
            }
        }
        // Once: reviews saved before the phase and clocks were worked out get them now.
        scope.launch {
            if (kv.get(FACTS) == null) runCatching { service().backfillFacts() }.onSuccess { kv.set(FACTS, "1") }
        }
    }

    /** Adds games to the batch (a new batch if none is going) and starts it unless it is paused. Games already in it are left out. */
    fun add(items: List<BatchItem>) {
        if (items.isEmpty()) return
        _state.update { s ->
            if (s.active) {
                val have = s.items.mapTo(HashSet()) { it.game.key }
                // The user asking for more wakes a paused batch; a game queued by itself doesn't.
                s.copy(items = s.items + items.filter { have.add(it.game.key) }, paused = s.paused && items.all { it.auto }, limitUntil = null)
            } else BatchState(items = items.distinctBy { it.game.key }, held = s.held)
        }
        save()
        run()
    }

    /** Stops after nothing: the game under review now is started again on resume. */
    fun pause() {
        if (!_state.value.active) return
        job?.cancel()
        _state.update { it.copy(paused = true, progress = 0f) }
    }

    fun resume() {
        if (!_state.value.active) return
        _state.update { it.copy(paused = false, limitUntil = null) }
        run()
    }

    /**
     * Waits while [on] for [who] (a screen using the engine), and carries on once no one holds it.
     * The game under way is dropped and started again after, which the engine's cache makes quick.
     */
    fun hold(who: String, on: Boolean) {
        val held = synchronized(holders) { if (on) holders.add(who) else holders.remove(who); holders.isNotEmpty() }
        if (_state.value.held == held) return
        if (held) job?.cancel()
        _state.update { it.copy(held = held, progress = if (held) 0f else it.progress) }
        if (!held) run()
    }

    /** Drops what is left. What was reviewed stays reviewed, and counts as the last batch. */
    fun cancel() {
        job?.cancel()
        val s = _state.value
        scope.launch {
            kv.remove(PENDING)
            if (s.reviewed.isNotEmpty() && !s.quiet) saveLast(s.reviewed)
        }
        _state.value = if (s.reviewed.isEmpty() || s.quiet) BatchState(held = s.held)
        else s.copy(items = s.items.take(s.done), finishedAt = System.currentTimeMillis(), paused = false, progress = 0f, limitUntil = null)
    }

    /** Hides the notice of a finished batch. */
    fun dismiss() {
        if (_state.value.finishedAt != null) _state.value = BatchState(held = _state.value.held)
    }

    private fun run() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) {
                val s = _state.value
                if (s.paused || s.held || !s.active) return@launch
                val item = s.current ?: break
                val started = System.currentTimeMillis()
                when (val outcome = reviewOne(item)) {
                    Outcome.Skipped -> _state.update { it.copy(done = it.done + 1, skipped = it.skipped + 1, progress = 0f) }
                    Outcome.Reviewed -> _state.update {
                        it.copy(done = it.done + 1, progress = 0f, gameMs = it.gameMs + (System.currentTimeMillis() - started), reviewed = it.reviewed + item.game.key)
                    }
                    is Outcome.Failed -> _state.update { it.copy(done = it.done + 1, progress = 0f, failed = it.failed + (item.game.key to outcome.why)) }
                    is Outcome.Limit -> { _state.update { it.copy(limitUntil = outcome.until, paused = true, progress = 0f) }; return@launch }
                }
                save()
            }
            val s = _state.value
            kv.remove(PENDING)
            // Games against Maia reviewed by themselves say so where they were played; the notice is for batches.
            if (s.quiet) { _state.value = BatchState(held = s.held); return@launch }
            if (s.reviewed.isNotEmpty()) saveLast(s.reviewed)
            _state.update { it.copy(finishedAt = System.currentTimeMillis()) }
        }
    }

    private sealed interface Outcome {
        data object Reviewed : Outcome
        data object Skipped : Outcome
        data class Failed(val why: String) : Outcome
        data class Limit(val until: Long?) : Outcome
    }

    private suspend fun reviewOne(item: BatchItem): Outcome {
        // The list reads games without their PGN: it is read here, by its key.
        val g = item.game.let { if (it.pgn.isEmpty()) it.copy(pgn = wrklabs.chess.Graph.imported.pgn(it.key).orEmpty()) else it }
        // Reviewed since it was queued (opened on its own, or in an earlier batch) with the current grading: nothing to do.
        val saved = games.getGameWithMoves(g.key)
        if (saved != null && (saved.first.rules ?: 0) >= ReviewService.VERSION && saved.second.isNotEmpty()) return Outcome.Skipped
        val line = mainlineOf(g.pgn)
        // Resigned or aborted before a move was made: nothing to review, and nothing has gone wrong.
        if (line.size < 2) return Outcome.Skipped
        // Free accounts have a number of reviews a day; a game reviewed before can always be done again.
        val times = games.reviewTimesSince(System.currentTimeMillis() - ReviewQuota.DAY_MS)
        if (!ReviewQuota.allowed(pro(), times) && saved == null) return Outcome.Limit(ReviewQuota.nextFreeAt(times))
        val color = if (g.black.equals(item.me, true)) PieceColor.BLACK else if (g.white.equals(item.me, true)) PieceColor.WHITE else null
        val info = GameInfo(g.key, g.source, g.white, g.black, g.whiteRating, g.blackRating, g.result, g.timeClass, g.date, color, g.pgn)
        val speed = settings().reviewSpeed
        return try {
            service().review(info, line, speed.depth, speed.moveMs, { done, total, _ -> _state.update { it.copy(progress = done.toFloat() / total) } })
            Outcome.Reviewed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.Failed(e.message ?: "The review failed")
        }
    }

    private fun save() {
        val s = _state.value
        val left = s.items.drop(s.done)
        scope.launch {
            if (left.isEmpty()) kv.remove(PENDING)
            else kv.set(PENDING, json.encodeToString(ListSerializer(BatchItem.serializer()), left))
        }
    }

    private suspend fun saveLast(keys: List<String>) =
        kv.set(LAST, json.encodeToString(LastBatch.serializer(), LastBatch(keys, System.currentTimeMillis())))

    /** The last batch to finish, or null if there hasn't been one. */
    suspend fun lastBatch(): LastBatch? = kv.get(LAST)?.let { runCatching { json.decodeFromString(LastBatch.serializer(), it) }.getOrNull() }

    companion object {
        const val PENDING = "batch.pending"
        const val LAST = "batch.last"
        const val FACTS = "games.facts.v1"

        /** The start and the game's moves, with their clocks, as a review goes through them: from a set-up position when the PGN says so. */
        fun mainlineOf(pgn: String): List<MoveNode> = wrklabs.chess.review.mainlineOf(gameTree(pgn))
    }
}
