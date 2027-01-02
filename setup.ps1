# Sets up StillWaterSync: copies Still to Wallpaper Engine's myprojects, patches pills.js and fills in your phone.
# Run:  powershell -ExecutionPolicy Bypass -File setup.ps1
# Holds only the changed lines of pills.js and their positions.
$ErrorActionPreference = 'Stop'
$ID = '3829782620'
$ORIGINAL = '3806f6c5c6abb080f714661130ae49b61bba06080e7c46bb580a9dc29d6d268d'
$RESULT = 'bc72d59decd0ed250ba2ea2d494607907dc070a421c7fc655cc6b98050b48dde'

$HUNKS = @'
[
{"at": 254, "count": 0, "add": ["  // When the phone last answered, and why the latest try failed.", "  const hhmm = (t) => window.StillI18n.time(new Date(t), set.clock24); // follows the 12h / 24h switch", "  let problem = '';"]},
{"at": 291, "count": 0, "add": ["  // Samsung Health's goal wins; the wallpaper's is the fallback.", "  const goalNow = () => ws.goal || set.waterGoal;"]},
{"at": 292, "count": 1, "add": ["    return live() && set.hydrate && set.waterRemind && ws.mode !== 'off' && ws.ml < goalNow() && inActiveHours(now) && now >= waterDueAt();"]},
{"at": 302, "count": 1, "add": ["    const frac = clamp(ws.ml / goalNow(), 0, 1);"]},
{"at": 304, "count": 1, "add": ["    const today = ws.seen && dayKey() === ws.seenDay;", "    const value = live() || today ? fmtVol(ws.ml) : '—'; // the time is on the status line"]},
{"at": 309, "count": 1, "add": ["    wEl.meta.textContent = fmtPair(ws.ml, goalNow());"]},
{"at": 313, "count": 1, "add": []},
{"at": 315, "count": 1, "add": ["    wEl.later.style.display = alerting ? '' : 'none';"]},
{"at": 318, "count": 1, "add": ["    if (ws.ml >= goalNow()) sub = _t('Goal reached. Nicely done.');"]},
{"at": 320, "count": 2, "add": ["    else if (!set.waterRemind || ws.mode === 'off') sub = _t(`{amount} to go today.`, { amount: fmtVol(goalNow() - ws.ml) });", "    else if (!inActiveHours(now)) sub = _t(`Reminders resume at {activeFrom}:00.`, { activeFrom: '#' }).replace('#:00', window.StillI18n.timeHM(set.activeFrom, 0, set.clock24));"]},
{"at": 323, "count": 1, "add": ["    if (!live()) { sub = problem || 'Connecting…'; if (!today) wEl.meta.textContent = '—'; }", "    // When the phone last answered shares the status line, so the card keeps its layout.", "    subText.textContent = sub;", "    subTime.textContent = ws.seen ? `${live() ? '✓' : 'Last:'} ${today ? '' : new Date(ws.seen).toLocaleDateString() + ' '}${hhmm(ws.seen)}` : '';", "    // A second line makes the card that much taller, so the gap above the buttons stays the same.", "    const extra = subText.offsetHeight > 25 * S.units.k ? 17 : 0;", "    water.cardH = 150 + extra;", "    wEl.later.parentNode.style.top = extra ? `calc(${98 + extra} * var(--k))` : '';"]},
{"at": 325, "count": 26, "add": []},
{"at": 358, "count": 0, "add": ["    syncNow(); // tells the phone about the snooze"]},
{"at": 360, "count": 2, "add": ["  // Samsung Health is the only place water is logged.", "  wEl.undo.remove();", "  // The main button (where \"Add water\" was) asks the phone for the latest total.", "  const drinkText = h('span', null, null, _t('Update'));", "  drinkText.style.display = 'inline-block';", "  wEl.drink.replaceChildren(drinkText);", "  wEl.drink.style.minWidth = '9em'; // so the button doesn't resize between labels", "  // The old label fades up and out, then the new one springs in from below.", "  async function setLabel(text) {", "    const out = drinkText.animate(", "      [{ opacity: 1, transform: 'translateY(0)' }, { opacity: 0, transform: 'translateY(-6px)' }],", "      { duration: 130, easing: 'ease-in', fill: 'forwards' },", "    );", "    await out.finished;", "    drinkText.textContent = text;", "    out.cancel();", "    drinkText.animate(", "      [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'translateY(0)' }],", "      { duration: 320, easing: 'cubic-bezier(.3, 1.4, .5, 1)' },", "    );", "  }", "  wEl.drink.parentNode.style.justifyContent = 'center';", "  wEl.drink.addEventListener('click', async () => {", "    wEl.drink.disabled = true;", "    // \"Updating…\" only shows if the sync takes over 3s, then stays long enough to read.", "    let shown = null;", "    const slow = setTimeout(() => {", "      shown = setLabel(_t('Updating…')).then(() => new Promise((done) => setTimeout(done, 800)));", "    }, 3000);", "    const ok = await syncNow();", "    clearTimeout(slow);", "    await shown;", "    await setLabel(ok ? _t('Updated') : _t('No connection'));", "    setTimeout(async () => { await setLabel(_t('Update')); wEl.drink.disabled = false; }, 1500);", "  });"]},
{"at": 363, "count": 0, "add": ["  // Status line: the message on the left, the last sync on the right. The message only wraps when it can't fit.", "  const subText = h('span'), subTime = h('span');", "  Object.assign(wEl.sub.style, { width: 'calc(224 * var(--k))', display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 'calc(8 * var(--k))', whiteSpace: 'normal' });", "  Object.assign(subText.style, { flex: '1 1 auto', minWidth: '0', display: '-webkit-box', webkitBoxOrient: 'vertical', webkitLineClamp: '2', overflow: 'hidden' });", "  Object.assign(subTime.style, { flex: '0 0 auto', whiteSpace: 'nowrap' });", "  wEl.sub.replaceChildren(subText, subTime);", "", "  /* ---------- Samsung Health sync: one way, phone to wallpaper ---------- */", "  const PHONE = ''; // your phone's local IP", "  const CODE = ''; // your sync code", "  let pending = null, seen = 0;", "  const live = () => Date.now() - seen < 75000;", "  // Resolves to true if the phone answered. A click during a running sync waits for that one.", "  function syncNow() {", "    pending = pending || fetchWater().finally(() => { pending = null; });", "    return pending;", "  }", "  async function fetchWater() {", "    let ok = false;", "    try {", "      if (!PHONE || !CODE) throw new Error('setup');", "      const query = `token=${CODE}&i=${set.remindEvery}&a=${set.activeFrom}&b=${set.activeTo}&g=${set.waterGoal}&s=${ws.snoozeUntil || 0}`;", "      const res = await fetch(`http://${PHONE}:8787/sync?${query}`, { cache: 'no-store', signal: AbortSignal.timeout(8000) });", "      const r = await res.json();", "      if (r.ok) {", "        waterRollover();", "        if (r.ml > ws.ml) { ws.snoozeUntil = 0; water.alert(false); if (!(r.last >= 0)) ws.lastAt = Date.now(); }", "        if (r.last >= 0) ws.lastAt = r.last; // the real drink time, never shown", "        if (r.snooze > Date.now() && r.snooze > (ws.snoozeUntil || 0)) { ws.snoozeUntil = r.snooze; water.alert(false); }", "        ws.ml = r.ml;", "        ws.goal = r.goal || 0;", "        ws.mode = r.mode;", "        seen = ws.seen = Date.now();", "        ws.seenDay = dayKey();", "        problem = '';", "        saveWater();", "        ok = true;", "      } else {", "        seen = 0;", "        problem = { 'wrong code': 'Wrong code.', 'too many wrong codes': 'Too many wrong codes.',", "          'cannot read Samsung Health': 'Health unreadable.' }[r.note] || 'Phone refused the sync.';", "      }", "    } catch (err) {", "      problem = err.message === 'setup' ? 'Run setup first.'", "        : err.name === 'TimeoutError' ? 'Phone timed out.' : 'Can’t reach phone.';", "    }", "    renderWater();", "    return ok;", "  }", "  setInterval(syncNow, 30000);", "  syncNow();"]},
{"at": 524, "count": 0, "add": ["  /* ---------- Sit closer to the taskbar ---------- */", "  // Both are in pixels of a 1080p screen; the wallpaper's own pixels can be a different size.", "  const TASKBAR = 48; // your Windows taskbar's height", "  const GAP = 6;      // space to leave above it", "  // Rests every bottom glass pill, the music one included, on the same line. It measures", "  // where each one really is, so a move made by the layout is never added twice.", "  function lowerBottomPills() {", "    const floor = window.innerHeight * (1 - (TASKBAR + GAP) / 1080);", "    document.querySelectorAll('.glass').forEach((el) => {", "      // Outermost pills only, and never the settings panel.", "      if (el.closest('#settingsWrap') || el.parentElement.closest('.glass')) return;", "      const applied = Number(el.dataset.lowered) || 0;", "      const rect = el.getBoundingClientRect();", "      // Pills higher up, and everything in edit mode, stay where the layout puts them.", "      const bottomPill = !S.runtime.editing && rect.height > 0 && rect.bottom - applied > window.innerHeight * 0.75;", "      const offset = bottomPill ? Math.round(applied + floor - rect.bottom) : 0;", "      if (offset === applied) return;", "      el.style.translate = offset ? `0 ${offset}px` : '';", "      el.dataset.lowered = offset;", "    });", "  }", ""]},
{"at": 536, "count": 0, "add": ["      lowerBottomPills();"]}
]
'@ | ConvertFrom-Json

function Get-Sha([string]$s) {
    $hash = [Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($s))
    -join ($hash | ForEach-Object { $_.ToString('x2') })
}

$steam = (Get-ItemProperty 'HKCU:\Software\Valve\Steam').SteamPath
$libs = @($steam)
$vdf = Join-Path $steam 'steamapps\libraryfolders.vdf'
if (Test-Path $vdf) {
    $libs += Select-String -Path $vdf -Pattern '"path"\s+"(.+)"' | ForEach-Object { $_.Matches[0].Groups[1].Value -replace '\\\\', '\' }
}
$source = $libs | ForEach-Object { Join-Path $_ "steamapps\workshop\content\431960\$ID" } | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $source) { throw 'Still is not downloaded. Subscribe to it in the Steam Workshop first.' }
$engine = $libs | ForEach-Object { Join-Path $_ 'steamapps\common\wallpaper_engine' } | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $engine) { throw 'Wallpaper Engine was not found.' }

$pills = Join-Path $source 'pills.js'
if (-not (Test-Path $pills)) { throw 'Could not find pills.js in the wallpaper.' }
$raw = [IO.File]::ReadAllText($pills)
$eol = if ($raw.Contains("`r`n")) { "`r`n" } else { "`n" }
$text = $raw.Replace("`r`n", "`n")
if ((Get-Sha $text) -cne $ORIGINAL) { throw 'Not patched: the wallpaper has been updated since this script was made. Nothing was changed.' }

$lines = [Collections.Generic.List[string]]::new([string[]]$text.Split("`n"))
for ($i = $HUNKS.Count - 1; $i -ge 0; $i--) {
    $h = $HUNKS[$i]
    $lines.RemoveRange($h.at, $h.count)
    if (@($h.add).Count) { $lines.InsertRange($h.at, [string[]]@($h.add)) }
}
$out = $lines -join "`n"
if ((Get-Sha $out) -cne $RESULT) { throw 'Not patched: result check failed. Nothing was changed.' }

do { $phone = (Read-Host 'Phone address (shown in the app)').Trim() } until ($phone -match '^(\d{1,3}\.){3}\d{1,3}$')
do { $code = (Read-Host 'Code (shown in the app)').Trim() } until ($code -match '^\d{6}$')
$out = $out.Replace("const PHONE = '';", "const PHONE = '$phone';").Replace("const CODE = '';", "const CODE = '$code';")

$dest = Join-Path $engine "projects\myprojects\$ID"
New-Item -ItemType Directory -Force $dest | Out-Null
Copy-Item (Join-Path $source '*') $dest -Recurse -Force
[IO.File]::WriteAllText((Join-Path $dest 'pills.js'), $out.Replace("`n", $eol), (New-Object Text.UTF8Encoding $false))
Write-Host "Done. In Wallpaper Engine, select the copy in $dest (switch away and back if it's already selected)."
