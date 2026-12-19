#!/usr/bin/env python3
"""
Wi [PHASE-0.4] zone-anchors: extract §9.1 TDD spot anchors from build spawn data.

Sources (nothing is invented; every coordinate comes from build files):
  - dist/game/modules/living-population/data/zones.xml  (generated hunting zones + spots)
  - dist/game/data/spawns/Aden/Cemetery.xml             (raw NPC spawns; the zone
    generator did not emit a "Cemetery" hunting zone)

Outputs:
  - data/botai/zone-anchors.json
  - data/botai/zone-corridors.json   (per-tier MST, straight-line candidates, vetted:false)

Deviations vs the §9.1 table (tier/level mismatches, name substitutions) are
recorded per anchor in the "note" field and summarized in docs/codebase-map.md.
Run:  python3 scripts/extract-anchors.py
"""
import csv
import json
import math
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = ROOT / "L2J_Mobius_CT_0_Interlude github"
ZONES_XML = SERVER / "dist/game/modules/living-population/data/zones.xml"
CEMETERY_XML = SERVER / "dist/game/data/spawns/Aden/Cemetery.xml"
NPC_STATS_DIR = SERVER / "dist/game/data/stats/npcs"
OUT_DIR = ROOT / "data" / "botai"

# source, tier(TDD), weight(TDD §9.1), zone-name pattern, exclude pattern, level filter
SOURCES = [
    ("Ruins of Agony", "20-40", 0.35, r"^Ruins of Agony", None, None),
    ("Wastelands", "20-40", 0.35, r"^Wastelands", None, None),
    ("Partisan Hideaway", "20-40", 0.45, r"^Floran Agricultural Area", None, None),
    ("Death Pass", "20-40", 0.40, r"^Death Pass", None, None),
    ("Cruma Tower", "20-40", 0.55, r"^Cruma Tower", None, None),  # floors split by z; tiers per band
    ("Execution Grounds", "20-40", 0.50, r"^Execution Ground", None, None),
    ("Ant Nest", "40-60", 0.50, r"^The Ant Nest", None, None),
    ("Dragon Valley", "40-60", 0.50, r"^Dragon Valley: Area", r"Entrance", None),
    ("Forest of Mirrors", "40-60", 0.50, r"^Forest of Mirrors", r"Shrine", None),
    ("Tower of Insolence", "40-60", 0.55, r"^Tower of Insolence", None, None),  # floors split by z
    ("Giants Cave", "40-60", 0.60, r"^Giant's Cave", None, None),
    ("Cemetery", "60-76", 0.50, None, None, None),  # raw spawn file
    ("Ancient Battleground", "60-76", 0.50, r"^Ancient Battleground", None, None),
    ("Ketra Orc Outpost", "60-76", 0.80, r"^Ketra Orc Outpost$", None, None),
    ("Varka Silenos Outpost", "60-76", 0.80, r"^Varka Silenos Stronghold", None, None),
    ("Valley of Saints", "76+", 1.00, r"^Valley of Saints", None, None),
    ("Imperial Tomb", "76+", 1.00, r"^Imperial Tomb", None, None),
    ("Forge of the Gods", "76+", 0.90, r"^Forge of the Gods", None, None),
    ("Monastery of Silence", "76+", 0.80, r"^Monastery of Silence", None, None),
    ("Blazing Swamp", "76+", 0.80, r"^Blazing Swamp", None, None),
    ("Hot Springs", "76+", 0.70, r"^Hot Springs", None, None),
    ("Swamp of Screams", "76+", 0.60, r"^Swamp of Screams", None, None),
]

Z_SPLIT_SOURCES = {"Cruma Tower", "Tower of Insolence"}  # floors -> separate anchors by z
XY_CLUSTER_RANGE = 3000  # spots within this xy range join the same anchor
Z_BAND_GAP = 600         # z gap that separates floors
MIN_CLUSTER_SPOTS = 3


def load_spots():
    """-> list of dicts {zone, minLevel, maxLevel, x, y, z}"""
    spots = []
    tree = ET.parse(ZONES_XML)
    for zone in tree.getroot().iter("zone"):
        name = zone.get("name", "")
        lo, hi = zone.get("minLevel"), zone.get("maxLevel")
        if not lo or not hi:
            continue
        for spot in zone.findall("spot"):
            spots.append({
                "zone": name,
                "minLevel": int(lo),
                "maxLevel": int(hi),
                "x": int(spot.get("x")),
                "y": int(spot.get("y")),
                "z": int(spot.get("z")),
            })
    return spots


def load_cemetery():
    """Raw territory spawns -> pseudo-spots (zone generator skipped Cemetery).

    Spawn file format: <spawn zone> holds a <territory> polygon (nodes x/y,
    minZ/maxZ) and <npc id count> rows. A pseudo-spot = polygon centroid,
    weight = npc count; the level band comes from the NPC stat files.
    """
    levels = {}
    for stats in NPC_STATS_DIR.glob("*.xml"):
        st = ET.parse(stats)
        for npc in st.getroot().iter("npc"):
            if npc.get("id") and npc.get("level"):
                levels[int(npc.get("id"))] = int(npc.get("level"))
    spots = []
    tree = ET.parse(CEMETERY_XML)
    for spawn in tree.getroot().findall("spawn"):
        territory = spawn.find("territory")
        if territory is None:
            continue
        nodes = territory.findall("node")
        if not nodes:
            continue
        cx = round(sum(int(n.get("x")) for n in nodes) / len(nodes))
        cy = round(sum(int(n.get("y")) for n in nodes) / len(nodes))
        cz = round((int(territory.get("minZ")) + int(territory.get("maxZ"))) / 2)
        lvls = [levels[int(n.get("id"))] for n in spawn.findall("npc") if int(n.get("id")) in levels]
        if not lvls:
            continue
        weight = sum(int(n.get("count", "1")) for n in spawn.findall("npc"))
        for _ in range(weight):  # npc-count weighting for the centroid
            spots.append({
                "zone": "Cemetery (spawns/Aden/Cemetery.xml)",
                "minLevel": min(lvls),
                "maxLevel": max(lvls),
                "x": cx,
                "y": cy,
                "z": cz,
            })
    return spots


def dist2(a, b):
    return (a["x"] - b["x"]) ** 2 + (a["y"] - b["y"]) ** 2


def cluster_spots(spots, split_by_z):
    """Greedy clustering. If split_by_z, first split into z-bands (floors)."""
    bands = [spots]
    if split_by_z:
        bands = []
        for s in sorted(spots, key=lambda s: s["z"]):
            if bands and abs(s["z"] - bands[-1][0]["z"]) <= Z_BAND_GAP:
                bands[-1].append(s)
            else:
                bands.append([s])
    clusters = []
    for band in bands:
        remaining = list(band)
        while remaining:
            seed = remaining[0]
            cluster = [s for s in remaining if dist2(s, seed) <= XY_CLUSTER_RANGE ** 2]
            far = [s for s in remaining if dist2(s, seed) > XY_CLUSTER_RANGE ** 2]
            clusters.append(cluster)
            remaining = far
    # drop tiny clusters, merge them into the nearest surviving one
    big = [c for c in clusters if len(c) >= MIN_CLUSTER_SPOTS]
    tiny = [c for c in clusters if len(c) < MIN_CLUSTER_SPOTS]
    for c in tiny:
        if not big:
            big = [c]
            continue
        host = min(big, key=lambda b: dist2(b[0], c[0]))
        host.extend(c)
    return big


def tier_for(lo, hi):
    mid = (lo + hi) / 2
    if mid < 40:
        return "20-40"
    if mid < 60:
        return "40-60"
    if mid < 76:
        return "60-76"
    return "76+"


def slug(text):
    s = re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")
    return s


def build_anchors():
    all_spots = load_spots()
    cemetery = load_cemetery()
    anchors = []
    for source, tdd_tier, weight, pattern, exclude, _lf in SOURCES:
        if source == "Cemetery":
            spots = cemetery
        else:
            rx = re.compile(pattern)
            ex = re.compile(exclude) if exclude else None
            spots = [s for s in all_spots
                     if rx.search(s["zone"]) and not (ex and ex.search(s["zone"]))]
        if not spots:
            raise SystemExit(f"no spots matched source {source!r}")

        clusters = cluster_spots(spots, split_by_z=source in Z_SPLIT_SOURCES)
        # biggest cluster first -> stable ids
        clusters.sort(key=lambda c: -len(c))
        notes = []
        if source == "Partisan Hideaway":
            notes.append("build zones name this region 'Floran Agricultural Area' "
                         "(zone generator emits no 'Partisan Hideaway')")
        if source == "Cemetery":
            notes.append("anchor from raw spawns/Aden/Cemetery.xml; no generated hunting zone")
        for i, cluster in enumerate(clusters, 1):
            lo = min(s["minLevel"] for s in cluster if s["minLevel"]) or min(s["minLevel"] for s in cluster)
            hi = max(s["maxLevel"] for s in cluster)
            tier = tier_for(lo, hi)
            if tier != tdd_tier:
                notes.append(f"tier by build data {tier} (TDD row: {tdd_tier})")
            zone_names = sorted({s["zone"] for s in cluster}, key=lambda n: -len([s for s in cluster if s["zone"] == n]))
            anchors.append({
                "id": f"{slug(source)}-{i}" if len(clusters) > 1 else slug(source),
                "name": source + (f" [{i}]" if len(clusters) > 1 else ""),
                "source": source,
                "zone": zone_names[0],
                "zones": zone_names[:6],
                "levels": [lo, hi],
                "tier": tier,
                "tierTdd": tdd_tier,
                "weight": weight,
                "x": round(sum(s["x"] for s in cluster) / len(cluster)),
                "y": round(sum(s["y"] for s in cluster) / len(cluster)),
                "z": round(sum(s["z"] for s in cluster) / len(cluster)),
                "radius": 1500,
                "capacity": 3 if weight >= 0.7 else 2,
                "spotCount": len(cluster),
                "note": "; ".join(dict.fromkeys(notes)),
            })
    return anchors


def build_corridors(anchors):
    """Per-tier MST over xy distance; straight-line candidates, vetted:false."""
    corridors = []
    tiers = sorted({a["tier"] for a in anchors})
    for tier in tiers:
        nodes = [a for a in anchors if a["tier"] == tier]
        in_tree = [nodes[0]]
        rest = list(nodes[1:])
        while rest:
            best = None
            for f in in_tree:
                for t in rest:
                    d = math.dist((f["x"], f["y"]), (t["x"], t["y"]))
                    if best is None or d < best[0]:
                        best = (d, f, t)
            d, f, t = best
            corridors.append({
                "from": f["id"],
                "to": t["id"],
                "tier": tier,
                "travel": "geo" if d <= 25000 else "gk",
                "distance": round(d),
                "waypoints": [
                    {"x": f["x"], "y": f["y"], "z": f["z"]},
                    {"x": t["x"], "y": t["y"], "z": t["z"]},
                ],
                "vetted": False,
                "note": "straight-line candidate; geo-vetting in Wi 0.5 (Прил. F)",
            })
            in_tree.append(t)
            rest.remove(t)
    return corridors


def main():
    anchors = build_anchors()
    corridors = build_corridors(anchors)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    meta = {
        "generator": "scripts/extract-anchors.py",
        "inputs": [
            str(ZONES_XML.relative_to(ROOT)),
            str(CEMETERY_XML.relative_to(ROOT)),
        ],
        "spec": "docs/specs/phase-0/zone-anchors.md",
        "tdd": "l2-livingworlds-pvp-ai-bots-tdd.md §9.1/§9.8",
    }
    # M22b: deep waypoint inside Queen Ant's lair — her home cell straight
    # from dist/game/data/scripts/ai/bosses/QueenAnt/QueenAnt.java. The
    # generated nest anchors stop at the upper level and epic crawlers
    # stalled at ~7k out (Belras, 0 u/s for 4 min).
    anchors.append({
        "id": "ant-nest-4", "name": "Ant Nest [4] (Queen Ant lair)",
        "source": "scripts/ai/bosses/QueenAnt/QueenAnt.java",
        "zone": "Ant Nest", "zones": [],
        "levels": [36, 44], "tier": "40+", "tierTdd": "40+",
         "weight": 0.35, "x": -21610, "y": 181594, "z": -5734,
        "radius": 1500, "capacity": 2, "spotCount": 0,
         "note": "M23: QUEEN_NEST cell — TELEPORT_LOCATION_ONE sat 6.2k off her live spawn",
    })
    (OUT_DIR / "zone-anchors.json").write_text(
        json.dumps({"meta": meta, "anchors": anchors}, ensure_ascii=False, indent=2) + "\n")
    (OUT_DIR / "zone-corridors.json").write_text(
        json.dumps({"meta": meta, "corridors": corridors}, ensure_ascii=False, indent=2) + "\n")
    print(f"anchors: {len(anchors)}, corridors: {len(corridors)}")
    by_tier = {}
    for a in anchors:
        by_tier.setdefault(a["tier"], []).append(a["id"])
    for tier in sorted(by_tier):
        print(f"  tier {tier}: {len(by_tier[tier])} anchors")

    # Derived compact companion for the server (Wi 2.6): the game build has
    # no JSON parser on its classpath, the anchors travel as CSV.
    with open(OUT_DIR / "zone-anchors.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["id", "minLevel", "maxLevel", "weight", "x", "y", "z"])
        for a in anchors:
            w.writerow([a["id"], a["levels"][0], a["levels"][1], a.get("weight", 0.5), a.get("x", 0), a.get("y", 0), a.get("z", 0)])


if __name__ == "__main__":
    main()
