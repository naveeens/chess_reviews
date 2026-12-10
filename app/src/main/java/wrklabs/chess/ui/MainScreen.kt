package wrklabs.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import wrklabs.chess.settings.AppSettings
import wrklabs.chess.ui.theme.Palette

/** A board with no pieces on it. */
private const val EMPTY_BOARD = "8/8/8/8/8/8/8/8 w - - 0 1"

/** The pages under the home page; the drills open over it from [TrainScreen]. */
enum class Page { HOME, GAMES, SETTINGS, INSIGHTS }

@Composable
fun MainScreen(settings: AppSettings) {
    // A first launch starts with the introduction; the app proper (and its first fetch of games) after it.
    if (!settings.onboarded) { OnboardingScreen(settings, wrklabs.chess.Graph.settings) {}; return }
    val analysis: AnalysisViewModel = viewModel()
    val games: GamesViewModel = viewModel()
    val train: TrainViewModel = viewModel()
    val puzzles: PuzzleViewModel = viewModel()
    val review: ReviewViewModel = viewModel()
    val insights: wrklabs.chess.insights.InsightsViewModel = viewModel()
    var reviewOpen by remember { mutableStateOf(false) }
    // The board editor, over the pages, with the position it started from.
    var editorFen by rememberSaveable { mutableStateOf<String?>(null) }
    // The editor was opened to read a picture, and starts empty.
    var editorForPicture by rememberSaveable { mutableStateOf(false) }
    // The analysis board, a screen of its own over the pages.
    var analysisOpen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    val c = Palette.colors

    // An analysis board that was open when the app was cleared away opens again (its moves come back with it); back closes it for good.
    var openKnown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (wrklabs.chess.Graph.recentAnalyses.wasOpen()) analysisOpen = true; openKnown = true }
    LaunchedEffect(analysisOpen, openKnown) { if (openKnown) wrklabs.chess.Graph.recentAnalyses.setOpen(analysisOpen) }
    // Going to the background saves the board at once: the app may not come back.
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) analysis.saveNow() }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }
    // Only one screen drives the engine at a time: the analysis board steps aside while a review is open.
    LaunchedEffect(analysisOpen, reviewOpen) { analysis.setActive(analysisOpen && !reviewOpen) }
    val closeReview = {
        review.close()
        reviewOpen = false
        games.reload()
        // A finished review adds the game's mistakes: the home page's counts are read again.
        train.refreshSummary()
    }
    // A game against Maia asked for from a review or the analysis board: leave the review if it is open and go to Play.
    LaunchedEffect(Unit) {
        wrklabs.chess.play.PlayLaunch.request.collect { if (it != null) { if (reviewOpen) closeReview(); editorFen = null; analysisOpen = false; page = Page.HOME } }
    }
    /** Opens a reviewed game from Insights, at one of its moves if [index] says which. */
    val scope = rememberCoroutineScope()
    fun openReviewed(key: String, index: Int?) = scope.launch {
        val listed = games.state.value.items.firstOrNull { it.game.key == key }
        val (game, me) = listed?.let { it.game to it.me } ?: run {
            // A game no longer in the list (its account was removed) still has its PGN with the review.
            val r = wrklabs.chess.Graph.games.getGameWithMoves(key)?.first ?: return@launch
            val white = r.color == "white"
            wrklabs.chess.importer.ImportedGame(
                r.key, r.source, if (white) r.me else r.opponent, if (white) r.opponent else r.me,
                if (white) r.rating else r.oppRating, if (white) r.oppRating else r.rating, r.result ?: "*", r.timeClass, r.pgn ?: return@launch, r.endedAt,
            ) to r.me
        }
        review.open(game, me)
        reviewOpen = true
        if (index != null) { review.seekToMove(index); review.showBoard() }
    }
    // On the board, back goes to the summary; on the summary, back leaves the review.
    BackHandler(enabled = reviewOpen) { if (review.state.value.showBoard) review.showSummary() else closeReview() }

    // Games and Settings sit behind the home page: back comes home.
    BackHandler(enabled = page != Page.HOME && !reviewOpen && !analysisOpen && editorFen == null) { page = Page.HOME }
    // The batch review waits while a review or the analysis board has the engine, and carries on after.
    LaunchedEffect(reviewOpen) { wrklabs.chess.Graph.batch.hold("review", reviewOpen) }
    LaunchedEffect(analysisOpen) { wrklabs.chess.Graph.batch.hold("analysis", analysisOpen) }
    Box(Modifier.fillMaxSize()) {
    Scaffold(containerColor = c.bg) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).navigationBarsPadding()) {
            AnimatedContent(page, transitionSpec = { fadeThrough() }, label = "page") { shown ->
            when (shown) {
                Page.HOME -> TrainScreen(
                    train, puzzles, settings, games,
                    onOpenGames = { page = Page.GAMES }, onOpenSettings = { page = Page.SETTINGS },
                    onOpenAnalysis = { analysisOpen = true },
                    onOpenEditor = { editorForPicture = false; editorFen = wrklabs.chess.model.ChessBoard.DEFAULT_FEN },
                    onOpenPicture = { editorForPicture = true; editorFen = EMPTY_BOARD },
                    onOpenInsights = { page = Page.INSIGHTS },
                    onReviewGame = { game, me -> review.open(game, me); reviewOpen = true },
                )
                Page.GAMES -> ReadableWidth { GamesScreen(
                    games, settings,
                    onOpen = { item ->
                        review.open(item.game, item.me)
                        reviewOpen = true
                    },
                    onOpenSettings = { page = Page.SETTINGS },
                    onOpenAnalysis = { analysisOpen = true },
                    onBack = { page = Page.HOME },
                    onMistakes = { wrklabs.chess.play.DrillLaunch.request.value = Drill.Mistakes; page = Page.HOME },
                ) }
                Page.SETTINGS -> ReadableWidth { SettingsScreen(settings, onBack = { page = Page.HOME }) }
                Page.INSIGHTS -> wrklabs.chess.insights.InsightsScreen(
                    insights, games.state.collectAsState().value.items,
                    onBack = { page = Page.HOME },
                    onOpenMoment = { key, index -> openReviewed(key, index) },
                    // A phone reviews the newest few at a time: a long batch costs battery.
                    onReviewRest = { rest ->
                        wrklabs.chess.Graph.batch.add(rest.filter { it.played }.take(wrklabs.chess.insights.REVIEW_REST_MAX).map { wrklabs.chess.review.BatchItem(it.game, it.me) })
                    },
                    onPractise = { name, ids -> wrklabs.chess.play.DrillLaunch.practise.value = name to ids; page = Page.HOME },
                )
            }
            }
        }
    }
    // A review is a screen of its own, over the pages.
    AnimatedVisibility(reviewOpen, enter = overlayEnter, exit = overlayExit) {
        // It takes every touch itself: nothing reaches the list under it.
        Box(Modifier.fillMaxSize().background(c.bg).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
            ReviewScreen(
                review, settings,
                onBack = closeReview,
                onAnalyseFromHere = {
                    val state = review.state.value
                    analysis.openLine(state.info, review.lineToHere(), state.orientation)
                    review.close()
                    reviewOpen = false
                    analysisOpen = true
                },
            )
        }
    }
    // The analysis board is a screen of its own, over the pages.
    BackHandler(enabled = analysisOpen && !reviewOpen && editorFen == null) { analysisOpen = false }
    AnimatedVisibility(analysisOpen && !reviewOpen, enter = overlayEnter, exit = overlayExit) {
        Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
            AnalysisScreen(analysis, settings, onBack = { analysisOpen = false }, onEdit = { editorFen = it })
        }
    }
    // The editor is a screen of its own too. It keeps the position it opened with while it fades out.
    val editorStart = remember { arrayOfNulls<String>(1) }
    editorFen?.let { editorStart[0] = it }
    AnimatedVisibility(editorFen != null, enter = overlayEnter, exit = overlayExit) {
        val start = editorStart[0] ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
            BoardEditor(
                start, settings,
                onBack = { editorFen = null; editorForPicture = false },
                onAnalyse = { fen, side -> if (analysis.openFen(fen, side)) { editorFen = null; editorForPicture = false; analysisOpen = true } },
                onPlay = { fen -> wrklabs.chess.play.PlayLaunch.request.value = wrklabs.chess.play.PlayRequest(fen, null, null, "A position you set up") },
                startWithPicture = editorForPicture,
            )
        }
    }
    }
}
