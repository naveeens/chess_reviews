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
            opponentReply = prefs.getBoolean("opponentReply", d.opponentReply),
            showHumanMoves = prefs.getBoolean("showHumanMoves", d.showHumanMoves),
            peopleLines = prefs.getBoolean("peopleLines", d.peopleLines),
            analyseWhilePlaying = prefs.getBoolean("analyseWhilePlaying", d.analyseWhilePlaying),
            playEvalBar = prefs.getBoolean("playEvalBar", d.playEvalBar),
            lineLength = prefs.getInt("lineLength", d.lineLength).coerceIn(wrklabs.chess.ui.ShowLine.OPTIONS.first(), wrklabs.chess.ui.ShowLine.OPTIONS.last()),
        )
    }

    private fun write(s: AppSettings) {
        prefs.edit()
            .putString("accent", s.accent.name)
            .putString("boardTheme", s.boardTheme.name)
            .putBoolean("coordinates", s.coordinates)
            .putBoolean("highlightLastMove", s.highlightLastMove)
            .putBoolean("showLegalMoves", s.showLegalMoves)
            .putBoolean("showMaterial", s.showMaterial)
            .putBoolean("showArrows", s.showArrows)
            .putBoolean("analysisEngine", s.analysisEngine)
            .putBoolean("showEvalBar", s.showEvalBar)
            .putBoolean("threatArrows", s.threatArrows)
            .putBoolean("moveFeedback", s.moveFeedback)
            .putBoolean("sound", s.sound)
            .putString("chesscomUser", s.chesscomUser)
            .putString("lichessUser", s.lichessUser)
            .putString("reviewSpeed", s.reviewSpeed.name)
            .putBoolean("autoReview", s.autoReview)
            .putBoolean("opponentReply", s.opponentReply)
            .putBoolean("showHumanMoves", s.showHumanMoves)
            .putBoolean("peopleLines", s.peopleLines)
            .putBoolean("analyseWhilePlaying", s.analyseWhilePlaying)
            .putBoolean("playEvalBar", s.playEvalBar)
            .putInt("lineLength", s.lineLength)
            .apply()
    }
}
