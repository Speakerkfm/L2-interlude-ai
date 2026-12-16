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
            level = random.randint(lo, min(hi, lo + 6))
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
             "SELECT level, adena, race, class_id, gear, gear_tier, soulshots, potions, stats_json FROM living_population_bots WHERE gear IS NOT NULL AND gear != ''"],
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
            level = random.randint(lo, min(hi, lo + 6))
            ang = random.uniform(0, 2 * math.pi)
            r = random.uniform(150, 900)
            x = int(a["x"]) + int(r * math.cos(ang))
            y = int(a["y"]) + int(r * math.sin(ang))
            name = f"Seed{i}_{k}"
            d = donor_for(level)
            # The measure module's hot filter requires activity='hunting' and a
            # non-null zone; the anchor id doubles as the zone marker.
            if d and len(d) >= 9:
                # prod strings carry apostrophes ("Pa'agrian Axe") — escape;
                # class/race come from the donor: class_id=0 made every bot a
                # bare Human Fighter (owner observation mid-run).
                sq = lambda v: v.replace("'", "''")
                cols = "name, race, class_id, level, level_exp, sp, adena, x, y, z, activity, zone, gear, gear_tier, soulshots, potions, stats_json"
                vals = f"'{name}', '{d[2]}', {d[3]}, {level}, 0, 0, {d[1]}, {x}, {y}, {int(a['z'])}, 'hunting', '{a['id']}', '{sq(d[4])}', {d[5] or 0}, {d[6] or 0}, {d[7] or 0}, '{sq(d[8])}'"
            else:
                cols = "name, race, class_id, level, level_exp, sp, adena, x, y, z, activity, zone"
                vals = f"'{name}', '{races[i % 5]}', 0, {level}, 0, 0, 1000, {x}, {y}, {int(a['z'])}, 'hunting', '{a['id']}'"
            updates.append(f"INSERT INTO living_population_bots ({cols}) VALUES ({vals});")

# Feed the SQL via stdin: the cloned stats_json payloads blow past the
# kernel argv limit (E2ARG at ~1MB with 237 seeded rows).
sql = "\n".join(updates)
subprocess.run(["mysql", "-uroot", DB], input=sql, text=True, check=True)
print(f"seeded {len(updates)} mature bots across {len(anchors)} anchors ({per_anchor}/anchor)")


# Wi 3.4 stand determinism: spread seed bots that have characters rows
# across the engine's restored clans (~15 members each = the guardrail
# minimum). Idempotent: only bots with clanid=0 are assigned.
clans = [l.split("\t")[0] for l in subprocess.run(
    ["mysql", "-uroot", DB, "-N", "-e", "SELECT clan_id FROM clan_data ORDER BY clan_id"],
    capture_output=True, text=True).stdout.strip().splitlines() if l.strip()]
if clans:
    chars = subprocess.run(
        ["mysql", "-uroot", DB, "-N", "-e",
         "SELECT b.char_id FROM living_population_bots b JOIN characters c ON c.charId=b.char_id "
         "WHERE b.level >= 17 AND c.clanid = 0 AND b.char_id IS NOT NULL ORDER BY b.id"],
        capture_output=True, text=True).stdout.strip().splitlines()
    stmts = [f"UPDATE characters SET clanid={clans[i % len(clans)]}, subpledge=0 WHERE charId={cid};"
             for i, cid in enumerate(c for c in chars if c.strip())]
    if stmts:
        subprocess.run(["mysql", "-uroot", DB], input="\n".join(stmts), text=True, check=True)
    print(f"clan-assign: {len(stmts)} bots across {len(clans)} clans")
else:
    print("clan-assign: no engine clans found, skipped")
