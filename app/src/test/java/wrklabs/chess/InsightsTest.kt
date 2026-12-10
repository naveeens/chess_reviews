package wrklabs.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import wrklabs.chess.db.GameRecord
import wrklabs.chess.db.MoveRecord
import wrklabs.chess.insights.*

class InsightsTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_000 * day
    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val afterE4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"

    private fun game(key: String, daysAgo: Int, color: String = "white", result: String = "1-0", acc: Double = 80.0, time: String = "blitz", source: String = "lichess", rating: Int = 1500, opp: Int = 1500, opening: String? = "Sicilian Defense: Najdorf", moves: List<MoveRecord> = emptyList()) =
        ReviewedGame(
            GameRecord(key = key, source = source, color = color, me = "me", opponent = "op$key", result = result, endedAt = now - daysAgo * day, timeClass = time, accuracy = acc, rating = rating, oppRating = opp, openingName = opening, base = 180, inc = 0),
            moves,
        )

    private fun move(key: String, i: Int, white: Boolean, cls: String, before: Double = 50.0, after: Double = 50.0, phase: String = "middlegame", piece: String = "N", clock: Double? = null, spent: Double? = null) =
        MoveRecord(key, i, cls, before, after, phase, piece, clock = clock, spent = spent, fen = if (white) start else afterE4, san = "Nf3", bestSan = "e4")

    @Test fun periodAndThePeriodBefore() {
        val all = listOf(game("a", 1), game("b", 10), game("c", 40), game("d", 70), game("e", 200))
        val (now30, before) = select(all, InsightFilter(period = Period.MONTH), emptySet(), now)
        assertEquals(listOf("a", "b"), now30.map { it.key })
        assertEquals(listOf("c"), before!!.map { it.key })
    }

    @Test fun lastNComparesWithTheNBefore() {
        val all = (1..7).map { game("g$it", it) }
        val (cur, prev) = select(all, InsightFilter(lastN = 3), emptySet(), now)
        assertEquals(listOf("g1", "g2", "g3"), cur.map { it.key })
        assertEquals(listOf("g4", "g5", "g6"), prev!!.map { it.key })
    }

    @Test fun allTimeHasNothingToCompare() = assertNull(select(listOf(game("a", 1)), InsightFilter(), emptySet(), now).second)

    @Test fun batchAgainstTheRest() {
        val all = listOf(game("a", 1), game("b", 2), game("c", 3, time = "bullet"))
        val (cur, prev) = select(all, InsightFilter(batch = true), setOf("b"), now)
        assertEquals(listOf("b"), cur.map { it.key })
        assertEquals(listOf("a", "c"), prev!!.map { it.key })
    }

    @Test fun filtersCombine() {
        val all = listOf(game("a", 1, time = "bullet"), game("b", 2, color = "black"), game("c", 3, source = "chesscom", time = "daily"), game("d", 4))
        assertEquals(listOf("d"), select(all, InsightFilter(time = "blitz", colour = "white", site = "lichess"), emptySet(), now).first.map { it.key })
        assertEquals(listOf("c"), select(all, InsightFilter(time = "classical"), emptySet(), now).first.map { it.key })
    }

    @Test fun summaryCountsOnlyMyMoves() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, white = true, cls = "BLUNDER"),
            move("a", 2, white = false, cls = "BLUNDER"),
            move("a", 3, white = true, cls = "MISS"),
        ))
        val s = summary(listOf(g, game("b", 2, result = "0-1"), game("c", 3, color = "black", result = "1/2-1/2")))
        assertEquals(3, s.games); assertEquals(1, s.wins); assertEquals(1, s.draws); assertEquals(1, s.losses)
        assertEquals(50.0, s.scorePct!!, 1e-9)
        assertEquals(1.0 / 3, s.blundersPerGame, 1e-9)
        assertEquals(1.0 / 3, s.mistakesPerGame, 1e-9)
    }

    @Test fun phaseBucketsLeaveOutBook() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BOOK", phase = "opening"),
            move("a", 3, true, "BEST", phase = "opening"),
            move("a", 5, true, "BLUNDER", 80.0, 20.0, phase = "endgame"),
        ))
        val b = byPhase(listOf(g))
        assertEquals(listOf(1, 0, 1), b.map { it.moves })
        assertEquals(100.0, b[0].accuracy!!, 1e-9)
        assertEquals(1, b[2].blunders)
        assertEquals(100.0, b[2].errorRate, 1e-9)
    }

    @Test fun clockBucketsUseTheTimeBeforeTheMove() {
        // Base 180: 170 s before the move is over half, 30 s is under a quarter, 10 s under 10%.
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BEST", clock = 168.0, spent = 2.0),
            move("a", 3, true, "MISTAKE", clock = 25.0, spent = 5.0),
            move("a", 5, true, "BLUNDER", clock = 8.0, spent = 2.0),
            move("a", 7, true, "BEST"),
        ))
        assertEquals(listOf(1, 0, 1, 1), byClock(listOf(g)).map { it.moves })
    }

    @Test fun costliestAreMineWorstFirst() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "MISTAKE", 60.0, 40.0),
            move("a", 2, false, "BLUNDER", 90.0, 5.0),
            move("a", 3, true, "BLUNDER", 70.0, 10.0),
        ))
        val m = costliest(listOf(g))
        assertEquals(listOf(3, 1), m.map { it.index })
        assertEquals(60.0, m[0].loss, 1e-9)
        assertEquals("1.", m[0].number)
    }

    @Test fun convertingAndSaving() {
        val won = game("a", 1, moves = listOf(move("a", 1, true, "BEST", 85.0, 85.0)))
        // Winning, then thrown away: the worst move after it counts, not the one before.
        val thrown = game("b", 2, result = "0-1", moves = listOf(
            move("b", 1, true, "MISTAKE", 60.0, 50.0),
            move("b", 3, true, "BEST", 90.0, 90.0),
            move("b", 5, true, "BLUNDER", 88.0, 10.0),
        ))
        val saved = game("c", 3, result = "1/2-1/2", moves = listOf(move("c", 1, true, "BEST", 15.0, 15.0)))
        val lostGame = game("d", 4, result = "0-1", moves = listOf(move("d", 1, true, "BEST", 10.0, 10.0)))
        // The opponent's winning chances don't count: only the user's.
        val theirs = game("e", 5, moves = listOf(move("e", 2, false, "BEST", 95.0, 95.0)))
        val cv = conversion(listOf(won, thrown, saved, lostGame, theirs))
        assertEquals(2, cv.winning); assertEquals(1, cv.wonFromWinning); assertEquals(50.0, cv.convertPct!!, 1e-9)
        assertEquals(2, cv.lost); assertEquals(1, cv.drewFromLost); assertEquals(50.0, cv.savePct!!, 1e-9)
        assertEquals(listOf(5), cv.slipped.map { it.index })
    }

    @Test fun practiceSets() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "MISTAKE", 65.0, 45.0),
            move("a", 3, true, "BLUNDER", 90.0, 20.0).copy(bestSan = "Qxf7+"),
            move("a", 5, true, "MISTAKE", 50.0, 30.0),   // not ahead
            move("a", 6, false, "BLUNDER", 50.0, 5.0), move("a", 7, true, "MISTAKE", 95.0, 70.0),
        ))
        assertEquals(listOf("a#3", "a#7", "a#1"), conversion(listOf(g)).practise)
        assertEquals(listOf("a#7"), punishing(listOf(g)).practise)
        assertEquals(listOf("a#3"), missedForcingPractise(listOf(g)))
    }

    @Test fun endgameKinds() {
        assertEquals(
            listOf("pawn", "rook", "minor", "rook-minor", "queen", "queen-other"),
            listOf("8/5k2/8/8/8/8/4K3/8 w - - 0 50", "8/5k2/8/r7/8/8/4K2R/8 w - - 0 50", "8/5k2/8/b7/8/8/4K1N1/8 w - - 0 50",
                "8/5k2/8/r7/8/8/4K1N1/8 w - - 0 50", "8/5k2/8/q7/8/8/4K3/7Q w - - 0 50", "8/5k2/8/q7/8/8/4K3/7R w - - 0 50").map(::endgameKind),
        )
        val rookFen = "8/5k2/8/r7/8/8/4K2R/8 w - - 0 50"
        val em = { key: String, i: Int, cls: String, b: Double, a: Double -> MoveRecord(key, i, cls, b, a, "endgame", "R", fen = rookFen, san = "Rh7+") }
        val won = game("a", 1, moves = listOf(em("a", 99, "BEST", 85.0, 85.0)))
        val drawn = game("b", 2, result = "1/2-1/2", moves = listOf(em("b", 99, "MISTAKE", 90.0, 50.0)))
        val rook = endgames(listOf(won, drawn)).first { it.key == "rook" }
        assertEquals(2, rook.games); assertEquals(2, rook.winning); assertEquals(75.0, rook.convertPct!!, 1e-9)
        assertEquals(listOf("b#99"), rook.practise)
    }

    @Test fun sittingsAndWhatFollowsALoss() {
        val h = 60 * 60 * 1000L
        val m = 60 * 1000L
        val played = listOf(
            PlayedGame("a", 10 * h, 0.0, "blitz", "white", "lichess"),
            PlayedGame("b", 10 * h + 10 * m, 0.0, "blitz", "white", "lichess"),
            PlayedGame("c", 10 * h + 20 * m, 1.0, "blitz", "white", "lichess"),
            // Over an hour later: a new sitting.
            PlayedGame("d", 12 * h, 0.5, "blitz", "white", "lichess"),
        )
        val ss = sessions(played, played.map { it.key }.toSet(), mapOf("c" to game("c", 1, acc = 70.0)))
        assertEquals(2, ss.sessions)
        val after = ss.after.associateBy { it.label }
        assertEquals(2, after.getValue("First of a sitting").games)
        assertEquals(2, after.getValue("After a loss").games)
        assertEquals(50.0, after.getValue("After a loss").scorePct!!, 1e-9)
        assertEquals(1, after.getValue("After 2+ losses in a row").games)
        assertEquals(70.0, after.getValue("After 2+ losses in a row").accuracy!!, 1e-9)
        assertEquals(listOf(2, 1, 1, 0, 0), ss.through.map { it.games })
    }

    @Test fun whereLossesWereDecided() {
        // White, lost: one blunder at move 2 (60 → 10) and never back over 30.
        val blunder = game("a", 1, result = "0-1", moves = listOf(
            move("a", 1, true, "BEST", 55.0, 55.0), move("a", 2, false, "BEST", 45.0, 45.0),
            move("a", 3, true, "BLUNDER", 60.0, 10.0), move("a", 4, false, "BEST", 90.0, 90.0), move("a", 5, true, "BEST", 10.0, 10.0),
        ))
        // A slide: 40 → 32 → 25, small steps.
        val slide = game("b", 2, result = "0-1", moves = listOf(
            move("b", 1, true, "INACCURACY", 40.0, 32.0), move("b", 2, false, "BEST", 68.0, 68.0), move("b", 3, true, "INACCURACY", 32.0, 25.0),
        ))
        // Lost on time while still fine, and resigned while still fine.
        val fine = game("c", 3, result = "0-1", moves = listOf(move("c", 1, true, "BEST", 60.0, 60.0)))
        val clock = fine.copy(game = fine.game.copy(key = "t", timeout = 1))
        val d = decided(listOf(blunder, slide, clock, fine, game("w", 4)))
        assertEquals(4, d.losses)
        assertEquals(listOf(1, 1, 1, 1), d.how.map { it.count })
        assertEquals(listOf(3), d.moments.map { it.index })
        assertEquals(listOf("a#3"), d.practise)
        assertEquals(2, d.atMove.sumOf { it.count })
    }

    @Test fun timeManagement() {
        // 180 s, no increment. Mine: 20 s in the opening, then a long think of 30 s in the middlegame that leaves 10 s (short).
        val flagged = game("a", 1, result = "0-1", moves = listOf(
            move("a", 1, true, "BEST", phase = "opening", clock = 160.0, spent = 20.0),
            move("a", 2, false, "BEST", phase = "opening", clock = 170.0, spent = 10.0),
            move("a", 3, true, "MISTAKE", 70.0, 65.0, phase = "middlegame", clock = 130.0, spent = 30.0),
            move("a", 4, false, "BEST", 35.0, 35.0, phase = "middlegame", clock = 160.0, spent = 10.0),
            move("a", 5, true, "BEST", 65.0, 65.0, phase = "middlegame", clock = 10.0, spent = 120.0),
            move("a", 7, true, "BEST", 65.0, 65.0, phase = "endgame", clock = 5.0, spent = 5.0),
        )).let { it.copy(game = it.game.copy(timeout = 1)) }
        val calm = game("b", 2, moves = listOf(move("b", 1, true, "BEST", phase = "opening", clock = 170.0, spent = 10.0)))
        val t = timeUse(listOf(flagged, calm))
        assertEquals(2, t.games)
        // Opening: (20 + 10) / 180 over two games.
        assertEquals(30.0 / 180 / 2, t.phases[0].mine, 1e-9)
        assertEquals(10.0 / 180 / 2, t.phases[0].theirs, 1e-9)
        assertEquals(1, t.shortMine); assertEquals(0, t.shortTheirs)
        assertEquals(0.0, t.scoreShort!!, 1e-9); assertEquals(100.0, t.scoreNotShort!!, 1e-9)
        val blitz = t.flags.single()
        assertEquals(1, blitz.lostOnTime); assertEquals(1, blitz.lostAhead)
        assertEquals(listOf(7), t.flagged.map { it.moment.index })
        // Long thinks: 20 s, 30 s and 120 s are 10% (18 s) or more; one of them in the opening, one a mistake.
        assertEquals(3, t.longTotal); assertEquals(1, t.longInOpening)
        assertEquals(100.0 / 3, t.longErrorRate!!, 1e-9)
    }

    @Test fun situationsByChancesBeforeTheMove() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BOOK", 50.0), move("a", 3, true, "BEST", 80.0), move("a", 5, true, "BEST", 59.9),
            move("a", 7, true, "BEST", 40.0), move("a", 9, true, "BEST", 20.0), move("a", 11, true, "BEST", 25.0),
        ))
        assertEquals(listOf(1, 0, 2, 1, 1), bySituation(listOf(g)).map { it.moves })
    }

    @Test fun punishingTheirMistakes() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BEST"),
            move("a", 2, false, "BLUNDER", 50.0, 10.0), move("a", 3, true, "BEST", 90.0, 90.0),
            move("a", 4, false, "MISTAKE", 20.0, 5.0), move("a", 5, true, "INACCURACY", 95.0, 85.0),
            move("a", 6, false, "INACCURACY"), move("a", 7, true, "BLUNDER", 50.0, 10.0),
            // A blunder as the game's last move has no reply to judge.
            move("a", 8, false, "BLUNDER"),
        ))
        val p = punishing(listOf(g))
        assertEquals(2, p.chances); assertEquals(1, p.punished)
        assertEquals(1, p.blunders); assertEquals(1, p.blundersPunished)
        assertEquals(listOf(5), p.missed.map { it.index })
    }

    @Test fun bestMoveKinds() {
        assertEquals(listOf("mate", "check", "capture", "quiet", "check"), listOf("Qxf7#", "Bb5+", "exd5", "O-O", "Nxe5+").map(::forcingKind))
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BEST").copy(san = "Qxf7#", bestSan = null),
            move("a", 3, true, "BLUNDER", 60.0, 10.0).copy(bestSan = "Bb5+"),
            move("a", 5, true, "MISTAKE", 50.0, 30.0).copy(bestSan = "exd5"),
            move("a", 7, true, "MISTAKE", 50.0, 30.0).copy(bestSan = "Nc3"),
            move("a", 9, true, "FORCED").copy(bestSan = null),
        ))
        assertEquals(listOf(1, 1, 1, 1), byBestKind(listOf(g)).map { it.moves })
        assertEquals(listOf(3, 5), missedForcing(listOf(g)).map { it.index })
    }

    @Test fun timeTaken() {
        val g = game("a", 1, moves = listOf(
            move("a", 1, true, "BEST", spent = 0.5), move("a", 3, true, "BEST", spent = 2.0), move("a", 5, true, "BEST", spent = 30.0),
            move("a", 7, true, "BEST", spent = 90.0), move("a", 9, true, "BEST"), move("a", 2, false, "BEST", spent = 1.0),
        ))
        assertEquals(listOf(1, 1, 0, 1, 1), byTimeTaken(listOf(g)).map { it.moves })
    }

    @Test fun openingsByFamilyAndColour() {
        val all = listOf(game("a", 1), game("b", 2, result = "0-1", opening = "Sicilian Defense: Alapin"), game("c", 3, color = "black", opening = "French Defense"))
        val rows = openings(all)
        assertEquals(listOf("Sicilian Defense" to true, "French Defense" to false), rows.map { it.name to it.white })
        assertEquals(2, rows[0].games); assertEquals(50.0, rows[0].scorePct!!, 1e-9)
    }

    @Test fun opponentBands() {
        val all = listOf(game("a", 1, opp = 1300), game("b", 2, opp = 1550, result = "0-1"), game("c", 3, opp = 1800))
        assertEquals(listOf(1, 1, 1), byOpponent(all).map { it.games })
        assertEquals(0.0, byOpponent(all)[1].scorePct!!, 1e-9)
    }

    @Test fun rolling() = assertEquals(listOf(1.0, 1.5, 2.5), rollingMean(listOf(1.0, 2.0, 3.0), 2))

    @Test fun csvQuotes() {
        val text = csv(listOf(game("a", 1, opening = "Queen's Gambit, Declined")))
        assertEquals(2, text.trim().lines().size)
        assert(text.contains("\"Queen's Gambit, Declined\""))
    }
}
