package wrklabs.chess.ui

/** The time control of a game, grouped the way players think of them. */
enum class TimeGroup(val label: String) {
    Bullet("Bullet"), Blitz("Blitz"), Rapid("Rapid"), Classical("Classical"), Casual("Casual");

    companion object {
        /** What the sites call it ("ultraBullet", "daily", "correspondence"…) mapped to a group; anything unknown counts as rapid. */
        fun of(timeClass: String): TimeGroup = when (timeClass.lowercase()) {
            "bullet", "ultrabullet" -> Bullet
            "blitz" -> Blitz
            "classical", "daily", "correspondence" -> Classical
            "casual" -> Casual
            else -> Rapid
        }
    }
}

enum class ResultFilter(val label: String, val outcome: String) { Won("Won", "win"), Lost("Lost", "loss"), Drawn("Drawn", "draw") }
enum class ColourFilter(val label: String) { White("White"), Black("Black") }
enum class SourceFilter(val label: String, val source: String) { ChessCom("Chess.com", "chesscom"), Lichess("Lichess", "lichess"), Played("Played here", "play") }
enum class ReviewedFilter(val label: String) { Reviewed("Reviewed"), NotYet("Not reviewed yet") }
enum class DateFilter(val label: String, val days: Int) { Week("Last 7 days", 7), Month("Last 30 days", 30), Year("Last year", 365) }
/** A game's length in full moves; [max] is inclusive, null for no end. */
enum class LengthFilter(val label: String, val min: Int, val max: Int?) {
    Short("Short (20 moves or fewer)", 0, 20), Medium("Medium (21–40)", 21, 40), Long("Long (41–60)", 41, 60), VeryLong("Very long (over 60)", 61, null),
}
enum class OpponentFilter(val label: String) { Stronger("Higher rated than me"), Weaker("Lower rated than me") }

enum class GameSort(val label: String) {
    Newest("Newest first"),
    Oldest("Oldest first"),
    BestAccuracy("Best accuracy"),
    WorstAccuracy("Worst accuracy"),
    HighestOpponent("Strongest opponent"),
    LowestOpponent("Weakest opponent"),
    ToughestForMe("Toughest compared with me"),
    Longest("Longest first"),
    Shortest("Shortest first"),
}

/** What the Games list is showing: a search, the filters (each one off when null), and the order. Applied in memory. */
data class GameQuery(
    val search: String = "",
    val result: ResultFilter? = null,
    val colour: ColourFilter? = null,
    val time: TimeGroup? = null,
    val source: SourceFilter? = null,
    val reviewed: ReviewedFilter? = null,
    val date: DateFilter? = null,
    val opponent: OpponentFilter? = null,
    val length: LengthFilter? = null,
    val sort: GameSort = GameSort.Newest,
) {
    /** How many filters are on (the search and the order are not filters). */
    val filtersOn: Int get() = listOfNotNull(result, colour, time, source, reviewed, date, opponent, length).size
    val active: Boolean get() = filtersOn > 0 || search.isNotBlank()
    fun cleared() = copy(search = "", result = null, colour = null, time = null, source = null, reviewed = null, date = null, opponent = null, length = null)

    fun matches(item: GameItem, now: Long): Boolean {
        if (search.isNotBlank() && !item.opponent.contains(search.trim(), ignoreCase = true)) return false
        if (result != null && item.outcome != result.outcome) return false
        if (colour != null && item.myColorIsWhite != (colour == ColourFilter.White)) return false
        if (time != null && TimeGroup.of(item.game.timeClass) != time) return false
        if (source != null && item.game.source != source.source) return false
        // "Not reviewed yet" leaves out games with no moves: they can't be reviewed.
        if (reviewed != null && (if (reviewed == ReviewedFilter.Reviewed) !item.reviewed else !item.toReview)) return false
        if (date != null && item.game.date < now - date.days * DAY_MS) return false
        if (length != null && (item.moves < length.min || (length.max != null && item.moves > length.max))) return false
        if (opponent != null) {
            val theirs = item.opponentRating ?: return false
            val mine = item.myRating ?: return false
            if (if (opponent == OpponentFilter.Stronger) theirs <= mine else theirs >= mine) return false
        }
        return true
    }

    /** The games that match, in the chosen order. Games lacking what a sort needs (an accuracy, a rating) go last. */
    fun apply(items: List<GameItem>, now: Long = System.currentTimeMillis()): List<GameItem> {
        val kept = if (active) items.filter { matches(it, now) } else items
        fun gap(i: GameItem): Int? { val theirs = i.opponentRating ?: return null; val mine = i.myRating ?: return null; return theirs - mine }
        return when (sort) {
            GameSort.Newest -> kept.sortedByDescending { it.game.date }
            GameSort.Oldest -> kept.sortedBy { it.game.date }
            GameSort.BestAccuracy -> kept.sortedWith(compareByDescending<GameItem> { it.accuracy != null }.thenByDescending { it.accuracy ?: 0.0 }.thenByDescending { it.game.date })
            GameSort.WorstAccuracy -> kept.sortedWith(compareByDescending<GameItem> { it.accuracy != null }.thenBy { it.accuracy ?: 0.0 }.thenByDescending { it.game.date })
            GameSort.HighestOpponent -> kept.sortedWith(compareByDescending<GameItem> { it.opponentRating != null }.thenByDescending { it.opponentRating ?: 0 }.thenByDescending { it.game.date })
            GameSort.LowestOpponent -> kept.sortedWith(compareByDescending<GameItem> { it.opponentRating != null }.thenBy { it.opponentRating ?: 0 }.thenByDescending { it.game.date })
            GameSort.ToughestForMe -> kept.sortedWith(compareByDescending<GameItem> { gap(it) != null }.thenByDescending { gap(it) ?: 0 }.thenByDescending { it.game.date })
            GameSort.Longest -> kept.sortedWith(compareByDescending<GameItem> { it.moves }.thenByDescending { it.game.date })
            GameSort.Shortest -> kept.sortedWith(compareBy<GameItem> { it.moves }.thenByDescending { it.game.date })
        }
    }

    companion object { const val DAY_MS = 24L * 60 * 60 * 1000 }
}

/** The line over the list: how many games, how they went, and the average accuracy of the reviewed ones. */
fun summaryOf(items: List<GameItem>): String {
    if (items.isEmpty()) return "No games"
    val won = items.count { it.outcome == "win" }
    val lost = items.count { it.outcome == "loss" }
    val drawn = items.size - won - lost
    val accuracies = items.mapNotNull { it.accuracy }
    return buildString {
        append("%,d game%s · %d won · %d lost · %d drawn".format(items.size, if (items.size == 1) "" else "s", won, lost, drawn))
        if (accuracies.isNotEmpty()) append(" · accuracy ${accuracies.average().toInt()}%")
    }
}

/**
 * How many full moves a PGN's game lasted (a game that ends on White's move counts that move): the main line's moves,
 * leaving out the tags, comments ({…} and ;…), variations, move numbers, NAGs and the result.
 */
fun countMoves(pgn: String): Int {
    var plies = 0
    var depth = 0
    var i = 0
    val n = pgn.length
    while (i < n) {
        val ch = pgn[i]
        when {
            ch == '{' -> { val end = pgn.indexOf('}', i); i = if (end < 0) n else end + 1; continue }
            ch == ';' || (ch == '[' && depth == 0 && (i == 0 || pgn[i - 1] == '\n')) || ch == '%' && (i == 0 || pgn[i - 1] == '\n') -> {
                val end = pgn.indexOf('\n', i); i = if (end < 0) n else end + 1; continue
            }
            ch == '(' -> depth++
            ch == ')' -> depth = maxOf(0, depth - 1)
            ch.isWhitespace() -> {}
            else -> {
                var j = i
                while (j < n && !pgn[j].isWhitespace() && pgn[j] !in "{}();") j++
                val token = pgn.substring(i, j)
                if (depth == 0 && isSan(token)) plies++
                i = j; continue
            }
        }
        i++
    }
    return (plies + 1) / 2
}

/** A move's token once a move number ("12." or "12...") in front of it is taken off; not a NAG, result or bare number. */
private fun isSan(raw: String): Boolean {
    val t = raw.substringAfterLast('.')
    if (t.isEmpty() || t.startsWith('$')) return false
    if (t == "*" || t == "1-0" || t == "0-1" || t == "1/2-1/2") return false
    return t[0] in "KQRBNOabcdefgh" || t.startsWith("0-0")
}
