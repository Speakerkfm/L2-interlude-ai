/* ============================================================
 * BotAi World section
 * ------------------------------------------------------------
 * The Wi 5.4 dashboard, moved into l2admin and made human-readable:
 * bot and clan NAMES instead of ids, group references shown as
 * "Group of <leader>", event keys decoded into plain phrases.
 * Reads two things under the picked game folder, nothing else:
 *   log/BotAi-dashboard.json  — facts MySQL can see (wars, councils,
 *                               grudges, tokens), written by
 *                               scripts/gen-dashboard.py --json [--watch]
 *   log/BotAi-events.jsonl    — the live event feed (tail)
 * and borrows bot names from log/LivingPopulation.json when the
 * exporter has not run. Ids are decoded here, in one place.
 * ============================================================ */
const baiState = { timer: null, live: true, data: null, names: null, status: "", feed: null, filter: "all", q: "" };

const BAI_PAGES = { __bai_ov: "Overview", __bai_feat: "Features", __bai_race: "Status & dreams", __bai_wars: "Wars & spots", __bai_feed: "Chronicle", __bai_council: "Councils & grudges", __bai_beh: "Behavior" };
function baiIsPage(id){ return Object.prototype.hasOwnProperty.call(BAI_PAGES, id); }
function baiActivePage(){ return baiIsPage(state.activeTab) ? state.activeTab : null; }

/* Plain words for the event keys the kernel journal writes. */
const BAI_EV = {
  KILL: "killed", ATTACK: "attacked", DEATH: "died", RETREAT: "retreated",
  REGROUP: "fell back to regroup", PURSUE_START: "started a pursuit", PURSUE_BREAK: "broke off the chase",
  TARGET_SWITCH: "switched target", AMBUSH_STARTED: "set up an ambush",
  GOAL_CHANGE: "changed goal", ZONE_ENTER: "arrived at", ZONE_LEAVE: "left",
  MASS_CALL: "called a mass battle", SPOT_CONTEST: "contested a spot"
};
/* Owner feedback: potion lines carry no information — never rendered. */
const BAI_EV_DROP = { POTION: 1 };
const BAI_EV_CLASS = {
  KILL: "combat", ATTACK: "combat", AMBUSH_STARTED: "combat", RETREAT: "combat", REGROUP: "combat",
  PURSUE_START: "combat", PURSUE_BREAK: "combat", DEATH: "combat", TARGET_SWITCH: "combat",
  MASS_CALL: "rallies", GOAL_CHANGE: "rallies",
  SPOT_CONTEST: "spots", ZONE_ENTER: "spots", ZONE_LEAVE: "spots",
  POTION: "economy"
};
const BAI_WAR = { SKIRMISH: "Skirmish", MASS_BATTLE: "Mass battle", SPOT_CONTEST: "Spot contest", PK: "PK hunt", AMBUSH: "Ambush" };
const BAI_POINT = { WAR_REVIEW: "war review", FALLBACK: "fallback (no LLM)", BUDGET_ALLOC: "budget allocation" };
const BAI_VERDICT = { APPLIED: "applied", REJECTED: "rejected", FALLBACK: "fell back" };
/* What the verdict actually means, shown next to it. */
const BAI_VERDICT_HINT = {
  APPLIED: "the council's decision is being executed",
  REJECTED: "vetoed by guardrails — see the reason",
  FALLBACK: "LLM was unavailable; the deterministic backup policy decided"
};
const BAI_ACT = { revenge_focus: "revenge focus", hold_ground: "hold ground", escalate: "escalate", deescalate: "de-escalate", withdraw: "withdraw" };

function baiJ(line){ return JSON.parse(String(line).replace(/(\d),(\d)/g, "$1.$2")); } // locale-float tolerance
function baiNum(v){ return (v == null || v === "") ? "-" : (typeof v === "number" ? v.toLocaleString() : String(v)); }
function baiTime(ms){ try { return new Date(Number(ms)).toLocaleTimeString(); } catch (_){ return "?"; } }
function baiStamp(sql){ const m = /(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}:\d{2})/.exec(String(sql || "")); return m ? m[2] : String(sql || ""); }
function baiSpot(s){
  const raw = String(s || "?");
  // legacy RB/EPIC rows stored the anchor key (rb-25092) — resolve the boss
  // name from the exporter's map; new rows already carry the boss name
  const m = raw.match(/^(?:rb|epic)-(\d+)$/);
  if (m && baiState.data && baiState.data.bossNames && baiState.data.bossNames[m[1]]) return baiState.data.bossNames[m[1]];
  return raw.replace(/-/g, " ").replace(/\b\w/g, c => c.toUpperCase());
}
/* "rb-kill by Seed30_5" -> { phase: "rb-kill", leader: "Seed30_5" } */
function baiNote(note){
  const raw = String(note || "");
  const i = raw.indexOf(" by ");
  return i < 0 ? { phase: raw, leader: null } : { phase: raw.slice(0, i), leader: raw.slice(i + 4) };
}

/* Names. A party key is the leader's objectId (huge number); a solo bot's key
 * is its small living id. Show groups as "Group of <leader>". */
function baiBot(id){
  const k = String(id == null ? "" : id);
  if (!k || k === "NULL") return "?";
  // journal targets are world objectIds (huge) — try the objectId map first;
  // living ids (small) can never collide with that range
  if (baiState.data && baiState.data.objNames && baiState.data.objNames[k]) return baiState.data.objNames[k];
  if (baiState.data && baiState.data.names && baiState.data.names[k]) return baiState.data.names[k];
  if (baiState.names && baiState.names[k]) return baiState.names[k];
  return "#" + k;
}
function baiParty(key){
  const k = String(key == null ? "" : key);
  if (!k || k === "NULL") return "—";
  const obj = baiState.data && baiState.data.objNames && baiState.data.objNames[k];
  if (obj) return "Group of " + obj;
  if (Number(k) > 1e8) return "Group #" + k;
  return baiBot(k) + " (solo)";
}
/* Per-bot PvP/PK tallies for the Living Population Bots table (owner
 * request): null when the dashboard export has not run. The Bots tab does
 * not go through baiRender, so a fresh reload landing straight on it had
 * baiState.data null and every cell read "-" — load once on demand and
 * repaint the LP view when the dashboard JSON arrives. */
function baiBotStats(id){
  if (!baiState.data && !baiState._lpLoad){
    baiState._lpLoad = true;
    baiLoad().then(() => { baiState._lpLoad = false; if (typeof lpRenderView === "function") lpRenderView(); }).catch(() => { baiState._lpLoad = false; });
  }
  const s = baiState.data && baiState.data.botStats;
  return s ? s[String(id)] || null : null;
}
/* Per-bot status fields for the bot cards (owner request): the M54-M58
 * layer — rank, composite score, delta, archetype, dream, rivals and a
 * crown when the bot holds one. Loads the dashboard export on demand the
 * same way baiBotStats does (the Bots tab renders before baiLoad ran). */
function baiBotStatus(id){
  if (!baiState.data && !baiState._lpLoad){
    baiState._lpLoad = true;
    baiLoad().then(() => { baiState._lpLoad = false; if (typeof lpRenderView === "function") lpRenderView(); }).catch(() => { baiState._lpLoad = false; });
  }
  const s = baiState.data && baiState.data.botStatus;
  return s ? s[String(id)] || null : null;
}
function baiClan(id){
  const k = String(id == null ? "" : id);
  if (!k || k === "NULL") return "—";
  return (baiState.data && baiState.data.clans && baiState.data.clans[k]) || ("clan #" + k);
}

/* ---- loading ---- */
async function baiReadLog(name){
  // state.dirHandle points at the CONFIG directory (resolveConfigDir may
  // descend into game/config), where log/ is not a child — walk from the
  // actually picked root with the same candidates living-monitor uses.
  const roots = [];
  if (typeof rememberedDir !== "undefined" && rememberedDir) roots.push(rememberedDir);
  if (state.dirHandle) roots.push(state.dirHandle);
  const hops = [["log"], ["dist", "game", "log"], ["game", "log"], []];
  let lastErr = null;
  for (const root of roots){
    for (const hop of hops){
      try{
        let d = root;
        for (const h of hop) d = await d.getDirectoryHandle(h);
        const f = await d.getFileHandle(name);
        return await (await f.getFile()).text();
      } catch (e){ lastErr = e; }
    }
  }
  throw lastErr || new Error("no game folder");
}
async function baiLoad(){
  let ok = false;
  try { baiState.data = baiJ(await baiReadLog("BotAi-dashboard.json")); ok = true; baiState.status = ""; }
  catch (_){ baiState.data = null; baiState.status = "BotAi-dashboard.json not found — run scripts/gen-dashboard.py --json --watch in the repo."; }
  try { baiState.names = {}; const lp = baiJ(await baiReadLog("LivingPopulation.json")); (lp.bots || []).forEach(b => { if (b.id != null) baiState.names[String(b.id)] = b.name; }); }
  catch (_){ /* optional fallback */ }
  try {
    const lines = (await baiReadLog("BotAi-events.jsonl")).split("\n").filter(l => l.trim());
    baiState.feed = lines.slice(-400).reverse().map(l => { try { return baiJ(l); } catch (_){ return null; } }).filter(Boolean);
  } catch (_){ baiState.feed = null; }
  return ok;
}
function baiOpen(id){ switchTab(id); baiRender(); }
function baiRender(){
  const id = baiActivePage();
  if (!id) return;
  baiLoad().then(() => baiPaint(id)).catch(e => { baiState.status = String(e); baiPaint(id); });
  clearInterval(baiState.timer);
  if (baiState.live) baiState.timer = setInterval(() => { baiLoad().then(() => baiPaint(baiActivePage())).catch(() => {}); }, 5000);
}
function baiHead(title){
  const rend = new Date();
  const hh = String(rend.getHours()).padStart(2, "0") + ":" + String(rend.getMinutes()).padStart(2, "0") + ":" + String(rend.getSeconds()).padStart(2, "0");
  return '<div class="lp-bar">' +
    '<div class="lp-title"><span class="lp-eyebrow">BotAi World</span><strong>' + title + '</strong>' +
    (baiState.data ? '<span class="lp-status">export ' + escapeHtml(baiState.data.stamp || "") + ' · rendered ' + hh + '</span>' : "") + '</div>' +
    '<div class="lp-actions">' +
      '<label class="lp-live" title="Reload every 5 seconds"><input type="checkbox" class="bai-auto"' + (baiState.live ? " checked" : "") + '><span>Live</span></label>' +
      '<button type="button" data-bai-act="reload" class="btn btn-ghost lp-btn">Reload</button>' +
    '</div></div>' +
    (baiState.status ? '<p class="bai-note">' + escapeHtml(baiState.status) + "</p>" : "");
}

/* ---- pages ---- */
function baiKpiCard(label, value, warn){
  return '<div class="bai-card' + (warn ? " warn" : "") + '"><span>' + label + "</span><strong>" + baiNum(value) + "</strong></div>";
}
function baiPaint(id){
  const host = document.querySelector('.panel[data-panel="' + id + '"] .bai-body');
  if (!host) return;
  const d = baiState.data;
  let html = "";
  if (id === "__bai_ov"){
    const dir = (d && d.director) || {};
    const sr = (d && d.statusRace) || null;
    const gini = dir.gini != null ? dir.gini : "?";
    html = baiKpiCard("PvP incidents / 24h", d && d.kpi.incidents24) +
      baiKpiCard("PvP kills / 24h", d && d.pvpKills24) +
      baiKpiCard("PK kills / 24h (innocent victims)", d && d.pkKills24) +
      baiKpiCard("PK hunts / 24h", d && d.kpi.pk24) +
      baiKpiCard("Mass battles / 24h", d && d.kpi.mass24) +
      baiKpiCard("Active wars", d && d.kpi.wars) +
      baiKpiCard("Open grudges", d && d.kpi.grudges) +
      baiKpiCard("Clan chests, adena", d && d.kpi.chests) +
      baiKpiCard("Adena in circulation (m0)", dir.m0) +
      baiKpiCard("Clan-power gini (alert > 0.45)", gini, Number(gini) > 0.45) +
      baiKpiCard("L0 p95, ms (budget 8)", d && d.p95, Number(d && d.p95) > 8) +
      baiKpiCard("Encounter rate", dir.encounter) +
      baiKpiCard("Incidents / hour", dir.incPh) +
      /* BOT-2026-069: the north star verdict — status spread + movement */
      baiKpiCard("Status gini (healthy 0.3–0.6)", sr && sr.gini,
        sr && (Number(sr.gini) < 0.2 || Number(sr.gini) > 0.75)) +
      baiKpiCard("Top-10 turnover / hour", sr && sr.mobility);
    if (d && d.statusRace && d.statusRace.top && d.statusRace.top.length){
      const srq = d.statusRace;
      html += '<div class="bai-card bai-wide"><span>Status ladder — top ' + srq.top.length + ' of ' + baiNum(srq.n) + ' bots</span><ol class="bai-list">' +
        srq.top.map(e => '<li><strong>' + escapeHtml(e.name) + '</strong> <em>' + Number(e.score).toFixed(3) + '</em></li>').join("") +
        '</ol><small>equal-weight v1: gear · clan · pvp · group · level · wealth (percentile ranks)</small></div>';
    }
    if (d && d.tokens) html += '<p class="bai-note">Council LLM: ' + baiNum(d.tokens.calls) + " calls/24h · " + baiNum(d.tokens.tokens) + " tokens · " + baiNum(d.tokens.degraded) + " failed</p>";
  }
  else if (id === "__bai_feat"){
    const f = (d && d.features) || null;
    if (!f || f.error){
      html = "<p>No feature gauges in the export — update gen-dashboard.py and restart the watcher.</p>" + (f && f.error ? '<p class="bai-note">' + escapeHtml(String(f.error)) + "</p>" : "");
    }
    else {
      // header: the pipeline health at one glance
      const w = f.window || {};
      html = baiKpiCard("Hunt slots used", (f.hunts && f.hunts.active) || "-") +
        baiKpiCard("Hunts engaged/assigned", (f.hunts ? baiNum(f.hunts.engaged) + "/" + baiNum(f.hunts.assigned) : "-")) +
        baiKpiCard("Avg march, min", f.hunts && f.hunts.marchAvgMin) +
        baiKpiCard("Roster (keep-warm)", w.keepwarm && w.keepwarm.roster) +
        baiKpiCard("PvP incidents/h (director)", d && d.director && d.director.incPh) +
        baiKpiCard("Active murderers", w.murderers && w.murderers.active);
      const bar = (label, n, max) => {
        const pct = Math.min(100, Math.round(n / Math.max(1, max) * 100));
        return '<div class="bai-bar-row"><span class="bai-bar-label">' + label + '</span><span class="bai-bar"><span style="width:' + pct + '%"></span></span><b>' + baiNum(n) + "</b></div>";
      };
      const hist = (obj, skip) => {
        const sk = typeof skip === "string" ? { [skip]: 1 } : (skip || {});
        const rows = Object.keys(obj || {}).filter(k => !sk[k]).sort((a, b) => (obj[b] || 0) - (obj[a] || 0));
        if (!rows.length) return "<p class='bai-note'>No data yet this boot.</p>";
        const max = obj[rows[0]] || 1;
        return rows.map(k => bar(k, obj[k], max)).join("");
      };
      html += "<h3>L0 — combat FSM</h3>" + hist(f.states, "osc") +
        '<p class="bai-note">oscillations (A→B→A in two ticks): <b>' + baiNum(f.states && f.states.osc) + "</b> · retreat triggers: low party HP <b>" + baiNum(f.retreat && f.retreat.hp) + "</b>, leader dead <b>" + baiNum(f.retreat && f.retreat.leader) + "</b>, outnumbered <b>" + baiNum(f.retreat && f.retreat.outnumbered) + "</b></p>";
      html += "<h3>L1 — target picking</h3>" + hist(f.hostility) +
        '<p class="bai-note">focus-claim denials (§12.4 overkill guard): <b>' + baiNum(f.goals && f.goals.focusDenied) + "</b> · pursuit chain caps (45s): <b>" + baiNum(f.goals && f.goals.chainCaps) + "</b></p>";
      const ct = (w.chainTop || []);
      if (ct.length){
        html += "<table><tr><th>Chain-cap offenders</th><th>Break-offs</th></tr>" + ct.map(c => "<tr><td>" + escapeHtml(c[0]) + "</td><td>" + baiNum(c[1]) + "</td></tr>").join("") + "</table>";
      }
      html += "<h3>L2 — goals &amp; ambush funnel</h3>" + hist(f.goals, { focusDenied: 1, chainCaps: 1, ambushRolls: 1, ambushFired: 1 }) +
        '<p class="bai-note">funnel 24h-ish: rolls <b>' + baiNum(f.goals && f.goals.ambushRolls) + "</b> → classified <b>" + baiNum(f.goals && f.goals.ambushFired) + "</b> → converted to ambush events (2h) <b>" + baiNum(f.ambushStarted2h) + "</b></p>";
      const an = (f.anchors || []);
      if (an.length){
        html += "<h3>Anchor occupancy (arrivals, 2h)</h3><table><tr><th>Anchor</th><th>Arrivals</th></tr>" + an.map(a => "<tr><td>" + escapeHtml(baiSpot(a[0])) + "</td><td>" + baiNum(a[1]) + "</td></tr>").join("") + "</table>";
      }
      const cf = f.council || {};
      const cfTotal = Object.keys(cf).reduce((s, k) => s + (cf[k] || 0), 0);
      html += "<h3>L3 — council &amp; LLM</h3>" +
        baiKpiCard("Council verdicts 24h", cfTotal) +
        baiKpiCard("applied", cf.APPLIED) +
        baiKpiCard("fallback", cf.FALLBACK) +
        baiKpiCard("rejected (veto)", cf.REJECTED) +
        '<p class="bai-note">LLM 24h: answers <b style="color:var(--success)">' + baiNum(f.llm && f.llm.ok24h) + " ok</b> · <b style=\"color:var(--error)\">" + baiNum(f.llm && f.llm.fail24h) + " failed</b> · p50 <b>" + baiNum(f.llm && f.llm.lat50) + " ms</b> · p95 <b>" + baiNum(f.llm && f.llm.lat95) + " ms</b> · calls <b>" + baiNum(f.llm && f.llm.calls) + "</b> · merc contracts <b>" + baiNum(w.mercs) + "</b></p>";
      const h = f.hunts || {};
      html += "<h3>L4 — hunts funnel (since boot)</h3>" +
        baiKpiCard("assigned", h.assigned) + baiKpiCard("engaged", h.engaged) + baiKpiCard("killed", h.killed) +
        baiKpiCard("expired idle (30m)", h.expiredIdle) + baiKpiCard("expired stale (60m)", h.expiredStale) +
        baiKpiCard("wiped", h.wiped) + baiKpiCard("closed (slain elsewhere)", h.closed) +
        baiKpiCard("dropped", h.dropped) + baiKpiCard("migrated", h.migrated);
      const hb = (w.hotByReason || {});
      html += '<p class="bai-note">hot wakes 24h by trigger: ' + (Object.keys(hb).length ? Object.keys(hb).map(k => "<b>" + escapeHtml(k) + "</b> " + baiNum(hb[k])).join(" · ") : "none") +
        " · mass battles: starts <b>" + baiNum(w.mass && w.mass.starts) + "</b>, median assembly <b>" + baiNum(w.mass && w.mass.assemblyP50) + "s</b></p>";
      const g = (w.geo || {});
      html += "<h3>Geo &amp; mobility</h3>" + baiKpiCard("GK jumps", g.gk) + baiKpiCard("nudges", g.nudge) + baiKpiCard("teleports", g.teleport) + baiKpiCard("demotes", g.demote) + baiKpiCard("escapes learned", g.escape) +
        '<p class="bai-note">zerg-evasion holds (24h): <b>' + baiNum(w.zergHolds) + "</b> · keep-warm re-hots: <b>" + baiNum(w.keepwarm && w.keepwarm.rehot) + "</b></p>";
      const mu = (w.murderers || {});
      html += "<h3>Murderer rampages</h3>" + baiKpiCard("ascends 24h", mu.ascends) + baiKpiCard("fell 24h", mu.fell) +
        baiKpiCard("life p50", mu.lifeP50 == null ? "-" : mu.lifeP50 + "s") + baiKpiCard("life p90", mu.lifeP90 == null ? "-" : mu.lifeP90 + "s") + baiKpiCard("victims p50", mu.victimsP50);
    }
  }
  else if (id === "__bai_race"){
    // BOT-2026-077: the M54-M58 status layer — crowns (M55), archetypes and
    // dreams (M56/M58), rival pressure (M57), the enchant race (M52), clan
    // treasuries (M50) and the world's health since boot
    const crowns = (d && d.crowns) || [];
    const arch = (d && d.archetypes) || {};
    const dreams = (d && d.dreams) || [];
    const be = (d && d.bootEvents) || {};
    const wh = (d && d.worldHealth) || {};
    const ch = (d && d.clansHealth) || {};
    const hist = (d && d.enchantHist) || [];
    if (!d || (!crowns.length && !Object.keys(arch).length)){
      html = "<p>No status layer in the export — run a fresh gen-dashboard.py (BOT-2026-077).</p>";
    }
    else {
      const bar = (label, n, max) => {
        const pct = Math.min(100, Math.round(n / Math.max(1, max) * 100));
        return '<div class="bai-bar-row"><span class="bai-bar-label">' + label + '</span><span class="bai-bar"><span style="width:' + pct + '%"></span></span><b>' + baiNum(n) + "</b></div>";
      };
      const histBars = (pairs, fmt) => {
        if (!pairs.length) return "<p class='bai-note'>No data yet.</p>";
        const max = pairs.reduce((m, p) => Math.max(m, p[1]), 1);
        return pairs.map(p => bar(fmt(p[0]), p[1], max)).join("");
      };
      html = "<h3>Crowns <span class='bai-dim'>(one per bot)</span></h3><div class='bai-kpi'>";
      crowns.forEach(c => { html += baiKpiCard(c.title, c.name); });
      html += "</div>";
      if (crowns.length) html += '<p class="bai-note">' + crowns.map(c => "<b>" + c.title + "</b> " + escapeHtml(c.name) + " — " + escapeHtml(c.note)).join(" · ") + "</p>";
      html += "<h3>Dreams <span class='bai-dim'>(M58: the nearest reachable milestone)</span></h3><div class='bai-kpi'>" +
        baiKpiCard("Dreams fulfilled / 24h", be.dreams24) +
        baiKpiCard("Dreaming now", d && d.dreamers) +
        baiKpiCard("Rival pressure / 24h", be.pressure24) +
        "</div><div class='bai-wide bai-card'><span>What they dream of</span>" + histBars(dreams, t => escapeHtml(String(t))) + "</div>";
      html += "<h3>Archetypes <span class='bai-dim'>(M56: traits pick the path)</span></h3><div class='bai-wide bai-card'><span>Ways to status</span>" +
        histBars(Object.keys(arch).map(k => [k, arch[k]]), t => escapeHtml(String(t))) + "</div>";
      const organics = hist.reduce((s, p) => s + p[1], 0);
      html += "<h3>Enchant race <span class='bai-dim'>(M52: scrolls bought with the surplus)</span></h3><div class='bai-kpi'>" +
        baiKpiCard("Scroll buys / 24h", be.scrolls24) +
        baiKpiCard("Enchants read / 24h", be.enchanted24) +
        baiKpiCard("Organic enchanted pieces", organics) +
        "</div><div class='bai-wide bai-card'><span>Enchant levels on bots' gear</span>" +
        histBars(hist, t => "+" + t) + "</div>";
      const lvlNote = (ch.levels || []).map(l => "lv " + l[0] + ": " + l[1]).join(" · ");
      html += "<h3>Clans <span class='bai-dim'>(M50: tithes feed the treasury)</span></h3><div class='bai-kpi'>" +
        baiKpiCard("Living clans", ch.count) +
        baiKpiCard("Treasuries, total", baiNum(ch.treasury)) +
        "</div>";
      if (lvlNote) html += '<p class="bai-note">levels: ' + escapeHtml(lvlNote) + "</p>";
      if (ch.top && ch.top.length){
        html += "<table><tr><th>Clan</th><th>Treasury</th><th>Level</th></tr>" +
          ch.top.map(c => "<tr><td>" + escapeHtml(String(c[0])) + "</td><td>" + baiNum(c[1]) + "</td><td>" + baiNum(c[2]) + "</td></tr>").join("") + "</table>";
      }
      html += "<h3>World health <span class='bai-dim'>(since boot)</span></h3><div class='bai-kpi'>" +
        baiKpiCard("Deadlock reports", wh.deadlocks, Number(wh.deadlocks) > 0) +
        baiKpiCard("Skipped periodic cycles", wh.cycleSkipped, Number(wh.cycleSkipped) > 0) +
        baiKpiCard("SEVERE", wh.severe, Number(wh.severe) > 0) +
        baiKpiCard("Status passes", wh.statusPasses) +
        baiKpiCard("Cold decisions age, min", wh.decisionsAgeMin, Number(wh.decisionsAgeMin) > 10) +
        "</div>";
    }
  }
  else if (id === "__bai_wars"){
    let t = "<h3>Declared wars</h3><table><tr><th>Clan A</th><th>Clan B</th><th>Peace</th></tr>";
    (d && d.wars || []).forEach(w => {
      const peace = w[2] === "1" ? "wants " + escapeHtml(baiClan(w[0])) : w[3] === "1" ? "wants " + escapeHtml(baiClan(w[1])) : "neither";
      t += "<tr><td>" + escapeHtml(baiClan(w[0])) + "</td><td>" + escapeHtml(baiClan(w[1])) + "</td><td>" + peace + "</td></tr>";
    });
    html = t + "</table>";
    if (!d || !d.wars || !d.wars.length) html += "<p>No wars declared.</p>";
    html += "<h3>Hot spots, 24h</h3><table><tr><th>Anchor</th><th>Events</th></tr>";
    (d && d.zones || []).forEach(z => { html += "<tr><td>" + escapeHtml(baiSpot(z[0])) + "</td><td>" + baiNum(z[1]) + "</td></tr>"; });
    html += "</table>";
    html += "<h3>Recent war events</h3><table><tr><th>Time</th><th>Event</th><th>Attacker</th><th>Victim</th><th>Won by</th><th>Party size</th><th>Place</th></tr>";
    (d && d.events || []).forEach(e => {
      // clan-vs-clan fields are NULL for party-level events (spot contests,
      // PK) — show the group leader the note carries instead of a bare dash
      const dec = baiNote(e[6] && e[6] !== "NULL" ? e[6] : "");
      const note = dec.phase ? escapeHtml(dec.phase) : "—";
      const who = (v, withGroup) => (v && v !== "NULL") ? escapeHtml(baiClan(v)) : (withGroup && dec.leader ? "Group of <b>" + escapeHtml(dec.leader) + "</b>" : (withGroup ? "<span class='bai-dim'>(" + note + ")</span>" : "—"));
      html += "<tr><td>" + baiStamp(e[7]) + "</td><td>" + (BAI_WAR[e[0]] || escapeHtml(e[0])) + "</td><td>" + who(e[1], true) + "</td><td>" +
        who(e[2], false) + "</td><td>" + ((e[3] && e[3] !== "NULL") ? escapeHtml(baiClan(e[3])) : "—") + "</td><td>" + baiNum(e[4]) + "</td><td>" + escapeHtml(baiSpot(e[5])) + "</td></tr>";
    });
    html += "</table><p class='bai-note'>Attacker/victim are clans for clan wars; party-level events (spot contests, PK incidents) show their note instead.</p>";
    // Live boss-fight pulse (owner request): who is casting on a raid boss
    // right now — from the exporter's 3-minute window over the combat journal.
    const lb = (d && d.liveBoss) || [];
    html += "<h3>Live boss fights</h3>";
    if (lb.length) {
      html += "<table><tr><th></th><th>Boss</th><th>Attackers (casts in 3 min)</th></tr>";
      lb.forEach(f => {
        const hot = f.lastAgeS < 60;
        html += "<tr><td><span class='bai-dot" + (hot ? " bai-dot-hot" : "") + "'></span></td><td><b>" + escapeHtml(f.boss) + "</b></td><td>" +
          f.attackers.map(a => escapeHtml(a.bot) + " <span class='bai-dim'>&times;" + a.casts + (a.ageS < 60 ? ", " + a.ageS + "s" : "") + "</span>").join(", ") + "</td></tr>";
      });
      html += "</table><p class='bai-note'>Red pulse = a cast within the last minute. Updates every 5s with Live.</p>";
    } else {
      html += "<p class='bai-note'>No boss under attack in the last 3 minutes.</p>";
    }
    const PHASE = { "rb-assign": "gathering", "rb-engage": "fight started", "rb-kill": "slew the boss", "rb-wipe": "wiped (party dead)", "epic-assign": "gathering (epic)", "epic-engage": "fight started (epic)", "epic-kill": "slew the epic boss", "epic-wipe": "wiped (epic)" };
    html += "<h3>Boss hunts</h3><table><tr><th>Time</th><th>Tier</th><th>Phase</th><th>Group</th><th>Party size</th><th>Boss</th></tr>";
    const hunts = (d && d.bossHunts) || [];
    hunts.forEach(b => {
      const dec = baiNote(b[1]);
      html += "<tr><td>" + baiStamp(b[4]) + "</td><td>" + (b[0] === "EPIC" ? "Epic" : "Raid boss") + "</td><td>" + (PHASE[dec.phase] || escapeHtml(dec.phase)) + "</td><td>" + (dec.leader ? "Group of <b>" + escapeHtml(dec.leader) + "</b>" : "—") + "</td><td>" + baiNum(b[3]) + "</td><td>" + escapeHtml(baiSpot(b[2])) + "</td></tr>";
    });
    html += "</table>";
    if (!hunts.length) html += "<p>No boss hunts recorded yet.</p>";
  }
  else if (id === "__bai_feed"){
    const cls = ["all", "combat", "rallies", "spots", "economy"];
    html = '<p>' + cls.map(c => '<button type="button" class="btn btn-ghost lp-btn bai-f' + (c === baiState.filter ? " on" : "") + '" data-bai-f="' + c + '">' + c + "</button>").join("") + "</p>";
    html += '<p><input class="bai-q" type="search" placeholder="Filter by bot name (e.g. Seed30_5)" data-bai-q value="' + escapeHtml(baiState.q) + '"></p>';
    html += '<div class="bai-feed">';
    const feed = baiState.feed || [];
    if (!feed.length) html += "<p>No events in the journal yet.</p>";
    let shownN = 0;
    feed.forEach(e => {
      if (BAI_EV_DROP[e.type]) return;
      const c = BAI_EV_CLASS[e.type] || "other";
      if (baiState.filter !== "all" && c !== baiState.filter) return;
      const who = "<b>" + escapeHtml(e.bot || baiBot(e.botId)) + "</b>";
      let what = BAI_EV[e.type] || escapeHtml(String(e.type)).toLowerCase();
      if (e.note) what += " " + escapeHtml(String(e.note).replace(/-/g, " ").replace(/\b\w/g, ch => ch.toUpperCase()));
      const tgt = e.targetId != null && Number(e.targetId) > 1e8 ? " \u2192 " + escapeHtml(baiBot(e.targetId)) : "";
      if (baiState.q){
        const hay = ((e.bot || baiBot(e.botId) || "") + " " + (Number(e.targetId) > 1e8 ? baiBot(e.targetId) : "")).toLowerCase();
        if (hay.indexOf(baiState.q.toLowerCase()) < 0) return;
      }
      shownN++;
      html += '<div class="bai-line" data-c="' + c + '"><span class="meta">' + baiTime(e.ts) + "</span> " + who + " " + what + tgt + "</div>";
    });
    html += "</div>";
    if (baiState.feed) html += '<p class="bai-note">' + shownN + " of " + baiState.feed.length + " journal lines, newest first. Unnamed targets are monsters.</p>";
  }
  else if (id === "__bai_beh"){
    const b = (d && d.behavior) || null;
    if (!b){
      html = "<p>No behavior analytics in the export — run a fresh gen-dashboard.py.</p>";
    }
    else {
      const seen = b.seenBots || 1;
      const actShare = Math.round((b.activeMedian || 0) / seen * 1000) / 10;
      const lamp = (ok, warn) => ok ? "ok" : (warn ? "warn" : "bad");
      const chip = (name, state, val) => '<div class="bai-card ' + (state === "ok" ? "" : state === "warn" ? "warn" : "warn bad") + '"><span>' + name + "</span><strong>" + val + "</strong></div>";
      const stRhythm = lamp(actShare >= 10, actShare >= 4);
      const stResp = b.lat95 == null ? "warn" : lamp(b.lat95 <= 10, b.lat95 <= 30);
      const stGroup = b.disp50 == null ? "warn" : lamp(b.disp50 <= 2500 && (b.cohShare == null || b.cohShare >= 80), b.disp50 <= 4000);
      const stSpread = lamp((b.top1Share || 0) <= 35 && (b.zergShare || 0) <= 25, (b.top1Share || 100) <= 50);
      const stLearn = lamp((b.geoProven || 0) > 0, (b.geoEdges || 0) > 0);
      const stEcon = lamp((b.adenaGini || 1) <= 0.6, (b.adenaGini || 1) <= 0.75);
      const stLlm = lamp((b.llm.degradedPct || 100) <= 10, (b.llm.degradedPct || 100) <= 30);
      html = "<h3>Traffic lights <span class='bai-dim'>(window " + baiNum(b.windowMin) + " min)</span></h3><div class='bai-kpi'>";
      html += chip("Population rhythm", stRhythm, actShare + "% fighting") +
        chip("Responsiveness", stResp, b.lat95 == null ? "no data" : baiNum(b.lat95) + "s p95") +
        chip("Group coherence", stGroup, b.cohShare == null ? "?" : b.cohShare + "% tight") +
        chip("Spread (no zerg)", stSpread, "top " + (b.top1Share == null ? "?" : b.top1Share) + "%") +
        chip("Geo learning", stLearn, baiNum(b.geoProven) + "/" + baiNum(b.geoEdges) + " proven") +
        chip("Bot economy", stEcon, "gini " + (b.adenaGini == null ? "?" : b.adenaGini)) +
        chip("LLM health", stLlm, (b.llm.degradedPct == null ? "?" : b.llm.degradedPct) + "% degraded") +
        chip("World inflation", "warn", (b.m0InflPct == null ? "?" : b.m0InflPct) + "%");
      html += "</div>";
      // rhythm bars
      const mx = Math.max(1, ...(b.rhythm || []).map(r => r.n));
      html += "<h3>PvP rhythm — bots in combat per 5 min</h3><div class='bai-bars'>";
      (b.rhythm || []).forEach(r => {
        html += '<div class="bai-bar" title="' + new Date(r.t).toLocaleTimeString() + ": " + r.n + ' bots"><i style="height:' + Math.max(4, Math.round(r.n / mx * 56)) + 'px"></i></div>';
      });
      html += "</div>";
      html += "<h3>Distributions</h3><table><tr><th>Metric</th><th>Value</th><th>Reading</th></tr>";
      const row = (k, v, note) => "<tr><td>" + k + "</td><td><b>" + v + "</b></td><td class='bai-dim'>" + note + "</td></tr>";
      html += row("Counter-attack latency p50 / p95", (b.lat50 == null ? "—" : baiNum(b.lat50) + "s") + " / " + (b.lat95 == null ? "—" : baiNum(b.lat95) + "s") + " (n=" + baiNum(b.latN) + ")", "0s = robotic, minutes = dead brain; healthy seconds");
      html += row("Party dispersion median", b.disp50 == null ? "—" : baiNum(Math.round(b.disp50)) + " units", "how tightly groups move together");
      html += row("Goal changes / bot (median)", baiNum(b.goalMedian) + " / 2h", "0 = stagnant, very high = thrashing");
      html += row("Kills concentrated on top victim", (b.zergShare == null ? "—" : b.zergShare + "%"), "zerg detector");
      html += row("LLM cache hit", (b.llm.cachePct == null ? "—" : b.llm.cachePct + "%"), "token economy");
      html += row("Adena gini over bots", b.adenaGini == null ? "—" : b.adenaGini, "includes broke newborns; alerts > 0.75");
      html += row("m0 drift", (b.m0InflPct == null ? "—" : b.m0InflPct + "%"), "director history may span restarts");
      html += "</table>";
      html += "<h3>Zone occupancy, 2h</h3><table><tr><th>Anchor</th><th>Arrivals</th></tr>";
      (b.zones || []).forEach(z => { html += "<tr><td>" + escapeHtml(baiSpot(z[0])) + "</td><td>" + baiNum(z[1]) + "</td></tr>"; });
      html += "</table>";
      html += "<h3>Proven geo routes</h3><table><tr><th>Edge</th><th>Passes</th><th>Fails</th></tr>";
      (b.topEdges || []).forEach(e => { html += "<tr><td>" + escapeHtml(String(e[0]).replace("|", " \u2192 ")) + "</td><td>" + baiNum(e[1]) + "</td><td>" + baiNum(e[2]) + "</td></tr>"; });
      html += "</table>";
      if (!(b.topEdges || []).length) html += "<p class='bai-note'>No proven routes yet — the learner is young this run.</p>";
      html += "<p class='bai-note'>Circadian activity waves are off by owner decision; the metric returns with activity windows.</p>";
    }
  }
  else if (id === "__bai_council"){
    html = "<h3>Council decisions</h3><table><tr><th>Time</th><th>Clan</th><th>Point</th><th>Action</th><th>Verdict</th><th>Reason</th><th>Rationale</th></tr>";
    (d && d.council || []).forEach(r => {
      const verdict = BAI_VERDICT[r[3]] || escapeHtml(r[3]);
      const hint = BAI_VERDICT_HINT[r[3]];
      const reason = (r[6] && r[6] !== "NULL") ? escapeHtml(r[6]) : "";
      html += "<tr><td>" + baiStamp(r[7]) + "</td><td>" + escapeHtml(baiClan(r[0])) + "</td><td>" + (BAI_POINT[r[1]] || escapeHtml(r[1])) + "</td><td>" +
        (BAI_ACT[r[2]] || escapeHtml(r[2])) + "</td><td>" + verdict + (hint ? ' <span class="bai-dim" title="' + hint + '">(?)</span>' : "") + "</td><td>" + reason + "</td><td>" + escapeHtml(r[5] || "") + "</td></tr>";
    });
    html += "</table>";
    if (!d || !d.council || !d.council.length) html += "<p>No council decisions recorded yet.</p>";
    html += "<h3>Deepest open grudges</h3><table><tr><th>Victim</th><th>Killer</th><th>Where</th><th>Severity</th></tr>";
    (d && d.grudgeTop || []).forEach(g => {
      html += "<tr><td>" + escapeHtml(baiBot(g[0])) + "</td><td>" + escapeHtml(baiBot(g[1])) + "</td><td>" + escapeHtml(baiSpot(g[2])) + "</td><td>" + baiNum(g[3]) + "</td></tr>";
    });
    html += "</table>";
    if (!d || !d.grudgeTop || !d.grudgeTop.length) html += "<p>No open grudges.</p>";
  }
  host.innerHTML = baiHead(BAI_PAGES[id]) + html;
}
function baiPanel(id){
  const sec = document.createElement("section");
  sec.className = "panel lp-panel"; sec.dataset.panel = id;
  sec.innerHTML = '<div class="lp-page"><div class="bai-body"></div></div>';
  sec.firstChild.addEventListener("click", e => {
    const act = e.target.closest("[data-bai-act]");
    if (act && act.dataset.baiAct === "reload"){ baiRender(); return; }
    const f = e.target.closest("[data-bai-f]");
    if (f){ baiState.filter = f.dataset.baiF; baiPaint(baiActivePage()); }
  });
  sec.firstChild.addEventListener("input", e => {
    const q = e.target.closest("[data-bai-q]");
    if (!q) return;
    baiState.q = q.value;
    const pos = q.selectionStart;
    baiPaint(baiActivePage());
    const again = sec.querySelector("[data-bai-q]");
    if (again){ again.focus(); try { again.setSelectionRange(pos, pos); } catch (_){} }
  });
  sec.firstChild.addEventListener("change", e => {
    if (e.target.classList.contains("bai-auto")){
      baiState.live = e.target.checked;
      baiRender();
    }
  });
  return sec;
}
function baiBuildPanels(){ return Object.keys(BAI_PAGES).map(baiPanel); }
