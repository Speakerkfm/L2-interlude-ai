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

LINE_RE = re.compile(r"\[(\d{2}/\d{2} \d{2}:\d{2}:\d{2})\]")
BOT_RE = re.compile(r"bot=([A-Za-z]+)")
KIND_RE = re.compile(r"BotAi (\w[\w-]*):")


def now():
    return datetime.datetime.now()


def read_log_tail(n=400000):
    if not os.path.exists(LOG):
        return []
    with open(LOG, errors="ignore") as f:
        f.seek(0, 2)
        size = f.tell()
        f.seek(max(0, size - n * 160))
        return f.read().splitlines()[-n:]


def main():
    lines = read_log_tail()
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
