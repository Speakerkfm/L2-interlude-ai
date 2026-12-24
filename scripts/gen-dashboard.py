#!/usr/bin/env python3
"""Wi 5.4: owner dashboard generator (TDD §14.2, standalone deviation).

Reads the dev schema + BotAi journals, emits a self-contained HTML page.
Admin-only observability: no game state is touched.
"""
import html
import json
import re
import subprocess
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DB = "l2jmobiusinterlude_dev"
SERVER = ROOT / "L2J_Mobius_CT_0_Interlude github"
OUT = ROOT / "docs" / "dashboard" / "index.html"


def q(sql):
    try:
        r = subprocess.run(["mysql", "-uroot", DB, "-N", "-e", sql],
                           capture_output=True, text=True, timeout=10)
        return [line.split("\t") for line in r.stdout.splitlines() if line]
    except Exception:
        return []


def scalar(sql, default="0"):
    rows = q(sql)
    return rows[0][0] if rows else default


_LOG_CACHE = {"mtime": None, "lines": None}

def log_lines():
    """The current boot's game log, read once per payload build."""
    lg = ROOT / "logs" / "dev-stand" / "game-stdout.log"
    try:
        mtime = lg.stat().st_mtime
        if _LOG_CACHE["mtime"] != mtime:
            _LOG_CACHE["lines"] = lg.read_text(errors="ignore").splitlines()
            _LOG_CACHE["mtime"] = mtime
        return _LOG_CACHE["lines"] or []
    except Exception:
        return []

def _log_ts(ln, now):
    """'[D/M HH:MM:SS] ...' -> datetime (boot log == today, rotation keeps the
    horizon short); None when unparsable."""
    m = re.match(r"\[(\d+)/(\d+) (\d+):(\d+):(\d+)\]", ln)
    if not m:
        return None
    d, mo, h, mi, s = (int(x) for x in m.groups())
    try:
        t = now.replace(month=mo, day=d, hour=h, minute=mi, second=s, microsecond=0)
    except ValueError:
        return None
    return t if (now - t).total_seconds() < 24 * 3600 else None

def _kv_tokens(body):
    out = {}
    for tok in body.split():
        if "=" in tok:
            k, v = tok.split("=", 1)
            out[k] = v
    return out

def _pct(vals, p):
    if not vals:
        return None
    vals = sorted(vals)
    return vals[min(len(vals) - 1, int(len(vals) * p))]

def features_payload():
    """M39: per-feature gauges parsed from the minute metric lines plus
    log-window and DB facts — the l2admin 'BotAi features' page source."""
    now = datetime.now()
    feats = {}
    lines = log_lines()
    # ---- minute gauges: the LAST line of each structured prefix wins ----
    last = {}
    for ln in lines:
        for pref in ("BotAi hunts:", "BotAi states:", "BotAi goals:", "BotAi hostility:", "BotAi retreat:"):
            if ln.find(pref) >= 0:
                last[pref] = ln.split(pref, 1)[1]
    def gauge(pref):
        return {k: v for k, v in _kv_tokens(last.get(pref, "")).items()}
    hunts = gauge("BotAi hunts:")
    for k in list(hunts):
        if k != "marchAvgMin":
            hunts[k] = int(hunts[k]) if hunts[k].lstrip("-").isdigit() else hunts[k]
    feats["hunts"] = hunts
    for name, pref in (("states", "BotAi states:"), ("goals", "BotAi goals:"), ("hostility", "BotAi hostility:"), ("retreat", "BotAi retreat:")):
        g = {}
        for k, v in gauge(pref).items():
            try:
                g[k] = int(v)
            except ValueError:
                pass
        feats[name] = g
    # ---- log-window facts (24h unless noted) ----
    import collections
    hot = collections.Counter()
    chain = collections.Counter()
    mlife, mvic, mass_asm = [], [], []
    geo = collections.Counter()
    asc = fell = zerg = rehot = mercs = gk = 0
    roster = None
    for ln in lines:
        t = _log_ts(ln, now)
        if t is None:
            continue
        m = re.search(r"BotAi hot: reason=([A-Z_]+)", ln)
        if m:
            hot[m.group(1)] += 1
        if "broke off (chain cap" in ln:
            b = re.search(r"bot=(\S+)", ln)
            if b:
                chain[b.group(1)] += 1
        if "murderer:" in ln:
            if " ASCENDS " in ln:
                asc += 1
            elif " FELL after " in ln:
                fell += 1
                d = re.search(r"after (\d+)s and (\d+) kill", ln)
                if d:
                    mlife.append(int(d.group(1)))
                    mvic.append(int(d.group(2)))
        if "mass: battle START" in ln:
            a = re.search(r"assembly (\d+)s", ln)
            if a:
                mass_asm.append(int(a.group(1)))
        if "geo: demote" in ln:
            geo["demote"] += 1
        elif "geo: teleported" in ln:
            geo["teleport"] += 1
        elif "geo: nudge" in ln:
            geo["nudge"] += 1
        elif "geo: escape " in ln:
            geo["escape"] += 1
        if "GK-jumps" in ln:
            gk += 1
        if "zerg-evasion: bot=" in ln:
            zerg += 1
        if "keep-warm: re-hot" in ln:
            r = re.search(r"re-hot (\d+) cooled", ln)
            if r:
                rehot += int(r.group(1))
            r2 = re.search(r"roster=(\d+)", ln)
            if r2:
                roster = int(r2.group(1))
        if "merc: contract #" in ln:
            mercs += 1
    feats["window"] = {
        "hotByReason": dict(hot.most_common()),
        "chainTop": chain.most_common(5),
        "murderers": {"ascends": asc, "fell": fell, "active": len(payload_murderer_active()), "lifeP50": _pct(mlife, .5), "lifeP90": _pct(mlife, .9), "victimsP50": _pct(mvic, .5)},
        "mass": {"starts": len(mass_asm), "assemblyP50": _pct(mass_asm, .5)},
        "geo": {**dict(geo), "gk": gk},
        "zergHolds": zerg,
        "keepwarm": {"rehot": rehot, "roster": roster},
        "mercs": mercs,
    }
    # ---- DB facts ----
    lat = [int(r[0]) for r in q("SELECT duration_ms FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND duration_ms > 0 AND cache_hit=0")]
    feats["llm"] = {
        "lat50": _pct(lat, .5), "lat95": _pct(lat, .95),
        "calls": int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)") or 0),
        # the ok/fail split the L3 story needs: a provider answer that died in an
        # async callback still shows here even when council_decision never rowed
        "ok24h": int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND ok=1 AND cache_hit=0") or 0),
        "fail24h": int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND ok=0") or 0),
    }
    cf = {r[0]: int(r[1]) for r in q("SELECT verdict, COUNT(*) FROM council_decision WHERE created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR) GROUP BY verdict")}
    feats["council"] = cf
    # ---- events journal: anchor occupancy + ambush conversions (2h) ----
    occ = collections.Counter()
    amb = 0
    try:
        cutoff = now.timestamp() * 1000 - 2 * 3600 * 1000
        ej = SERVER / "dist" / "game" / "log" / "BotAi-events.jsonl"
        for ln2 in ej.read_text(errors="ignore").strip().splitlines()[-60000:]:
            try:
                e = json.loads(ln2)
            except Exception:
                continue
            if e.get("ts", 0) < cutoff:
                continue
            if e.get("type") == "ZONE_ENTER" and e.get("note"):
                occ[e["note"]] += 1
            elif e.get("type") == "AMBUSH_STARTED":
                amb += 1
    except Exception:
        pass
    feats["anchors"] = occ.most_common(8)
    feats["ambushStarted2h"] = amb
    return feats

def payload_murderer_active():
    return murderers_from_log()

def murderers_from_log():
    """M35 (owner request): active murderers from the current game log.

    Event lines ( BotAi murderer: ... ) form a state machine: ASCENDS opens a
    rampage, claims count victims, FELL closes it. The log rotates on restart
    together with the in-memory flags, so the parsed set IS the live set."""
    out = {}
    lg = ROOT / "logs" / "dev-stand" / "game-stdout.log"
    try:
        for ln in lg.read_text(errors="ignore").splitlines():
            if "BotAi murderer:" not in ln:
                continue
            body = ln.split("BotAi murderer:", 1)[1]
            ts = ln[ln.find("[") + 1:ln.find("]")]
            name = body.split("bot=", 1)[1].split(None, 1)[0] if "bot=" in body else "?"
            if "ASCENDS" in body:
                karma = 0
                kp = body.split("karma=", 1)
                if len(kp) > 1:
                    karma = int("".join(c for c in kp[1] if c.isdigit()) or 0)
                out[name] = {"karma": karma, "victims": 0, "since": ts}
            elif "claims" in body and name in out:
                out[name]["victims"] += 1
                kp = body.split("karma=", 1)
                if len(kp) > 1:
                    out[name]["karma"] = int("".join(c for c in kp[1] if c.isdigit()) or 0)
            elif "FELL" in body:
                out.pop(name, None)
    except Exception:
        pass
    return out


def kpi_rows():
    inc24 = scalar("SELECT COUNT(*) FROM war_event WHERE event_type IN ('SKIRMISH','AMBUSH') AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    pk24 = scalar("SELECT COUNT(*) FROM war_event WHERE event_type='PK' AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    mass24 = scalar("SELECT COUNT(*) FROM war_event WHERE event_type='MASS_BATTLE' AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    wars = scalar("SELECT COUNT(*) FROM clan_wars WHERE wantspeace1=0 AND wantspeace2=0")
    grudges = scalar("SELECT COUNT(*) FROM bot_grudge")
    chests = scalar("SELECT COALESCE(SUM(adena),0) FROM war_chest")
    m0 = gini = "?"
    dj = SERVER / "dist" / "game" / "log" / "BotAi-director.jsonl"
    if dj.exists():
        try:
            last = json.loads(_jfix(dj.read_text(errors="ignore").strip().splitlines()[-1]))
            m0 = last.get("m0", "?")
            gini = last.get("gini", "?")
        except Exception:
            pass
    p95 = "?"
    tj = SERVER / "dist" / "game" / "log" / "BotAi-ticks.txt"
    if tj.exists():
        try:
            line = [l for l in tj.read_text(errors="ignore").splitlines() if l.startswith("L0")][-1]
            for part in line.split():
                if part.startswith("p95="):
                    p95 = part[4:]
        except Exception:
            pass
    gini_alert = ""
    try:
        if float(gini) > 0.45:
            gini_alert = " ⚠ alert>0.45"
    except (TypeError, ValueError):
        pass
    p95_note = ""
    try:
        if p95 != "?" and float(p95) > 8:
            p95_note = " ⚠ over budget 8ms"
    except (TypeError, ValueError):
        pass
    return [
        ("PvP incidents/24h (skirmish+ambush)", inc24),
        ("PK hunts/24h", pk24),
        ("Mass battles/24h", mass24),
        ("Active wars", wars),
        ("Open grudges", grudges),
        ("Clan chests, adena", chests),
        ("M0 adena in circulation", m0),
        (f"Gini clan power{gini_alert}", gini),
        (f"L0 p95, ms (budget 8){p95_note}", p95),
    ]


def wars_table():
    rows = q("SELECT clan1, clan2, wantspeace1, wantspeace2 FROM clan_wars ORDER BY clan1 LIMIT 20")
    if not rows:
        return "<p>No wars declared.</p>"
    out = ["<table><tr><th>Clan A</th><th>Clan B</th><th>Peace wanted</th></tr>"]
    for c1, c2, p1, p2 in rows:
        peace = "A" if p1 == "1" else ("B" if p2 == "1" else "no")
        out.append(f"<tr><td>{html.escape(c1)}</td><td>{html.escape(c2)}</td><td>{peace}</td></tr>")
    out.append("</table>")
    return "".join(out)


def decisions_table():
    rows = q("SELECT clan_id, decision_point, action, verdict, confidence, LEFT(rationale,160), created_at FROM council_decision ORDER BY id DESC LIMIT 12")
    if not rows:
        return "<p>No council decisions recorded yet.</p>"
    out = ["<table><tr><th>Time</th><th>Clan</th><th>Point</th><th>Action</th><th>Verdict</th><th>Conf.</th><th>Rationale</th></tr>"]
    for cid, point, action, verdict, conf, rat, ts in rows:
        out.append(f"<tr><td>{html.escape(ts)}</td><td>{html.escape(cid)}</td><td>{html.escape(point)}</td><td>{html.escape(action)}</td><td>{html.escape(verdict)}</td><td>{html.escape(conf)}</td><td>{html.escape(rat or '')}</td></tr>")
    out.append("</table>")
    return "".join(out)


def zones_table():
    rows = q("SELECT COALESCE(spot,'?'), COUNT(*) FROM war_event WHERE created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR) GROUP BY spot ORDER BY 2 DESC LIMIT 15")
    if not rows:
        return "<p>No zone events in 24h.</p>"
    out = ["<table><tr><th>Anchor / spot</th><th>Events 24h</th></tr>"]
    for spot, n in rows:
        out.append(f"<tr><td>{html.escape(spot)}</td><td>{n}</td></tr>")
    out.append("</table>")
    return "".join(out)


def tokens_block():
    calls = scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    toks = scalar("SELECT COALESCE(SUM(tokens_prompt+tokens_completion),0) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    degraded = scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND ok=0")
    return (f"<p>Calls/24h: <b>{calls}</b> · tokens: <b>{toks}</b> · "
            f"failed/degraded: <b>{degraded}</b></p>")


def chronicle_block():
    EV = SERVER / "dist" / "game" / "log" / "BotAi-events.jsonl"
    classes = {
        "KILL": "combat", "ATTACK": "combat", "AMBUSH_STARTED": "combat", "RETREAT": "combat",
        "PURSUE_START": "combat", "PURSUE_BREAK": "combat", "DEATH": "combat",
        "MASS_CALL": "rallies", "GOAL_CHANGE": "rallies",
        "SPOT_CONTEST": "spots", "ZONE_ENTER": "spots",
        "POTION": "economy",
    }
    rows = []
    if EV.exists():
        try:
            lines = EV.read_text(errors="ignore").splitlines()[-200:]
            for line in reversed(lines):
                try:
                    e = json.loads(line)
                except Exception:
                    continue
                t = str(e.get("type", "?"))
                cls = classes.get(t, "other")
                ts = e.get("ts", 0)
                stamp = datetime.fromtimestamp(ts / 1000).strftime("%H:%M:%S") if isinstance(ts, (int, float)) else "?"
                who = e.get("bot", e.get("botId", ""))
                rows.append(f'<div class="chronicle-line" data-filter="{cls}"><span class="meta">{stamp}</span> <b>[{cls}]</b> {html.escape(str(who))} &rarr; {html.escape(t)}</div>')
        except Exception:
            pass
    dec = q("SELECT clan_id, decision_point, action, verdict, LEFT(rationale,120), created_at FROM council_decision ORDER BY id DESC LIMIT 8")
    for cid, point, action, verdict, rat, ts in dec:
        rows.append(f'<div class="chronicle-line" data-filter="politics"><span class="meta">{html.escape(str(ts))}</span> <b>[politics]</b> clan {html.escape(str(cid))} &rarr; {html.escape(point)}/{html.escape(action)} ({html.escape(verdict)}): {html.escape(rat or "")}</div>')
    js = "var v=this.dataset.f;document.querySelectorAll('.chronicle-line').forEach(function(e){e.style.display=(v=='all'||e.dataset.filter==v)?'':'none'})"
    buttons = "".join('<button class="chronbtn" data-f="' + c + '" onclick="' + js + '">' + c + "</button>" for c in ("all", "combat", "rallies", "spots", "politics", "economy"))
    body = "\n".join(rows) if rows else "<p>No chronicle events yet.</p>"
    return f'<p>{buttons}</p>\n<div class="chronicle">{body}</div>'


def _jfix(line):
    """The director journal had locale floats ('0,000') until the Locale.ROOT
    fix deploys; make any line parseable regardless."""
    import re
    return re.sub(r"(\d),(\d)", r"\1.\2", line)


def _director_last():
    dj = SERVER / "dist" / "game" / "log" / "BotAi-director.jsonl"
    if dj.exists():
        try:
            return json.loads(_jfix(dj.read_text(errors="ignore").strip().splitlines()[-1]))
        except Exception:
            pass
    return {}


KILLS24_OUT = SERVER / "dist" / "game" / "log" / "BotAi-kills24.json"


def _ingest_kill24(state, hour, pvp_sum, pk_sum):
    """BOT-2026-051: fold engine lifetime kill sums into a rolling-24h ledger.

    Pure. The exporter's 1s --watch pass diffs characters.pvpkills/pkkills
    (engine ground truth) so the 24h window survives the event journal's size
    rotation (~2 min). A sum drop (DB wipe/re-import) re-baselines instead of
    going negative; already-counted history stays in its bucket.
    Returns (state, pvp24, pk24)."""
    if state is None:
        return {"lastPvp": pvp_sum, "lastPk": pk_sum, "buckets": []}, 0, 0
    buckets = [b for b in state["buckets"] if hour - b[0] < 24]
    last_pvp, last_pk = state["lastPvp"], state["lastPk"]
    dp, dk = pvp_sum - last_pvp, pk_sum - last_pk
    if dp >= 0 and dk >= 0:
        if buckets and buckets[-1][0] == hour:
            buckets[-1][1] += dp
            buckets[-1][2] += dk
        else:
            buckets.append([hour, dp, dk])
        last_pvp, last_pk = pvp_sum, pk_sum
    else:  # wipe/re-import: re-baseline, keep counted buckets
        last_pvp, last_pk = pvp_sum, pk_sum
    st = {"lastPvp": last_pvp, "lastPk": last_pk, "buckets": buckets}
    return st, sum(b[1] for b in buckets), sum(b[2] for b in buckets)


def selftest_kill24():
    """BOT-2026-051 harness: rolling-24h kill ledger must survive the
    event journal's size rotation (~2 min) by diffing engine sums."""
    # 1) accumulate across passes (journal rotation invisible)
    st, _, _ = _ingest_kill24(None, 100, 50, 5)
    st, p24, k24 = _ingest_kill24(st, 101, 53, 5)   # +3 pvp in the 2nd hour
    st, p24, k24 = _ingest_kill24(st, 101, 55, 6)   # +2 pvp +1 pk same hour
    assert (p24, k24) == (5, 1), f"accumulate: {(p24, k24)}"
    # 2) first run: no history -> zeros, not the whole lifetime sum
    st0, p0, k0 = _ingest_kill24(None, 100, 10927, 896)
    assert (p0, k0) == (0, 0), f"first run: {(p0, k0)}"
    # 3) DB wipe (sum drops): re-baseline, never negative, history kept
    st1, _, _ = _ingest_kill24(st0, 100, 10927, 896)
    st2, p2, k2 = _ingest_kill24(st1, 100, 9000, 800)
    assert (p2, k2) == (0, 0), f"wipe: {(p2, k2)}"
    st3, p3, k3 = _ingest_kill24(st2, 100, 9010, 800)
    assert (p3, k3) == (10, 0), f"post-wipe: {(p3, k3)}"
    # 4) prune: buckets older than 24h leave the window
    stp = {"lastPvp": 100, "lastPk": 10, "buckets": [[0, 100, 10]]}
    stp, pp, kp = _ingest_kill24(stp, 25, 100, 10)   # bucket hour 0 vs now-hour 25
    assert (pp, kp) == (0, 0), f"prune: {(pp, kp)}"
    # 5) same-hour resume keeps bucket monotonic
    st4, p4, k4 = _ingest_kill24(st3, 100, 9015, 802)
    assert (p4, k4) == (15, 2), f"same-hour resume: {(p4, k4)}"
    print("selftest_kill24: OK")


def _kill_stats():
    """BOT-2026-051: header totals are a rolling-24h ledger diffed from the
    engine's own characters.pvpkills/pkkills. The event journal rotates by
    size every ~2 minutes, so a "24h" aggregate over it was structurally
    ~always 0 (owner report 2026-12-23: cards at zero while 6950 pvp casts
    flowed). The ledger sidecar BotAi-kills24.json survives rotation by
    design; one supervised --watch writes it (a second exporter instance
    racing in the same second would double-count — don't run two).
    Per-bot pvp/pk are LIFETIME counters from the engine DB (owner request
    2026-12-19). Deaths stay journal-based (rolling window): DEATH rows
    carry the victim as botId."""
    ev = SERVER / "dist" / "game" / "log" / "BotAi-events.jsonl"
    per = {}
    try:
        with ev.open(errors="ignore") as fh:
            for line in fh:
                try:
                    e = json.loads(line)
                except Exception:
                    continue
                if e.get("type") == "DEATH":
                    per.setdefault(str(e.get("botId", "")), {"pvp": 0, "pk": 0, "deaths": 0})["deaths"] += 1
    except Exception:
        pass
    # ---- rolling 24h from engine ground truth (BOT-2026-051) ----
    pvp24 = pk24 = 0
    try:
        rows = q("SELECT COALESCE(SUM(pvpkills),0), COALESCE(SUM(pkkills),0) "
                "FROM characters WHERE charId IN (SELECT char_id FROM living_population_bots)")
        pvp_sum, pk_sum = int(rows[0][0]), int(rows[0][1])
        state = None
        try:
            state = json.loads(KILLS24_OUT.read_text(errors="ignore"))
        except Exception:
            state = None
        hour = int(datetime.now().timestamp() // 3600)
        state, pvp24, pk24 = _ingest_kill24(state, hour, pvp_sum, pk_sum)
        tmp = KILLS24_OUT.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(state))
        tmp.replace(KILLS24_OUT)
    except Exception:
        pass
    # lifetime overlay: journal id -> LivingPopulation name -> characters row
    try:
        names = {}
        lp = SERVER / "dist" / "game" / "log" / "LivingPopulation.json"
        for b in json.loads(lp.read_text(errors="ignore")).get("bots", []):
            if isinstance(b, dict) and (b.get("id") is not None):
                names[str(b["id"])] = b.get("name")
        db = {}
        for row in q("SELECT char_name, pvpkills, pkkills FROM characters WHERE charId IN (SELECT char_id FROM living_population_bots)"):
            db[row[0]] = (int(row[1] or 0), int(row[2] or 0))
        for bid, name in names.items():
            if name in db:
                d = per.setdefault(bid, {"pvp": 0, "pk": 0, "deaths": 0})
                d["pvp"], d["pk"] = db[name]
    except Exception:
        pass
    return pvp24, pk24, per


STATUS_TOP_OUT = SERVER / "dist" / "game" / "log" / "BotAi-status-top.json"


def _status_race():
    """BOT-2026-069: the north star made measurable. Six equal components per
    bot, each a percentile rank across the living population (auto-calibrated,
    outlier-proof): gear (the module's own tier ladder), clan (its clan's
    level), pvp (lifetime pvp+pk), group (in a party), level, wealth (adena +
    items worth). Composite = equal mean; gini tells whether the race is SPREAD
    (AGENTS.md: everyone rising alike is a failed simulation); the top-10
    ladder's hourly turnover tells whether it MOVES."""
    import status_index as si
    bots = []
    try:
        lp = json.loads((SERVER / "dist" / "game" / "log" / "LivingPopulation.json").read_text(errors="ignore"))
        bots = [b for b in lp.get("bots", []) if isinstance(b, dict) and b.get("id") is not None]
    except Exception:
        return {"n": 0, "gini": 0.0, "mobility": 0.0, "top": []}
    # engine truth joins: char row (clan, pvp/pk) + clan levels
    pvp = {}
    clan_of = {}
    for row in q("SELECT c.charId, c.clanid, c.pvpkills, c.pkkills FROM characters c "
                "JOIN living_population_bots b ON b.char_id = c.charId"):
        pvp[row[0]] = int(row[2] or 0) + int(row[3] or 0)
        clan_of[row[0]] = int(row[1] or 0)
    clan_lvl = {r[0]: int(r[1] or 0) for r in q("SELECT clan_id, clan_level FROM clan_data")}
    char_by_bot = {r[0]: r[1] for r in q("SELECT id, char_id FROM living_population_bots WHERE char_id IS NOT NULL AND char_id > 0")}
    comp = {"gear": {}, "clan": {}, "pvp": {}, "group": {}, "level": {}, "wealth": {}}
    for b in bots:
        bid = str(b["id"])
        cid = char_by_bot.get(bid)
        comp["gear"][bid] = float(b.get("gearTier") or 0) * 10.0 + float(b.get("gearLevel") or 0)
        comp["clan"][bid] = float(clan_lvl.get(clan_of.get(cid), 0))
        comp["pvp"][bid] = float(pvp.get(cid, 0))
        comp["group"][bid] = 1.0 if b.get("party") else 0.0
        comp["level"][bid] = float(b.get("level") or 0)
        comp["wealth"][bid] = float(b.get("adena") or 0) + float(b.get("itemsWorth") or 0)
    ranks = {c: si.percentile_ranks(comp[c]) for c in si.COMPONENTS}
    names = {str(b["id"]): b.get("name") for b in bots}
    scores = {bid: si.composite({c: ranks[c].get(bid, 0.0) for c in si.COMPONENTS})
              for bid in names}
    top = si.ladder(scores, names, 10)
    # mobility: turnover of the top-10 against the last hourly snapshot
    hour = int(datetime.now().timestamp() // 3600)
    try:
        saved = json.loads(STATUS_TOP_OUT.read_text(errors="ignore"))
    except Exception:
        saved = None
    mob = 0.0
    if saved:
        mob = si.mobility([e["name"] for e in top], saved.get("top", []))
    if (saved is None) or si.should_refresh(saved.get("hour", 0), hour):
        try:
            STATUS_TOP_OUT.write_text(json.dumps({"hour": hour, "top": [e["name"] for e in top]}))
        except Exception:
            pass
    return {"n": len(bots), "gini": round(si.gini(list(scores.values())), 3),
            "mobility": round(mob, 3), "top": top}


# ---- BOT-2026-077 (owner request): the M54-M58 status layer made visible ----
# Every bot's saved stats_json already carries what the night built: rank,
# score, delta, rivals, archetype and dream. This folds them into the export
# for the per-bot cards (botStatus) plus the aggregates a "Status & dreams"
# page reads: crowns (M55 rules recomputed read-only), archetype and dream
# distributions, the enchant race (M52), clan treasuries (M50) and the world's
# health counters. Everything heavy is swept once a minute; the 1s watch
# loop only re-serializes the dict.
LPOP_FILE = SERVER / "dist" / "game" / "log" / "LivingPopulation.json"
LPOP_DECISIONS = SERVER / "dist" / "game" / "log" / "LivingPopulation-decisions.jsonl"
STDOUT_LOG = ROOT / "logs" / "dev-stand" / "game-stdout.log"
STATUS_SNAPSHOT_TTL = 60.0
_STATUS_SNAP = {"stamp": 0.0, "data": None}
_LPOP_CACHE = {"mtime": None, "data": None}


def _lpop():
    """The living snapshot, parsed once per rewrite (several payload builders
    read it; a 5 MB parse must not happen per builder per second)."""
    try:
        m = LPOP_FILE.stat().st_mtime
    except OSError:
        return {}
    if _LPOP_CACHE["mtime"] != m:
        try:
            _LPOP_CACHE.update(mtime=m, data=json.loads(LPOP_FILE.read_text(errors="ignore")))
        except Exception:
            _LPOP_CACHE.update(mtime=m, data={})
    return _LPOP_CACHE["data"]


def bai_money(n):
    """1234567 -> '1.23M' — crowns read better than raw adena."""
    if n >= 1000000:
        return str(round(n / 1000000.0, 2)) + "M adena"
    if n >= 1000:
        return str(round(n / 1000.0, 1)) + "k adena"
    return str(n) + " adena"


def _crown_holders(rows, lp_bots, pk_by_id):
    """M55's best-of rules, recomputed read-only for the overview: champion =
    rank 1 composite, veteran = top level, dreadful = most innocent kills,
    tycoon = richest. One crown per bot (the engine's rule: a bot that already
    holds a title is skipped), ties break to the lower id. Pure — the
    selftest pins both the tie-break and the one-crown rule."""
    taken = set()
    out = []
    pillars = (
        ("Champion", lambda b, st: -(int(st["rank"] or 0)), lambda b, st: "composite #" + str(st["rank"])),
        ("Veteran", lambda b, st: int(b.get("level") or 0), lambda b, st: "level " + str(b.get("level"))),
        ("Dreadful", lambda b, st: int(pk_by_id.get(str(b["id"]), 0)), lambda b, st: str(pk_by_id.get(str(b["id"]), 0)) + " innocent kills"),
        ("Tycoon", lambda b, st: int(b.get("adena") or 0), lambda b, st: bai_money(int(b.get("adena") or 0))),
    )
    for title, val_of, note_of in pillars:
        pick = None
        for b in lp_bots:
            bid_n = int(b["id"])
            if bid_n in taken:
                continue
            st = rows.get(str(bid_n))
            if not st:
                continue
            v = val_of(b, st)
            if v is None:
                continue
            if pick is None or v > pick[0] or (v == pick[0] and bid_n < pick[1]):
                pick = (v, bid_n, b)
        if pick:
            taken.add(pick[1])
            out.append({"title": title, "id": pick[1], "name": pick[2].get("name"), "note": note_of(pick[2], rows[str(pick[1])])})
    return out


def _parse_boot_events(events, now_ms):
    """Count the status layer's decision events over a rolling 24h: dreams
    fulfilled (M58), rival pressure (M57), the enchant race's buys and reads
    (M52). Pure — takes parsed journal lines."""
    c = {"dreams24": 0, "pressure24": 0, "scrolls24": 0, "enchanted24": 0}
    for e in events:
        t = e.get("t")
        if not t or now_ms - t > 24 * 3600 * 1000:
            continue
        text = str(e.get("text") or "")
        if text.startswith("Dream fulfilled: "):
            c["dreams24"] += 1
        elif text.startswith("Passed in the status race: "):
            c["pressure24"] += 1
        elif text.startswith("Bought ") and " enchant scroll(s)" in text:
            c["scrolls24"] += 1
        elif text.startswith("Enchanted its "):
            c["enchanted24"] += 1
    return c


def _stdout_boot():
    """Boot-scoped health: the dev stand's stdout starts empty every boot, so
    whole-file counts are honest 'since boot' numbers — deadlocks (M53),
    skipped periodic cycles (M59), SEVERE, status passes."""
    out = {"severe": 0, "deadlocks": 0, "cycleSkipped": 0, "statusPasses": 0}
    try:
        text = STDOUT_LOG.read_text(errors="ignore")
    except OSError:
        return out
    out["severe"] = text.count("SEVERE")
    out["deadlocks"] = text.count("DEADLOCK REPORT")
    out["cycleSkipped"] = text.count("cycle skipped")
    out["statusPasses"] = text.count("status race pass")
    return out


def _status_snapshot():
    """One sweep a minute: per-bot status fields, crowns, archetype and dream
    distributions, the enchant histogram, boot event counters, clan
    treasuries and the world's health. The 1s watch loop re-serializes."""
    import time as _time
    now = _time.time()
    if _STATUS_SNAP["data"] is not None and now - _STATUS_SNAP["stamp"] < STATUS_SNAPSHOT_TTL:
        return _STATUS_SNAP["data"]
    lp = _lpop()
    lp_bots = [b for b in lp.get("bots", []) if isinstance(b, dict) and b.get("id") is not None]
    rows = {}
    for bid, sj in q("SELECT id, stats_json FROM living_population_bots"):
        try:
            j = json.loads(sj or "")
        except Exception:
            continue
        st = j.get("status") or {}
        if not st:
            continue
        rows[str(bid)] = {"rank": st.get("rank"), "score": st.get("score"), "delta": st.get("delta", 0),
                          "ahead": st.get("ahead", 0), "rivals": st.get("rivals") or [],
                          "arch": j.get("archetype"), "dream": j.get("dream")}
    pk_by_id = {}
    for bid, pk in q("SELECT b.id, c.pkkills FROM living_population_bots b "
                     "JOIN characters c ON b.char_id = c.charId"):
        pk_by_id[str(bid)] = int(pk or 0)
    crowns = _crown_holders(rows, lp_bots, pk_by_id)
    titles = {str(c["id"]): c["title"] for c in crowns}
    bot_status = {}
    arch = {}
    dreams = {}
    for bid, st in rows.items():
        bot_status[bid] = {"rank": st["rank"], "score": st["score"], "delta": st["delta"],
                           "ahead": st["ahead"], "rivals": st["rivals"], "arch": st["arch"],
                           "dream": st["dream"], "title": titles.get(bid)}
        if st["arch"]:
            arch[st["arch"]] = arch.get(st["arch"], 0) + 1
        if st["dream"]:
            dreams[st["dream"]] = dreams.get(st["dream"], 0) + 1
    dream_top = sorted(dreams.items(), key=lambda kv: -kv[1])[:8]
    hist = [[int(r[0]), int(r[1])] for r in q(
        "SELECT i.enchant_level, COUNT(*) FROM items i "
        "JOIN living_population_bots b ON b.char_id = i.owner_id "
        "WHERE i.enchant_level BETWEEN 1 AND 6 GROUP BY i.enchant_level ORDER BY i.enchant_level")]
    events = []
    try:
        for ln in LPOP_DECISIONS.read_text(errors="ignore").splitlines():
            try:
                events.append(json.loads(ln))
            except Exception:
                pass
    except OSError:
        pass
    boot = _parse_boot_events(events, int(now * 1000))
    health = _stdout_boot()
    try:
        health["decisionsAgeMin"] = round((now - LPOP_DECISIONS.stat().st_mtime) / 60.0, 1)
    except OSError:
        health["decisionsAgeMin"] = None
    clans = [c for c in lp.get("clans", []) if isinstance(c, dict)]
    clan_levels = {}
    for c in clans:
        clan_levels[str(c.get("level"))] = clan_levels.get(str(c.get("level")), 0) + 1
    treasury = sum(int(c.get("treasury") or 0) for c in clans)
    clan_top = sorted(((c.get("name"), int(c.get("treasury") or 0), c.get("level")) for c in clans),
                      key=lambda r: -r[1])[:3]
    data = {"botStatus": bot_status, "crowns": crowns, "archetypes": arch,
            "dreams": dream_top, "dreamers": sum(dreams.values()),
            "enchantHist": hist, "bootEvents": boot, "worldHealth": health,
            "clansHealth": {"levels": sorted(clan_levels.items()), "treasury": treasury,
                            "top": clan_top, "count": len(clans)}}
    _STATUS_SNAP.update(stamp=now, data=data)
    return data


def selftest_status_monitor():
    """BOT-2026-077 harness: crown rules with deterministic ties, the boot
    event counters reading the decisions journal's own line shape."""
    rows = {"1": {"rank": 1, "arch": "DUELIST"}, "2": {"rank": 1, "arch": "TYCOON"},
            "3": {"rank": 5, "arch": "DUELIST"}}
    lp_bots = [{"id": 1, "name": "Alpha", "level": 40, "adena": 100},
               {"id": 2, "name": "Beta", "level": 40, "adena": 900},
               {"id": 3, "name": "Gamma", "level": 10, "adena": 500}]
    crowns = _crown_holders(rows, lp_bots, {"1": 3, "3": 9})
    by_title = {c["title"]: c for c in crowns}
    # rank tie 1 vs 1 -> lower id wins the crown
    assert by_title["Champion"]["id"] == 1, by_title
    # one crown per bot: Alpha holds Champion, so the level tie's runner-up
    # Beta takes Veteran; Gamma is the only one left for both Dreadful and
    # Tycoon — three bots can carry at most three crowns
    assert by_title["Veteran"]["id"] == 2 and by_title["Dreadful"]["id"] == 3, by_title
    assert "Tycoon" not in by_title, by_title
    # one crown per bot: the same bot topping two pillars hands the second
    # crown to the runner-up (seen live: Pyryr held Veteran and Tycoon)
    rows2 = {"1": {"rank": 1}, "2": {"rank": 2}, "3": {"rank": 3}, "4": {"rank": 4}}
    lp2 = [{"id": 1, "name": "Dual", "level": 80, "adena": 900},
           {"id": 2, "name": "Second", "level": 70, "adena": 500},
           {"id": 3, "name": "Third", "level": 60, "adena": 400},
           {"id": 4, "name": "Fourth", "level": 50, "adena": 300}]
    c2 = {c["title"]: c for c in _crown_holders(rows2, lp2, {})}
    # Dual tops level AND adena; Veteran falls to Second, the pk tie hands
    # Dreadful to Third (lower id), Tycoon lands on Fourth
    assert c2["Veteran"]["id"] == 2 and c2["Dreadful"]["id"] == 3 and c2["Tycoon"]["id"] == 4, c2
    day = 24 * 3600 * 1000
    events = [
        {"t": 1000, "text": "Dream fulfilled: Join a clan"},
        {"t": 1000, "text": "Dream fulfilled: Out-level the rival at 57"},
        {"t": 1000, "text": "Passed in the status race: 2 of its rivals run above it now"},
        {"t": 1000, "text": "Bought 3 enchant scroll(s) (item 956) in Rune for 18,000 adena"},
        {"t": 1000, "text": "Enchanted its Necklace of Darkness to +1"},
        {"t": 1000, "text": "Enchanted its Knife to +3"},
        {"t": 1000 - day - 1, "text": "Dream fulfilled: stale, outside the window"},
        {"t": 1000, "text": "Bought a potion (not a scroll buy line)"},
    ]
    c = _parse_boot_events(events, 1000 + 1000)
    assert c == {"dreams24": 2, "pressure24": 1, "scrolls24": 1, "enchanted24": 2}, c
    print("selftest_status_monitor: OK")


def build_payload():
    """One JSON file the l2admin BotAi section reads (log/BotAi-dashboard.json).
    Ids stay raw here; the page decodes labels — the decode maps live in one
    place (botai-world.js). Names are resolved server-side where MySQL can see
    them: bots by living id, group keys by char_id (a party key is the leader's
    objectId), clans by clan_data."""
    names = {r[0]: r[1] for r in q("SELECT id, name FROM living_population_bots")}
    obj_names = {r[0]: r[1] for r in q("SELECT char_id, name FROM living_population_bots WHERE char_id IS NOT NULL AND char_id > 0")}
    # journal targets are world objectIds; characters covers every materialized bot
    for r in q("SELECT charId, char_name FROM characters WHERE charId > 268000000"):
        obj_names[r[0]] = r[1]
    clans = {r[0]: r[1] for r in q("SELECT clan_id, clan_name FROM clan_data")}
    # the live id->name map the server dumps each sense pass (stand priming
    # mints fresh clan ids per boot; clan_data alone cannot name this run)
    try:
        clans.update(json.loads((SERVER / "dist" / "game" / "log" / "BotAi-clans.json").read_text(errors="ignore")))
    except Exception:
        pass
    pvp24, pk24, bot_stats = _kill_stats()
    d = _director_last()
    p95 = "?"
    tj = SERVER / "dist" / "game" / "log" / "BotAi-ticks.txt"
    if tj.exists():
        try:
            line = [l for l in tj.read_text(errors="ignore").splitlines() if l.startswith("L0")][-1]
            for part in line.split():
                if part.startswith("p95="):
                    p95 = part[4:]
        except Exception:
            pass
    payload = {
        "stamp": datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "names": names,
        "objNames": obj_names,
        "clans": clans,
        "director": d,
        "p95": p95,
        "pvpKills24": pvp24,
        "pkKills24": pk24,
        "botStats": bot_stats,
        "statusRace": _status_race(),
        "kpi": {
            "incidents24": scalar("SELECT COUNT(*) FROM war_event WHERE event_type IN ('SKIRMISH','AMBUSH') AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)"),
            "pk24": scalar("SELECT COUNT(*) FROM war_event WHERE event_type='PK' AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)"),
            "mass24": scalar("SELECT COUNT(*) FROM war_event WHERE event_type='MASS_BATTLE' AND created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR)"),
            "wars": scalar("SELECT COUNT(*) FROM clan_wars WHERE wantspeace1=0 AND wantspeace2=0"),
            "grudges": scalar("SELECT COUNT(*) FROM bot_grudge"),
            "chests": scalar("SELECT COALESCE(SUM(adena),0) FROM war_chest"),
        },
        "wars": q("SELECT clan1, clan2, wantspeace1, wantspeace2 FROM clan_wars ORDER BY clan1 LIMIT 30"),
        "events": q("SELECT event_type, attacker_clan, victim_clan, winner_clan, participants, spot, note, created_at FROM war_event ORDER BY id DESC LIMIT 30"),
        "bossHunts": q("SELECT event_type, note, spot, participants, created_at FROM war_event WHERE event_type IN ('RAID_BOSS','EPIC') ORDER BY id DESC LIMIT 40"),
        "council": q("SELECT clan_id, decision_point, action, verdict, confidence, rationale, reject_reason, created_at FROM council_decision ORDER BY id DESC LIMIT 15"),
        "zones": q("SELECT COALESCE(spot,'?'), COUNT(*) FROM war_event WHERE created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR) GROUP BY spot ORDER BY 2 DESC LIMIT 15"),
        "grudgeTop": q("SELECT victim_id, killer_id, spot, severity FROM bot_grudge WHERE settled=0 ORDER BY severity DESC, id DESC LIMIT 10"),
        "tokens": {
            "calls": scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)"),
            "tokens": scalar("SELECT COALESCE(SUM(tokens_prompt+tokens_completion),0) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)"),
            "degraded": scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND ok=0"),
        },
    }
    # BOT-2026-077: the status layer — per-bot cards (botStatus) + aggregates
    payload.update(_status_snapshot())
    # Legacy rows recorded the anchor key (rb-25092 / epic-29020) as the
    # spot; resolve those ids to boss names from the game's npc XML stats.
    boss_names = {}
    try:
        import re as _re
        ids = set()
        direct_names = set()
        for (spot,) in q("SELECT DISTINCT spot FROM war_event WHERE event_type IN ('RAID_BOSS','EPIC')"):
            m = _re.match(r"(?:rb|epic)-(\d+)", str(spot or ""))
            if m:
                ids.add(int(m.group(1)))
            elif spot:
                # the chronicle writes boss names directly — only legacy rows
                # carry rb-/epic- keys
                direct_names.add(str(spot))
        npcdir = SERVER / "dist" / "game" / "data" / "stats" / "npcs"
        for bid in ids:
            fx = npcdir / ("%d-%d.xml" % (bid // 100 * 100, bid // 100 * 100 + 99))
            if fx.exists():
                m = _re.search(r'<npc id="%d"[^>]* name="([^"]+)"' % bid, fx.read_text(errors="ignore"))
                if m:
                    boss_names[str(bid)] = m.group(1)
    except Exception:
        pass
    # M35: murderer rampages live in the bot card (owner request)
    payload["murderers"] = murderers_from_log()
    payload["bossNames"] = boss_names
    # M39: per-feature structured gauges (l2admin "BotAi features" page)
    try:
        payload["features"] = features_payload()
    except Exception as e:
        payload["features"] = {"error": str(e)}
    # ---- Wi 5.7 behavior analytics (owner request): everything below is
    # computed from the journals the server already writes — no new probes.
    try:
        import math as _math
        now_ms = int(datetime.now().timestamp() * 1000)
        win = 2 * 3600 * 1000
        # combat journal: pvp skill uses carry party + attacker coords
        boss_name_set = set(boss_names.values()) | direct_names
        combat = []
        bossrows = []
        cj = SERVER / "dist" / "game" / "log" / "BotAi-combat.jsonl"
        if cj.exists():
            for ln in cj.read_text(errors="ignore").strip().splitlines()[-200000:]:
                try:
                    e = json.loads(ln)
                except Exception:
                    continue
                if e.get("type") != "SKILL_USE":
                    continue
                if e.get("pvp"):
                    combat.append(e)
                elif e.get("target") in boss_name_set:
                    bossrows.append(e)
        combat = [e for e in combat if now_ms - e.get("ts", 0) < win]
        # live boss-fight pulse (owner request): who is casting on a raid
        # boss right now — from the last 3 minutes of the combat journal.
        live = {}
        for e in bossrows:
            if now_ms - e.get("ts", 0) > 180000:
                continue
            a = live.setdefault(e["target"], {}).setdefault(e.get("bot", "?"), {"casts": 0, "lastMs": 0})
            a["casts"] += 1
            a["lastMs"] = max(a["lastMs"], e.get("ts", 0))
        live_boss = []
        for boss, att in live.items():
            attackers = sorted(({"bot": b, "casts": v["casts"], "ageS": int((now_ms - v["lastMs"]) / 1000)} for b, v in att.items()), key=lambda x: x["casts"], reverse=True)
            live_boss.append({"boss": boss, "attackers": attackers, "lastAgeS": min(x["ageS"] for x in attackers)})
        live_boss.sort(key=lambda x: x["lastAgeS"])
        payload["liveBoss"] = live_boss
        # 1) population rhythm: share of bots with pvp combat per 5-min bucket
        buckets = {}
        for e in combat:
            buckets.setdefault((e["ts"] // 300000) * 300000, set()).add(e.get("bot"))
        rhythm = [{"t": k, "n": len(v)} for k, v in sorted(buckets.items())][-24:]
        active_med = sorted(len(v) for v in buckets.values())
        active_med = active_med[len(active_med) // 2] if active_med else 0
        # 2) responsiveness: counter-attack latency per ordered pair
        lat = []
        by_pair = {}
        for e in sorted(combat, key=lambda x: x["ts"]):
            fwd = (e.get("botId"), e.get("targetId"))
            back = by_pair.get((fwd[1], fwd[0]))
            if back is not None and e["ts"] - back <= 120000:
                lat.append(e["ts"] - back)
            by_pair[fwd] = e["ts"]
        lat.sort()
        p = lambda a: (a[len(a) // 2] / 1000.0 if a else None, a[int(len(a) * .95)] / 1000.0 if a else None)
        lat50, lat95 = p(lat)
        # 3) group coherence: mean pairwise distance per party per minute
        disp = []
        pmin = {}
        for e in combat:
            if e.get("party"):
                pmin.setdefault((e["party"], e["ts"] // 60000), []).append((e.get("bx", 0), e.get("by", 0)))
        for members in pmin.values():
            if len(members) < 2:
                continue
            ds = []
            for i in range(len(members)):
                for j in range(i + 1, len(members)):
                    ds.append(abs(members[i][0] - members[j][0]) + abs(members[i][1] - members[j][1]))
            disp.append(sum(ds) / len(ds))
        disp.sort()
        disp50 = disp[len(disp) // 2] if disp else None
        coh_share = (sum(1 for d in disp if d < 3000) / len(disp) * 100) if disp else None
        # 4) spread: zone occupancy + goal churn + zerg share of pvp kills
        zones = {}
        goals = {}
        seen_bots = set()
        kills_win = {}
        ej = SERVER / "dist" / "game" / "log" / "BotAi-events.jsonl"
        if ej.exists():
            for ln in ej.read_text(errors="ignore").strip().splitlines()[-60000:]:
                try:
                    e = json.loads(ln)
                except Exception:
                    continue
                if now_ms - e.get("ts", 0) > win:
                    continue
                t = e.get("type")
                if t == "ZONE_ENTER" and e.get("note"):
                    zones[e["note"]] = zones.get(e["note"], 0) + 1
                elif t == "GOAL_CHANGE":
                    goals[e.get("botId")] = goals.get(e.get("botId"), 0) + 1
                elif t == "KILL":
                    kills_win[e.get("targetId")] = kills_win.get(e.get("targetId"), 0) + 1
                if t in ("KILL", "DEATH", "GOAL_CHANGE", "PURSUE_START"):
                    seen_bots.add(e.get("botId"))
        zone_total = sum(zones.values()) or 1
        top1 = max(zones.values()) / zone_total * 100 if zones else None
        kill_total = sum(kills_win.values()) or 1
        zerg = max(kills_win.values()) / kill_total * 100 if kills_win else None
        gmed = sorted(goals.values())
        goal_med = gmed[len(gmed) // 2] if gmed else None
        # 5) geo learning
        edges = provent = 0
        top_edges = []
        # the learned store resolves the repo root first (Wi 5.6 fix)
        gl = ROOT / "data" / "botai" / "geo-learned.json"
        if not gl.exists():
            gl = SERVER / "dist" / "game" / "data" / "botai" / "geo-learned.json"
        if gl.exists():
            rows = []
            for ln in gl.read_text(errors="ignore").strip().splitlines():
                try:
                    r = json.loads(ln)
                except Exception:
                    continue
                rows.append(r)
                edges += 1
                provent += 1 if r.get("passes", 0) > 0 else 0
            top_edges = sorted(rows, key=lambda r: -r.get("passes", 0))[:5]
        # 6) economy: adena gini over bots (living snapshot)
        egini = None
        try:
            lpd = json.loads((SERVER / "dist" / "game" / "log" / "LivingPopulation.json").read_text(errors="ignore"))
            vals = sorted(int(b.get("adena") or 0) for b in lpd.get("bots", []) if isinstance(b, dict))
            if len(vals) > 10:
                s = sum(vals)
                if s > 0:
                    n = len(vals)
                    egini = (2 * sum((i + 1) * v for i, v in enumerate(vals)) / (n * s)) - (1 + 1.0 / n)
        except Exception:
            pass
        # 7) LLM quality
        lc = int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR)") or 0)
        lch = int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND cache_hit=1") or 0)
        ldeg = int(scalar("SELECT COUNT(*) FROM llm_call_log WHERE ts > DATE_SUB(NOW(), INTERVAL 24 HOUR) AND degraded=1") or 0)
        # 8) emergence: m0/wars series + population trend
        series = []
        dj2 = SERVER / "dist" / "game" / "log" / "BotAi-director.jsonl"
        if dj2.exists():
            for ln in dj2.read_text(errors="ignore").strip().splitlines()[-48:]:
                try:
                    r = json.loads(_jfix(ln))
                    series.append({"m0": r.get("m0"), "wars": r.get("wars"), "gini": r.get("gini")})
                except Exception:
                    pass
        m0_first = next((s["m0"] for s in series if s.get("m0")), None)
        m0_last = series[-1].get("m0") if series else None
        infl = ((m0_last - m0_first) / m0_first * 100) if (m0_first and m0_last) else None
        payload["behavior"] = {
            "windowMin": win // 60000, "activeMedian": active_med, "rhythm": rhythm,
            "lat50": lat50, "lat95": lat95, "latN": len(lat),
            "disp50": disp50, "cohShare": round(coh_share, 1) if coh_share is not None else None,
            "zones": sorted(zones.items(), key=lambda kv: -kv[1])[:12], "top1Share": round(top1, 1) if top1 is not None else None,
            "goalMedian": goal_med, "zergShare": round(zerg, 1) if zerg is not None else None,
            "seenBots": len(seen_bots),
            "geoEdges": edges, "geoProven": provent, "topEdges": [[r.get("edge"), r.get("passes"), r.get("fails")] for r in top_edges],
            "adenaGini": round(egini, 3) if egini is not None else None,
            "llm": {"calls": lc, "cachePct": round(lch / lc * 100, 1) if lc else None, "degradedPct": round(ldeg / lc * 100, 1) if lc else None},
            "m0Series": [s.get("m0") for s in series][-24:], "m0InflPct": round(infl, 1) if infl is not None else None,
            "warsSeries": [s.get("wars") for s in series][-24:],
        }
    except Exception:
        pass
    kills = []
    ev = SERVER / "dist" / "game" / "log" / "BotAi-events.jsonl"
    if ev.exists():
        try:
            lines = ev.read_text(errors="ignore").strip().splitlines()[-2500:]
            for ln in reversed(lines):
                try:
                    e = json.loads(ln)
                except Exception:
                    continue
                if e.get("type") in ("KILL", "DEATH"):
                    kills.append({"ts": e.get("ts"), "t": e.get("type"), "bot": e.get("botId"),
                                  "target": e.get("targetId"), "pk": e.get("meta") == 1.0})
                if len(kills) >= 500:
                    break
        except Exception:
            pass
    payload["kills"] = kills
    return payload


JSON_OUT = SERVER / "dist" / "game" / "log" / "BotAi-dashboard.json"


def _export_json():
    JSON_OUT.parent.mkdir(parents=True, exist_ok=True)
    payload = build_payload()
    # atomic: write_text truncates first and Live readers caught 0-byte
    # windows (seen in the wild) — tmp + rename never exposes a torn file
    tmp = JSON_OUT.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False))
    tmp.replace(JSON_OUT)
    print(f"dashboard json: {JSON_OUT} ({JSON_OUT.stat().st_size} bytes)")


def main():
    import sys as _s
    watch = "--watch" in _s.argv
    as_json = "--json" in _s.argv
    if "--selftest" in _s.argv:
        selftest_kill24()
        selftest_status_monitor()
        return 0
    while True:
        if as_json:
            _export_json()
        else:
            _render()
        if not watch:
            return 0
        import time as _t
        _t.sleep(1)


def _render():
    gen_time = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    commit = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "--short", "HEAD"],
                            capture_output=True, text=True).stdout.strip()
    kpi = "".join(f"<tr><td>{html.escape(k)}</td><td><b>{html.escape(str(v))}</b></td></tr>" for k, v in kpi_rows())
    page = f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><title>BotAI dashboard</title>
<style>
body{{font-family:-apple-system,Segoe UI,sans-serif;margin:2rem;color:#222;background:#fafafa}}
h1{{font-size:1.4rem}} h2{{font-size:1.1rem;border-bottom:2px solid #888;padding-bottom:.2rem;margin-top:2rem}}
table{{border-collapse:collapse;margin:.5rem 0}} td,th{{border:1px solid #bbb;padding:.25rem .6rem;font-size:.9rem}}
.meta{{color:#666;font-size:.85rem}}
.chronicle{{max-height:26rem;overflow-y:auto;border:1px solid #bbb;padding:.5rem;font-size:.85rem;background:#fff}}
.chronicle-line{{padding:.1rem 0;border-bottom:1px dotted #ddd}}
.chronbtn{{margin-right:.4rem;padding:.15rem .5rem;font-size:.8rem}}
</style></head><body>
<h1>BotAI KPI</h1>
<p class="meta">generated {gen_time} · commit {commit} · dev schema {DB}</p>
<table>{kpi}</table>
<h2>Wars</h2>
{wars_table()}
<h2>Hot zones</h2>
{zones_table()}
<h2>Tokens</h2>
{tokens_block()}
<h2>Decisions</h2>
{decisions_table()}
<h2>Chronicle</h2>
{chronicle_block()}
<p class="meta">Sources: war_event, clan_wars, council_decision, llm_call_log, bot_grudge,
BotAi-director.jsonl, BotAi-ticks.txt. Chronicle live feed: Wi 5.5.</p>
</body></html>"""
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(page)
    print(f"dashboard: {OUT} ({len(page)} bytes)")


if __name__ == "__main__":
    sys.exit(main())
