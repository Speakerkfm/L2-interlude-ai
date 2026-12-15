#!/usr/bin/env python3
"""
Wi [PHASE-0.5] parse-stuck: build data/botai/geo-vetting.json from a geo-probe run.

Inputs:
  --log      probe game stdout (lines: LivingPopulation: hot bot <name>: Stuck? ... at x,y,z, ...)
  --samples  LivingPopulation-samples.csv from the probe (bot positions over time)
  --anchors  data/botai/zone-anchors.json
  --out      output json path
  --minutes  probe duration in minutes (rate denominator), default 45
  --threshold blacklist threshold (events/hour/bot), default 0.5 (TDD Прил. F.2)

Deterministic: entries sorted by anchor id; rerunning over the same inputs
reproduces a byte-identical file (checked by scripts/verify-geo.sh).
"""
import argparse
import csv
import json
import math
import re
from collections import defaultdict
from pathlib import Path

STUCK_RE = re.compile(r"hot bot ([^:]+): Stuck\? .* at (-?\d+),(-?\d+),(-?\d+),")
ATTR_MARGIN = 1000  # anchor radius + this margin attributes a stuck event


def load_anchors(path):
    with open(path) as f:
        return json.load(f)["anchors"]


def parse_stuck(log_path):
    events = []
    with open(log_path, encoding="utf-8", errors="replace") as f:
        for line in f:
            m = STUCK_RE.search(line)
            if m:
                events.append({
                    "name": m.group(1),
                    "x": int(m.group(2)),
                    "y": int(m.group(3)),
                    "z": int(m.group(4)),
                })
    return events


def parse_samples(samples_path):
    """-> list of (name, x, y, z) bot position samples."""
    rows = []
    with open(samples_path, encoding="utf-8", errors="replace") as f:
        # the file may start with rotation prefixes; the header starts with t,sim,id
        header = None
        for line in f:
            if line.startswith("t,sim,id"):
                header = line.rstrip("\n").split(",")
                break
        if header is None:
            return rows
        idx = {n: i for i, n in enumerate(header)}
        # data begins right after the header line (consumed by the search above)
        for line in f:
            parts = line.rstrip("\n").split(",")
            if len(parts) < len(header):
                continue
            try:
                rows.append((parts[idx["name"]], int(parts[idx["x"]]), int(parts[idx["y"]]), int(parts[idx["z"]])))
            except ValueError:
                continue
    return rows


def nearest_anchor(anchor, x, y):
    return math.hypot(anchor["x"] - x, anchor["y"] - y)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", required=True)
    ap.add_argument("--samples", required=True)
    ap.add_argument("--anchors", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--minutes", type=float, default=45.0)
    ap.add_argument("--threshold", type=float, default=0.5)
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()

    anchors = load_anchors(args.anchors)
    events = parse_stuck(args.log)
    samples = parse_samples(args.samples)
    hours = args.minutes / 60.0

    # bots per anchor: distinct names with a sample attributed to the nearest anchor within margin
    bots = defaultdict(set)
    for name, x, y, _z in samples:
        best, best_d = None, None
        for a in anchors:
            d = nearest_anchor(a, x, y)
            if d <= a["radius"] + ATTR_MARGIN and (best_d is None or d < best_d):
                best, best_d = a["id"], d
        if best is not None:
            bots[best].add(name)

    ev_count = defaultdict(int)
    for e in events:
        best, best_d = None, None
        for a in anchors:
            d = nearest_anchor(a, e["x"], e["y"])
            if d <= a["radius"] + ATTR_MARGIN and (best_d is None or d < best_d):
                best, best_d = a["id"], d
        if best is not None:
            ev_count[best] += 1

    entries = []
    for a in sorted(anchors, key=lambda a: a["id"]):
        count = len(bots.get(a["id"], ()))
        evs = ev_count.get(a["id"], 0)
        if count == 0:
            rate, verdict = 0.0, "nodata"
        else:
            rate = evs / (hours * count)
            verdict = "blacklist" if rate > args.threshold else "ok"
        entries.append({
            "anchor": a["id"],
            "zone": a["zone"],
            "tier": a["tier"],
            "stuckEvents": evs,
            "botCount": count,
            "stuckRate": round(rate, 4),
            "verdict": verdict,
        })

    out = {
        "meta": {
            "generator": "scripts/parse-stuck.py",
            "log": str(Path(args.log).name),
            "minutes": args.minutes,
            "hours": round(hours, 4),
            "threshold": args.threshold,
            "spec": "docs/specs/phase-0/geo-probe.md",
            "tdd": "l2-livingworlds-pvp-ai-bots-tdd.md Прил. F.2",
        },
        "hours": round(hours, 4),
        "threshold": args.threshold,
        "entries": entries,
    }
    Path(args.out).write_text(json.dumps(out, ensure_ascii=False, indent=2, sort_keys=False) + "\n", encoding="utf-8")
    if not args.quiet:
        data = sum(1 for e in entries if e["verdict"] != "nodata")
        black = [e["anchor"] for e in entries if e["verdict"] == "blacklist"]
        print(f"parse-stuck: {len(events)} stuck events, {data} anchors with data, {len(black)} blacklisted: {black}")


if __name__ == "__main__":
    main()
