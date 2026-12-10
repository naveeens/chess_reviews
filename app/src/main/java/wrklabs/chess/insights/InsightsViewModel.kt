package wrklabs.chess.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wrklabs.chess.Graph
import wrklabs.chess.review.ReviewService

data class InsightsUiState(
    val filter: InsightFilter = InsightFilter(),
    val insights: Insights? = null,
    /** Every reviewed game, before the filter. */
    val reviewedCount: Int = 0,
    val loading: Boolean = true,
    /** The games of the last batch review; empty when there hasn't been one. */
    val batchKeys: Set<String> = emptySet(),
    val batchAt: Long? = null,
)

/** Reads every reviewed game once, and works out the page again whenever the filter changes. */
class InsightsViewModel : ViewModel() {
    private val _state = MutableStateFlow(InsightsUiState())
    val state: StateFlow<InsightsUiState> = _state.asStateFlow()
    private var all: List<ReviewedGame> = emptyList()
    /** Every game in the list, reviewed or not: for working out sittings. */
    private var played: List<PlayedGame> = emptyList()
    private var job: Job? = null

    init {
        reload()
        // A review saved anywhere (a batch, a game opened on its own) shows here next time it is looked at.
        viewModelScope.launch { ReviewService.saved.collect { reload() } }
        viewModelScope.launch { Graph.batch.state.collect { if (it.finishedAt != null) reload() } }
    }

    fun reload() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val moves = Graph.games.getAllMoves()
                // Reviews from an older grading are left out: their grades don't compare.
                Graph.games.getAllGames().filter { (it.rules ?: 0) >= ReviewService.VERSION }.map { ReviewedGame(it, moves[it.key].orEmpty()) }
            }
            val last = Graph.batch.lastBatch()
            all = loaded
            _state.update { it.copy(reviewedCount = loaded.size, batchKeys = last?.keys?.toSet().orEmpty(), batchAt = last?.finishedAt) }
            compute()
        }
    }

    /** The games list, as it loads or changes. */
    fun setPlayed(items: List<wrklabs.chess.ui.GameItem>) {
        val next = items.map { i ->
            PlayedGame(
                i.game.key, i.game.date,
                // From the result itself: the list calls an unfinished game ("*") a draw.
                when (i.game.result) { "1-0" -> if (i.myColorIsWhite) 1.0 else 0.0; "0-1" -> if (i.myColorIsWhite) 0.0 else 1.0; "1/2-1/2" -> 0.5; else -> null },
                i.game.timeClass, if (i.myColorIsWhite) "white" else "black", i.game.source,
            )
        }
        if (next == played) return
        played = next
        compute()
    }

    fun setFilter(change: InsightFilter.() -> InsightFilter) {
        _state.update { it.copy(filter = it.filter.change()) }
        compute()
    }

    /** Shows the last batch on its own, as the notice at the end of one asks. */
    fun showLastBatch() {
        _state.update { it.copy(filter = InsightFilter(batch = true)) }
        reload()
    }

    private fun compute() {
        job?.cancel()
        val s = _state.value
        val games = all
        val played = played
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { insights(games, s.filter, s.batchKeys, played = played) }
            _state.update { it.copy(insights = result, loading = false) }
        }
    }
}
