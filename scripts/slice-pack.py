#!/usr/bin/env python3
"""Hourly 25-bot slice data pack for agent analysis (BOT backlog intake).

Writes logs/slices/slice-<ts>.json and prints one SLICE-PACK line.
The agent does the interpretation; this script only munges text.
"""
import json
import os
import random
import re
import subprocess
import sys
import datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GAME = os.path.join(ROOT, "L2J_Mobius_CT_0_Interlude github")
LOG = os.path.join(ROOT, "logs/dev-stand/game-stdout.log")
JSONL = os.path.join(GAME, "dist/game/log/BotAi-combat.jsonl")
OUTDIR = os.path.join(ROOT, "logs/slices")

LINE_RE = re.compile(r"\[(\d+)/(\d+) (\d+):(\d+):(\d+)\]")
BOT_RE = re.compile(r"bot=([A-Za-z]+)")
KIND_RE = re.compile(r"BotAi (\w[\w-]*):")


def now():
    return datetime.datetime.now()


def read_log_window(hours=1.0, max_bytes=25_000_000):
    """Owner 2026-12-23: an hourly slice reads only the last hour of events,
    never the whole multi-boot tail. Timestamps are '[D/M HH:MM:SS]'; the boot
    log is today, so month/day come from 'now' (same trick as gen-dashboard
    _log_ts). Lines without a parseable stamp are dropped (continuation noise).
    """
    if not os.path.exists(LOG):
        return []
    with open(LOG, errors="ignore") as f:
        f.seek(0, 2)
        size = f.tell()
        f.seek(max(0, size - max_bytes))
        raw = f.read().splitlines()
    base = datetime.datetime.now()
    cutoff = base - datetime.timedelta(hours=hours)
    out = []
    for l in raw:
        m = LINE_RE.match(l)
        if not m:
            continue
        try:
            t = base.replace(day=int(m.group(1)), month=int(m.group(2)),
                              hour=int(m.group(3)), minute=int(m.group(4)),
                              second=int(m.group(5)), microsecond=0)
        except ValueError:
            continue
        if cutoff <= t <= base + datetime.timedelta(minutes=5):
            out.append(l)
    return out


def main():
    lines = read_log_window(hours=1.0)
    pack = {"ts": now().isoformat(timespec="seconds"), "lines_read": len(lines)}

    # active bots + sample
    names = sorted({m.group(1) for l in lines for m in [BOT_RE.search(l)] if m})
    pack["active_bots"] = len(names)
    sample = random.sample(names, min(25, len(names))) if names else []
    pack["sample"] = sample

    # per-sample-bot line counts + top kinds
    per = {}
    for name in sample:
        wb = re.compile(r"(^|[^A-Za-z])" + name + r"([^A-Za-z]|$)")
        own = [l for l in lines if wb.search(l)]
        kinds = {}
        for l in own:
            k = KIND_RE.search(l)
            if k:
                kinds[k.group(1)] = kinds.get(k.group(1), 0) + 1
        if own:
            per[name] = {"lines": len(own), "top": sorted(kinds.items(), key=lambda x: -x[1])[:3]}
    pack["per_bot"] = dict(sorted(per.items(), key=lambda x: -x[1]["lines"]))

    # world sanity: last periodic lines + funnel parse
    def last(prefix):
        for l in reversed(lines):
            if ("BotAi " + prefix) in l:
                return l.split("] ", 1)[-1]
        return None
    pack["world"] = {p: last(p) for p in ("hunts:", "states:", "goals:", "hostility:", "retreat:", "director:")}

    # exceptions (non-LLM noise)
    pack["severe"] = sum(1 for l in lines if "SEVERE" in l)
    pack["exceptions"] = sum(1 for l in lines if "Exception" in l and not any(s in l for s in ("401", "429", "gateway")))

    # hunts funnel numbers
    h = pack["world"].get("hunts:") or ""
    pack["funnel"] = dict(re.findall(r"(\w+)=(\d+)", h))

    # rb killed elsewhere since boot + llm 24h split (best effort, DB may be down)
    try:
        q = subprocess.run(["mysql", "-uroot", "l2jmobiusinterlude_dev", "-N", "-e",
                            "SELECT COUNT(*) FROM raidboss_spawnlist WHERE respawn_time > 0"],
                           capture_output=True, text=True, timeout=10)
        pack["bosses_dead_total"] = int(q.stdout.strip() or 0)
    except Exception:
        pack["bosses_dead_total"] = None

    os.makedirs(OUTDIR, exist_ok=True)
    out = os.path.join(OUTDIR, "slice-" + now().strftime("%Y%m%d-%H%M") + ".json")
    with open(out, "w") as f:
        json.dump(pack, f, ensure_ascii=False, indent=1)
    print("SLICE-PACK " + out + " bots=" + str(pack["active_bots"]) + " sample_lines=" + str(sum(v["lines"] for v in per.values())))


if __name__ == "__main__":
    sys.exit(main())
