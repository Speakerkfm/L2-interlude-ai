#!/usr/bin/env python3
"""Dev-stand only (Wi 2.7): seed mature bots at zone anchors.

The regenerated living population starts as level-1 newbies in village
grounds — 60k+ units and 10+ levels away from every §9.1 anchor, so anchor
mechanics (presence, spot choice, encounters) are unobservable. This script
moves a slice of the cold bots to anchor-appropriate levels/positions; the
measure module then materializes them hot AT the anchors.

Usage: python3 scripts/seed-mature-bots.py [per_anchor]   (default 5)
"""
import csv
import json
import math
import os
import random
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DB = "l2jmobiusinterlude_dev"
ANCHORS_CSV = os.path.join(ROOT, "data", "botai", "zone-anchors.csv")

per_anchor = int(sys.argv[1]) if len(sys.argv) > 1 else 5
random.seed(42)

anchors = [r for r in csv.DictReader(open(ANCHORS_CSV))]
ids = [int(v[0]) for v in subprocess.run(
    ["mysql", "-uroot", DB, "-N", "-e", "SELECT id FROM living_population_bots ORDER BY id"],
    capture_output=True, text=True).stdout.split()]

updates = []
if ids:
    # existing rows: UPDATE a slice in place
    need = min(len(ids), len(anchors) * per_anchor)
    print(f"updating {need} of {len(ids)} existing bots")
    for i, a in enumerate(anchors):
        lo, hi = int(a["minLevel"]), int(a["maxLevel"])
        for k in range(per_anchor):
            slot = i * per_anchor + k
            if slot >= len(ids):
                break
            # Owner directive (mass-PvP observability): floor 75 (owner debug directive: land in ketra/varka) — no village
            # novices can ever muster; higher bands keep their range.
            level = random.randint(max(75, lo), max(75, min(hi, 80)))
            ang = random.uniform(0, 2 * math.pi)
            r = random.uniform(150, 900)
            x = int(a["x"]) + int(r * math.cos(ang))
            y = int(a["y"]) + int(r * math.sin(ang))
            updates.append(f"UPDATE living_population_bots SET level={level}, x={x}, y={y}, z={int(a['z'])} WHERE id={ids[slot]};")
else:
    # truncated table: INSERT fresh rows. Gear/adena/soulshots are CLONED from
    # a prod bot of the nearest level (prod schema is read-only here): naked
    # seeded bots would farm badly and skew combat evidence (owner review).
    donors = []
    try:
        donors = subprocess.run(
            ["mysql", "-uroot", "l2jmobiusinterlude", "-N", "-e",
             "SELECT level, level_exp, sp, adena, race, class_id, gear, gear_tier, soulshots, potions, stats_json FROM living_population_bots WHERE gear IS NOT NULL AND gear != ''"],
            capture_output=True, text=True).stdout.strip().splitlines()
        donors = [l.split("\t") for l in donors]
    except Exception:
        pass
    def donor_for(level):
        if not donors:
            return None
        row = min(donors, key=lambda r: abs(int(r[0]) - level))
        return row
    races = ["Human", "Elf", "DarkElf", "Orc", "Dwarf"]
    for i, a in enumerate(anchors):
        lo, hi = int(a["minLevel"]), int(a["maxLevel"])
        for k in range(per_anchor):
            # Owner directive (mass-PvP observability): floor 75 (owner debug directive: land in ketra/varka) — no village
            # novices can ever muster; higher bands keep their range.
            level = random.randint(max(75, lo), max(75, min(hi, 80)))
            ang = random.uniform(0, 2 * math.pi)
            r = random.uniform(150, 900)
            x = int(a["x"]) + int(r * math.cos(ang))
            y = int(a["y"]) + int(r * math.sin(ang))
            name = f"Seed{i}_{k}"
            d = donor_for(level)
            # The measure module's hot filter requires activity='hunting' and a
            # non-null zone; the anchor id doubles as the zone marker.
            # Owner decision (group-vs-group PvP testing): bots of one anchor
            # form one game party — the engine's syncLiveParties assembles
            # them on materialization via the "party" column
            # ("<groupId>:<leaveAtMs>:<deaths>", 0 = no scheduled leave).
            party = f"'{1_000_000_000 + i}:0:0'"
            if d and len(d) >= 9:
                # prod strings carry apostrophes ("Pa'agrian Axe") — escape;
                # class/race come from the donor: class_id=0 made every bot a
                # bare Human Fighter (owner observation mid-run).
                sq = lambda v: v.replace("'", "''")
                # The resolver trusts the donor's carried state (town visit
                # counters, decisions) and marched the whole 30M-rich seed to
                # the shops in its first pass — strip transit state, keep
                # traits/gear bits, so fresh bots stay at their anchors.
                try:
                    sj = json.loads(d[8])
                    for k in ("decisions", "counters", "raceTrip", "lotto", "shouts", "partners"):
                        sj.pop(k, None)
                    donor_stats = json.dumps(sj)
                except Exception:
                    donor_stats = "{}"
                # donor now carries level_exp/sp too: the resolver recomputes
                # the level from the exp curve, and level_exp=0 demoted every
                # seeded 75 back to 3 (owner saw levels 3 in the population).
                cols = "name, race, class_id, level, level_exp, sp, adena, x, y, z, activity, zone, party, gear, gear_tier, soulshots, potions, stats_json"
                vals = f"'{name}', '{d[4]}', {d[5]}, {level}, {d[1] or 0}, {d[2] or 0}, 30000000, {x}, {y}, {int(a['z'])}, 'hunting', '{a['id']}', {party}, '{sq(d[6])}', {d[7] or 0}, {d[8] or 0}, {d[9] or 0}, '{sq(donor_stats)}'"
            else:
                cols = "name, race, class_id, level, level_exp, sp, adena, x, y, z, activity, zone, party"
                vals = f"'{name}', '{races[i % 5]}', 0, {level}, 0, 0, 30000000, {x}, {y}, {int(a['z'])}, 'hunting', '{a['id']}', {party}"
            updates.append(f"INSERT INTO living_population_bots ({cols}) VALUES ({vals});")

# Feed the SQL via stdin: the cloned stats_json payloads blow past the
# kernel argv limit (E2ARG at ~1MB with 237 seeded rows).
sql = "\n".join(updates)
subprocess.run(["mysql", "-uroot", DB], input=sql, text=True, check=True)
print(f"seeded {len(updates)} mature bots across {len(anchors)} anchors ({per_anchor}/anchor)")


