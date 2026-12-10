package wrklabs.chess

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import wrklabs.chess.billing.BillingManager
import wrklabs.chess.billing.ProAccess
import wrklabs.chess.db.AppDatabaseHelper
import wrklabs.chess.db.CardRepository
import wrklabs.chess.db.GameRepository
import wrklabs.chess.db.KvRepository
import wrklabs.chess.db.PuzzleRepository
import wrklabs.chess.engine.StockfishEngine
import wrklabs.chess.maia.MaiaEngine
import wrklabs.chess.review.ReviewService
import wrklabs.chess.settings.SettingsStore

/** The app's long-lived parts, made once: the settings, the database and the engine. */
object Graph {
    lateinit var settings: SettingsStore
        private set
    lateinit var games: GameRepository
        private set
    lateinit var cards: CardRepository
        private set
    lateinit var puzzles: PuzzleRepository
        private set
    lateinit var kv: KvRepository
        private set
    lateinit var imported: wrklabs.chess.db.ImportedRepository
        private set
    lateinit var engine: StockfishEngine
        private set
    lateinit var reviews: ReviewService
        private set
    lateinit var maia: MaiaEngine
        private set
    lateinit var scanner: wrklabs.chess.scan.BoardScanner
        private set
    lateinit var play: wrklabs.chess.play.PlayStore
        private set
    lateinit var pro: ProAccess
        private set
    /** The last analysis boards, so one cleared away with the app comes back. */
    lateinit var recentAnalyses: wrklabs.chess.db.RecentAnalyses
        private set
    /** Reviews games one after another, on the app's engine, while no screen needs it. */
    lateinit var batch: wrklabs.chess.review.BatchReviewer
        private set
    lateinit var billing: BillingManager
        private set
    private var ready = false

    fun init(context: Context) {
        if (ready) return
        val app = context.applicationContext
        val db = AppDatabaseHelper.getInstance(app)
        settings = SettingsStore(app)
        games = GameRepository(db)
        cards = CardRepository(db)
        puzzles = PuzzleRepository(db, app)
        kv = KvRepository(db)
        imported = wrklabs.chess.db.ImportedRepository(db)
        engine = StockfishEngine(app)
        reviews = ReviewService(app, engine, games)
        maia = MaiaEngine(app)
        scanner = wrklabs.chess.scan.BoardScanner(app)
        play = wrklabs.chess.play.PlayStore(kv, imported)
        pro = ProAccess(app)
        recentAnalyses = wrklabs.chess.db.RecentAnalyses(kv)
        batch = wrklabs.chess.review.BatchReviewer(games, kv, { settings.value }, { pro.owned.value }, { reviews })
        billing = BillingManager(app, CoroutineScope(SupervisorJob() + Dispatchers.Main)) { pro.set(it) }.also { it.startConnection() }
        wrklabs.chess.sound.SoundPlayer.init(app)
        // The drills kept their pace and best scores here until 1.8; they keep nothing now.
        app.deleteSharedPreferences("squares")
        // The opening lessons kept a card for each position you got wrong until 1.8; the lessons are gone, so are they.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { cards.dropLineCards() } }
        ready = true
    }

    fun shutdown() {
        if (!ready) return
        billing.endConnection()
        engine.destroy()
        maia.close()
        scanner.close()
        ready = false
    }
}
