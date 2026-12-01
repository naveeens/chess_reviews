package wrklabs.chess.db

/**
 * How a mistake of yours is doing in the drill, crds-style: never practised, got wrong the last time (or knocked back to
 * the start), on its way, or learned (box 4 and up, a gap of 16 days or more: what "learned" has always meant here).
 */
enum class Health(val label: String) { New("New"), Weak("Weak"), Okay("Okay"), Steady("Steady") }

enum class Phase(val key: String, val label: String) { Opening("opening", "Opening"), Middlegame("middlegame", "Middlegame"), Endgame("endgame", "Endgame") }

enum class Kind(val cls: String, val label: String, val plural: String) {
    Blunder("BLUNDER", "Blunder", "Blunders"), Mistake("MISTAKE", "Mistake", "Mistakes"), Miss("MISS", "Miss", "Misses"),
    Inaccuracy("INACCURACY", "Inaccuracy", "Inaccuracies"),
}

enum class MistakeSort(val label: String) { Costliest("Costliest"), Newest("Newest") }

/** One mistake of yours in the list: the move, where it came from, and its card if it has been practised. */
data class MistakeEntry(
    val id: String,
    val moveIndex: Int,
    val cls: String,
    val phase: String?,
    val san: String,
    val bestSan: String,
    val loss: Double,
    val opponent: String,
    val opening: String?,
    val endedAt: Long,
    val carded: Boolean = false,
    val box: Int = 0,
    val due: Long = 0,
    val last: Long? = null,
    val reps: Int = 0,
    val lapses: Int = 0,
) {
    /** The move's number in the game: ply 1 and 2 are move 1. */
    val moveNumber: Int get() = (moveIndex + 1) / 2
    val white: Boolean get() = moveIndex % 2 == 1

    val health: Health get() = when {
        !carded -> Health.New
        // A wrong answer leaves the card due at the moment it was answered.
        box == 0 || (last != null && due <= last) -> Health.Weak
        box >= MistakeLibrary.LEARNED_BOX -> Health.Steady
        else -> Health.Okay
    }

    /** New ones count as due, as on the Train page. */
    fun isDue(now: Long): Boolean = !carded || due <= now
}

data class MistakeFilter(
    val phase: Phase? = null,
    val kind: Kind? = null,
    val health: Health? = null,
    val sort: MistakeSort = MistakeSort.Costliest,
) {
    /** "Endgame · Blunders · Weak", or "All mistakes". */
    val label: String get() = listOfNotNull(phase?.label, kind?.plural, health?.label).joinToString(" · ").ifEmpty { "All mistakes" }
}

object MistakeLibrary {
    const val LEARNED_BOX = 4
    const val SESSION = 50

    fun matches(e: MistakeEntry, f: MistakeFilter): Boolean =
        (f.phase == null || e.phase == f.phase.key) && (f.kind == null || e.cls == f.kind.cls) && (f.health == null || e.health == f.health)

    /** The mistakes the filter lets through, in its order. */
    fun filter(all: List<MistakeEntry>, f: MistakeFilter): List<MistakeEntry> = all.filter { matches(it, f) }.let { list ->
        when (f.sort) {
            MistakeSort.Costliest -> list.sortedWith(compareByDescending<MistakeEntry> { it.loss }.thenByDescending { it.endedAt })
            MistakeSort.Newest -> list.sortedWith(compareByDescending<MistakeEntry> { it.endedAt }.thenBy { it.moveIndex })
        }
    }

    /**
     * A set from [shown]: the cards due again (longest waiting first) and the new ones (costliest first), put together in
     * [order], [size] of them (0: all, for an endless set). With nothing due or new, the first ones as shown.
     */
    fun session(
        shown: List<MistakeEntry>, now: Long, size: Int = SESSION,
        order: wrklabs.chess.settings.PractiseOrder = wrklabs.chess.settings.PractiseOrder.MIXED,
    ): List<String> {
        val again = shown.filter { it.carded && it.due <= now }.sortedWith(compareBy<MistakeEntry> { it.due }.thenByDescending { it.loss })
        val fresh = shown.filter { !it.carded }.sortedByDescending { it.loss }
        val all = order.arrange(again, fresh).ifEmpty { shown }
        return (if (size > 0) all.take(size) else all).map { it.id }
    }

    fun counts(all: List<MistakeEntry>): Map<Health, Int> = all.groupingBy { it.health }.eachCount()
}
