// ── Index / App Shell JS ──
// ═══════════════════════════════════════════════════
//  IMPORTANT NEWS
// ═══════════════════════════════════════════════════
const systemNotes = [
  { text: "Please update all schools Public & Private data under your jurisdiction.", isNew: true },
  { text: "Automated process of marking the an employee retired on attaining age of 60 years.If your employee is missing check the Retirements menu for verification.", isNew: true },
  { text: "Please update your data whole staff  & verify head teachers working under your jurisdiction.", isNew: false },
  { text: "Contact support via WhatsApp for any data sync issues.", isNew: false }
];

function renderNotes() {
  const list = document.getElementById('sidebarNotesList');
  if (!list) return;
  list.innerHTML = systemNotes.map(note => `
    <li>
      <i class="bi bi-info-circle-fill note-icon" style="color:var(--brand)"></i>
      <div>
        <div>${note.text}</div>
        ${note.isNew
          ? '<span class="badge-new">New</span>'
          : '<span class="badge-info">Note</span>'}
      </div>
    </li>`).join('');
}
document.addEventListener('DOMContentLoaded', renderNotes);

// ── Seed the login history entry immediately on page load ─────────
document.addEventListener('DOMContentLoaded', () => {
  history.replaceState({ page: 'login' }, '', location.href);
});

// ═══════════════════════════════════════════════════
//  GLOBAL STATE
// ═══════════════════════════════════════════════════
let currentUser = null;

// ─── Toast ────────────────────────────────────────
function showToast(msg, okOrType = true) {
  // Two different calling conventions exist across this codebase:
  //   showToast(msg, true/false)                      — boolean style
  //   showToast(msg, 'error'|'warning'|'success'|...)  — string style
  // Both need to render correctly rather than treating any non-empty
  // string as truthy/success, which silently showed every error and
  // warning toast with green "success" styling.
  let ok = true, icon = 'check-circle-fill', cls = 'ok';
  if (typeof okOrType === 'string') {
    const t = okOrType.toLowerCase();
    if (t === 'error' || t === 'danger') { ok = false; icon = 'exclamation-circle-fill'; cls = 'err'; }
    else if (t === 'warning' || t === 'warn') { ok = false; icon = 'exclamation-triangle-fill'; cls = 'warn'; }
    else if (t === 'info') { ok = true; icon = 'info-circle-fill'; cls = 'info'; }
    else { ok = true; icon = 'check-circle-fill'; cls = 'ok'; } // 'success' or unrecognized
  } else {
    ok = !!okOrType;
    icon = ok ? 'check-circle-fill' : 'exclamation-circle-fill';
    cls = ok ? 'ok' : 'err';
  }

  const s  = document.getElementById('toastStack');
  const el = document.createElement('div');
  el.className = `toast-item ${cls}`;
  el.innerHTML = `<i class="bi bi-${icon}"></i><span>${msg}</span>`;
  s.appendChild(el);
  setTimeout(() => {
    el.style.animation = 'tout .3s forwards';
    setTimeout(() => el.remove(), 300);
  }, 3500);
}

// ─── View switcher ────────────────────────────────
function switchGlobalTab(viewId, btnElement) {
  document.querySelectorAll('.app-view').forEach(v => v.classList.remove('active-view'));
  const target = document.getElementById(viewId);
  if (target) target.classList.add('active-view');

  document.querySelectorAll('.nav-link-btn').forEach(b => b.classList.remove('active'));

  if (btnElement) {
    btnElement.classList.add('active');
  } else if (viewId === 'homeView') {
    const homeBtn = document.getElementById('navHomeBtn');
    if (homeBtn) homeBtn.classList.add('active');
  }
}

// ─── KPI toggle ───────────────────────────────────
function toggleKpiCards(showNested) {
  document.getElementById('mainKpiContainer').style.display = showNested ? 'none'  : 'block';
  document.getElementById('subKpiContainer').style.display  = showNested ? 'block' : 'none';
}

// ═══════════════════════════════════════════════════
//  JURISDICTION HELPERS
//  Reads the user's assigned area and stores it in
//  localStorage so enrollment.html (opened in a new
//  tab) can read it and lock its dropdowns.
// ═══════════════════════════════════════════════════

/**
 * Parse extra markazs from the user's scope_value field (Col L).
 * The admin sets scope_type = "Markaz" and scope_value as a
 * comma-separated list of extra markaz names beyond their primary one.
 * e.g.  "MARKAZ SHAH SADAR DIN, MARKAZ FATEHPUR"
 *
 * Returns [] if scope_type is not "Markaz" or value is empty.
 */
function parseExtraMarkazs(scopeType, scopeValue) {
  if (!scopeType || String(scopeType).trim().toLowerCase() !== 'markaz') return [];
  if (!scopeValue) return [];
  return String(scopeValue)
    .split(',')
    .map(s => s.trim())
    .filter(Boolean);
}

/**
 * Build the jurisdiction object from the logged-in user and
 * save it to localStorage so enrollment.html can read it.
 */
function saveJurisdiction(user) {
  // Admin users get no jurisdiction lock — clear any old entry and return
  if (String(user.role).toLowerCase() === 'admin') {
    try { localStorage.removeItem('AEO_JURISDICTION'); } catch (e) {}
    return;
  }
  const jur = {
    role:         user.role        || 'user',
    district:     user.district    || '',
    tehsil:       user.tehsil      || '',
    markaz:       user.markaz      || '',
    extraMarkazs: parseExtraMarkazs(user.scope_type, user.scope_value),
  };
  try {
    localStorage.setItem('AEO_JURISDICTION', JSON.stringify(jur));
  } catch (e) {
    console.warn('Could not save jurisdiction:', e);
  }
}
/**
 * Clear jurisdiction on logout so the next user starts clean.
 */
function clearJurisdiction() {
  try { localStorage.removeItem('AEO_JURISDICTION'); } catch (e) {}
}

// ─── Auth gate — decides which of loginView/appWrapper to show ────
// Called from every path that resolves the login state: fresh login,
// a verified restored session, or "no/invalid session → show login".
// Clears the anti-flash safety timer (index.html) since a real
// decision has now been made.
function revealAuthGate(viewId) {
  clearTimeout(window._authGateSafetyTimer);
  const loader = document.getElementById('authGateLoader');
  if (loader) loader.remove();
  document.getElementById('loginView').style.display  = viewId === 'loginView'  ? 'flex'  : 'none';
  document.getElementById('appWrapper').style.display = viewId === 'appWrapper' ? 'block' : 'none';
}

// ─── Login ────────────────────────────────────────
function doLogin() {
  const btn  = document.getElementById('loginBtn');
  const cnic = document.getElementById('cnic').value.trim();
  const pass = document.getElementById('pass').value.trim();
  if (!cnic || !pass) return;

  btn.disabled = true;
  btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Logging in…';

  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false;
      btn.innerHTML = '<i class="bi bi-box-arrow-in-right"></i> Secure Login';
      if (res.success) {
        localStorage.setItem(CONFIG.SESSION_KEY, JSON.stringify(res));
        enterApp(res);
      } else {
        showToast(res.message, false);
      }
    })
    .login(cnic, pass);
}

// ─── Enter app — shared by fresh login and session restore ────────
function enterApp(user) {
  currentUser = user;
  if (typeof peprisAdminGate === 'function') peprisAdminGate();   // PEPRIS toolbar button: admins only
  localStorage.setItem('userMarkaz', user.markaz || 'All');

  // ── Save jurisdiction so enrollment.html can read it ──────────
  saveJurisdiction(user);
  // ──────────────────────────────────────────────────────────────

  document.getElementById('userName').textContent       = user.name;
  document.getElementById('userMarkaz').textContent     = user.markaz || 'N/A';
  document.getElementById('dashMarkazName').textContent = user.markaz || 'All';
  document.getElementById('navAvatar').textContent      = user.name.substring(0, 2).toUpperCase();
  revealAuthGate('appWrapper');

  // ALWAYS set both branches: this button is plain DOM state, and its old
  // value must never leak across logins. Previously it was only ever set
  // to 'block' for admins, so when an admin logged in on a shared browser,
  // logged out, and a non-admin logged in next, the Admin Panel stayed
  // visible until a full page refresh (which restored the HTML default of
  // display:none). See also doLogout() and _refreshCurrentUserFromDb().
  document.getElementById('navAdminBtn').style.display =
    String(user.role).toLowerCase() === 'admin' ? 'block' : 'none';

  applyNonAeoLayout(user);
  loadKPIs();
  loadDashboardLinksApps();
  loadDashboardKpiCards();
  // Seat-entry gate popup removed on request — was checking on every
  // login/refresh and was no longer wanted.

  const startRoute = location.hash ? location.hash.slice(1) : 'home';
  // Replace — not push — the first history entry: it must BE the route the
  // user landed on. The old code always pushed '#home' underneath, so
  // pressing Back from a shared deep link first hopped to a phantom home
  // page instead of leaving the app.
  if (startRoute.startsWith('route:') && isNonAeoUser()) {
    history.replaceState({ route: 'home' }, '', '#home');
    // admin-configured card functions are not available to Dy DEO / DEO / CEO
  } else if (startRoute.startsWith('route:')) {
    // Admin-configured Dashboard Card opened via a fresh/new-tab hash —
    // run its function once; not added to the back/forward-aware
    // ROUTES map since the function name is arbitrary admin config,
    // not a fixed app route.
    history.replaceState({ route: 'home' }, '', '#' + startRoute);
    const fnName = decodeURIComponent(startRoute.slice(6));
    setTimeout(() => { if (typeof window[fnName] === 'function') window[fnName](); }, 300);
  } else if (startRoute !== 'home' && typeof ROUTES !== 'undefined' && ROUTES[startRoute]) {
    history.replaceState({ route: startRoute }, '', '#' + startRoute);
    navigateTo(startRoute, false); // URL is already correct — never push a duplicate
  } else {
    history.replaceState({ route: 'home' }, '', '#home');
  }
}

// ─── Restore session on page load ──────────────────
async function restoreSession() {
  const saved = localStorage.getItem(CONFIG.SESSION_KEY);
  if (!saved) { revealAuthGate('loginView'); return; }

  let user;
  try {
    user = JSON.parse(saved);
  } catch (e) {
    localStorage.removeItem(CONFIG.SESSION_KEY);
    revealAuthGate('loginView');
    return;
  }
  if (!user || !user.cnic) { revealAuthGate('loginView'); return; }

  // Verify the underlying Supabase auth session is actually still
  // valid before trusting the cached profile. Without this check, a
  // copy-pasted link/URL opened fresh, or a tab whose token expired in
  // the background, would keep showing whichever user's data happened
  // to be cached in this browser instead of asking for a fresh login.
  try {
    const { data: { session } } = await _sb.auth.getSession();
    if (!session) {
      localStorage.removeItem(CONFIG.SESSION_KEY);
      revealAuthGate('loginView');
      return;
    }
  } catch (e) {
    // If the check itself fails (offline, etc.) fall back to trusting
    // the cache rather than locking someone out over a network blip.
  }

  enterApp(user); // reveals appWrapper via revealAuthGate() inside enterApp()
  _refreshCurrentUserFromDb(user.id); // then quietly sync the profile with Supabase
}
document.addEventListener('DOMContentLoaded', restoreSession);

// ─── Cross-tab session sync ─────────────────────────
// localStorage is shared across every tab of the same browser, but
// without this, the tabs never actually knew about each other: logging
// out in one tab left every other open tab silently working with a
// session that no longer existed anywhere else, and switching accounts
// in one tab didn't update the others at all. The `storage` event only
// fires in tabs OTHER than the one that made the change, which is
// exactly what's needed here.
window.addEventListener('storage', (e) => {
  if (e.key !== CONFIG.SESSION_KEY) return;

  if (e.newValue === null) {
    // Another tab logged out.
    currentUser = null;
    if (typeof peprisAdminGate === 'function') peprisAdminGate();   // PEPRIS toolbar button: admins only
    revealAuthGate('loginView');
    if (typeof showToast === 'function') showToast('You were logged out in another tab.', false);
    return;
  }

  if (e.oldValue && e.newValue !== e.oldValue) {
    try {
      const oldUser = JSON.parse(e.oldValue);
      const newUser = JSON.parse(e.newValue);
      if (oldUser.id !== newUser.id) {
        // Another tab logged in as a different account — reload so
        // this tab picks up the correct session instead of continuing
        // to show whoever was here before.
        location.reload();
      }
    } catch (e2) { /* ignore parse errors */ }
  }
});

// The cached session snapshot can go stale the moment an admin edits this
// user's profile elsewhere (Markaz, Urdu fields, role, etc.) — without
// this, those edits silently wouldn't show up until the user manually
// logged out and back in. Runs silently in the background; failures are
// non-fatal since the cached snapshot from enterApp() above already works.
async function _refreshCurrentUserFromDb(userId) {
  if (!userId || typeof _sb === 'undefined') return;
  try {
    const { data, error } = await _sb.from('app_users').select('*').eq('id', userId).single();
    if (error || !data) return;
    currentUser = {
      ...currentUser,
      id: data.id, name: data.name, cnic: data.cnic, personal_no: data.personal_no,
      role: data.role, markaz: data.markaz_name, markaz_name: data.markaz_name,
      markaz_name_ur: data.markaz_name_ur, designation_ur: data.designation_ur,
      district: data.district, wing: data.wing, tehsil: data.tehsil,
      cell_no: data.cell_no, email: data.email, designation: data.designation,
      is_aeo: data.is_aeo !== false,
      scope_type: data.scope_type, scope_value: data.scope_value,
      access_type: data.access_type, email_was_generated: data.email_was_generated,
    };
    localStorage.setItem(CONFIG.SESSION_KEY, JSON.stringify(currentUser));
    localStorage.setItem('userMarkaz', currentUser.markaz || 'All');
    applyNonAeoLayout(currentUser);
    // Role can change server-side while the user is logged in (promoted
    // or demoted by an admin) — re-apply admin chrome from the FRESH role.
    document.getElementById('navAdminBtn').style.display =
      String(currentUser.role || '').toLowerCase() === 'admin' ? 'block' : 'none';
    // Same reasoning for the PEPRIS toolbar button (js/pepris-sync.js).
    if (typeof peprisAdminGate === 'function') peprisAdminGate();
  } catch (e) { /* non-fatal — cached snapshot already loaded the app */ }
}

// ─── Logout ───────────────────────────────────────
function doLogout() {
  currentUser = null;
  if (typeof peprisAdminGate === 'function') peprisAdminGate();   // PEPRIS toolbar button: admins only
  localStorage.removeItem('userMarkaz');
  localStorage.removeItem(CONFIG.SESSION_KEY);

  // Hide role-gated chrome immediately — it used to stay visible for the
  // NEXT user who logged in on the same browser (see enterApp).
  document.getElementById('navAdminBtn').style.display = 'none';

  // ── Clear jurisdiction on logout ───────────────
  clearJurisdiction();
  // ──────────────────────────────────────────────

  // ── Clear HR EMIS-mismatch cache (not covered by cache-service/perf-cache) ──
  window._hrEmisMismatchRows = null;
  // ──────────────────────────────────────────────

  // ── Clear user-scoped module caches (cross-account safety) ─────────
  // cache-service and perf-cache clear themselves via their own doLogout
  // hooks; these raw module caches do NOT. They hold the previous
  // user's fetched rows (e.g. an admin's jurisdiction-wide HR cache
  // stays warm) and would be served to the NEXT user logging in on the
  // same browser without a refetch — a data leak on shared computers.
  try {
    sheetDataCache     = {};  // core.js sheet rows
    filteredResults    = [];
    currentHeaders     = [];
    currentPage        = 1;
    hrSheetDataCache   = {};  // hr_view.js sheet rows
    hrStaffFullRows    = [];
    hrFilteredResults  = [];
    hrCurrentHeaders   = [];
    hrSchoolCache      = [];
    hrSubjectCache     = [];
    hrSubjectCacheLoaded = false;
    hrCurrentSheetView = 'Staff';
    hrCurrentPage      = 1;
    pubData            = [];  // public_schools.js
    pubHeaders         = [];
    pubFilteredCache   = [];
    pubDataLoaded      = false;
    pubSchoolHierarchy = [];
    privData           = [];  // private_schools.js
    privHeaders        = [];
    privFilteredCache  = [];
    privDataLoaded     = false;
    privSchoolHierarchy = [];
    _adminVerifyCache  = { userId: null, isAdmin: false, at: 0 }; // api.js admin-role TTL cache
  } catch (_e) { /* a missing global must never block logout */ }
  // ──────────────────────────────────────────────

  document.getElementById('pass').value = '';
  revealAuthGate('loginView');
  history.replaceState(null, '', location.pathname);
  showToast('Logged out successfully', true);
}

// ─── Load KPIs ────────────────────────────────────
function loadKPIs() {
  google.script.run
    .withSuccessHandler(res => {
      if (res.success) {
        document.getElementById('kpiGovt').textContent       = res.publicCount;
        document.getElementById('kpiPrivate').textContent    = res.privateCount;
        document.getElementById('kpiOutsourced').textContent = res.outsourcedCount;
        document.getElementById('kpiInactive').textContent   = res.inactiveCount;
      } else {
        ['kpiGovt','kpiPrivate','kpiOutsourced','kpiInactive'].forEach(id => {
          const el = document.getElementById(id);
          if (el) el.textContent = '—';
        });
        if (typeof showToast === 'function') showToast('Could not load summary counts: ' + (res.message || 'Unknown error'), 'error');
      }
    })
    .withFailureHandler(err => {
      ['kpiGovt','kpiPrivate','kpiOutsourced','kpiInactive'].forEach(id => {
        const el = document.getElementById(id);
        if (el) el.textContent = '—';
      });
      if (typeof showToast === 'function') showToast('Failed to load summary counts: ' + (err && err.message ? err.message : 'Unknown error'), 'error');
    })
    .getSummaryCounts(currentUser);

  // Per-user summary of the schools in this user's jurisdiction (SED, PEF, PIEMA, Outsourced, Private, Academies)
  google.script.run
    .withSuccessHandler(r => {
      if (!r || !r.success) return;
      window._schoolSummary = r;
      const set = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
      set('kpiPef', r.pef); set('kpiPiema', r.piema);
      set('sumTotal', r.total); set('sumSed', r.sed); set('sumPef', r.pef); set('sumPiema', r.piema);
      set('sumOuts', r.outsourced); set('sumPrivS', r.privateSchools); set('sumAcad', r.academies);
    })
    .withFailureHandler(() => {
      ['kpiPef','kpiPiema'].forEach(id => { const el = document.getElementById(id); if (el) el.textContent = '—'; });
    })
    .getSchoolSummary(currentUser);
}

// ─── Excel helper (shared) ────────────────────────
function downloadExcel(headers, objRows, filename) {
  _triggerExcelDownload(headers, objRows, filename);
}

function _triggerExcelDownload(headers, objRows, filename) {
  try {
    const ws_data = [
      headers,
      ...objRows.map(row => headers.map(h => row[h] !== undefined ? row[h] : ''))
    ];
    if (typeof XLSX !== 'undefined') {
      const wb = XLSX.utils.book_new();
      const ws = XLSX.utils.aoa_to_sheet(ws_data);
      ws['!cols'] = headers.map((h) => ({
        wch: Math.min(
          Math.max(String(h).length, ...objRows.map(r => String(r[h] || '').length)) + 2,
          50
        )
      }));
      XLSX.utils.book_append_sheet(wb, ws, filename.substring(0, 31));
      XLSX.writeFile(wb, filename.replace(/[^a-zA-Z0-9_\-]/g, '_') + '.xlsx');
    } else {
      const csv = ws_data.map(row =>
        row.map(cell => '"' + String(cell || '').replace(/"/g, '""') + '"').join(',')
      ).join('\n');
      const blob = new Blob([csv], { type: 'text/csv' });
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = filename.replace(/[^a-zA-Z0-9_\-]/g, '_') + '.csv';
      a.click();
      URL.revokeObjectURL(a.href);
    }
  } catch (e) {
    alert('Download error: ' + e.message);
  }
}

function _showExportToast(msg) {
  const t = document.getElementById('exportToast');
  if (t) { document.getElementById('exportToastMsg').textContent = msg; t.style.display = 'flex'; }
}
function _hideExportToast() {
  const t = document.getElementById('exportToast');
  if (t) t.style.display = 'none';
}

// ═══════════════════════════════════════════════════
//  DYNAMIC SIDEBAR: LINKS & APPS
// ═══════════════════════════════════════════════════
function loadDashboardLinksApps() {
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) {
        renderImportantLinks([]);
        renderOfficialApps([]);
        renderTeamApps([]);
        return;
      }
      renderImportantLinks(res.importantLinks || []);
      renderOfficialApps(res.officialApps    || []);
      renderTeamApps(res.teamApps            || []);
    })
    .withFailureHandler(() => {
      renderImportantLinks([]);
      renderOfficialApps([]);
      renderTeamApps([]);
    })
    .getLinksAndApps();
}

function renderImportantLinks(links) {
  const el = document.getElementById('dynamicLinksList');
  if (!el) return;
  if (!links.length) {
    el.innerHTML = '<div style="font-size:.78rem;color:var(--t3);padding:6px 0">No links configured. Admin can add via Admin Panel → Links &amp; Apps Manager.</div>';
    return;
  }
  el.innerHTML = links.map(l => `
    <a href="${escHtml(l.url)}" class="link-item" target="_blank">
      <i class="bi bi-link-45deg"></i> ${escHtml(l.name)}
    </a>`).join('');
}

function renderOfficialApps(apps) {
  const el = document.getElementById('dynamicOfficialApps');
  if (!el) return;
  if (!apps.length) {
    el.innerHTML = '<div style="grid-column:1/-1;font-size:.78rem;color:var(--t3);padding:6px 0">No official apps configured.</div>';
    return;
  }
  el.innerHTML = apps.map(a => `
    <a href="${escHtml(a.url)}" class="app-card" target="_blank">
      <i class="bi bi-grid-fill"></i>
      <span class="app-name">${escHtml(a.name)}</span>
      <span class="app-badge badge-official">Official</span>
    </a>`).join('');
}

function renderTeamApps(apps) {
  const el = document.getElementById('dynamicTeamApps');
  if (!el) return;
  if (!apps.length) {
    el.innerHTML = '<div style="grid-column:1/-1;font-size:.78rem;color:var(--t3);padding:6px 0">No team apps configured.</div>';
    return;
  }
  el.innerHTML = apps.map(a => `
    <a href="${escHtml(a.url)}" class="app-card" target="_blank">
      <i class="bi bi-stars" style="color:var(--teal)"></i>
      <span class="app-name">${escHtml(a.name)}</span>
      <span class="app-badge badge-team">Team</span>
    </a>`).join('');
}

function escHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

// ═══════════════════════════════════════════════════
//  DYNAMIC KPI / MODULE CARDS — reusable across every module
// ═══════════════════════════════════════════════════
//  Same "KPI Card Settings" system that originally only powered the
//  main Dashboard's Quick Access section, now generalized so any
//  module page can show its own admin-configured card set. Each card
//  is tagged with a `Module` key ('dashboard' | 'tools' | 'hr' |
//  'public_schools' | 'private_schools' …) in the Admin
//  Panel; this loader fetches only the cards for the requested module
//  and renders them into that module's own grid/section elements.
//
//  Cards saved before the Module field existed have module=null on
//  the backend, which getKpiCards() treats as 'dashboard' — so old
//  Dashboard cards keep working unchanged.
function loadKpiCardsForModule(moduleKey, gridId, sectionId) {
  const grid    = document.getElementById(gridId);
  const section = document.getElementById(sectionId);
  if (!grid || !section) return;
  // Dy DEO / DEO / CEO only get School Management — no Quick Access cards.
  if (moduleKey === 'dashboard' && isNonAeoUser()) { section.style.display = 'none'; return; }

  google.script.run
    .withSuccessHandler(res => {
      if (!res.success || !res.data || !res.data.length) {
        section.style.display = 'none';
        return;
      }
      const visible = res.data.filter(_kpiCardVisibleToCurrentUser);
      if (!visible.length) {
        section.style.display = 'none';
        return;
      }
      renderKpiCardsInto(visible, gridId, sectionId);
    })
    .withFailureHandler(() => {
      section.style.display = 'none';
    })
    .getKpiCards(moduleKey);
}

// Back-compat wrapper: the main Dashboard call site (and Admin Panel's
// save/delete handlers) still call loadDashboardKpiCards() by name.
function loadDashboardKpiCards() {
  loadKpiCardsForModule('dashboard', 'dynamicKpiGrid', 'dynamicKpiSection');
}

// A card with Scope Type "All" (or none set) shows to everyone, as
// before. A card scoped to District/Wing/Tehsil/Markaz only shows to
// users whose OWN jurisdiction matches — and now matches the FULL
// hierarchy chain the admin picked (e.g. a Markaz-level card checks
// District AND Wing AND Tehsil AND Markaz, not just the leaf value),
// via the Scope District/Wing/Tehsil/Markaz columns. Cards saved
// before that hierarchy existed fall back to the legacy single
// Scope Type + Scope Value check. Admins always see every card
// regardless of scope, same as their access elsewhere in the portal.
// Generic "does this item's visibility scope match the current user's
// own jurisdiction" check — shared by KPI Cards, Links & Apps, and
// Tools Manager so all three behave identically. `item` just needs
// Scope Type / Scope District / Scope Wing / Scope Tehsil / Scope
// Markaz (and, for old KPI rows saved before the hierarchy existed,
// a legacy single Scope Value).
function _isScopedItemVisibleToCurrentUser(item) {
  const type = item['Scope Type'] || 'All';
  if (type === 'All' || !type) return true;
  if (currentUser && String(currentUser.role).toLowerCase() === 'admin') return true;
  if (!currentUser) return true;

  const fieldByType = { District: 'district', Wing: 'wing', Tehsil: 'tehsil', Markaz: 'markaz' };
  const hierarchy = [
    ['District', item['Scope District']],
    ['Wing',     item['Scope Wing']],
    ['Tehsil',   item['Scope Tehsil']],
    ['Markaz',   item['Scope Markaz']],
  ].filter(([, v]) => v);

  if (hierarchy.length) {
    return hierarchy.every(([lvl, val]) => (currentUser[fieldByType[lvl]] || '') === val);
  }

  // Legacy single-field row (no hierarchy columns saved)
  const value = item['Scope Value'] || '';
  if (!value) return true; // misconfigured (scope picked but no value) — don't hide from everyone
  const field = fieldByType[type];
  if (!field) return true;
  return (currentUser[field] || '') === value;
}

function _kpiCardVisibleToCurrentUser(card) { return _isScopedItemVisibleToCurrentUser(card); }

const KPI_CARD_COLOR_VAR = {
  brand: 'var(--brand)', ok: 'var(--ok)', bad: 'var(--bad)',
  warn: 'var(--warn)', purple: 'var(--purple)', teal: 'var(--teal)',
  accent: 'var(--accent)'
};

function renderKpiCardsInto(cards, gridId, sectionId) {
  const grid    = document.getElementById(gridId);
  const section = document.getElementById(sectionId);
  if (!grid || !section) return;

  const sorted = [...cards].sort((a, b) =>
    (parseInt(a['Display Order']) || 99) - (parseInt(b['Display Order']) || 99)
  );

  grid.innerHTML = sorted.map(c => {
    const color   = KPI_CARD_COLOR_VAR[c['Card Color']] || 'var(--accent)';
    const icon    = c['Card Icon'] || 'grid-fill';
    const title   = escHtml(c['Card Title'] || '');
    const desc    = escHtml(c['Card Description'] || '');
    const aType   = c['Action Type'] || 'module';
    const aVal    = c['Action Value'] || '';
    const safeVal = String(aVal).replace(/'/g, "\\'");     // for embedding inside onclick="...'...'..."
    const hrefVal = String(aVal).replace(/"/g, '&quot;');   // for embedding inside href="..."

    const isUrl = aType === 'url';
    const href = isUrl ? hrefVal : `#route:${encodeURIComponent(aVal)}`;
    const extraAttrs = isUrl ? `target="_blank" rel="noopener"` : `onclick="if (typeof window['${safeVal}'] === 'function') { window['${safeVal}'](); } else { showToast('Module not available: ${safeVal}', false); } return false;"`;

    return `
      <a class="module-card" style="border-top-color:${color}" href="${href}" ${extraAttrs}>
        <i class="bi bi-${icon} mc-icon" style="color:${color}"></i>
        <div class="mc-title">${title}</div>
        <div class="mc-desc">${desc}</div>
        <div class="mc-arrow" style="color:${color}">
          <i class="bi bi-arrow-right-circle-fill"></i> Open
        </div>
      </a>`;
  }).join('');

  section.style.display = 'block';
}

// ═══════════════════════════════════════════════
//  TOOLS VIEW
// ═══════════════════════════════════════════════
function openToolsView() {
  switchGlobalTab('toolsView', null);
  if (typeof loadKpiCardsForModule === 'function') {
    loadKpiCardsForModule('tools', 'toolsKpiGrid', 'toolsKpiSection');
  }
  document.getElementById('toolsUserContainer').innerHTML = `
    <div style="grid-column:1/-1;padding:40px;text-align:center;color:var(--t3)">
      <span class="spinner-border"></span> Fetching tools...
    </div>`;

  google.script.run.withSuccessHandler(res => {
    const container = document.getElementById('toolsUserContainer');
    if (!res.success) {
      container.innerHTML = `<div style="grid-column:1/-1;color:var(--bad)">Error: ${res.message}</div>`;
      return;
    }
    if (!res.tools || res.tools.length === 0) {
      container.innerHTML = `
        <div style="grid-column:1/-1;padding:40px;text-align:center;color:var(--t3);
                    background:var(--s0);border-radius:var(--r2);border:1px solid var(--b0);">
          <i class="bi bi-box" style="font-size:2rem;display:block;margin-bottom:10px;"></i>
          No tools available yet. Admins can add tools via the Admin Panel.
        </div>`;
      return;
    }
    container.innerHTML = res.tools.map(tool => `
      <a href="${escHtml(tool.url)}" class="tool-pg-card" target="_blank">
        <i class="bi bi-wrench-adjustable-circle-fill"></i>
        <div class="t-name">${escHtml(tool.name)}</div>
        <div class="t-arrow">Launch Tool <i class="bi bi-arrow-right"></i></div>
      </a>
    `).join('');
  }).getToolsUser();
}

// ═══════════════════════════════════════════════════════════════════
//  NON-AEO OFFICERS (Dy DEO / DEO / CEO)
//  app_users.is_aeo is false for these designations. They only get the
//  School General Data Management card — every AEO-related module
//  (Staff Statement, Tools, Performas, Inspection Allowance, Visit Planner,
//  FUND/NSB) is hidden here, blocked in the router, and (for visit planner,
//  inspection allowance, NSB/FUND, performance certificates, budget prep)
//  also blocked server-side by the "aeo_only_module" RLS policies.
//  Admins are never restricted.
// ═══════════════════════════════════════════════════════════════════
function isNonAeoUser(u) {
  u = u || (typeof currentUser !== 'undefined' ? currentUser : null);
  return !!u && String(u.role).toLowerCase() !== 'admin' && u.is_aeo === false;
}
function _nonAeoRouteAllowed(routeKey) {
  return routeKey === 'home' || routeKey === 'profile' || routeKey === 'school-data' ||
         routeKey.startsWith('public-') || routeKey.startsWith('private-');
}
function applyNonAeoLayout(u) {
  const restricted = isNonAeoUser(u);
  document.querySelectorAll('[data-aeo-only]').forEach(el => { el.style.display = restricted ? 'none' : ''; });
  const quick = document.getElementById('dynamicKpiSection');
  if (restricted && quick) { quick.style.display = 'none'; quick.dataset.nonAeoHidden = '1'; }
}

// ═══════════════════════════════════════════════════════════════════
//  ROUTER — hash-based navigation
// ═══════════════════════════════════════════════════════════════════
const ROUTES = {
  home:                () => switchGlobalTab('homeView', document.getElementById('navHomeBtn')),
  admin:               () => { if (typeof _rawOpenAdmin   === 'function') _rawOpenAdmin();          },
  tools:               () => { if (typeof _rawOpenTools   === 'function') _rawOpenTools();          },
  hr:                  () => { if (typeof _rawOpenHr      === 'function') _rawOpenHr();             },
  profile:             () => { switchGlobalTab('homeView', document.getElementById('navHomeBtn')); if (typeof openMyProfileModal === 'function') openMyProfileModal(); },
  'public-Public':     () => { if (typeof _rawOpenPublic  === 'function') _rawOpenPublic('Public'); },
  'public-OutSourced': () => { if (typeof _rawOpenPublic  === 'function') _rawOpenPublic('Out Sourced School'); },
  'public-PEF':        () => { if (typeof _rawOpenPublic  === 'function') _rawOpenPublic('PEF'); },
  'public-PIEMA':      () => { if (typeof _rawOpenPublic  === 'function') _rawOpenPublic('PIEMA'); },
  'private-Private':   () => { if (typeof _rawOpenPrivate === 'function') _rawOpenPrivate('Private'); },
  'private-Inactive':  () => { if (typeof _rawOpenPrivate === 'function') _rawOpenPrivate('Inactive'); },
  'school-data':        () => { if (typeof toggleKpiCards === 'function') toggleKpiCards(true); },
  'inspection-allowance': () => { if (typeof _rawOpenIa === 'function') _rawOpenIa(); },
};

// HR sub-sheets (Staff, Awaiting Posting, Retirements, Transfers, …)
// and the two Seat Management categories all open the HR module first,
// then land on the specific sheet — same two-step whether it's a
// same-tab click, Back/Forward, or a hash URL loaded fresh in a new
// tab. Built from the same sheet names hr_view.js already uses, so
// there's one list to keep in sync, not two.
const HR_SUB_SHEETS = [
  'Staff', 'AwaitingPosting', 'TemporaryDuty', 'Retirement', 'Resignation',
  'Deceased', 'Termination', 'ContractEnded', 'Transfer_History',
  'Promotions_History', 'TD_History', 'AwaitingPosting_History', 'Deleted_Archive',
];
HR_SUB_SHEETS.forEach(sheet => {
  ROUTES['hr-' + sheet] = () => {
    if (typeof _rawOpenHr === 'function') _rawOpenHr();
    if (typeof hrGoToSheet === 'function') hrGoToSheet(sheet);
  };
});
// Inspection Allowance sub-tabs
ROUTES['hr-seats-teaching'] = () => { if (typeof openSeatManagement === 'function') openSeatManagement('teaching'); };
ROUTES['hr-seats-non_teaching'] = () => { if (typeof openSeatManagement === 'function') openSeatManagement('non_teaching'); };

const IA_SUB_TABS = { 'inspection-allowance-my-bill': 'myBill', 'inspection-allowance-performance': 'performance', 'inspection-allowance-budgetprep': 'budgetprep', 'inspection-allowance-aeobill': 'aeobill' };
Object.entries(IA_SUB_TABS).forEach(([routeKey, tabKey]) => {
  ROUTES[routeKey] = () => {
    if (typeof _rawOpenIa === 'function') _rawOpenIa();
    if (typeof iaSwitchTab === 'function') iaSwitchTab(tabKey);
  };
});

// Admin Panel sub-tabs
const ADMIN_SUB_TABS = {
  'admin-kpi':     { tab: 'kpi',     btnId: 'tabKpi' },
  'admin-general': { tab: 'general', btnId: 'tabGeneral' },
  'admin-ia':      { tab: 'ia',      btnId: 'tabIA' },
  'admin-links':   { tab: 'links',   btnId: 'tabLinks' },
  'admin-tools':   { tab: 'tools',   btnId: 'tabTools' },
  'admin-users':   { tab: 'users',   btnId: 'tabUsers' },
};
Object.entries(ADMIN_SUB_TABS).forEach(([routeKey, cfg]) => {
  ROUTES[routeKey] = () => {
    if (typeof _rawOpenAdmin === 'function') _rawOpenAdmin();
    if (typeof switchAdminTab === 'function') switchAdminTab(cfg.tab, document.getElementById(cfg.btnId));
  };
});

let _navInFlight = false;

function navigateTo(routeKey, push = true) {
  if (isNonAeoUser() && !_nonAeoRouteAllowed(routeKey)) { routeKey = 'home'; }
  const fn = ROUTES[routeKey];
  if (!fn) return;
  _navInFlight = true;
  try { fn(); } finally { _navInFlight = false; }
  if (push) history.pushState({ route: routeKey }, '', '#' + routeKey);
}

// Shared guard for top-nav/module-card anchors: a plain left-click
// still calls navigateTo() directly (unchanged, instant behavior);
// Ctrl/Cmd/Shift/middle-click are left to the browser's native
// "open in new tab" handling — the fresh tab resolves the same route
// from the hash on load via enterApp() below.
function topNavLinkClick(e, routeKey) {
  if (e.ctrlKey || e.metaKey || e.shiftKey || e.button === 1) return true;
  e.preventDefault();
  navigateTo(routeKey);
  return false;
}

// ── Edit-form modals in browser history ─────────────────────────────
// Opening a school edit form pushes a {modal} history entry; pressing
// Back then CLOSES the form (site-like behaviour) instead of dumping the
// user out of the module with a half-filled form. Closing the form any
// other way (Save / Cancel / X) pops that entry via history.back(), so
// Back never feels "dead". _formModalNeedsPop prevents the popstate-driven
// close from triggering a second history.back().
window._formModalNeedsPop = false;
let _formModalDepth = 0;
function formModalOpened(key) {
  _formModalDepth++;
  window._formModalNeedsPop = true;
  try { history.pushState({ modal: key }, '', location.href); } catch (e) {}
}
function formModalClosedViaUi() {
  if (_formModalDepth > 0) _formModalDepth--;
  if (window._formModalNeedsPop) {
    window._formModalNeedsPop = false;
    try { history.back(); } catch (e) {}
  }
}
function closeOpenFormModals() {
  try { if (typeof pubModal  !== 'undefined' && pubModal)  pubModal.hide();  } catch (e) {}
  try { if (typeof privModal !== 'undefined' && privModal) privModal.hide(); } catch (e) {}
}

window.addEventListener('popstate', e => {
  if (!e.state || e.state.page === 'login') {
    if (currentUser) {
      currentUser = null;
      if (typeof peprisAdminGate === 'function') peprisAdminGate();   // PEPRIS toolbar button: admins only
      document.getElementById('appWrapper').style.display = 'none';
      document.getElementById('loginView').style.display  = 'flex';
    }
    return;
  }
  if (!currentUser) return;
  // A {modal} history entry means the user pressed Back while an edit
  // form was open: just close the form and stay on the current module.
  if (e.state.modal) {
    _formModalDepth = Math.max(0, _formModalDepth - 1);
    window._formModalNeedsPop = false;
    closeOpenFormModals();
    return;
  }
  const routeKey = e.state.route || 'home';
  navigateTo(routeKey, false);
});

// ── GENERIC MODULE ROUTING (applies to every current AND future
//    module with zero extra JS) ───────────────────────────────────
// Convention: any nav element just needs href="#some-key" plus
// data-route="some-key" — its EXISTING onclick/behavior is left
// completely untouched. Two things then happen automatically:
//
// 1) A capture-phase delegated listener (runs before the element's
//    own onclick) updates the URL hash via pushState on a plain
//    left-click, then lets the element's own onclick run as normal —
//    it never touches which function gets called, only the URL.
//    Ctrl/Cmd/Shift/middle-click are left alone so the browser's
//    native "open in new tab" fires exactly like any ordinary link.
// 2) On boot, every data-route element not already covered by a
//    hand-written ROUTES entry gets one auto-generated that simply
//    re-clicks that same element — so a fresh tab/refresh landing on
//    that hash reruns the exact same code path a real click would.
//
// Net effect: adding multi-tab support to a brand-new module is just
// adding href+data-route to its button in HTML — no JS route to
// write, no risk of the route drifting out of sync with the button.
document.addEventListener('click', e => {
  const el = e.target.closest('[data-route]');
  if (!el) return;
  if (e.ctrlKey || e.metaKey || e.shiftKey || e.button === 1) return; // native new-tab handling
  const key = el.dataset.route;
  if (el.tagName === 'A' && el.getAttribute('href')) e.preventDefault();
  if (!_navInFlight) history.pushState({ route: key }, '', '#' + key);
}, true);

function _autoRegisterDataRoutes() {
  document.querySelectorAll('[data-route]').forEach(el => {
    const key = el.dataset.route;
    if (!key || ROUTES[key]) return; // hand-written routes always win
    ROUTES[key] = () => {
      const prev = _navInFlight;
      _navInFlight = true;
      try { el.click(); } finally { _navInFlight = prev; }
    };
  });
}
window.addEventListener('load', _autoRegisterDataRoutes);

let _rawOpenPublic  = null;
let _rawOpenPrivate = null;
let _rawOpenHr      = null;
let _rawOpenAdmin   = null;
let _rawOpenTools   = null;
let _rawOpenIa      = null;

function _installRouterWrappers() {
  _rawOpenPublic  = window.openPublicModule;
  _rawOpenPrivate = window.openPrivateModule;
  _rawOpenHr      = window.openHrModule;
  _rawOpenAdmin   = window.openAdminModule;
  _rawOpenTools   = window.openToolsView;
  _rawOpenIa      = window.openInspectionAllowanceView;

  if (typeof _rawOpenPublic === 'function') {
    window.openPublicModule = function(sheetName) {
      _rawOpenPublic(sheetName);
      if (!_navInFlight) {
        const key = (sheetName === 'Out Sourced School') ? 'public-OutSourced'
                  : (sheetName === 'PEF') ? 'public-PEF'
                  : (sheetName === 'PIEMA') ? 'public-PIEMA' : 'public-Public';
        history.pushState({ route: key }, '', '#' + key);
      }
    };
  }

  if (typeof _rawOpenPrivate === 'function') {
    window.openPrivateModule = function(sheetName) {
      _rawOpenPrivate(sheetName);
      if (!_navInFlight) {
        const key = (sheetName === 'Inactive') ? 'private-Inactive' : 'private-Private';
        history.pushState({ route: key }, '', '#' + key);
      }
    };
  }

  if (typeof _rawOpenHr === 'function') {
    window.openHrModule = function() {
      _rawOpenHr();
      if (!_navInFlight) history.pushState({ route: 'hr' }, '', '#hr');
    };
  }

  if (typeof _rawOpenAdmin === 'function') {
    window.openAdminModule = function() {
      _rawOpenAdmin();
      if (!_navInFlight) history.pushState({ route: 'admin' }, '', '#admin');
    };
  }

  if (typeof _rawOpenTools === 'function') {
    window.openToolsView = function() {
      _rawOpenTools();
      if (!_navInFlight) history.pushState({ route: 'tools' }, '', '#tools');
    };
  }

  if (typeof _rawOpenIa === 'function') {
    window.openInspectionAllowanceView = function() {
      _rawOpenIa();
      if (!_navInFlight) history.pushState({ route: 'inspection-allowance' }, '', '#inspection-allowance');
    };
  }

  const _rawToggleKpiCards = window.toggleKpiCards;
  if (typeof _rawToggleKpiCards === 'function') {
    window.toggleKpiCards = function(...args) {
      _rawToggleKpiCards(...args);
      if (!_navInFlight && args[0]) history.pushState({ route: 'school-data' }, '', '#school-data');
    };
  }

  const homeBtn = document.getElementById('navHomeBtn');
  if (homeBtn) {
    homeBtn.addEventListener('click', () => {
      if (!_navInFlight) history.pushState({ route: 'home' }, '', '#home');
    });
  }
}

window.addEventListener('load', _installRouterWrappers);
