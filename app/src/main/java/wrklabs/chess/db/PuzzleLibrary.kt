package wrklabs.chess.db

/** One puzzle of the set in the list, with its card once it has been tried. */
data class PuzzleEntry(
    val puzzle: Puzzle,
    val carded: Boolean = false,
    val box: Int = 0,
    val due: Long = 0,
    val last: Long? = null,
) {
    val themes: List<String> get() = puzzle.themes.split(' ').filter { it.isNotEmpty() }

    /** As for your mistakes: never tried, wrong the last time, on its way, or learned. */
    val health: Health get() = when {
        !carded -> Health.New
        box == 0 || (last != null && due <= last) -> Health.Weak
        box >= MistakeLibrary.LEARNED_BOX -> Health.Steady
        else -> Health.Okay
    }

    fun isDueAgain(now: Long): Boolean = carded && due <= now
    fun card(): PuzzleCard = PuzzleCard(puzzle, box, isNew = !carded)
}

/** Which ratings the list shows: near yours (the default), or one of the levels, or all. */
enum class PuzzleRange(val label: String) {
    Near("Near you"), Easy("Easy"), Medium("Medium"), Hard("Hard"), Any("Any rating");

    /** The ratings let through, around [you] for [Near]. */
    fun contains(rating: Int, you: Int): Boolean = when (this) {
        Near -> rating in you - PuzzleLibrary.NEAR..you + PuzzleLibrary.NEAR
        Easy -> rating < 1200
        Medium -> rating in 1200..1799
        Hard -> rating >= 1800
        Any -> true
    }
}

enum class PuzzleSort(val label: String) { Due("Due first"), Rating("Rating"), Random("Random") }

data class PuzzleFilter(
    val theme: String? = null,
    val range: PuzzleRange = PuzzleRange.Near,
    val health: Health? = null,
    val sort: PuzzleSort = PuzzleSort.Due,
)

object PuzzleLibrary {
    /** "Near you": this far either side of your rating. */
    const val NEAR = 200
    /** A theme is a filter once the set has this many puzzles of it. */
    const val THEME_MIN = 50

    /** The themes offered as filters, in the order people look for them; tools/puzzles/select.py picks the set to fill them. */
    val FILTER_THEMES = listOf(
        "mateIn1", "mateIn2", "mateIn3", "backRankMate", "smotheredMate",
        "fork", "pin", "skewer", "discoveredAttack", "doubleCheck", "deflection", "attraction", "clearance", "interference",
        "xRayAttack", "sacrifice", "quietMove", "intermezzo", "trappedPiece", "hangingPiece", "capturingDefender",
        "defensiveMove", "zugzwang", "kingsideAttack", "exposedKing", "advancedPawn", "promotion",
        "rookEndgame", "pawnEndgame", "queenEndgame", "bishopEndgame", "knightEndgame",
        "opening", "middlegame", "endgame",
    )

    /** The filter themes with enough puzzles in [all] to be worth one. */
    fun themes(all: List<PuzzleEntry>): List<String> {
        val n = all.flatMap { it.themes }.groupingBy { it }.eachCount()
        return FILTER_THEMES.filter { (n[it] ?: 0) >= THEME_MIN }
    }

    fun matches(e: PuzzleEntry, f: PuzzleFilter, you: Int): Boolean =
        (f.theme == null || f.theme in e.themes) && f.range.contains(e.puzzle.rating, you) && (f.health == null || e.health == f.health)

    /**
     * The puzzles the filter lets through, in its order. Due first: the ones due again (longest waiting first), then the new
     * ones nearest your rating, then the rest by when they come back. Random is the same each time the list is read.
     */
    fun filter(all: List<PuzzleEntry>, f: PuzzleFilter, you: Int, now: Long): List<PuzzleEntry> = all.filter { matches(it, f, you) }.let { list ->
        when (f.sort) {
            PuzzleSort.Due -> list.sortedWith(
                compareBy<PuzzleEntry> { if (it.isDueAgain(now)) 0 else if (!it.carded) 1 else 2 }
                    .thenBy { if (it.carded) it.due else kotlin.math.abs(it.puzzle.rating - you).toLong() }
                    .thenBy { it.puzzle.seq },
            )
            PuzzleSort.Rating -> list.sortedWith(compareBy<PuzzleEntry> { it.puzzle.rating }.thenBy { it.puzzle.seq })
            PuzzleSort.Random -> list.shuffled(java.util.Random(RANDOM_SEED))
        }
    }

    /**
     * A practice of [shown]: the ones due again and the new ones, in the list's order, one of each in turn. With nothing
     * due or new, all of them as shown.
     */
    fun session(shown: List<PuzzleEntry>, now: Long): List<PuzzleEntry> {
        val again = shown.filter { it.isDueAgain(now) }
        val fresh = shown.filter { !it.carded }
        return wrklabs.chess.settings.mixed(again, fresh).ifEmpty { shown }
    }

    fun counts(all: List<PuzzleEntry>): Map<Health, Int> = all.groupingBy { it.health }.eachCount()

    private const val RANDOM_SEED = 7L
}
