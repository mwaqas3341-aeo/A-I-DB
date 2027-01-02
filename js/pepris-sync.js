/**
 * PEPRIS SYNC — Private Schools > "Fetch from PEPRIS"  (admin only)
 * ──────────────────────────────────────────────────────────────────────────
 * Flow the admin asked for, in order:
 *   1. button on the Private Schools toolbar (admins only, works on a phone)
 *   2. popup: pick District + Tehsil — BOTH compulsory, options limited to the
 *      user's own jurisdiction (an admin has no restriction, which is the same
 *      thing viewed from the other side)
 *   3. fetch the PEPRIS rows for that district + tehsil
 *   4. as soon as fetching finishes, name matching starts by itself
 *   5. the name that came back from PEPRIS is kept and shown next to the
 *      portal's own name
 *   6. the admin finalizes each school one at a time — nothing is written before
 *      that click
 *   7. the work can be closed and resumed later, and verifying can be started
 *      again from scratch: every fetched row and every decision is stored in
 *      Supabase (supabase/private-schools/02_pepris_sync.sql), not in page memory
 *
 * MATCHING RULES (fixed by the admin, do not relax them here)
 *   • A stored district / tehsil / markaz_name value is NEVER changed by this
 *     feature. The fetched ones are kept in their own pepris_* columns and shown
 *     side by side for comparison only.
 *   • The public PEPRIS list publishes District and Tehsil but NO markaz, so
 *     markaz cannot take part in a match. That is a limit of the source, recorded
 *     here so nobody assumes it was checked.
 *   • exact  = normalized school name + district + tehsil all agree.
 *   • fuzzy  = name is similar, and ONLY ever within the same district and tehsil.
 *              Always left 'pending' — a human decides.
 *   • A registration number agreeing alone is NEVER a match. The number is shown
 *     as information; it is not used to pick a candidate.
 *   • Blank portal fields may be filled; a portal value that already exists is
 *     never overwritten unless the admin ticks "overwrite".
 *
 * The portal fetch itself runs server-side (a browser cannot fetch pepris.
 * pesrp.edu.pk cross-origin). Until that Edge Function is deployed and verified,
 * `paste` / `upload` carry the same rows through exactly the same matching,
 * finalize and backup path, so nothing downstream has to be rewritten later.
 */

let _psModal = null;
let _psRun = null;          // current pepris_fetch_runs row
let _psRows = [];           // fetched PEPRIS records (pepris_school_rows shape)
let _psMatches = new Map(); // source_row_id -> pepris_matches row
let _psCandidates = [];     // portal schools, for matching
let _psBusy = false;
let _psProbe = [];          // last probe report from the pepris-fetch Edge Function
let _psGateTries = 0;       // admin-gate fallback poll counter (declared up here:
                            // peprisAdminGate() runs at load and must not touch a `let` in its TDZ)

// ── helpers ────────────────────────────────────────────────────────────────
function _psIsAdmin() {
  const u = (typeof currentUser !== 'undefined') ? currentUser : null;
  return !!u && String(u.role || '').toLowerCase() === 'admin';
}
const _psNorm = s => (typeof DN_clean === 'function')
  ? DN_clean(s) : String(s || '').replace(/\s+/g, ' ').trim();
const _psKey = s => _psNorm(s).toLowerCase().replace(/[^a-z0-9\u0600-\u06FF]+/g, '');
const _psSame = (a, b) => { const x = _psKey(a), y = _psKey(b); return !!x && !!y && x === y; };

// Values interpolated into inline handler arguments must go through jsAttr() —
// escHtml() alone is not safe there, because entity decoding happens before the
// JS string literal is parsed (CONTRIBUTING.md, "Code style"). The ids here are
// uuid columns, so this is convention rather than exposure, but it must not
// become a hole if one of them ever turns into a text id.
const _psAttr = v => (window.jsAttr ? window.jsAttr(v) : String(v == null ? '' : v));

// Build stamp, shown in the popup header. The admin works on a phone with no
// console, and the service worker can hand back an older cached shell — so when
// a report says "it still errors", the header tells us which build is actually
// running. Bump this with any change to this file.
const PEPRIS_BUILD = '2027-01-02.2';

// Every element lookup in the open path goes through here: a missing id returns
// null and is remembered, instead of throwing "Cannot read properties of null
// (reading 'style')" and closing the popup on the admin's phone.
const _psMissing = [];
const _psEl = id => { const el = document.getElementById(id); if (!el) _psMissing.push(id); return el; };
const _psVis = (id, on) => { const el = _psEl(id); if (el) el.style.display = on ? '' : 'none'; return el; };

function _psParseDate(v) {
  const s = _psNorm(v); if (!s) return null;
  if (/^\d{4}-\d{2}-\d{2}$/.test(s)) return s;
  const m = s.match(/^(\d{1,2})[\/\-.](\d{1,2})[\/\-.](\d{4})$/);
  if (m) return `${m[3]}-${m[2].padStart(2, '0')}-${m[1].padStart(2, '0')}`;
  return null;
}

// Token-set similarity, Urdu/Latin safe and length-insensitive: shares of the
// words two names have in common. "Al Noor Public School" vs "AL-NOOR PUBLIC
// SCHOOL LAYALLPUR" scores high; two genuinely different names do not.
function _psSimilarity(a, b) {
  const stop = new Set(['the', 'a', 'an', 'of', 'and']);
  const toks = s => _psNorm(s).toLowerCase()
    .replace(/[^a-z0-9\u0600-\u06FF ]/g, ' ')   // punctuation never separates words
    .split(/\s+/)
    .filter(t => t.length > 1 && !stop.has(t));
  const A = [...new Set(toks(a))], B = new Set(toks(b));
  if (!A.length || !B.size) return 0;
  // Jaccard (intersection over union), NOT over the shorter side: with a
  // min-denominator "Noor Public School" scores a perfect 1.00 against
  // "Al-Noor Public School", and a review list of 100% matches is no list at
  // all. Union keeps a shared prefix a *candidate* (0.75 here) while leaving
  // the score meaningful.
  const union = new Set([...A, ...B]);
  let shared = 0; A.forEach(t => { if (B.has(t)) shared++; });
  return shared / union.size;
}
const PS_FUZZY_MIN = 0.60;

// ── 1. open / resume ───────────────────────────────────────────────────────
async function peprisSyncOpen() {
  if (!_psIsAdmin()) { showToast('Only an Admin can run a PEPRIS fetch.', false); return; }
  _psMissing.length = 0;
  // Nothing below may throw. An uncaught error here looked like
  // "Unexpected error: Cannot read properties of null (reading 'style')" with the
  // popup never appearing — on a phone that is indistinguishable from "the button
  // does nothing". Fail visibly and specifically instead.
  try {
    const modalEl = _psEl('peprisSyncModal');
    if (!modalEl) throw new Error('popup markup (#peprisSyncModal) is not in this build');
    _psModal = bootstrap.Modal.getOrCreateInstance(modalEl);
    _psRun = null; _psRows = []; _psMatches = new Map();
    _psFillJurisdictionSelects();
    _psStep('form');
    const b = _psEl('ps_build'); if (b) b.textContent = 'build ' + PEPRIS_BUILD;
    _psModal.show();
  } catch (e) {
    showToast('PEPRIS popup could not open: ' + (e && e.message ? e.message : e), false);
    return;
  }
  if (_psMissing.length) {
    showToast('PEPRIS popup is missing elements from an older cached copy: #'
      + _psMissing.join(', #') + '. Refresh the page.', false);
  }
  // Offer to resume the newest unfinished run for this admin's last district/tehsil.
  try {
    const open = await _psFindResumable();
    if (open) _psOfferResume(open);
  } catch (e) { /* resume is optional — the popup already works without it */ }
}

async function _psFindResumable() {
  if (typeof _sb === 'undefined') return null;
  const { data } = await _sb.from('pepris_fetch_runs')
    .select('*').in('status', ['fetching', 'matching', 'review']).order('updated_at', { ascending: false }).limit(1);
  return (data && data[0]) || null;
}

function _psOfferResume(run) {
  const box = _psEl('ps_resume');
  if (!box) return;
  const left = (run.rows_matched || 0) + (run.rows_unmatched || 0) - (run.rows_finalized || 0) - (run.rows_skipped || 0);
  box.style.display = '';
  box.innerHTML = `<i class="bi bi-arrow-repeat"></i> An unfinished run exists for
    <b>${escHtml(run.district)} → ${escHtml(run.tehsil)}</b>
    (${run.rows_finalized || 0} finalized, ${Math.max(0, left)} still pending,
     ${escHtml(run.status)}${run.finished_at ? '' : ''}).
    <button class="btn-save" style="margin-left:6px" onclick="peprisSyncResume('${_psAttr(run.id)}')">Continue that run</button>`;
}

async function peprisSyncResume(runId) {
  const { data: runs } = await _sb.from('pepris_fetch_runs').select('*').eq('id', runId);
  if (!runs || !runs[0]) { showToast('That run could not be loaded.', false); return; }
  _psRun = runs[0];
  const { data: rows } = await _sb.from('pepris_school_rows').select('*').eq('run_id', runId).order('pepris_school_name');
  const { data: ms } = await _sb.from('pepris_matches').select('*').eq('run_id', runId);
  _psRows = rows || []; _psMatches = new Map((ms || []).map(m => [m.source_row_id, m]));
  await _psLoadCandidates();
  _psStep('results');
}

// ── 2. jurisdiction-scoped District + Tehsil (both required) ───────────────
function _psFillJurisdictionSelects() {
  // privSchoolHierarchy is the RLS-scoped hierarchy the Private Schools page
  // already uses — an officer only ever sees their own district/tehsil here.
  const pool = (typeof privSchoolHierarchy !== 'undefined' && privSchoolHierarchy) ? privSchoolHierarchy : [];
  const dists = [...new Set(pool.map(s => s.d).filter(Boolean))].sort();
  const dEl = _psEl('ps_district');
  if (!dEl) return;
  dEl.innerHTML = '<option value="">Select district *</option>' +
    dists.map(d => `<option>${escHtml(d)}</option>`).join('');
  const tEl0 = _psEl('ps_tehsil');
  if (tEl0) tEl0.innerHTML = '<option value="">Select tehsil *</option>';
  dEl.onchange = () => {
    const d = dEl.value;
    const ts = [...new Set(pool.filter(s => !d || s.d === d).map(s => s.t).filter(Boolean))].sort();
    const tEl = tEl0;
    if (!tEl) return;
    tEl.innerHTML = '<option value="">Select tehsil *</option>' + ts.map(t => `<option>${escHtml(t)}</option>`).join('');
    const sb1 = _psEl('ps_startBtn'); if (sb1) sb1.disabled = !(d && tEl.value);
    if (ts.length === 1) { tEl.value = ts[0]; if (sb1) sb1.disabled = !d; }
  };
  if (tEl0) tEl0.onchange = () => {
    const sb2 = _psEl('ps_startBtn');
    if (sb2) sb2.disabled = !(dEl.value && tEl0.value);
  };
  const note = _psEl('ps_jurNote');
  if (!note) return;
  if (!pool.length) note.innerHTML = '<i class="bi bi-exclamation-triangle"></i> No jurisdiction rows available yet — open the Private Schools list once first.';
  else note.textContent = `Showing the ${dists.length} district(s) your account has access to.`;
}

function _psStep(which) {
  _psVis('ps_form',     which === 'form');
  _psVis('ps_progress', which === 'progress');
  _psVis('ps_results',  which === 'results');
  _psVis('ps_startBtn',  which === 'form');
  _psVis('ps_exportBtn', which === 'results');
  _psVis('ps_finishBtn', which === 'results');
}

// Chosen source: the portal fetcher when it is deployed, otherwise the pasted /
// uploaded list — both end up in exactly the same matching and finalize path.
function peprisStartFromForm() {
  const file = document.getElementById('ps_file');
  const picked = file && file.files && file.files[0];
  if (picked) { _psReadFile(picked); return; }
  const text = (document.getElementById('ps_paste') || {}).value || '';
  peprisSyncStart(text.trim() ? 'paste' : 'portal');
}

function _psReadFile(f) {
  const done = text => {
    document.getElementById('ps_paste').value = text;
    peprisSyncStart('upload');
  };
  if (/\.xlsx?$/i.test(f.name) && typeof XLSX !== 'undefined') {
    const fr = new FileReader();
    fr.onload = e => {
      try {
        const wb = XLSX.read(e.target.result, { type: 'array', cellDates: true, codepage: 65001 });
        const rows = XLSX.utils.sheet_to_json(wb.Sheets[wb.SheetNames[0]], { header: 1, defval: '', raw: false });
        done(rows.map(r => r.join('\t')).join('\n'));
      } catch (err) { showToast('Could not read that file: ' + err.message, false); }
    };
    fr.readAsArrayBuffer(f);
  } else {
    const fr = new FileReader();
    fr.onload = e => done(String(e.target.result || ''));
    fr.readAsText(f, 'utf-8');
  }
}

// ── 3. fetch, then match ───────────────────────────────────────────────────
async function peprisSyncStart(mode) {
  if (_psBusy) return;
  const _dEl = _psEl('ps_district');
  const district = _dEl ? _dEl.value : '';
  const _tEl = _psEl('ps_tehsil');
  const tehsil = _tEl ? _tEl.value : '';
  // Both compulsory — a province-wide pull would be slow, rude to the source,
  // and impossible to review meaningfully.
  if (!district || !tehsil) { showToast('District and Tehsil are both required.', false); return; }
  _psBusy = true;
  _psStep('progress'); _psProgress('Creating run…');
  try {
    const { data: runs, error } = await _sb.from('pepris_fetch_runs')
      .insert([{ district, tehsil, source: mode || 'paste', status: 'fetching',
                 started_by: (typeof currentUser !== 'undefined' && currentUser && currentUser.id) ? currentUser.id : null }])
      .select();
    if (error || !runs || !runs[0]) throw new Error(error ? error.message : 'Could not create the run.');
    _psRun = runs[0]; _psRows = []; _psMatches = new Map();

    let raw = [];
    if ((mode || 'paste') === 'portal') {
      raw = await _psFetchPortal(district, tehsil);
    } else {
      const text = document.getElementById('ps_paste').value;
      if (!text.trim()) throw new Error('Paste the PEPRIS school list, or upload the file you saved from it.');
      raw = _psParseTable(text);
    }
    if (!raw.length) throw new Error('No school rows were recognised for ' + district + ' → ' + tehsil + '.');

    _psProgress(`Saving ${raw.length} fetched rows…`);
    await _psStoreRows(raw);
    await _psUpdateRun({ status: 'matching', rows_fetched: raw.length });

    // 4. matching starts on its own, the moment fetching is done
    _psProgress('Matching names…');
    await _psLoadCandidates();
    await _psMatchAll();
    await _psUpdateRun({ status: 'review', finished_at: new Date().toISOString() });
    _psStep('results');
  } catch (e) {
    if (_psRun) await _psUpdateRun({ status: 'failed', error: String(e.message || e) }).catch(() => {});
    _psStep('form');
    showToast('PEPRIS fetch: ' + (e.message || e), false);
  } finally { _psBusy = false; }
}

function _psProgress(msg) {
  const el = document.getElementById('ps_progressMsg');
  if (el) el.textContent = msg;
}

// Server-side fetch. Not reachable/verifiable from this sandbox, so it is kept
// to one obvious call: the Edge Function owns the URL, paging and HTML/JSON
// parsing and returns { rows: [...] } in our row shape.
async function _psFetchPortal(district, tehsil) {
  // Same call shape the certificate widgets already use (js/cert-bundle.js):
  // CONFIG.SUPABASE_URL + /functions/v1/<slug>, user's JWT forwarded so the
  // function runs under the caller's own RLS scope.
  const base = (typeof CONFIG !== 'undefined' && CONFIG && CONFIG.SUPABASE_URL) ? CONFIG.SUPABASE_URL : null;
  if (!base || typeof _sb === 'undefined') throw new Error('PEPRIS fetcher is not available (no Supabase configuration on this page).');
  const { data: { session } } = await _sb.auth.getSession();
  if (!session || !session.access_token) throw new Error('Your session has expired — please sign in again.');
  let res, j = {};
  try {
    res = await fetch(base + '/functions/v1/pepris-fetch', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + session.access_token },
      body: JSON.stringify({ district, tehsil }),
    });
  } catch (e) { throw new Error('Could not reach the PEPRIS fetcher: ' + e.message); }
  if (res.status === 404) throw new Error('The PEPRIS fetcher is not deployed yet (Edge Function "pepris-fetch"). '
    + 'Paste the list or upload the file you saved from it — that runs the identical matching, finalize and backup path.');
  j = await res.json().catch(() => ({}));
  _psProbe = Array.isArray(j.probe) ? j.probe : [];
  if (!res.ok || !j.success) {
    _psShowProbe();   // the reason is in the report, and the admin is on a phone
    throw new Error(j.message || 'PEPRIS fetch failed (' + res.status + ').');
  }
  return j.rows || [];
}

// Runs the same endpoint search without writing anything, and prints what each
// request shape returned. This is how PEPRIS gets diagnosed from a phone.
async function peprisDiagnose() {
  if (_psBusy) return;
  const _dEl = _psEl('ps_district');
  const district = _dEl ? _dEl.value : '';
  const _tEl = _psEl('ps_tehsil');
  const tehsil = _tEl ? _tEl.value : '';
  if (!district || !tehsil) { showToast('Pick District and Tehsil first — the probe needs both.', false); return; }
  _psBusy = true;
  _psShowProbe('Checking PEPRIS from the server…');
  try {
    const base = (typeof CONFIG !== 'undefined' && CONFIG && CONFIG.SUPABASE_URL) ? CONFIG.SUPABASE_URL : null;
    const { data: { session } } = await _sb.auth.getSession();
    const res = await fetch(base + '/functions/v1/pepris-fetch', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + session.access_token },
      body: JSON.stringify({ district, tehsil, probe: true }),
    });
    const j = await res.json().catch(() => ({}));
    _psProbe = Array.isArray(j.probe) ? j.probe : [];
    if (res.status === 404) { _psShowProbe('The PEPRIS fetcher (Edge Function "pepris-fetch") is not deployed on this project yet.'); return; }
    _psShowProbe(j.success
      ? `Found it: ${j.shape} — ${j.total || (j.rows || []).length} school rows for ${district} → ${tehsil}.`
      : (j.message || 'No request shape returned rows. See the report.'));
  } catch (e) {
    _psShowProbe('Diagnosis failed: ' + (e.message || e));
  } finally { _psBusy = false; }
}

function _psShowProbe(headline) {
  const box = document.getElementById('ps_report');
  if (!box) return;
  box.style.display = '';
  const rows = (_psProbe || []).map(p => `<tr style="border-top:1px solid var(--b0)">
      <td style="padding:4px 6px;font-family:monospace;font-size:.68rem;word-break:break-all">${escHtml(p.url || '')}</td>
      <td style="padding:4px 6px;text-align:center">${escHtml(String(p.status == null ? '—' : p.status))}</td>
      <td style="padding:4px 6px;text-align:center">${escHtml(String(p.rows_seen == null ? '—' : p.rows_seen))}</td>
      <td style="padding:4px 6px;font-size:.68rem;color:var(--t2)">${escHtml(p.error || p.ctype || '')}</td>
    </tr>`).join('');
  box.innerHTML = `${headline ? `<div style="font-size:.76rem;margin-bottom:6px">${escHtml(headline)}</div>` : ''}
    ${rows ? `<table style="width:100%;border-collapse:collapse;font-size:.72rem">
      <thead><tr style="text-align:left;color:var(--t3)">
        <th style="padding:4px 6px">request tried</th><th style="padding:4px 6px">HTTP</th>
        <th style="padding:4px 6px">rows</th><th style="padding:4px 6px">note</th>
      </tr></thead><tbody>${rows}</tbody></table>
      <div style="font-size:.66rem;color:var(--t3);margin-top:6px">Send me a screenshot of this table — that is
      everything needed to point the fetcher at the right address.</div>` : ''}`;
}

// Accepts a paste from the PEPRIS page (tab / comma / aligned spaces) or a saved
// CSV. Header words are matched loosely so column order or wording can vary.
function _psParseTable(text) {
  const lines = String(text).replace(/\r/g, '').split('\n').map(l => l.trim()).filter(Boolean);
  if (!lines.length) return [];
  // A paste from the PEPRIS page arrives tab-separated; a saved CSV is commas;
  // aligned text is runs of 2+ spaces. Try them in that order of reliability.
  const split = l => {
    if (l.includes('\t')) return l.split('\t');
    if (((l.match(/,/g) || []).length) >= 5) return l.split(',');
    return l.split(/\s{2,}/);
  };
  const header = split(lines[0]).map(h => _psKey(h));
  const col = (...words) => header.findIndex(h => words.some(w => h.includes(_psKey(w))));
  const map = {
    name: col('schoolname', 'name'), reg: col('registrationnumber', 'regist'),
    level: col('level'), gender: col('gender'), till: col('validtill', 'valid', 'expiry'),
    district: col('district'), tehsil: col('tehsil'), address: col('address'),
  };
  const start = (map.name >= 0 && /school|name/i.test(lines[0])) ? 1 : 0;
  const out = [];
  for (let i = start; i < lines.length; i++) {
    const c = split(lines[i]); if (c.length < 3) continue;
    const g = k => (map[k] >= 0 ? _psNorm(c[map[k]]) : '');
    const name = g('name'); if (!name) continue;
    out.push({
      pepris_school_name: name,
      pepris_registration_no: g('reg'),
      pepris_school_level: g('level'),
      pepris_school_gender: g('gender'),
      pepris_license_valid_till: _psParseDate(g('till')),
      pepris_district: g('district'),
      pepris_tehsil: g('tehsil'),
      pepris_address: g('address'),
      raw: { line: i + 1, text: lines[i] },
    });
  }
  return out;
}

async function _psStoreRows(raw) {
  const CHUNK = 400;
  for (let i = 0; i < raw.length; i += CHUNK) {
    const rows = raw.slice(i, i + CHUNK).map(r => ({ run_id: _psRun.id, ...r }));
    const { error } = await _sb.from('pepris_school_rows').insert(rows);
    if (error) throw new Error('Could not save the fetched rows: ' + error.message);
    _psProgress(`Saved ${Math.min(i + CHUNK, raw.length)} / ${raw.length}`);
  }
  // Read back from the database rather than trusting insert() order or the
  // generated ids — the matching step needs both.
  const { data, error } = await _sb.from('pepris_school_rows').select('*')
    .eq('run_id', _psRun.id).order('pepris_school_name');
  if (error) throw new Error('Could not read back the fetched rows: ' + error.message);
  _psRows = data || [];
  if (!_psRows.length) throw new Error('The fetched rows were saved but could not be read back.');
}

async function _psUpdateRun(patch) {
  if (!_psRun) return;
  await _sb.from('pepris_fetch_runs').update({ ...patch, updated_at: new Date().toISOString() }).eq('id', _psRun.id);
  Object.assign(_psRun, patch);
}

// ── 5. name matching ──────────────────────────────────────────────────────
async function _psLoadCandidates() {
  // Only the portal rows inside the run's district + tehsil: the same place the
  // fetch was scoped to. Nothing outside it is compared or changed.
  const { data, error } = await _sb.from('private_schools')
    .select('unique_id, school_name, district, tehsil, markaz_name, registration_no, pepris_registration_no, level, school_gender, registration_expiry_date')
    .eq('district', _psRun.district).eq('tehsil', _psRun.tehsil);
  if (error) throw new Error('Could not read the portal schools for this area: ' + error.message);
  _psCandidates = (data || []).map(r => ({
    unique_id: r.unique_id, school_name: r.school_name, district: r.district, tehsil: r.tehsil,
    markaz_name: r.markaz_name, registration_no: r.registration_no,
    pepris_registration_no: r.pepris_registration_no, level: r.level,
    school_gender: r.school_gender, registration_expiry_date: r.registration_expiry_date,
  }));
  if (!_psCandidates.length) {
    // Not an error — it legitimately means everything fetched is new here. But
    // say it, so an empty result is never mistaken for "matching failed".
    console.warn('[PEPRIS] no portal schools found for', _psRun.district, '→', _psRun.tehsil);
  }
}

function _psBestMatch(row) {
  const sameArea = c => _psSame(c.district, row.pepris_district) && _psSame(c.tehsil, row.pepris_tehsil);
  // a) exact: normalized name + district + tehsil (no markaz in the source)
  for (const c of _psCandidates) {
    if (_psKey(c.school_name) === _psKey(row.pepris_school_name) && sameArea(c))
      return { kind: 'exact', cand: c, score: 1 };
  }
  // b) fuzzy: name similarity, ONLY inside the same district + tehsil
  let best = null;
  for (const c of _psCandidates) {
    if (!sameArea(c)) continue;                       // never fuzzy-match across areas
    const s = _psSimilarity(c.school_name, row.pepris_school_name);
    if (s >= PS_FUZZY_MIN && (!best || s > best.score)) best = { kind: 'fuzzy', cand: c, score: s };
  }
  // c) NO third step on registration number — by rule, it never identifies a school
  return best || { kind: 'none', cand: null, score: null };
}

async function _psMatchAll() {
  const recs = [];
  for (const row of _psRows) {
    const m = _psBestMatch(row);
    recs.push({ run_id: _psRun.id, source_row_id: row.id, school_unique_id: m.cand ? m.cand.unique_id : null,
                match_kind: m.kind, score: m.score, status: 'pending' });
  }
  const { data } = await _sb.from('pepris_matches').insert(recs).select('*');
  (data || []).forEach(m => _psMatches.set(m.source_row_id, m));
  const matched = recs.filter(r => r.match_kind !== 'none').length;
  await _psUpdateRun({ rows_matched: matched, rows_unmatched: recs.length - matched });
  _psRender();
}

// ── 6. review list + finalize ─────────────────────────────────────────────
function _psRender() {
  const list = [..._psRows];
  const decided = m => m && m.status !== 'pending';
  const counts = { exact: 0, fuzzy: 0, none: 0, done: 0 };
  list.forEach(r => { const m = _psMatches.get(r.id); if (m) { counts[m.match_kind]++; if (decided(m)) counts.done++; } });
  document.getElementById('ps_counts').innerHTML =
    `<b>${list.length}</b> from PEPRIS &nbsp;·&nbsp; ${counts.exact} exact &nbsp;·&nbsp;
     ${counts.fuzzy} similar (review needed) &nbsp;·&nbsp; ${counts.none} not in portal
     &nbsp;·&nbsp; ${counts.done} decided`;

  const order = { fuzzy: 0, none: 1, exact: 2 };
  list.sort((a, b) => {
    const ma = _psMatches.get(a.id), mb = _psMatches.get(b.id);
    const da = decided(ma) ? 1 : 0, db = decided(mb) ? 1 : 0;
    if (da !== db) return da - db;
    return (order[ma ? ma.match_kind : 'none'] ?? 3) - (order[mb ? mb.match_kind : 'none'] ?? 3);
  });

  document.getElementById('ps_list').innerHTML = list.map(r => {
    const m = _psMatches.get(r.id);
    const c = _psCand(m);
    const kind = m ? m.match_kind : 'none';
    const badge = { exact: ['Exact match', 'var(--ok)'], fuzzy: ['Similar name — check it', 'var(--warn)'],
                    none: ['Not found in portal', 'var(--bad)'] }[kind];
    const numHint = (kind === 'fuzzy' && c && c.registration_no && r.pepris_registration_no &&
                     _psKey(c.registration_no) === _psKey(r.pepris_registration_no))
      ? '<br><span style="color:var(--t3)">Same number too — but that alone is never treated as a match.</span>' : '';
    // 'none' has no portal row to write into, so the button says what it does:
    // create a school. It will have NO Markaz (PEPRIS does not publish one), so
    // the admin must set that from the portal afterwards.
    const isNew = kind === 'none' || (m && !m.school_unique_id);
    const finalLabel = isNew ? 'Add as new school' : 'Finalize';
    const actions = decided(m)
      ? `<span style="color:var(--t2);font-size:.72rem">${m.status}${m.decided_at ? ' · ' + new Date(m.decided_at).toLocaleString() : ''}</span>
         <button class="btn-export-tbl" style="font-size:.7rem" onclick="peprisUndo('${_psAttr(r.id)}')">Re-open</button>`
      : `<button class="btn-save" style="font-size:.72rem" onclick="peprisFinalize('${_psAttr(r.id)}', this)">${finalLabel}</button>
         <button class="btn-export-tbl" style="font-size:.72rem" onclick="peprisSkip('${_psAttr(r.id)}')">Skip</button>`;
    return `<div class="ps-card" style="border:1px solid var(--b0);border-radius:8px;padding:9px;margin-bottom:6px">
      <div style="display:flex;justify-content:space-between;gap:8px;flex-wrap:wrap">
        <div style="min-width:0;flex:1">
          <div style="font-weight:700">${escHtml(r.pepris_school_name)}</div>
          <div style="font-size:.72rem;color:var(--t2)">PEPRIS: ${escHtml(r.pepris_district || '—')} → ${escHtml(r.pepris_tehsil || '—')}
            · Reg No ${escHtml(r.pepris_registration_no || '—')} · valid till ${escHtml(r.pepris_license_valid_till || '—')}
            ${r.pepris_school_level ? '· ' + escHtml(r.pepris_school_level) : ''}</div>
          ${c ? `<div style="font-size:.72rem;margin-top:3px">Portal: <b>${escHtml(c.school_name)}</b>
                   · ${escHtml([c.district, c.tehsil, c.markaz_name].filter(Boolean).join(' → '))}
                   · EMIS ${escHtml(c.registration_no || '—')}${m.pepris_registration_no ? '' : ''}</div>${numHint}`
              : `<div style="font-size:.72rem;margin-top:3px;color:var(--t3)">No portal record in this district/tehsil.</div>`}
        </div>
        <div style="text-align:right">
          <span style="color:${badge[1]};font-size:.72rem;font-weight:700">${badge[0]}${kind === 'fuzzy' ? ' (' + Math.round((m.score || 0) * 100) + '%)' : ''}</span>
          <div style="margin-top:5px;display:flex;gap:5px;justify-content:flex-end;flex-wrap:wrap">${actions}</div>
        </div>
      </div>
    </div>`;
  }).join('');
}
function _psCand(m) { return m && m.school_unique_id ? _psCandidates.find(c => c.unique_id === m.school_unique_id) : null; }

async function peprisFinalize(rowId, btn) {
  const row = _psRows.find(r => r.id === rowId);
  const m = _psMatches.get(rowId);
  if (!row || !m) return;
  if (btn) btn.disabled = true;
  const now = new Date().toISOString();
  try {
    if (!m.school_unique_id) {
      // PEPRIS publishes no markaz, so a school created from here cannot be
      // placed in one. Say so before writing, rather than leaving a silently
      // incomplete record behind.
      const ok = confirm('PEPRIS has this school but the portal does not.\n\n'
        + 'It will be created under ' + row.pepris_district + ' → ' + row.pepris_tehsil
        + ' with NO Markaz, because PEPRIS does not publish one. You will need to set the Markaz from the portal afterwards.\n\nCreate it?');
      if (!ok) { if (btn) btn.disabled = false; return; }
      // Admin chose to add a school PEPRIS has and the portal does not. Location
      // comes from the fetched district/tehsil because there is no stored value
      // to preserve — this is a NEW row, not a change to an existing one.
      const { error } = await _sb.from('private_schools').insert([{
        unique_id: _psGenId(), school_name: row.pepris_school_name, status: 'Active',
        district: row.pepris_district, tehsil: row.pepris_tehsil,
        pepris_registration_no: row.pepris_registration_no || null,
        pepris_school_name: row.pepris_school_name, pepris_license_valid_till: row.pepris_license_valid_till,
        pepris_matched_at: now, pepris_run_id: _psRun.id, updated_at: now,
      }]);
      if (error) throw new Error(error.message);
      m.status = 'new_school';
    } else {
      // Fill the PEPRIS facts only. school_name / district / tehsil / markaz_name
      // are deliberately absent — a stored location is never rewritten here.
      const patch = { pepris_registration_no: row.pepris_registration_no || null,
                      pepris_school_name: row.pepris_school_name,
                      pepris_license_valid_till: row.pepris_license_valid_till,
                      pepris_matched_at: now, pepris_run_id: _psRun.id, updated_at: now };
      const c = _psCand(m);
      // "other PEPRIS fields" — blank portal fields only, never an overwrite
      if (c && !c.level && row.pepris_school_level)  patch.level = row.pepris_school_level;
      if (c && !c.school_gender && row.pepris_school_gender) patch.school_gender = row.pepris_school_gender;
      if (c && !c.registration_expiry_date && row.pepris_license_valid_till) patch.registration_expiry_date = row.pepris_license_valid_till;
      const { error } = await _sb.from('private_schools').update(patch).eq('unique_id', m.school_unique_id);
      if (error) throw new Error(error.message);
      m.status = 'finalized';
    }
    m.decided_at = now;
    m.decided_by = (typeof currentUser !== 'undefined' && currentUser && currentUser.id) ? currentUser.id : null;
    await _sb.from('pepris_matches').update({ status: m.status, decided_at: now, decided_by: m.decided_by, updated_at: now }).eq('id', m.id);
    const run = await _sb.from('pepris_fetch_runs').select('rows_finalized,rows_skipped').eq('id', _psRun.id).single();
    const up = { rows_finalized: (run.data?.rows_finalized || 0) + 1, updated_at: now };
    await _psUpdateRun(up);
    _psRender();
    showToast('Finalized. Nothing else on the record was changed.', true);
  } catch (e) {
    if (btn) btn.disabled = false;
    showToast('Finalize failed: ' + (e.message || e), false);
  }
}

function _psGenId() {
  const y = new Date().getFullYear();
  return `PS-${y}-` + Array.from({ length: 8 }, () => '0123456789ABCDEF'[Math.floor(Math.random() * 16)]).join('');
}

async function peprisSkip(rowId) {
  const m = _psMatches.get(rowId); if (!m) return;
  const now = new Date().toISOString();
  m.status = 'skipped'; m.decided_at = now;
  await _sb.from('pepris_matches').update({ status: 'skipped', decided_at: now, updated_at: now }).eq('id', m.id);
  const run = await _sb.from('pepris_fetch_runs').select('rows_skipped').eq('id', _psRun.id).single();
  await _psUpdateRun({ rows_skipped: (run.data?.rows_skipped || 0) + 1, updated_at: now });
  _psRender();
}

async function peprisUndo(rowId) {
  const m = _psMatches.get(rowId); if (!m) return;
  const now = new Date().toISOString();
  const was = m.status; m.status = 'pending'; m.decided_at = null;
  await _sb.from('pepris_matches').update({ status: 'pending', decided_at: null, updated_at: now }).eq('id', m.id);
  const run = await _sb.from('pepris_fetch_runs').select('rows_finalized,rows_skipped').eq('id', _psRun.id).single();
  await _psUpdateRun(was === 'skipped'
    ? { rows_skipped: Math.max(0, (run.data?.rows_skipped || 1) - 1), updated_at: now }
    : { rows_finalized: Math.max(0, (run.data?.rows_finalized || 1) - 1), updated_at: now });
  _psRender();
}

async function peprisFinishRun() {
  await _psUpdateRun({ status: 'done', updated_at: new Date().toISOString() });
  showToast('Run closed. Its fetched rows stay saved — you can resume or re-run any time.', true);
  _psModal.hide();
  if (typeof openPrivateModule === 'function') openPrivateModule(typeof currentPrivSheet !== 'undefined' ? currentPrivSheet : 'Private');
}

// ── 7. backup: download everything this run fetched and decided ───────────
function peprisExportRun() {
  if (!_psRows.length) { showToast('Nothing fetched to export yet.', false); return; }
  const rows = _psRows.map(r => {
    const m = _psMatches.get(r.id), c = m ? _psCand(m) : null;
    return {
      'PEPRIS School Name': r.pepris_school_name, 'PEPRIS Registeration No': r.pepris_registration_no,
      'PEPRIS District': r.pepris_district, 'PEPRIS Tehsil': r.pepris_tehsil,
      'PEPRIS Level': r.pepris_school_level, 'PEPRIS Gender': r.pepris_school_gender,
      'PEPRIS eLicense Valid Till': r.pepris_license_valid_till, 'PEPRIS Address': r.pepris_address,
      'Match': m ? m.match_kind : '', 'Score': m && m.score ? m.score : '',
      'Portal School Name': c ? c.school_name : '', 'Portal Unique ID': c ? c.unique_id : '',
      'Portal District': c ? c.district : '', 'Portal Tehsil': c ? c.tehsil : '', 'Portal Markaz': c ? c.markaz_name : '',
      'EMIS code on PEPRIS Certificate': c ? c.registration_no : '',
      'Decision': m ? m.status : '', 'Decided At': m && m.decided_at ? new Date(m.decided_at).toISOString() : '',
    };
  });
  const headers = Object.keys(rows[0]);
  if (typeof _triggerExcelDownload === 'function') _triggerExcelDownload(headers, rows, `PEPRIS_${_psRun.district}_${_psRun.tehsil}_${_psRun.id.slice(0, 8)}`);
}

// Show the button only to admins — hidden, not merely disabled.
//
// This CANNOT be decided once at page load. `currentUser` is filled in by
// enterApp() in js/index.js, which runs only after Supabase has restored the
// session asynchronously — always later than DOMContentLoaded. An earlier
// version checked here once, so every real admin looked like a non-admin and
// the button stayed hidden permanently. Instead: start hidden, and let the
// auth lifecycle call peprisAdminGate() whenever the user is (dis)confirmed.
function peprisAdminGate() {
  const btn = document.getElementById('btnPeprisSync');
  if (btn) btn.style.display = _psIsAdmin() ? '' : 'none';
  _psGateWatch();
  return btn;
}
peprisAdminGate();   // runs at script load, when nobody is known yet -> hidden

// Bounded fallback for the auth hooks in js/index.js. enterApp() calls
// peprisAdminGate() directly, but if a future code path ever sets currentUser
// without going through it, this still reveals the button instead of leaving an
// admin staring at a missing feature. Stops as soon as a user is known.
// (_psGateTries is declared with the other module state, above.)
function _psGateWatch() {
  if (typeof currentUser !== 'undefined' && currentUser) return;   // settled
  if (_psGateTries++ >= 30) return;                                 // ~30s, then give up
  setTimeout(() => {
    const b = document.getElementById('btnPeprisSync');
    if (b) b.style.display = _psIsAdmin() ? '' : 'none';
    _psGateWatch();                                                 // keep polling until a user appears
  }, 1000);
}
