package wrklabs.chess.play

import kotlinx.coroutines.flow.MutableStateFlow

/** A game to start from a given position, asked for from another screen (a review, the analysis board). */
data class PlayRequest(
    val fen: String,
    /** The side the user plays; the side to move when null. */
    val userWhite: Boolean? = null,
    /** The bot's rating; the user's level when null. */
    val botElo: Int? = null,
    /** Where it came from, shown on the setup screen: "Your game, move 14". */
    val label: String = "A position",
    /** An opening for Maia to keep to, by its [Prep.key]: the game then starts where the prep does, the user on its side. */
    val prep: String? = null,
)

/** The hand-over from the screen that asks to the Play screen. The Play screen takes the request and clears it. */
object PlayLaunch {
    val request = MutableStateFlow<PlayRequest?>(null)
}

/** A drill to open on the home page, from elsewhere (a finished batch review opens Your mistakes). */
object DrillLaunch {
    val request = MutableStateFlow<wrklabs.chess.ui.Drill?>(null)
    /** A set of your mistakes to practise (its name and the moves' ids, "gameKey#i"), from Insights. */
    val practise = MutableStateFlow<Pair<String, List<String>>?>(null)
}
