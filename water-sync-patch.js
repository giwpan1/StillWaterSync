#!/usr/bin/env node
// Adds phone-to-wallpaper water sync (Samsung Health) to your own copy of Still's pills.js.
// Holds only the changed lines and their positions.
// Usage: node apply-water-sync.js path/to/pills.js
// Then fill in PHONE and CODE in that file.
'use strict';
const fs = require('fs');
const crypto = require('crypto');

const ORIGINAL = '3806f6c5c6abb080f714661130ae49b61bba06080e7c46bb580a9dc29d6d268d';
const RESULT = '1a40293a5ee3a03cdb570b5f4709226aa16f8221a14747e7853d89a6af8203ec';

// [first line (0-based), lines to replace, new lines]
const HUNKS = [
  [292, 1, ["    return live() && set.hydrate && set.waterRemind && ws.ml < set.waterGoal && inActiveHours(now) && now >= waterDueAt();"]],
  [304, 1, ["    const value = live() ? fmtVol(ws.ml) : '—';"]],
  [313, 1, []],
  [315, 1, ["    wEl.later.style.display = alerting ? '' : 'none';"]],
  [323, 0, ["    if (!live()) { sub = 'Phone not connected.'; wEl.meta.textContent = '—'; }"]],
  [325, 26, []],
  [360, 2, ["  // Samsung Health is the only place water is logged.", "  wEl.undo.remove();", "  // The main button (where \"Add water\" was) asks the phone for the latest total.", "  const drinkText = h('span', null, null, _t('Update'));", "  drinkText.style.display = 'inline-block';", "  wEl.drink.replaceChildren(drinkText);", "  wEl.drink.style.minWidth = '9em'; // so the button doesn't resize between labels", "  // The old label fades up and out, then the new one springs in from below.", "  async function setLabel(text) {", "    const out = drinkText.animate(", "      [{ opacity: 1, transform: 'translateY(0)' }, { opacity: 0, transform: 'translateY(-6px)' }],", "      { duration: 130, easing: 'ease-in', fill: 'forwards' },", "    );", "    await out.finished;", "    drinkText.textContent = text;", "    out.cancel();", "    drinkText.animate(", "      [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'translateY(0)' }],", "      { duration: 320, easing: 'cubic-bezier(.3, 1.4, .5, 1)' },", "    );", "  }", "  wEl.drink.parentNode.style.justifyContent = 'center';", "  wEl.drink.addEventListener('click', async () => {", "    wEl.drink.disabled = true;", "    // \"Updating…\" only shows if the sync takes over 3s, then stays long enough to read.", "    let shown = null;", "    const slow = setTimeout(() => {", "      shown = setLabel(_t('Updating…')).then(() => new Promise((done) => setTimeout(done, 800)));", "    }, 3000);", "    const ok = await syncNow();", "    clearTimeout(slow);", "    await shown;", "    await setLabel(ok ? _t('Updated') : _t('No connection'));", "    setTimeout(async () => { await setLabel(_t('Update')); wEl.drink.disabled = false; }, 1500);", "  });"]],
  [363, 0, ["", "  /* ---------- Samsung Health sync: one way, phone to wallpaper ---------- */", "  const PHONE = ''; // your phone's local IP", "  const CODE = ''; // your sync code", "  let pending = null, seen = 0;", "  const live = () => Date.now() - seen < 75000;", "  // Resolves to true if the phone answered. A click during a running sync waits for that one.", "  function syncNow() {", "    pending = pending || fetchWater().finally(() => { pending = null; });", "    return pending;", "  }", "  async function fetchWater() {", "    let ok = false;", "    try {", "      const res = await fetch(`http://${PHONE}:8787/sync?token=${CODE}`, { cache: 'no-store', signal: AbortSignal.timeout(8000) });", "      const r = await res.json();", "      if (r.ok) {", "        waterRollover();", "        if (r.ml > ws.ml) { ws.lastAt = Date.now(); ws.snoozeUntil = 0; water.alert(false); }", "        ws.ml = r.ml;", "        seen = Date.now();", "        saveWater();", "        ok = true;", "      }", "    } catch (err) { /* phone not reachable */ }", "    renderWater();", "    return ok;", "  }", "  setInterval(syncNow, 30000);", "  syncNow();"]],
  [524, 0, ["  /* ---------- Sit closer to the taskbar ---------- */", "  // Both are in pixels of a 1080p screen; the wallpaper's own pixels can be a different size.", "  const TASKBAR = 48; // your Windows taskbar's height", "  const GAP = 6;      // space to leave above it", "  // Rests every bottom glass pill, the music one included, on the same line. It measures", "  // where each one really is, so a move made by the layout is never added twice.", "  function lowerBottomPills() {", "    const floor = window.innerHeight * (1 - (TASKBAR + GAP) / 1080);", "    document.querySelectorAll('.glass').forEach((el) => {", "      // Outermost pills only, and never the settings panel.", "      if (el.closest('#settingsWrap') || el.parentElement.closest('.glass')) return;", "      const applied = Number(el.dataset.lowered) || 0;", "      const rect = el.getBoundingClientRect();", "      // Pills higher up, and everything in edit mode, stay where the layout puts them.", "      const bottomPill = !S.runtime.editing && rect.height > 0 && rect.bottom - applied > window.innerHeight * 0.75;", "      const offset = bottomPill ? Math.round(applied + floor - rect.bottom) : 0;", "      if (offset === applied) return;", "      el.style.translate = offset ? `0 ${offset}px` : '';", "      el.dataset.lowered = offset;", "    });", "  }", ""]],
  [536, 0, ["      lowerBottomPills();"]],
];

const sha = (s) => crypto.createHash('sha256').update(s).digest('hex');
const file = process.argv[2] || 'pills.js';
const raw = fs.readFileSync(file, 'utf8');
const eol = raw.includes('\r\n') ? '\r\n' : '\n';
const text = raw.replace(/\r\n/g, '\n');

if (sha(text) !== ORIGINAL) {
  console.error('Not patched: this is not the pills.js version the patch was made for (or it is already patched).');
  process.exit(1);
}
const lines = text.split('\n');
for (const [at, count, add] of HUNKS.slice().reverse()) lines.splice(at, count, ...add);
const out = lines.join('\n');
if (sha(out) !== RESULT) {
  console.error('Not patched: result check failed.');
  process.exit(1);
}
fs.writeFileSync(file, out.replace(/\n/g, eol));
console.log('Patched ' + file + '. Now set PHONE and CODE.');
