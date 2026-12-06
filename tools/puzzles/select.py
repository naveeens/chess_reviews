#!/usr/bin/env python3
"""
Picks the app's puzzle set from the Lichess puzzle database (CC0, https://database.lichess.org/#puzzles).

    zstd -dc lichess_db_puzzle.csv.zst | python3 tools/puzzles/select.py app/src/main/assets/puzzles.csv > new.csv

The puzzles already in the app's file (the first argument) are all kept, under the same ids and numbers, so progress
on them carries over. Then, in each 100-point band from 600 to 2600, a few puzzles of every theme that is a filter in
the app, and the rest of the band by quality (well liked, often played, a settled rating). A summary goes to stderr:
what each band and each filter theme ended up with.
"""
import csv
import heapq
import math
import random
import sys
from collections import Counter, defaultdict

LOW, HIGH, BAND = 600, 2600, 100
PER_BAND = 250
PER_THEME_PER_BAND = 3
KEEP_PER_BAND = 6000          # candidates held per band while reading
MIN_POPULARITY, MIN_PLAYS, MAX_DEVIATION = 85, 1000, 80

# The themes the puzzle list offers as filters. The rest (crushing, advantage, short, long…) say little about what to look for.
FILTER_THEMES = [
    "fork", "pin", "skewer", "discoveredAttack", "doubleCheck", "deflection", "attraction", "clearance", "interference",
    "intermezzo", "xRayAttack", "sacrifice", "trappedPiece", "hangingPiece", "capturingDefender", "quietMove",
    "defensiveMove", "zugzwang", "kingsideAttack", "exposedKing", "advancedPawn", "promotion",
    "mateIn1", "mateIn2", "mateIn3", "backRankMate", "smotheredMate",
    "rookEndgame", "pawnEndgame", "queenEndgame", "bishopEndgame", "knightEndgame",
    "opening", "middlegame", "endgame",
]


def level(rating):
    return "easy" if rating < 1200 else "medium" if rating < 1800 else "hard"


def score(row):
    return int(row["Popularity"]) * math.log10(int(row["NbPlays"]))


def lichess_url(url):
    # The database writes lichess.org/game/<id>; the app's links are lichess.org/<id>, which is the game page.
    return url.replace("lichess.org/game/", "lichess.org/")


def main():
    existing = list(csv.DictReader(open(sys.argv[1])))
    have = {r["PuzzleId"] for r in existing}

    bands = defaultdict(list)    # band -> heap of (score, id, row)
    for row in csv.DictReader(sys.stdin):
        if row["PuzzleId"] in have:
            continue
        rating = int(row["Rating"])
        if not LOW <= rating < HIGH:
            continue
        if int(row["Popularity"]) < MIN_POPULARITY or int(row["NbPlays"]) < MIN_PLAYS or int(row["RatingDeviation"]) > MAX_DEVIATION:
            continue
        b = (rating - LOW) // BAND
        item = (score(row), row["PuzzleId"], {k: row[k] for k in ("PuzzleId", "FEN", "Moves", "Rating", "Themes", "GameUrl")})
        h = bands[b]
        if len(h) < KEEP_PER_BAND:
            heapq.heappush(h, item)
        elif item[0] > h[0][0]:
            heapq.heapreplace(h, item)

    # The puzzles kept from before count towards their bands and themes.
    have_band = Counter((int(r["Rating"]) - LOW) // BAND for r in existing)
    picked = []
    for b in sorted(bands):
        pool = sorted(bands[b], reverse=True)
        chosen, ids = [], set()
        need = max(0, PER_BAND - have_band.get(b, 0))
        for theme in FILTER_THEMES:
            for s, pid, row in [x for x in pool if theme in x[2]["Themes"].split()][:PER_THEME_PER_BAND]:
                if pid not in ids and len(chosen) < need:
                    chosen.append(row); ids.add(pid)
        for s, pid, row in pool:
            if len(chosen) >= need:
                break
            if pid not in ids:
                chosen.append(row); ids.add(pid)
        picked += chosen

    random.seed(7)
    random.shuffle(picked)
    out = csv.writer(sys.stdout, lineterminator="\n")
    out.writerow(["Seq", "Level", "PuzzleId", "FEN", "Moves", "Rating", "Themes", "GameUrl"])
    for r in existing:
        out.writerow([r["Seq"], level(int(r["Rating"])), r["PuzzleId"], r["FEN"], r["Moves"], r["Rating"], r["Themes"], r["GameUrl"]])
    seq = max(int(r["Seq"]) for r in existing)
    for r in picked:
        seq += 1
        out.writerow([seq, level(int(r["Rating"])), r["PuzzleId"], r["FEN"], r["Moves"], r["Rating"], r["Themes"], lichess_url(r["GameUrl"])])

    allrows = existing + picked
    per_band = Counter((int(r["Rating"]) - LOW) // BAND for r in allrows)
    themes = Counter(t for r in allrows for t in r["Themes"].split())
    print(f"total {len(allrows)} (kept {len(existing)}, new {len(picked)})", file=sys.stderr)
    print("bands " + " ".join(f"{LOW + b * BAND}:{n}" for b, n in sorted(per_band.items())), file=sys.stderr)
    print("themes " + " ".join(f"{t}:{themes[t]}" for t in FILTER_THEMES), file=sys.stderr)


if __name__ == "__main__":
    main()
