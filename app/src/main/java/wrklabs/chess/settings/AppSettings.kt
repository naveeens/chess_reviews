package wrklabs.chess.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import wrklabs.chess.ui.BoardTheme
import wrklabs.chess.ui.theme.AccentChoice

/** How hard the engine looks: a depth for each position of a review and the most time it may take over it, and the depth of the live lines in Analyze. */
enum class ReviewSpeed(val label: String, val depth: Int, val moveMs: Long, val liveDepth: Int, val hint: String) {
    FAST("Fast", 12, 200, 16, "Reviews are about 15 seconds a game. Finds the blunders. Live analysis depth 16."),
    BALANCED("Balanced", 14, 450, 20, "Reviews are about 35 seconds a game. Live analysis depth 20."),
    DEEP("Deep", 18, 1200, 26, "Reviews are about a minute and a half a game. More accurate. Live analysis depth 26."),
}

/** The ratings that can be given: 600 to 2600, in hundreds (what Maia covers). */
val RATINGS = 600..2600 step 100

/** The daily goals that can be set: 15 to 200, in fives. */
val PRACTISE_LENGTHS = 15..200 step 5

/** How much of the daily goal is new positions, for mistakes and puzzles each: 0 to 100 percent, in tens. */
val NEW_SHARES = 0..100 step 10

/**
 * A practice: the ones due again and the ones never tried, one of each in turn until one kind runs out, then the rest of
 * the other. Both lists come already in their own order.
 */
fun <T> mixed(due: List<T>, fresh: List<T>): List<T> = buildList {
    for (i in 0 until maxOf(due.size, fresh.size)) { due.getOrNull(i)?.let(::add); fresh.getOrNull(i)?.let(::add) }
}

/**
 * [size] of [due] and [fresh] together, [newShare] percent of them new and the rest repeats. When one kind is short, the
 * other makes up the number. [size] 0 takes them all, whatever the share.
 */
fun <T> pick(due: List<T>, fresh: List<T>, size: Int, newShare: Int): List<T> {
    if (size <= 0) return mixed(due, fresh)
    val wantNew = (size * newShare.coerceIn(0, 100) + 50) / 100
    val nNew = minOf(fresh.size, maxOf(wantNew, size - due.size))
    val nDue = minOf(due.size, size - nNew)
    return mixed(due.take(nDue), fresh.take(nNew))
}

data class AppSettings(
    val accent: AccentChoice = AccentChoice.DENIM,
    val boardTheme: BoardTheme = BoardTheme.GREEN,
    val coordinates: Boolean = true,
    val highlightLastMove: Boolean = true,
    val showLegalMoves: Boolean = true,
    /** Next to each player: the pieces they have taken, and the points they are ahead. */
    val showMaterial: Boolean = true,
    val showArrows: Boolean = true,
    /** The Analyze tab's engine: off, it neither searches nor shows the bar and lines. */
    val analysisEngine: Boolean = true,
    val showEvalBar: Boolean = true,
    /** On the Analyze tab: an arrow for what the opponent would play if it were their move. */
    val threatArrows: Boolean = true,
    /** On the Analyze tab: each move gets a mark (Best, Mistake…) once the engine has looked at it. */
    val moveFeedback: Boolean = true,
    val sound: Boolean = true,
    val chesscomUser: String = "",
    val lichessUser: String = "",
    val reviewSpeed: ReviewSpeed = ReviewSpeed.FAST,
    /** Start a review as soon as a game opens, unless it has one already. */
    val autoReview: Boolean = true,
    /** A game against Maia is reviewed by itself once it ends, so its mistakes join your mistakes. */
    val reviewPlayed: Boolean = true,
    /** In a review, the engine answers the moves you make off the game with the opponent's reply. */
    val opponentReply: Boolean = false,
    /** On the analysis board: what players of a rating play here, and how often they play the move on the board (Maia). */
    val showHumanMoves: Boolean = true,
    /** Under the move strip on the analysis board: what people play (true), or the engine's lines (false). */
    val peopleLines: Boolean = false,
    /** How many moves "Show line" and the best line play out. */
    val lineLength: Int = wrklabs.chess.ui.ShowLine.DEFAULT,
    /** In a game against Maia, the engine looks at the positions as they come, so the review is ready when it ends. */
    val analyseWhilePlaying: Boolean = true,
    /** In a game against Maia, a move that gives the game away is checked with the engine before it is played. */
    /** The evaluation bar beside the board when playing Maia. */
    val playEvalBar: Boolean = false,
    /** How much of the daily goal is new: percent of a practice from the home page that is new mistakes, and new puzzles. */
    val mistakesNew: Int = 50,
    val puzzlesNew: Int = 50,
    /** The daily goal: how many of your mistakes, and how many puzzles, to practise each day. */
    val practiseLength: Int = 30,
    /** Your rating: given at the start or in Settings, then moved by rated games against Maia. Maia plays at it. */
    val rating: Int = 1500,
    /** The first-run introduction has been seen (or skipped). */
    val onboarded: Boolean = false,
) {
    val hasAccounts get() = chesscomUser.isNotBlank() || lichessUser.isNotBlank()
}

/** The settings, kept in the app's own preferences file. Change one with [update]; collect [state] to follow them. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val value: AppSettings get() = _state.value

    fun update(change: AppSettings.() -> AppSettings) {
        val next = _state.value.change()
        _state.value = next
        write(next)
    }

    private inline fun <reified E : Enum<E>> SharedPreferences.enum(key: String, default: E): E =
        getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    private fun read(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            accent = prefs.enum("accent", d.accent),
            boardTheme = prefs.enum("boardTheme", d.boardTheme),
            coordinates = prefs.getBoolean("coordinates", d.coordinates),
            highlightLastMove = prefs.getBoolean("highlightLastMove", d.highlightLastMove),
            showLegalMoves = prefs.getBoolean("showLegalMoves", d.showLegalMoves),
            showMaterial = prefs.getBoolean("showMaterial", d.showMaterial),
            showArrows = prefs.getBoolean("showArrows", d.showArrows),
            analysisEngine = prefs.getBoolean("analysisEngine", d.analysisEngine),
            showEvalBar = prefs.getBoolean("showEvalBar", d.showEvalBar),
            threatArrows = prefs.getBoolean("threatArrows", d.threatArrows),
            moveFeedback = prefs.getBoolean("moveFeedback", d.moveFeedback),
            sound = prefs.getBoolean("sound", d.sound),
            chesscomUser = prefs.getString("chesscomUser", "") ?: "",
            lichessUser = prefs.getString("lichessUser", "") ?: "",
            reviewSpeed = prefs.enum("reviewSpeed", d.reviewSpeed),
            autoReview = prefs.getBoolean("autoReview", d.autoReview),
            reviewPlayed = prefs.getBoolean("reviewPlayed", d.reviewPlayed),
            opponentReply = prefs.getBoolean("opponentReply", d.opponentReply),
            showHumanMoves = prefs.getBoolean("showHumanMoves", d.showHumanMoves),
            peopleLines = prefs.getBoolean("peopleLines", d.peopleLines),
            analyseWhilePlaying = prefs.getBoolean("analyseWhilePlaying", d.analyseWhilePlaying),
            playEvalBar = prefs.getBoolean("playEvalBar", d.playEvalBar),
            lineLength = prefs.getInt("lineLength", d.lineLength).coerceIn(wrklabs.chess.ui.ShowLine.OPTIONS.first(), wrklabs.chess.ui.ShowLine.OPTIONS.last()),
            mistakesNew = prefs.getInt("mistakesNew", d.mistakesNew).let { ((it.coerceIn(0, 100) + 5) / 10) * 10 },
            puzzlesNew = prefs.getInt("puzzlesNew", d.puzzlesNew).let { ((it.coerceIn(0, 100) + 5) / 10) * 10 },
            rating = prefs.getInt("rating", d.rating).let { if (it == 0) d.rating else it.coerceIn(RATINGS.first, RATINGS.last) },
            // Someone with settings already kept is not new: the introduction is for a first launch.
            onboarded = prefs.getBoolean("onboarded", prefs.all.isNotEmpty()),
            practiseLength = prefs.getInt("practiseLength", d.practiseLength).let { n -> ((n.coerceIn(PRACTISE_LENGTHS.first, PRACTISE_LENGTHS.last) + 2) / 5) * 5 },
        )
    }

    /** The settings by the names they are kept under, as true/false, a whole number or text: for a backup. */
    fun exportEntries(): Map<String, Any> = entries(_state.value)

    /** Settings from a backup, written over these. A name this app doesn't have, or a value of the wrong kind, is left out. */
    fun restore(values: Map<String, Any>) {
        val known = entries(AppSettings())
        val e = prefs.edit()
        for ((k, v) in values) {
            when (known[k]) {
                is Boolean -> if (v is Boolean) e.putBoolean(k, v)
                is Int -> if (v is Int) e.putInt(k, v)
                is String -> if (v is String) e.putString(k, v)
                else -> {}
            }
        }
        e.commit()
        val next = read()
        _state.value = next
    }

    private fun entries(s: AppSettings): Map<String, Any> = linkedMapOf(
        "accent" to s.accent.name,
        "boardTheme" to s.boardTheme.name,
        "coordinates" to s.coordinates,
        "highlightLastMove" to s.highlightLastMove,
        "showLegalMoves" to s.showLegalMoves,
        "showMaterial" to s.showMaterial,
        "showArrows" to s.showArrows,
        "analysisEngine" to s.analysisEngine,
        "showEvalBar" to s.showEvalBar,
        "threatArrows" to s.threatArrows,
        "moveFeedback" to s.moveFeedback,
        "sound" to s.sound,
        "chesscomUser" to s.chesscomUser,
        "lichessUser" to s.lichessUser,
        "reviewSpeed" to s.reviewSpeed.name,
        "autoReview" to s.autoReview,
        "reviewPlayed" to s.reviewPlayed,
        "opponentReply" to s.opponentReply,
        "showHumanMoves" to s.showHumanMoves,
        "peopleLines" to s.peopleLines,
        "analyseWhilePlaying" to s.analyseWhilePlaying,
        "playEvalBar" to s.playEvalBar,
        "lineLength" to s.lineLength,
        "mistakesNew" to s.mistakesNew,
        "puzzlesNew" to s.puzzlesNew,
        "practiseLength" to s.practiseLength,
        "rating" to s.rating,
        "onboarded" to s.onboarded,
    )

    private fun write(s: AppSettings) {
        val e = prefs.edit()
        for ((k, v) in entries(s)) when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            else -> e.putString(k, v.toString())
        }
        e.apply()
    }
}
