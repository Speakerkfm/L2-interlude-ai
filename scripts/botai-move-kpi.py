#!/usr/bin/env python3
"""BotAi movement KPI snapshot for the 10h movement-stability mission.

Reads logs/dev-stand/game-stdout.log (interleaved dead processes — time-gated)
and prints one block of movement health metrics for the last N minutes.
Usage: python3 scripts/botai-move-kpi.py [--minutes 10] [--top 8]
"""
import argparse
import collections
import re
import sys
import time

LOG = "logs/dev-stand/game-stdout.log"

TS = re.compile(r"\[(\d\d)/(\d\d) (\d\d):(\d\d):(\d\d)\]")
RE_RB_TRAVEL = re.compile(r"BotAi goal: bot=(\S+) travels to (rb-\S+) \([^,]+, (\d+) units\)")
RE_STUCK = re.compile(r"BotAi travel: bot=(\S+) stuck at (\S+?), re-picked (\S+)")
RE_NOPATH = re.compile(r"BotAi travel: bot=(\S+) cannot path to (\S+?), re-picked (\S+)")
RE_FARMINPLACE = re.compile(r"BotAi travel: bot=(\S+) cannot path to (\S+?) and no alternative")
RE_GK = re.compile(r"BotAi travel: bot=(\S+) GK-jumps to (\S+) \((\d+) units")
RE_REPICK = re.compile(r"BotAi goal: bot=(\S+) re-picks anchor (\S+) \(occupancy \d+\)")
RE_ATTACK = re.compile(r"BotAi attack: bot=(\S+) \(id=\d+, party=(\d+), at=(-?\d+),(-?\d+)\) -> (\S+)=(\S+?) \(")
RE_PURSUE = re.compile(r"BotAi pursue: bot=(\S+) target=\d+ (lost|broke off)")
RE_EVICT = re.compile(r"BotAi travel: bot=(\S+) evicted from benched (\S+), re-picked")


def to_sec(h, m, s):
    return h * 3600 + m * 60 + s


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--minutes", type=int, default=10)
    ap.add_argument("--top", type=int, default=8)
    args = ap.parse_args()

    now = time.localtime()
    nowkey = now.tm_hour * 3600 + now.tm_min * 60 + now.tm_sec
    horizon = args.minutes * 60

    rb_legs = collections.defaultdict(list)     # (bot, boss) -> [(t, dist)]
    fails = collections.Counter()               # bot -> fail-repick count
    fail_kinds = collections.Counter()
    anchors_failed = collections.Counter()
    in_place = []
    gk = collections.Counter()
    repicks = collections.Counter()
    attacks_rb = collections.Counter()
    pursuits = collections.Counter()
    evictions = collections.Counter()
    severe = 0

    with open(LOG, errors="ignore") as f:
        for line in f:
            if "SEVERE" in line:
                severe += 1
            m = TS.search(line)
            if not m:
                continue
            t = to_sec(int(m.group(3)), int(m.group(4)), int(m.group(5)))
            age = nowkey - t
            if age < 0 or age > horizon:
                continue
            m = RE_RB_TRAVEL.search(line)
            if m:
                rb_legs[(m.group(1), m.group(2))].append((t, int(m.group(3))))
                continue
            m = RE_STUCK.search(line)
            if m:
                fails[m.group(1)] += 1
                fail_kinds["stuck"] += 1
                anchors_failed[m.group(2)] += 1
                continue
            m = RE_NOPATH.search(line)
            if m:
                fails[m.group(1)] += 1
                fail_kinds["cannot-path"] += 1
                anchors_failed[m.group(2)] += 1
                continue
            if RE_FARMINPLACE.search(line):
                in_place.append(line.split("bot=")[1].split()[0])
                continue
            m = RE_GK.search(line)
            if m:
                gk[m.group(1)] += 1
                continue
            m = RE_REPICK.search(line)
            if m:
                repicks[m.group(1)] += 1
                continue
            m = RE_ATTACK.search(line)
            if m and m.group(6) == "monster" and m.group(7).startswith("rb-"):
                attacks_rb[m.group(1)] += 1
                continue
            m = RE_PURSUE.search(line)
            if m:
                pursuits[m.group(1)] += 1
                continue
            m = RE_EVICT.search(line)
            if m:
                evictions[m.group(1)] += 1
                continue

    print(f"=== BotAi movement KPI: last {args.minutes} min ===")

    # 1. Boss march health
    speeds = []
    stalled = []
    for (bot, boss), legs in rb_legs.items():
        legs.sort()
        if len(legs) >= 2 and legs[-1][0] > legs[0][0]:
            dt = legs[-1][0] - legs[0][0]
            v = (legs[0][1] - legs[-1][1]) / dt
            if v < 5:
                stalled.append((bot, boss, legs[0][1], legs[-1][1], dt))
            else:
                speeds.append(v)
    speeds.sort()
    med = speeds[len(speeds) // 2] if speeds else 0
    print(f"[march] bots-to-boss={len(rb_legs)} healthy={len(speeds)} "
          f"median={med:.0f}u/s min={speeds[0]:.0f} max={speeds[-1]:.0f}" if speeds
          else f"[march] bots-to-boss={len(rb_legs)} healthy=0")
    for bot, boss, f0, f1, dt in sorted(stalled, key=lambda x: -x[4])[:args.top]:
        print(f"  STALL {bot} -> {boss}: {f0}->{f1} over {dt}s")

    # 2. Fail-repicks
    print(f"[fail-repick] total={sum(fails.values())} kinds={dict(fail_kinds)} "
          f"bots={len(fails)} max_per_bot={max(fails.values()) if fails else 0}")
    for anchor, n in anchors_failed.most_common(args.top):
        print(f"  anchor {anchor}: {n} fails")

    # 3. Farming in place (ladder bottom)
    print(f"[ladder-bottom] farming-in-place events={len(in_place)} bots={len(set(in_place))}")

    # 4. GK jumps (long-distance travel sanity: heavy use = path poverty)
    print(f"[gk] jumps={sum(gk.values())} bots={len(gk)} max_per_bot={max(gk.values()) if gk else 0}")

    # 5. Anchor churn
    print(f"[anchor-repick] total={sum(repicks.values())} bots={len(repicks)} "
          f"max_per_bot={max(repicks.values()) if repicks else 0}")

    # 6. Boss engagement (arrival is only half the journey)
    print(f"[rb-engage] attacking-bots={len(attacks_rb)} attacks={sum(attacks_rb.values())}")

    # 7. PvP detours
    print(f"[pursuit] events={sum(pursuits.values())} bots={len(pursuits)}")

    # 8. Evictions
    print(f"[evict] events={sum(evictions.values())} bots={len(evictions)}")
    print(f"[severe] log-total={severe}")


if __name__ == "__main__":
    sys.exit(main())
