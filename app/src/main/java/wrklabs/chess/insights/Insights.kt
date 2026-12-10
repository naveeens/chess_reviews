package wrklabs.chess.insights

import wrklabs.chess.classifier.MoveClassifier
import wrklabs.chess.db.GameRecord
import wrklabs.chess.db.MoveRecord

/** A reviewed game with its saved moves. */
data class ReviewedGame(val game: GameRecord, val moves: List<MoveRecord>) {
    val key: String get() = game.key
    val white: Boolean get() = game.color == "white"

    /** 1 for a win, ½ a draw, 0 a loss, from the user's side; null when the result is unknown. */
    val score: Double?
        get() = when (game.result) {
            "1-0" -> if (white) 1.0 else 0.0
            "0-1" -> if (white) 0.0 else 1.0
            "1/2-1/2" -> 0.5
            else -> null
        }

    /** The user's own moves: those made from a position with the user to move. */
    val mine: List<MoveRecord> by lazy { moves.filter { m -> (m.fen?.split(' ')?.getOrNull(1) == "w") == white } }
}

enum class Period(val label: String, val days: Int?) {
    WEEK("Last 7 days", 7), MONTH("Last 30 days", 30), QUARTER("Last 90 days", 90), YEAR("Last year", 365), ALL("All time", null)
}

/** Which games Insights looks at. Every field narrows; null is "any". */
data class InsightFilter(
    val period: Period = Period.ALL,
    /** Only the newest this many games (after the other filters). */
    val lastN: Int? = null,
    /** "bullet", "blitz", "rapid", "classical" (Lichess's classical and Chess.com's daily go together) or null. */
    val time: String? = null,
    /** "white", "black" or null. */
    val colour: String? = null,
    /** "chesscom", "lichess", "maia" or null. */
    val site: String? = null,
    /** Only the games of the last batch review. */
    val batch: Boolean = false,
) {
    val narrowed: Boolean get() = this != InsightFilter()
}

/** The time control groups the filter offers, from the sites' names for them. */
fun timeGroup(timeClass: String): String = when (timeClass.lowercase()) {
    "ultrabullet", "bullet" -> "bullet"
    "blitz" -> "blitz"
    "rapid" -> "rapid"
    else -> "classical"
}

/** The site a game came from, for the filter: a game against Maia is its own site. */
fun siteOf(source: String): String = when (source) { "chesscom", "lichess" -> source; else -> "maia" }

/**
 * The games the filter keeps, newest first, and the ones to compare them with: the period before (the 30 days before the
 * last 30), the N games before the last N, or for the last batch every other game. Null when there is nothing to compare to.
 */
fun select(all: List<ReviewedGame>, f: InsightFilter, batchKeys: Set<String>, now: Long): Pair<List<ReviewedGame>, List<ReviewedGame>?> {
    val base = all.filter { g ->
        (f.time == null || timeGroup(g.game.timeClass) == f.time) &&
            (f.colour == null || g.game.color == f.colour) &&
            (f.site == null || siteOf(g.game.source) == f.site)
    }.sortedByDescending { it.game.endedAt }
    if (f.batch) {
        val inBatch = base.filter { it.key in batchKeys }
        val (current, rest) = inBatch.let { b -> (f.lastN?.let { b.take(it) } ?: b) to base.filter { it.key !in batchKeys } }
        return current to rest.takeIf { it.isNotEmpty() }
    }
    val day = 24 * 60 * 60 * 1000L
    val (inPeriod, before) = f.period.days?.let { d ->
        base.filter { it.game.endedAt >= now - d * day } to base.filter { it.game.endedAt < now - d * day && it.game.endedAt >= now - 2 * d * day }
    } ?: (base to emptyList())
    val n = f.lastN ?: return inPeriod to before.takeIf { f.period.days != null && it.isNotEmpty() }
    val current = inPeriod.take(n)
    val previous = if (f.period.days != null) before.take(n) else inPeriod.drop(n).take(n)
    return current to previous.takeIf { it.isNotEmpty() }
}

data class Summary(
    val games: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    /** Mean of the user's game accuracies. */
    val accuracy: Double?,
    val blundersPerGame: Double,
    val mistakesPerGame: Double,
    val inaccuraciesPerGame: Double,
    val opponentRating: Int?,
) {
    /** Points per game, as a percentage. */
    val scorePct: Double? get() = if (games == 0) null else (wins + draws * 0.5) * 100 / games
}

fun summary(games: List<ReviewedGame>): Summary {
    fun per(vararg cls: String) = if (games.isEmpty()) 0.0 else games.sumOf { g -> g.mine.count { it.cls in cls } }.toDouble() / games.size
    return Summary(
        games = games.size,
        wins = games.count { it.score == 1.0 },
        draws = games.count { it.score == 0.5 },
        losses = games.count { it.score == 0.0 },
        accuracy = games.mapNotNull { it.game.accuracy }.takeIf { it.isNotEmpty() }?.average(),
        blundersPerGame = per("BLUNDER"),
        mistakesPerGame = per("MISTAKE", "MISS"),
        inaccuraciesPerGame = per("INACCURACY"),
        opponentRating = games.mapNotNull { it.game.oppRating }.takeIf { it.isNotEmpty() }?.average()?.toInt(),
    )
}

/** How the user's moves of one kind went: in one phase, with one piece, at one clock. */
data class Bucket(val label: String, val moves: Int, val accuracy: Double?, val errors: Int, val blunders: Int) {
    /** Mistakes, misses and blunders per 100 moves. */
    val errorRate: Double get() = if (moves == 0) 0.0 else errors * 100.0 / moves
}

private val ERRORS = setOf("MISTAKE", "MISS", "BLUNDER")

private fun bucket(label: String, moves: List<MoveRecord>) = Bucket(
    label, moves.size,
    moves.map { MoveClassifier.moveAccuracy(it.winBefore, it.winAfter) }.takeIf { it.isNotEmpty() }?.average(),
    moves.count { it.cls in ERRORS }, moves.count { it.cls == "BLUNDER" },
)

/** The user's moves by phase of the game. Book moves are left out: they say nothing of the player. */
fun byPhase(games: List<ReviewedGame>): List<Bucket> {
    val moves = games.flatMap { it.mine }.filter { it.cls != "BOOK" }
    return listOf("opening" to "Opening", "middlegame" to "Middlegame", "endgame" to "Endgame")
        .map { (key, label) -> bucket(label, moves.filter { it.phase == key }) }
}

/** The user's moves by the piece moved. */
fun byPiece(games: List<ReviewedGame>): List<Bucket> {
    val moves = games.flatMap { it.mine }.filter { it.cls != "BOOK" }
    return listOf("P" to "Pawn", "N" to "Knight", "B" to "Bishop", "R" to "Rook", "Q" to "Queen", "K" to "King")
        .map { (key, label) -> bucket(label, moves.filter { it.piece == key }) }
}

/**
 * The user's moves by how much time was left on their clock before the move, as a share of the starting time.
 * Games with no clock or no known time control are left out.
 */
fun byClock(games: List<ReviewedGame>): List<Bucket> {
    val shares = games.flatMap { g ->
        val base = g.game.base?.takeIf { it > 0 } ?: return@flatMap emptyList()
        val inc = g.game.inc ?: 0
        g.mine.filter { it.cls != "BOOK" }.mapNotNull { m ->
            val after = m.clock ?: return@mapNotNull null
            val before = after + (m.spent ?: 0.0) - inc
            (before / base) to m
        }
    }
    fun pick(lo: Double, hi: Double) = shares.filter { it.first >= lo && it.first < hi }.map { it.second }
    return listOf(
        bucket("Over half", pick(0.5, Double.MAX_VALUE)),
        bucket("A quarter to half", pick(0.25, 0.5)),
        bucket("10% to a quarter", pick(0.10, 0.25)),
        bucket("Under 10%", pick(-1.0, 0.10)),
    )
}

/** Games against weaker, similar and stronger players. */
data class Band(val label: String, val games: Int, val scorePct: Double?, val accuracy: Double?)

fun byOpponent(games: List<ReviewedGame>): List<Band> {
    fun band(label: String, gs: List<ReviewedGame>) = Band(
        label, gs.size,
        gs.mapNotNull { it.score }.takeIf { it.isNotEmpty() }?.average()?.times(100),
        gs.mapNotNull { it.game.accuracy }.takeIf { it.isNotEmpty() }?.average(),
    )
    val rated = games.filter { it.game.rating != null && it.game.oppRating != null }
    fun diff(g: ReviewedGame) = g.game.oppRating!! - g.game.rating!!
    return listOf(
        band("Rated 100+ below you", rated.filter { diff(it) < -100 }),
        band("Within 100 of you", rated.filter { diff(it) in -100..100 }),
        band("Rated 100+ above you", rated.filter { diff(it) > 100 }),
    )
}

data class OpeningRow(val name: String, val white: Boolean, val games: Int, val scorePct: Double?, val accuracy: Double?)

/** The openings played, by family ("Sicilian Defense", not each variation), most played first, for each colour. */
fun openings(games: List<ReviewedGame>, top: Int = 8): List<OpeningRow> =
    games.groupBy { (it.game.openingName?.substringBefore(':')?.trim()?.takeIf { n -> n.isNotEmpty() } ?: "Unknown") to it.white }
        .map { (k, gs) ->
            OpeningRow(
                k.first, k.second, gs.size,
                gs.mapNotNull { it.score }.takeIf { it.isNotEmpty() }?.average()?.times(100),
                gs.mapNotNull { it.game.accuracy }.takeIf { it.isNotEmpty() }?.average(),
            )
        }
        .sortedWith(compareByDescending<OpeningRow> { it.games }.thenBy { it.name })
        .let { rows -> rows.filter { it.white }.take(top) + rows.filter { !it.white }.take(top) }

/** One of the user's worst moves: what was played, what was better, and how much it cost. */
data class Moment(
    val gameKey: String,
    val opponent: String,
    val date: Long,
    /** The move's place in the game, counted from the start position (the review's index). */
    val index: Int,
    /** "23." or "23…" */
    val number: String,
    val san: String,
    val bestSan: String?,
    val cls: String,
    /** Winning chances lost, in percentage points. */
    val loss: Double,
    val phase: String,
    val clock: Double?,
)

fun costliest(games: List<ReviewedGame>, top: Int = 10): List<Moment> =
    games.flatMap { g -> g.mine.map { g to it } }
        .filter { (_, m) -> m.cls in ERRORS }
        .sortedByDescending { (_, m) -> m.winBefore - m.winAfter }
        .take(top)
        .map { (g, m) -> moment(g, m) }

private fun moment(g: ReviewedGame, m: MoveRecord): Moment {
    val parts = m.fen?.split(' ')
    val full = parts?.getOrNull(5)?.toIntOrNull() ?: ((m.i + 1) / 2)
    val number = if (parts?.getOrNull(1) == "b") "$full…" else "$full."
    return Moment(g.key, g.game.opponent, g.game.endedAt, m.i, number, m.san ?: m.uci ?: "", m.bestSan, m.cls, m.winBefore - m.winAfter, m.phase, m.clock)
}

// ── Converting, situations, punishing, forcing moves, time taken ──

/** Winning chances (the mover's, 0 to 100) at or above which a position counts as winning, and at or below which as lost. */
const val WINNING = 80.0
const val LOST = 20.0

/** How games went once the user had a winning position, and once they had a lost one. */
data class Conversion(
    val winning: Int, val wonFromWinning: Int, val drewFromWinning: Int,
    val lost: Int, val wonFromLost: Int, val drewFromLost: Int,
    /** In the winning games that weren't won, the move that gave most of it away, worst first. */
    val slipped: List<Moment>,
    /** To practise: the user's mistakes and blunders when ahead ([AHEAD]+ chances), costliest first. */
    val practise: List<String> = emptyList(),
) {
    /** Points per game from a winning position, as a percentage. */
    val convertPct: Double? get() = if (winning == 0) null else (wonFromWinning + drewFromWinning * 0.5) * 100 / winning
    /** Games saved (drawn or won) from a lost position, as a percentage. */
    val savePct: Double? get() = if (lost == 0) null else (wonFromLost + drewFromLost) * 100.0 / lost
}

/**
 * A game counts as winning if the user, at any move of theirs, had [WINNING] chances or more; as lost if at any move
 * they had [LOST] or less. A game can be both: lost, then saved, or winning, then thrown away. Book moves and games
 * with no known result are left out.
 */
fun conversion(games: List<ReviewedGame>, top: Int = 5): Conversion {
    val scored = games.filter { it.score != null }
    val play = scored.associateWith { g -> g.mine.filter { it.cls != "BOOK" } }
    val winning = scored.filter { g -> play.getValue(g).any { it.winBefore >= WINNING } }
    val lost = scored.filter { g -> play.getValue(g).any { it.winBefore <= LOST } }
    val slipped = winning.filter { it.score != 1.0 }.mapNotNull { g ->
        val moves = play.getValue(g)
        val from = moves.indexOfFirst { it.winBefore >= WINNING }
        moves.drop(from).filter { it.cls in ERRORS }.maxByOrNull { it.winBefore - it.winAfter }?.let { moment(g, it) }
    }.sortedByDescending { it.loss }.take(top)
    return Conversion(
        winning.size, winning.count { it.score == 1.0 }, winning.count { it.score == 0.5 },
        lost.size, lost.count { it.score == 1.0 }, lost.count { it.score == 0.5 },
        slipped,
        practiseIds(games.flatMap { g -> g.mine.filter { it.cls in ERRORS && it.winBefore >= AHEAD }.map { g to it } }),
    )
}

/** Chances (the mover's) at or above which the user is ahead: where their errors come most often. */
const val AHEAD = 60.0

/** How many positions a practice set from Insights holds at most. */
const val PRACTISE_MAX = 30

/** The drill's ids ("gameKey#i") for these moves, costliest first, at most [PRACTISE_MAX]. */
private fun practiseIds(moves: List<Pair<ReviewedGame, MoveRecord>>): List<String> =
    moves.filter { (_, m) -> m.fen != null }.sortedByDescending { (_, m) -> m.winBefore - m.winAfter }
        .take(PRACTISE_MAX).map { (g, m) -> "${g.key}#${m.i}" }

/** The user's moves by how the position stood before them: do they relax when ahead, or crack when behind? */
fun bySituation(games: List<ReviewedGame>): List<Bucket> {
    val moves = games.flatMap { it.mine }.filter { it.cls != "BOOK" }
    fun pick(lo: Double, hi: Double) = moves.filter { it.winBefore >= lo && it.winBefore < hi }
    return listOf(
        bucket("Winning", pick(WINNING, 101.0)),
        bucket("Better", pick(60.0, WINNING)),
        bucket("Equal", pick(40.0, 60.0)),
        bucket("Worse", pick(LOST + 0.000001, 40.0)),
        bucket("Lost", pick(-1.0, LOST + 0.000001)),
    )
}

/** The opponent's mistakes and blunders, and how often the user's reply kept what they gave. */
data class Punishing(
    val chances: Int, val punished: Int,
    val blunders: Int, val blundersPunished: Int,
    /** The user's replies that gave back most, worst first. */
    val missed: List<Moment>,
    /** To practise: those replies that were mistakes or blunders, costliest first. */
    val practise: List<String> = emptyList(),
) {
    val pct: Double? get() = if (chances == 0) null else punished * 100.0 / chances
    val blunderPct: Double? get() = if (blunders == 0) null else blundersPunished * 100.0 / blunders
}

/** A reply that is an inaccuracy or worse gives back part of the gift; anything better keeps it. */
private val GIVES_BACK = ERRORS + "INACCURACY"

fun punishing(games: List<ReviewedGame>, top: Int = 5): Punishing {
    val pairs = games.flatMap { g ->
        val mine = g.mine.associateBy { it.i }
        g.moves.filter { it.i !in mine && (it.cls == "MISTAKE" || it.cls == "BLUNDER") }
            .mapNotNull { theirs -> mine[theirs.i + 1]?.let { Triple(g, theirs, it) } }
    }
    val kept = pairs.filter { (_, _, reply) -> reply.cls !in GIVES_BACK }
    return Punishing(
        pairs.size, kept.size,
        pairs.count { it.second.cls == "BLUNDER" }, kept.count { it.second.cls == "BLUNDER" },
        pairs.filter { (_, _, reply) -> reply.cls in GIVES_BACK }
            .sortedByDescending { (_, _, reply) -> reply.winBefore - reply.winAfter }.take(top)
            .map { (g, _, reply) -> moment(g, reply) },
        practiseIds(pairs.filter { (_, _, reply) -> reply.cls in ERRORS }.map { (g, _, reply) -> g to reply }),
    )
}

/** What kind of move the best one was: a mate, another check, a capture, or a quiet move. */
fun forcingKind(san: String): String = when {
    '#' in san -> "mate"
    '+' in san -> "check"
    'x' in san -> "capture"
    else -> "quiet"
}

/**
 * The user's moves by what kind of move was best there. Where the move played was the best one, the review saves no
 * other, so the move played is the best.
 */
fun byBestKind(games: List<ReviewedGame>): List<Bucket> {
    val moves = games.flatMap { it.mine }.filter { it.cls != "BOOK" && it.cls != "FORCED" && (it.bestSan ?: it.san) != null }
    fun pick(kind: String) = moves.filter { forcingKind(it.bestSan ?: it.san!!) == kind }
    return listOf(
        bucket("A mate", pick("mate")),
        bucket("A check", pick("check")),
        bucket("A capture", pick("capture")),
        bucket("A quiet move", pick("quiet")),
    )
}

private fun forcingErrors(games: List<ReviewedGame>) = games.flatMap { g -> g.mine.map { g to it } }
    .filter { (_, m) -> m.cls in ERRORS && m.bestSan?.let { forcingKind(it) != "quiet" } == true }

/** The user's mistakes and blunders where the best move was a check or capture, costliest first. */
fun missedForcing(games: List<ReviewedGame>, top: Int = 5): List<Moment> =
    forcingErrors(games).sortedByDescending { (_, m) -> m.winBefore - m.winAfter }.take(top).map { (g, m) -> moment(g, m) }

/** Those as a practice set. */
fun missedForcingPractise(games: List<ReviewedGame>): List<String> = practiseIds(forcingErrors(games))

/** The user's moves by how long they took over them. Moves with no clock are left out. */
fun byTimeTaken(games: List<ReviewedGame>): List<Bucket> {
    val moves = games.flatMap { it.mine }.filter { it.cls != "BOOK" && it.spent != null }
    fun pick(lo: Double, hi: Double) = moves.filter { it.spent!! >= lo && it.spent < hi }
    return listOf(
        bucket("Under 2 s", pick(-1.0, 2.0)),
        bucket("2 to 5 s", pick(2.0, 5.0)),
        bucket("5 to 15 s", pick(5.0, 15.0)),
        bucket("15 s to a minute", pick(15.0, 60.0)),
        bucket("Over a minute", pick(60.0, Double.MAX_VALUE)),
    )
}

/** One game on the trend chart, oldest first. */
data class TrendPoint(val key: String, val date: Long, val accuracy: Double, val opponent: String, val score: Double?)

fun trend(games: List<ReviewedGame>): List<TrendPoint> =
    games.filter { it.game.accuracy != null }.sortedBy { it.game.endedAt }
        .map { TrendPoint(it.key, it.game.endedAt, it.game.accuracy!!, it.game.opponent, it.score) }

/** The mean of the last [window] values at each point: the line through the trend's dots. */
fun rollingMean(values: List<Double>, window: Int): List<Double> =
    values.indices.map { i -> values.subList(maxOf(0, i - window + 1), i + 1).average() }

/** Everything the Insights page shows, for one filter. */
data class Insights(
    val games: List<ReviewedGame>,
    val summary: Summary,
    val previous: Summary?,
    val trend: List<TrendPoint>,
    val phases: List<Bucket>,
    val pieces: List<Bucket>,
    val clocks: List<Bucket>,
    val opponents: List<Band>,
    val openings: List<OpeningRow>,
    val moments: List<Moment>,
    val conversion: Conversion,
    val situations: List<Bucket>,
    val punishing: Punishing,
    val bestKinds: List<Bucket>,
    val missedForcing: List<Moment>,
    val timeTaken: List<Bucket>,
    val forcingPractise: List<String> = emptyList(),
    val endgames: List<EndgameRow> = emptyList(),
    /** Null when the games played aren't known (only the reviewed ones). */
    val sessions: Sessions? = null,
    val decided: Decided? = null,
    val time: TimeUse? = null,
)

fun insights(all: List<ReviewedGame>, f: InsightFilter, batchKeys: Set<String>, now: Long = System.currentTimeMillis(), played: List<PlayedGame> = emptyList()): Insights {
    val (games, before) = select(all, f, batchKeys, now)
    val sittings = played.takeIf { it.isNotEmpty() }?.let { p ->
        sessions(p, selectPlayed(p, f, batchKeys, now).map { it.key }.toSet(), all.associateBy { it.key })
    }
    return Insights(
        games, summary(games), before?.let(::summary), trend(games),
        byPhase(games), byPiece(games), byClock(games), byOpponent(games), openings(games), costliest(games),
        conversion(games), bySituation(games), punishing(games), byBestKind(games), missedForcing(games), byTimeTaken(games),
        missedForcingPractise(games), endgames(games), sittings, decided(games), timeUse(games),
    )
}

/** The games as CSV: one row each, with what Insights counts. */
fun csv(games: List<ReviewedGame>): String = buildString {
    appendLine("date,site,colour,opponent,opponent_rating,rating,time_class,result,score,accuracy,opening,blunders,mistakes,inaccuracies,key")
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm")
    fun q(s: String?) = if (s == null) "" else if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    for (g in games) {
        val r = g.game
        listOf(
            fmt.format(java.util.Date(r.endedAt)), r.source, r.color, q(r.opponent), r.oppRating?.toString() ?: "", r.rating?.toString() ?: "",
            r.timeClass, r.result ?: "", g.score?.toString() ?: "", r.accuracy?.let { "%.1f".format(it) } ?: "", q(r.openingName),
            g.mine.count { it.cls == "BLUNDER" }.toString(), g.mine.count { it.cls == "MISTAKE" || it.cls == "MISS" }.toString(),
            g.mine.count { it.cls == "INACCURACY" }.toString(), r.key,
        ).joinTo(this, ",")
        append('\n')
    }
}

// ── Endgames by type ──

/** The kind of endgame a position is, from the pieces on the board besides kings and pawns. */
fun endgameKind(fen: String): String {
    val board = fen.substringBefore(' ')
    val q = board.count { it == 'q' || it == 'Q' }
    val r = board.count { it == 'r' || it == 'R' }
    val m = board.count { it in "nNbB" }
    return when {
        q == 0 && r == 0 && m == 0 -> "pawn"
        q == 0 && m == 0 -> "rook"
        q == 0 && r == 0 -> "minor"
        q == 0 -> "rook-minor"
        r == 0 && m == 0 -> "queen"
        else -> "queen-other"
    }
}

val ENDGAME_KINDS = listOf(
    "pawn" to "Kings and pawns", "rook" to "Rooks", "minor" to "Minor pieces",
    "rook-minor" to "Rooks and minors", "queen" to "Queens", "queen-other" to "Queens and more",
)

/** One kind of endgame: the user's moves in it, how often they won it from a winning position, and its errors to practise. */
data class EndgameRow(
    val key: String, val label: String, val moves: Bucket,
    val games: Int, val winning: Int, val wonFromWinning: Int, val drewFromWinning: Int,
    val practise: List<String>,
) {
    val convertPct: Double? get() = if (winning == 0) null else (wonFromWinning + drewFromWinning * 0.5) * 100 / winning
}

/** The user's endgame moves by kind of endgame. A game that passes through two kinds counts in both. */
fun endgames(games: List<ReviewedGame>): List<EndgameRow> {
    val tagged = games.flatMap { g -> g.mine.filter { it.phase == "endgame" && it.fen != null && it.cls != "BOOK" }.map { Triple(g, it, endgameKind(it.fen!!)) } }
    return ENDGAME_KINDS.map { (key, label) ->
        val here = tagged.filter { it.third == key }
        val byGame = here.groupBy { it.first }
        val winning = byGame.filter { (g, ms) -> g.score != null && ms.any { it.second.winBefore >= WINNING } }.keys
        EndgameRow(
            key, label, bucket(label, here.map { it.second }),
            byGame.size, winning.size, winning.count { it.score == 1.0 }, winning.count { it.score == 0.5 },
            practiseIds(here.filter { it.second.cls in ERRORS }.map { it.first to it.second }),
        )
    }
}

// ── Tilt and fatigue ──

/** A game played, reviewed or not: enough to place it in a session and score it. */
data class PlayedGame(val key: String, val ended: Long, val score: Double?, val timeClass: String, val colour: String, val source: String)

/** Games that end within this long of the one before are one sitting. */
const val SESSION_GAP_MS = 60 * 60 * 1000L

/** How a group of games went: how many, the points per game, and the accuracy of those reviewed. */
data class Form(val label: String, val games: Int, val scorePct: Double?, val reviewed: Int, val accuracy: Double?)

data class Sessions(
    /** After a win, a draw, a loss, two or more losses in a row, and the first game of a sitting. */
    val after: List<Form>,
    /** The 1st, 2nd, 3rd, 4th–5th and 6th-on game of a sitting. */
    val through: List<Form>,
    val sessions: Int,
)

/**
 * Sittings are worked out from every game played ([played], on every site and time control, as the user sat at the
 * board), then the games the filter keeps ([keep], by key) are counted; accuracy is from those reviewed ([reviewed]).
 */
fun sessions(played: List<PlayedGame>, keep: Set<String>, reviewed: Map<String, ReviewedGame>): Sessions {
    data class Placed(val g: PlayedGame, val index: Int, val prev: Double?, val lossStreak: Int)
    val placed = ArrayList<Placed>()
    var sessions = 0
    var index = 0
    var streak = 0
    var last: PlayedGame? = null
    for (g in played.sortedBy { it.ended }) {
        val prev = last
        if (prev == null || g.ended - prev.ended > SESSION_GAP_MS) { index = 0; streak = 0; sessions++ }
        placed += Placed(g, index, if (index == 0) null else prev?.score, streak)
        index++
        streak = if (g.score == 0.0) streak + 1 else 0
        last = g
    }
    val kept = placed.filter { it.g.key in keep }
    fun form(label: String, ps: List<Placed>): Form {
        val acc = ps.mapNotNull { reviewed[it.g.key]?.game?.accuracy }
        return Form(label, ps.size, ps.mapNotNull { it.g.score }.takeIf { it.isNotEmpty() }?.average()?.times(100), acc.size, acc.takeIf { it.isNotEmpty() }?.average())
    }
    return Sessions(
        after = listOf(
            form("First of a sitting", kept.filter { it.index == 0 }),
            form("After a win", kept.filter { it.prev == 1.0 }),
            form("After a draw", kept.filter { it.prev == 0.5 }),
            form("After a loss", kept.filter { it.prev == 0.0 }),
            form("After 2+ losses in a row", kept.filter { it.index > 0 && it.lossStreak >= 2 }),
        ),
        through = listOf(
            form("1st game", kept.filter { it.index == 0 }),
            form("2nd game", kept.filter { it.index == 1 }),
            form("3rd game", kept.filter { it.index == 2 }),
            form("4th or 5th", kept.filter { it.index in 3..4 }),
            form("6th or later", kept.filter { it.index >= 5 }),
        ),
        sessions = sessions,
    )
}

/** The played games the filter keeps, newest first (the last batch keeps its reviewed games). */
fun selectPlayed(played: List<PlayedGame>, f: InsightFilter, batchKeys: Set<String>, now: Long): List<PlayedGame> {
    val day = 24 * 60 * 60 * 1000L
    val fit = played.filter { g ->
        (f.time == null || timeGroup(g.timeClass) == f.time) &&
            (f.colour == null || g.colour == f.colour) &&
            (f.site == null || siteOf(g.source) == f.site) &&
            (!f.batch || g.key in batchKeys) &&
            (f.batch || f.period.days == null || g.ended >= now - f.period.days * day)
    }.sortedByDescending { it.ended }
    return f.lastN?.let { fit.take(it) } ?: fit
}

// ── Where losses were decided ──

/** The user's winning chances must stay under this to the end for a loss to count as decided. */
const val DECIDED = 30.0

data class Share(val label: String, val count: Int, val of: Int) {
    val pct: Double? get() = if (of == 0) null else count * 100.0 / of
}

data class Decided(
    val losses: Int,
    /** How: one move of the user's, a slide of smaller ones, on time while still in it, or resigned (or left) while still in it. */
    val how: List<Share>,
    /** At which move number, of the losses decided on the board. */
    val atMove: List<Share>,
    val byPhase: List<Share>,
    /** The single moves that decided a loss, costliest first. */
    val moments: List<Moment>,
    val practise: List<String>,
)

/** A loss's deciding move: the last after which the user's chances stayed under [DECIDED] to the end. Null if they never did. */
private fun decidingMove(g: ReviewedGame): MoveRecord? {
    val mine = g.mine.map { it.i }.toSet()
    fun before(m: MoveRecord) = if (m.i in mine) m.winBefore else 100 - m.winBefore
    fun after(m: MoveRecord) = if (m.i in mine) m.winAfter else 100 - m.winAfter
    val moves = g.moves.sortedBy { it.i }
    val k = moves.indexOfLast { before(it) >= DECIDED }
    if (k < 0 || after(moves[k]) >= DECIDED) return null
    return moves[k]
}

/** A single move of the user's that lost this much or more decided the game by itself. */
const val ONE_MOVE = 20.0

fun decided(games: List<ReviewedGame>, top: Int = 5): Decided {
    val losses = games.filter { it.score == 0.0 && it.moves.isNotEmpty() }
    val found = losses.map { g -> g to decidingMove(g) }
    val onBoard = found.mapNotNull { (g, m) -> m?.let { g to it } }
    fun mine(g: ReviewedGame, m: MoveRecord) = g.mine.any { it.i == m.i }
    val single = onBoard.filter { (g, m) -> mine(g, m) && m.winBefore - m.winAfter >= ONE_MOVE }
    fun number(m: MoveRecord) = m.fen?.split(' ')?.getOrNull(5)?.toIntOrNull() ?: ((m.i + 1) / 2)
    val n = onBoard.size
    return Decided(
        losses.size,
        listOf(
            Share("One move of yours", single.size, losses.size),
            Share("A slide", n - single.size, losses.size),
            // Not decided on the board: the clock, or resigning (or leaving) while still in the game.
            Share("On time, still in it", found.count { (g, m) -> m == null && g.game.timeout != 0 }, losses.size),
            Share("Resigned or left", found.count { (g, m) -> m == null && g.game.timeout == 0 }, losses.size),
        ),
        listOf("Moves 1–15" to 1..15, "16–25" to 16..25, "26–35" to 26..35, "36–50" to 36..50, "51 on" to 51..Int.MAX_VALUE)
            .map { (label, r) -> Share(label, onBoard.count { number(it.second) in r }, n) },
        listOf("opening" to "Opening", "middlegame" to "Middlegame", "endgame" to "Endgame")
            .map { (key, label) -> Share(label, onBoard.count { it.second.phase == key }, n) },
        single.sortedByDescending { (_, m) -> m.winBefore - m.winAfter }.take(top).map { (g, m) -> moment(g, m) },
        practiseIds(single),
    )
}

// ── Time management ──

/** One phase of the game: the share of the starting time spent in it, a game on average, by the user and by the opponents. */
data class PhaseTime(val label: String, val mine: Double, val theirs: Double)

/** Games of one time control that ended on time, and how the user stood in the losses. */
data class FlagRow(
    val label: String, val games: Int, val lostOnTime: Int, val wonOnTime: Int,
    /** The losses on time by the user's chances at the end: ahead (60%+), level, behind (under 40%). */
    val lostAhead: Int, val lostLevel: Int, val lostBehind: Int,
)

/** A game lost on time while ahead: where it ended, the user's chances then, and its time control. */
data class Flagged(val moment: Moment, val chance: Double, val time: String)

data class TimeUse(
    /** Games with a known time control and clock times. */
    val games: Int,
    val phases: List<PhaseTime>,
    /** The share of the starting time left at the end, on average. */
    val leftMine: Double, val leftTheirs: Double,
    /** Games in which the user, or the opponent, got below [SHORT] of the starting time before a move. */
    val shortMine: Int, val shortTheirs: Int,
    /** The typical move (the median) at which the user got there. */
    val shortAt: Int?,
    /** Points per game, as a percentage, in the games where the user got short of time and in the others. */
    val scoreShort: Double?, val scoreNotShort: Double?,
    val flags: List<FlagRow>,
    val flagged: List<Flagged>,
    /** The user's long thinks (a move that took [LONG_THINK] of the starting time or more): a game on average, their error rate and the rest's, and how many came in the opening. */
    val longPerGame: Double, val longErrorRate: Double?, val otherErrorRate: Double?, val longInOpening: Int, val longTotal: Int,
)

/** Below this share of the starting time, the user is short of time. */
const val SHORT = 0.10

/** A move that takes this share of the starting time or more is a long think. */
const val LONG_THINK = 0.10

/** Where the user's clock goes, from the games with clock times; only those count. */
fun timeUse(games: List<ReviewedGame>, top: Int = 5): TimeUse {
    data class Clocked(val g: ReviewedGame, val base: Double, val mine: List<MoveRecord>, val theirs: List<MoveRecord>)
    val clocked = games.mapNotNull { g ->
        val base = g.game.base?.takeIf { it > 0 }?.toDouble() ?: return@mapNotNull null
        if (g.moves.none { it.clock != null && it.spent != null }) return@mapNotNull null
        val mineIs = g.mine.map { it.i }.toSet()
        Clocked(g, base, g.moves.filter { it.i in mineIs }, g.moves.filter { it.i !in mineIs })
    }
    val n = clocked.size
    fun avg(f: (Clocked) -> Double) = if (n == 0) 0.0 else clocked.sumOf(f) / n
    val inc = { c: Clocked -> (c.g.game.inc ?: 0).toDouble() }
    fun before(c: Clocked, m: MoveRecord) = m.clock?.let { it + (m.spent ?: 0.0) - inc(c) }
    fun spentIn(ms: List<MoveRecord>, phase: String) = ms.filter { it.phase == phase }.sumOf { it.spent ?: 0.0 }
    val phases = listOf("opening" to "Opening", "middlegame" to "Middlegame", "endgame" to "Endgame").map { (key, label) ->
        PhaseTime(label, avg { spentIn(it.mine, key) / it.base }, avg { spentIn(it.theirs, key) / it.base })
    }
    fun left(ms: List<MoveRecord>, base: Double) = (ms.lastOrNull { it.clock != null }?.clock ?: base) / base
    fun firstShort(c: Clocked, ms: List<MoveRecord>) = ms.firstOrNull { m -> before(c, m)?.let { it < SHORT * c.base } == true }
    val shortGames = clocked.mapNotNull { c -> firstShort(c, c.mine)?.let { c to it } }
    val shortKeys = shortGames.map { it.first.g.key }.toSet()
    fun number(m: MoveRecord) = m.fen?.split(' ')?.getOrNull(5)?.toIntOrNull() ?: ((m.i + 1) / 2)
    fun scorePct(gs: List<ReviewedGame>) = gs.mapNotNull { it.score }.takeIf { it.isNotEmpty() }?.average()?.times(100)

    // How the user stood at the end of a game: their chances after the last move, whoever made it.
    fun endChance(g: ReviewedGame): Double? {
        val last = g.moves.maxByOrNull { it.i } ?: return null
        val mine = g.mine.any { it.i == last.i }
        return if (mine) last.winAfter else 100 - last.winAfter
    }
    val onTime = clocked.filter { it.g.game.timeout != 0 && it.g.score != null }
    val flags = clocked.groupBy { timeGroup(it.g.game.timeClass) }.toSortedMap(compareBy { listOf("bullet", "blitz", "rapid", "classical").indexOf(it) })
        .map { (group, cs) ->
            val lost = cs.filter { it.g.game.timeout != 0 && it.g.score == 0.0 }.map { endChance(it.g) }
            FlagRow(
                group.replaceFirstChar(Char::uppercase), cs.size, lost.size, cs.count { it.g.game.timeout != 0 && it.g.score == 1.0 },
                lost.count { it != null && it >= AHEAD }, lost.count { it != null && it > 100 - AHEAD && it < AHEAD }, lost.count { it == null || it <= 100 - AHEAD },
            )
        }
    val flagged = onTime.filter { it.g.score == 0.0 }.mapNotNull { c ->
        val chance = endChance(c.g)?.takeIf { it >= AHEAD } ?: return@mapNotNull null
        val last = c.mine.lastOrNull() ?: return@mapNotNull null
        Flagged(moment(c.g, last), chance, timeGroup(c.g.game.timeClass).replaceFirstChar(Char::uppercase))
    }.sortedByDescending { it.chance }.take(top)

    val myMoves = clocked.flatMap { c -> c.mine.filter { it.cls != "BOOK" && it.spent != null }.map { c to it } }
    val long = myMoves.filter { (c, m) -> m.spent!! >= LONG_THINK * c.base }
    val other = myMoves.filter { (c, m) -> m.spent!! < LONG_THINK * c.base }
    fun errRate(ms: List<Pair<Clocked, MoveRecord>>) = if (ms.isEmpty()) null else ms.count { it.second.cls in ERRORS } * 100.0 / ms.size
    return TimeUse(
        n, phases,
        avg { left(it.mine, it.base) }, avg { left(it.theirs, it.base) },
        shortGames.size, clocked.count { c -> firstShort(c, c.theirs) != null },
        shortGames.map { number(it.second) }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] },
        scorePct(clocked.filter { it.g.key in shortKeys }.map { it.g }), scorePct(clocked.filter { it.g.key !in shortKeys }.map { it.g }),
        flags, flagged,
        if (n == 0) 0.0 else long.size.toDouble() / n, errRate(long), errRate(other), long.count { it.second.phase == "opening" }, long.size,
    )
}
