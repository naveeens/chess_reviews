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

/**
 * The order of a practice set (mistakes and puzzles alike): the ones due again and the ones never tried, alternating
 * until one kind runs out and then the rest of the other; or one kind first.
 */
enum class PractiseOrder(val label: String, val hint: String) {
    MIXED("Mixed", "Due again and never tried, one after the other"),
    NEW_FIRST("New first", "Positions you have never tried, then the ones due again"),
    DUE_FIRST("Due first", "The ones due again, then new ones");

    /** [due] and [fresh] (each already in its own order) as one set in this order. */
    fun <T> arrange(due: List<T>, fresh: List<T>): List<T> = when (this) {
        DUE_FIRST -> due + fresh
        NEW_FIRST -> fresh + due
        MIXED -> buildList {
            val n = maxOf(due.size, fresh.size)
            for (i in 0 until n) { due.getOrNull(i)?.let(::add); fresh.getOrNull(i)?.let(::add) }
        }
    }

    companion object {
        /** The set sizes on offer; 0 is endless: the set goes on until you stop. */
        val SIZES = listOf(10, 20, 50, 0)
        fun sizeLabel(n: Int) = if (n == 0) "Endless" else "$n"
    }
}

/** The pieces on the board: the classic set, or the app's own (a crown for a king). */
enum class PieceSet(val title: String) { CBURNETT("Cburnett"), WRKLABS("Wrklabs") }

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
    val pieceSet: PieceSet = PieceSet.CBURNETT,
    /** Positions in a practice set of mistakes or puzzles; 0 is endless. */
    val practiseSize: Int = 50,
    val practiseOrder: PractiseOrder = PractiseOrder.MIXED,
) {
    val hasAccounts get() = chesscomUser.isNotBlank() || lichessUser.isNotBlank()
}

/** The settings, kept in the app's own preferences file. Change one with [update]; collect [state] to follow them. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read().also { wrklabs.chess.ui.currentPieceSet.value = it.pieceSet })
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val value: AppSettings get() = _state.value

    fun update(change: AppSettings.() -> AppSettings) {
        val next = _state.value.change()
        _state.value = next
        // Boards read the set as snapshot state, so they redraw with it at once.
        wrklabs.chess.ui.currentPieceSet.value = next.pieceSet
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
            opponentReply = prefs.getBoolean("opponentReply", d.opponentReply),
            showHumanMoves = prefs.getBoolean("showHumanMoves", d.showHumanMoves),
            peopleLines = prefs.getBoolean("peopleLines", d.peopleLines),
            analyseWhilePlaying = prefs.getBoolean("analyseWhilePlaying", d.analyseWhilePlaying),
            playEvalBar = prefs.getBoolean("playEvalBar", d.playEvalBar),
            lineLength = prefs.getInt("lineLength", d.lineLength).coerceIn(wrklabs.chess.ui.ShowLine.OPTIONS.first(), wrklabs.chess.ui.ShowLine.OPTIONS.last()),
            pieceSet = prefs.enum("pieceSet", d.pieceSet),
            practiseSize = prefs.getInt("practiseSize", d.practiseSize).takeIf { it in PractiseOrder.SIZES } ?: d.practiseSize,
            practiseOrder = prefs.enum("practiseOrder", d.practiseOrder),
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
        // Boards read the set as snapshot state, so they redraw with it at once.
        wrklabs.chess.ui.currentPieceSet.value = next.pieceSet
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
        "opponentReply" to s.opponentReply,
        "showHumanMoves" to s.showHumanMoves,
        "peopleLines" to s.peopleLines,
        "analyseWhilePlaying" to s.analyseWhilePlaying,
        "playEvalBar" to s.playEvalBar,
        "lineLength" to s.lineLength,
        "pieceSet" to s.pieceSet.name,
        "practiseSize" to s.practiseSize,
        "practiseOrder" to s.practiseOrder.name,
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
