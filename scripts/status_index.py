#!/usr/bin/env python3
"""BOT-2026-069: the status-race index — the north star made measurable.

AGENTS.md «Главная цель»: the world is healthy when status is SPREAD and
MOVING («если все растут одинаково — симуляция провалена»). This module is
the pure math of that verdict: per-bot percentile ranks over six equal
components (gear, clan, pvp/pk, group, level, wealth), the composite index,
the population gini, the top ladder and the ladder's hourly mobility.
Game-free by design: the exporter (gen-dashboard.py) feeds raw numbers in,
nothing here reads the DB or the game.
"""
import json
import sys

COMPONENTS = ("gear", "clan", "pvp", "group", "level", "wealth")


def percentile_ranks(values):
    """0..1 ranks (ties share the mean rank), {} for empty input."""
    if not values:
        return {}
    order = sorted(values, key=lambda k: (values[k], k))
    n = len(order)
    if n == 1:
        return {order[0]: 0.0}
    ranks = {}
    i = 0
    while i < n:
        j = i
        while (j + 1 < n) and (values[order[j + 1]] == values[order[i]]):
            j += 1
        mean_rank = (i + j) / 2.0 + 1.0  # 1-based mean position of the tie block
        for k in range(i, j + 1):
            ranks[order[k]] = (mean_rank - 1.0) / (n - 1)
        i = j + 1
    return ranks


def composite(parts):
    """Equal-weight mean of the six component ranks (missing parts count 0)."""
    return sum(parts.get(c, 0.0) for c in COMPONENTS) / len(COMPONENTS)


def gini(scores):
    """Gini over 0..1 scores, 0 for empty or single; uniform -> 0, one-hog -> ~1.

    The sorted form of sum(|xi-xj|)/(2*n^2*mean) — O(n log n), identical math,
    because the exporter recomputes this every watch second over ~1000 bots."""
    n = len(scores)
    if n < 2:
        return 0.0
    xs = sorted(scores)
    total = sum(xs)
    if total <= 0.0:
        return 0.0
    weighted = 0.0
    for i, x in enumerate(xs):
        weighted += (2 * (i + 1) - n - 1) * x
    return weighted / (n * total)


def ladder(scores, names, size):
    """Top `size` by score, ties stable by name; entries {name, score}."""
    order = sorted(scores, key=lambda k: (-scores[k], str(names.get(k, k))))
    return [{"name": str(names.get(k, k)), "score": round(scores[k], 4)} for k in order[:size]]


def mobility(current, previous):
    """1 - overlap of two top-10 name sets, 0 when either side is empty."""
    if not current or not previous:
        return 0.0
    overlap = len(set(current) & set(previous))
    return max(0.0, 1.0 - overlap / len(current))


def should_refresh(saved_hour, now_hour):
    """The mobility snapshot refreshes at most once an hour."""
    return (now_hour - saved_hour) >= 1


def selftest():
    fails = []

    def check(name, ok, detail=""):
        if not ok:
            fails.append(name + (": " + detail if detail else ""))

    # percentile ranks: ties share the mean rank, order preserved
    r = percentile_ranks({"a": 1.0, "b": 2.0, "c": 2.0, "d": 3.0})
    check("ranks-empty", percentile_ranks({}) == {})
    check("ranks-tie", abs(r["b"] - r["c"]) < 1e-12, "tied values must share a rank")
    check("ranks-order", r["a"] < r["b"] < r["d"], "a<b<d strictly")
    check("ranks-range", 0.0 <= r["a"] and r["d"] <= 1.0, "ranks stay in [0,1]")

    # composite: equal weights, missing parts count as zero
    p = {"gear": 0.5, "clan": 1.0, "pvp": 0.0, "group": 0.5, "level": 0.5, "wealth": 0.5}
    check("composite-mean", abs(composite(p) - 0.5) < 1e-12, "six ranks of 0.5 average to 0.5")
    check("composite-missing", abs(composite({"gear": 1.0}) - 1.0 / len(COMPONENTS)) < 1e-12,
          "a missing part is a zero part, not a renormalized one")

    # gini: uniform 0, one-hog near 1, known small case
    check("gini-empty", gini([]) == 0.0 and gini([0.7]) == 0.0)
    check("gini-uniform", abs(gini([0.5] * 8)) < 1e-12, "equal scores mean no spread")
    hog = gini([0.0, 0.0, 0.0, 1.0])
    check("gini-hog", 0.7 < hog < 0.95, "one rich out of four is ~0.75, got %r" % hog)
    known = gini([0.0, 0.0, 0.0, 10.0])  # scale-free: same shape, same gini
    check("gini-scale-free", abs(known - hog) < 1e-12, "gini does not care about units")

    # ladder: sorted, ties stable by name, size respected
    lad = ladder({"b": 0.9, "a": 0.9, "c": 0.1}, {"a": "A", "b": "B", "c": "C"}, 2)
    check("ladder-order", [e["name"] for e in lad] == ["A", "B"], "tie broken by name, c cut by size")
    check("ladder-scores", abs(lad[0]["score"] - 0.9) < 1e-12)

    # mobility: overlap counting, empty sides are 0
    check("mobility-empty", mobility([], ["A"]) == 0.0 and mobility(["A"], []) == 0.0)
    check("mobility-half", abs(mobility(["A", "B", "C", "D"], ["A", "B", "X", "Y"]) - 0.5) < 1e-12,
          "half replaced is 0.5")
    check("mobility-identical", mobility(["A", "B"], ["B", "A"]) == 0.0, "order does not matter")

    # snapshot refresh: at most once an hour
    check("refresh-hour", should_refresh(100, 100) is False and should_refresh(100, 101) is True)

    if fails:
        print("status_index selftest: FAIL " + "; ".join(fails))
        return 1
    print("status_index: OK")
    return 0


def main():
    if "--selftest" in sys.argv:
        sys.exit(selftest())
    print(__doc__)
    return 0


if __name__ == "__main__":
    main()
