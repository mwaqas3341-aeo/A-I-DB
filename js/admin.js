// ── Admin module JS ──
// ═══════════════════════════════════════════════
//  STATE
// ═══════════════════════════════════════════════
let userHeaders = [], userData = [];
let linksHeaders = [], linksData = [];
let toolsHeaders = [], toolsData = [];
let kpiCardsData  = [];
let jDropdowns   = { districts:[], tehsils:[], wings:[], markazes:[], schools:[], jMap:[] };
let jLoaded      = false;
let jSchoolsLoaded = false;   // tracks lazy-loaded "Schools" scope picker data

let userModalInst, deleteUserModalInst, linksModalInst, toolModalInst, deleteModalInst, kpiCardModalInst;
let pendingDeleteRow = null, pendingDeleteType = null;
let pendingDeleteUserRow = null;

const UH = {
  PERSONAL_NO: 'Personal No.',
  NAME:        'Name',
  MARKAZ:      'Markaz Name',
  MARKAZ_UR:   'Markaz Name (Urdu)',
  DESIGNATION: 'Designation',
  DESIGNATION_UR: 'Designation (Urdu)',
  CELL:        'Cell No',
  CNIC:        'CNIC',
  PASSWORD:    'Password',
  ROLE:        'Role',
  DISTRICT:    'District',
  WING:        'Wing',
  TEHSIL:      'Tehsil',
  SCOPE_TYPE:  'Scope Type',
  SCOPE_VALUE: 'Scope Value',
  ACCESS_TYPE: 'Access Type',
  EMAIL:       'Email',
  PAGE_NO:     'Page No',
  DDEO_CODE:   'DDEO Code',
  BPS_SCALE:   'BPS Scale',
  DY_OFFICE:   'Dy Office Detail',  // read-only, DB-generated — never sent on save
  RECEIVES_BUDGET_COPY: 'Receives Budget Copy',
  WHATSAPP_NO: 'WhatsApp No',
  WHATSAPP_ENABLED: 'WhatsApp Service',
};
const LA_COL = { LINK_NAME:0, LINK_URL:1, APP_NAME:2, APP_URL:3, APP_CATEGORY:4, LINK_CATEGORY:5 };

const KPI_COLOR_HEX = {
  brand:'#1a56db', ok:'#059669', bad:'#dc2626',
  warn:'#d97706', purple:'#7c3aed', teal:'#0d9488', accent:'#0ea5e9'
};

// ═══════════════════════════════════════════════
//  INIT
// ═══════════════════════════════════════════════
window.addEventListener('DOMContentLoaded', () => {
  userModalInst       = new bootstrap.Modal(document.getElementById('userModal'));
  deleteUserModalInst = new bootstrap.Modal(document.getElementById('deleteUserModal'));
  linksModalInst      = new bootstrap.Modal(document.getElementById('linksModal'));
  toolModalInst       = new bootstrap.Modal(document.getElementById('toolModal'));
  deleteModalInst     = new bootstrap.Modal(document.getElementById('deleteConfirmModal'));
  kpiCardModalInst    = new bootstrap.Modal(document.getElementById('kpiCardModal'));
  generalListModalInst = new bootstrap.Modal(document.getElementById('generalListModal'));

  // Generic delete handler (links / tools / kpi)
  document.getElementById('confirmDeleteBtn').addEventListener('click', () => {
    if (pendingDeleteRow === null) return;
    const btn = document.getElementById('confirmDeleteBtn');
    btn.disabled = true; btn.innerHTML = 'Deleting…';
    const done = res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-trash-fill"></i> Delete';
      deleteModalInst.hide();
      if (res.success) {
        showToast('Deleted.');
        if (pendingDeleteType === 'tools')      loadToolsTableAdmin();
        else if (pendingDeleteType === 'kpi')   { loadKpiCardsTable(); if (typeof loadDashboardKpiCards === 'function') loadDashboardKpiCards(); }
        else if (pendingDeleteType === 'designation_teaching' || pendingDeleteType === 'designation_non_teaching') {
          loadGeneralList(pendingDeleteType); if (typeof refreshDesignationOptions === 'function') refreshDesignationOptions();
        }
        else if (pendingDeleteType === 'category')    { loadGeneralList('category');    if (typeof refreshPrivateCategoryOptions === 'function') refreshPrivateCategoryOptions(); }
        else { loadLinksAppsTable(); if (typeof loadDashboardLinksApps === 'function') loadDashboardLinksApps(); }
      } else showToast(res.message || 'Delete failed.', false);
    };
    if (pendingDeleteType === 'tools')
      google.script.run.withSuccessHandler(done).deleteToolRow(pendingDeleteRow, currentUser);
    else if (pendingDeleteType === 'kpi')
      google.script.run.withSuccessHandler(done).deleteKpiCard(pendingDeleteRow, currentUser);
    else if (pendingDeleteType === 'designation_teaching' || pendingDeleteType === 'designation_non_teaching')
      google.script.run.withSuccessHandler(done).deleteDesignationRow(pendingDeleteRow, currentUser);
    else if (pendingDeleteType === 'category')
      google.script.run.withSuccessHandler(done).deleteCategoryRow(pendingDeleteRow, currentUser);
    else
      google.script.run.withSuccessHandler(done).deleteLinksAppsRow(pendingDeleteRow, currentUser);
  });

  // User delete confirm
  document.getElementById('confirmDeleteUserBtn').addEventListener('click', () => {
    if (!pendingDeleteUserRow) return;
    const btn = document.getElementById('confirmDeleteUserBtn');
    btn.disabled = true; btn.innerHTML = 'Deleting…';
    google.script.run
      .withSuccessHandler(res => {
        btn.disabled = false; btn.innerHTML = '<i class="bi bi-person-x-fill"></i> Delete User';
        deleteUserModalInst.hide();
        if (res.success) {
          showToast(res.message); loadUsers();
          if (typeof loadTehsilRepsAdmin === 'function') loadTehsilRepsAdmin();
        }
        else showToast((res && (res.message || res.error)) || 'Delete failed. Please try again.', false);
      })
      .withFailureHandler(err => {
        btn.disabled = false; btn.innerHTML = '<i class="bi bi-person-x-fill"></i> Delete User';
        showToast('Error: ' + ((err && err.message) || 'could not delete user'), false);
      })
      .deleteUser(pendingDeleteUserRow, currentUser);
  });
});

// ═══════════════════════════════════════════════
//  TAB SWITCHER
// ═══════════════════════════════════════════════
function switchAdminTab(tab, btn) {
  const placeholder = document.getElementById('adminNoTabSelected');
  if (placeholder) placeholder.style.display = 'none';
  document.getElementById('adminPanelUsers').style.display   = tab === 'users'   ? 'block' : 'none';
  document.getElementById('adminPanelLinks').style.display   = tab === 'links'   ? 'block' : 'none';
  document.getElementById('adminPanelTools').style.display   = tab === 'tools'   ? 'block' : 'none';
  document.getElementById('adminPanelKpi').style.display     = tab === 'kpi'     ? 'block' : 'none';
  document.getElementById('adminPanelGeneral').style.display = tab === 'general' ? 'block' : 'none';
  document.getElementById('adminPanelIA').style.display      = tab === 'ia'      ? 'block' : 'none';
  document.querySelectorAll('.admin-sub-tab').forEach(b => b.classList.remove('active-admin-tab'));
  if (btn) btn.classList.add('active-admin-tab');
  if (tab === 'users' && !usersLoadedOnce) { usersLoadedOnce = true; loadUsers(); }
  if (tab === 'links')   loadLinksAppsTable();
  if (tab === 'tools')   loadToolsTableAdmin();
  if (tab === 'kpi')     loadKpiCardsTable();
  if (tab === 'general') loadGeneralList('designation_teaching');
  if (tab === 'ia')      loadInspectionAllowanceAdmin();
}
let usersLoadedOnce = false;

// ═══════════════════════════════════════════════
//  INSPECTION ALLOWANCE MANAGEMENT — Tehsil Budget Config + TR assignments
// ═══════════════════════════════════════════════
function loadInspectionAllowanceAdmin() {
  loadTehsilBudgetConfig();
  loadTehsilRepsAdmin();
}

function loadTehsilBudgetConfig() {
  const tbody = document.getElementById('budgetConfigTBody');
  tbody.innerHTML = '<tr><td colspan="4" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { tbody.innerHTML = `<tr><td colspan="4" style="padding:14px;color:var(--bad)">${_spEsc(res.message) || 'Load failed.'}</td></tr>`; return; }
      if (!res.data.length) { tbody.innerHTML = '<tr><td colspan="4" style="padding:14px;color:var(--t3)">No tehsil/wing combinations found yet.</td></tr>'; return; }
      tbody.innerHTML = res.data.map(row => {
        const isCollective = row.budget_type === 'collective';
        const changed = row.updated_at ? new Date(row.updated_at).toLocaleDateString() : '—';
        return `<tr>
          <td style="padding:8px;font-weight:600">${_spEsc(row.tehsil)}</td>
          <td style="padding:8px">${_spEsc(row.wing)}</td>
          <td style="padding:8px">
            <select style="height:34px;border:1px solid var(--b0);border-radius:6px;padding:0 8px;font-size:.82rem"
              onchange="setTehsilBudgetTypeAdmin('${_jsAttr(row.tehsil)}', '${_jsAttr(row.wing)}', this.value)">
              <option value="individual" ${!isCollective ? 'selected' : ''}>Individual (self-serve)</option>
              <option value="collective" ${isCollective ? 'selected' : ''}>Collective (TR-prepared)</option>
            </select>
          </td>
          <td style="padding:8px;color:var(--t3);font-size:.8rem">${changed}</td>
        </tr>`;
      }).join('');
    })
    .withFailureHandler(err => { tbody.innerHTML = `<tr><td colspan="4" style="padding:14px;color:var(--bad)">Error: ${_spEsc(err.message)}</td></tr>`; })
    .listTehsilBudgetConfig();
}

function setTehsilBudgetTypeAdmin(tehsil, wing, type) {
  google.script.run
    .withSuccessHandler(res => {
      if (res.success) showToast(`${tehsil} / ${wing} set to ${type === 'collective' ? 'Collective' : 'Individual'}.`);
      else { showToast(res.message || 'Update failed.', false); loadTehsilBudgetConfig(); }
    })
    .withFailureHandler(err => { showToast('Error: ' + err.message, false); loadTehsilBudgetConfig(); })
    .setTehsilBudgetType({ tehsil, wing, type });
}

function loadTehsilRepsAdmin() {
  const tbody = document.getElementById('tehsilRepsTBody');
  tbody.innerHTML = '<tr><td colspan="6" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { tbody.innerHTML = `<tr><td colspan="6" style="padding:14px;color:var(--bad)">${_spEsc(res.message) || 'Load failed.'}</td></tr>`; return; }
      if (!res.data.length) { tbody.innerHTML = '<tr><td colspan="6" style="padding:14px;color:var(--t3)">No Tehsil Representatives assigned yet — use the "Is this person a Tehsil Representative?" toggle in User Management.</td></tr>'; return; }
      tbody.innerHTML = res.data.map(row => `
        <tr>
          <td style="padding:8px">${_spEsc(row.app_users?.name) || '—'}</td>
          <td style="padding:8px">${_spEsc(row.app_users?.personal_no) || '—'}</td>
          <td style="padding:8px">${_spEsc(row.tehsil)}</td>
          <td style="padding:8px">${_spEsc(row.wing)}</td>
          <td style="padding:8px;color:var(--t3);font-size:.8rem">${row.assigned_at ? new Date(row.assigned_at).toLocaleDateString() : '—'}</td>
          <td style="padding:8px"><button class="btn-icon-del" onclick="removeTehsilRepAdmin(${row.id})" title="Remove"><i class="bi bi-trash3-fill"></i></button></td>
        </tr>`).join('');
    })
    .withFailureHandler(err => { tbody.innerHTML = `<tr><td colspan="6" style="padding:14px;color:var(--bad)">Error: ${_spEsc(err.message)}</td></tr>`; })
    .listTehsilReps();
}

function removeTehsilRepAdmin(id) {
  google.script.run
    .withSuccessHandler(res => {
      if (res.success) { showToast('Tehsil Representative removed.'); loadTehsilRepsAdmin(); }
      else showToast(res.message || 'Remove failed.', false);
    })
    .withFailureHandler(err => showToast('Error: ' + err.message, false))
    .removeTehsilRep({ id });
}

// ═══════════════════════════════════════════════
//  GENERAL MANAGEMENT — Staff Designations & Private School Categories
// ═══════════════════════════════════════════════
// Both are just an admin-managed name list (Name + Display Order +
// Active) — same shape, same CRUD, just a different backend table —
// so one set of functions backs both instead of duplicating the panel.
const GENERAL_LIST_CONFIG = {
  designation_teaching: {
    label: 'Teaching Designation', getAdmin: 'getStaffDesignationsAdmin', save: 'saveDesignationRow', del: 'deleteDesignationRow',
    tbody: 'designationTeachingTBody', thead: 'designationTeachingTHead', searchCount: 'designationTeachingSearchCount',
    category: 'teaching',
  },
  designation_non_teaching: {
    label: 'Non-Teaching Designation', getAdmin: 'getStaffDesignationsAdmin', save: 'saveDesignationRow', del: 'deleteDesignationRow',
    tbody: 'designationNonTeachingTBody', thead: 'designationNonTeachingTHead', searchCount: 'designationNonTeachingSearchCount',
    category: 'non_teaching',
  },
  category: {
    label: 'Category', getAdmin: 'getPrivateCategoriesAdmin', save: 'saveCategoryRow', del: 'deleteCategoryRow',
    tbody: 'categoryTBody', thead: 'categoryTHead', searchCount: 'categorySearchCount',
  },
};
let generalListData = { designation_teaching: [], designation_non_teaching: [], category: [] };
let generalListLoaded = { designation_teaching: false, designation_non_teaching: false, category: false };

function switchGeneralTab(kind, btn) {
  document.getElementById('genPanelDesignationsTeaching').style.display    = kind === 'designation_teaching'     ? 'block' : 'none';
  document.getElementById('genPanelDesignationsNonTeaching').style.display = kind === 'designation_non_teaching' ? 'block' : 'none';
  document.getElementById('genPanelCategories').style.display              = kind === 'category'                ? 'block' : 'none';
  document.querySelectorAll('.general-sub-tab').forEach(b => b.classList.remove('active-admin-tab'));
  btn.classList.add('active-admin-tab');
  if (!generalListLoaded[kind]) loadGeneralList(kind);
}

function loadGeneralList(kind) {
  const cfg = GENERAL_LIST_CONFIG[kind];
  document.getElementById(cfg.tbody).innerHTML =
    '<tr><td colspan="4" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast(res.message || 'Load failed.', false); return; }
      generalListData[kind] = res.data;
      generalListLoaded[kind] = true;
      renderGeneralTable(kind, res.headers, res.data);
    })
    .withFailureHandler(err => showToast('Error: ' + err.message, false))
    [cfg.getAdmin](cfg.category ? { category: cfg.category } : undefined);
}

function renderGeneralTable(kind, headers, data) {
  const cfg = GENERAL_LIST_CONFIG[kind];
  const showOrderCol = kind === 'category';
  document.getElementById(cfg.thead).innerHTML =
    `<tr><th>Actions</th><th>Name</th>${showOrderCol ? '<th>Display Order</th>' : ''}<th>Active</th></tr>`;
  document.getElementById(cfg.tbody).innerHTML = data.map(row => `
    <tr>
      <td style="display:flex;gap:4px">
        <button class="tbl-btn btn-edit" style="border-color:#b45309;color:#b45309;background:#fffbeb"
          onclick="editGeneralListRow('${_jsAttr(kind)}','${_jsAttr(row._id)}')"><i class="bi bi-pencil"></i></button>
        <button class="tbl-btn" style="border-color:var(--bad);color:var(--bad);background:var(--bad-bg)"
          onclick="confirmDeleteGeneralRow('${_jsAttr(kind)}','${_jsAttr(row._id)}')"><i class="bi bi-trash"></i></button>
      </td>
      <td style="font-weight:700;color:var(--t1)">${escHtml(row['Name'])}</td>
      ${showOrderCol ? `<td>${row['Display Order']}</td>` : ''}
      <td>${row['Active'] === 'No'
        ? '<span style="color:var(--t3)">Hidden</span>'
        : '<span style="color:var(--ok)">Shown</span>'}</td>
    </tr>`).join('') || `<tr><td colspan="4" style="padding:20px;text-align:center;color:var(--t3)">No ${cfg.label.toLowerCase()}s yet.</td></tr>`;
}

function filterGeneralTable(kind, query) {
  const cfg = GENERAL_LIST_CONFIG[kind];
  const q = query.trim().toLowerCase();
  const countEl = document.getElementById(cfg.searchCount);
  const rows = document.querySelectorAll(`#${cfg.tbody} tr`);
  if (!q) { rows.forEach(tr => tr.style.display = ''); countEl.textContent = ''; return; }
  let visible = 0;
  rows.forEach(tr => {
    const show = tr.textContent.toLowerCase().includes(q);
    tr.style.display = show ? '' : 'none';
    if (show) visible++;
  });
  countEl.textContent = `${visible} of ${rows.length}`;
}

function openGeneralListModal(kind) {
  const cfg = GENERAL_LIST_CONFIG[kind];
  const isDesignation = kind !== 'category';
  document.getElementById('glModalTitle').textContent = `Add ${cfg.label}`;
  document.getElementById('glModalSub').textContent =
    kind === 'designation_teaching' ? 'Teaching Staff Designations Management' :
    kind === 'designation_non_teaching' ? 'Non Teaching Staff Designations Management' : 'Private School Categories';
  document.getElementById('gl_name').value  = '';
  document.getElementById('gl_order').value = '99';
  document.getElementById('gl_active').value = 'Yes';
  document.getElementById('gl_kind').value = kind;
  document.getElementById('gl_rowIndex').value = '';
  document.getElementById('gl_orderWrap').style.display = isDesignation ? 'none' : '';
  document.getElementById('gl_alphaNote').classList.toggle('hidden', !isDesignation);
  generalListModalInst.show();
}

function editGeneralListRow(kind, ri) {
  const cfg = GENERAL_LIST_CONFIG[kind];
  const isDesignation = kind !== 'category';
  const row = generalListData[kind].find(r => String(r._id) === String(ri));
  if (!row) return;
  document.getElementById('glModalTitle').textContent = `Edit ${cfg.label}`;
  document.getElementById('glModalSub').textContent =
    kind === 'designation_teaching' ? 'Teaching Staff Designations Management' :
    kind === 'designation_non_teaching' ? 'Non Teaching Staff Designations Management' : 'Private School Categories';
  document.getElementById('gl_name').value  = row['Name'] || '';
  document.getElementById('gl_order').value = row['Display Order'] || '99';
  document.getElementById('gl_active').value = row['Active'] || 'Yes';
  document.getElementById('gl_kind').value = kind;
  document.getElementById('gl_rowIndex').value = ri;
  document.getElementById('gl_orderWrap').style.display = isDesignation ? 'none' : '';
  document.getElementById('gl_alphaNote').classList.toggle('hidden', !isDesignation);
  generalListModalInst.show();
}

function submitGeneralListRow() {
  const kind = document.getElementById('gl_kind').value;
  const cfg  = GENERAL_LIST_CONFIG[kind];
  const name = document.getElementById('gl_name').value.trim();
  if (!name) { showToast('Name is required.', false); return; }

  const rowData = {
    'Name': name,
    'Display Order': document.getElementById('gl_order').value.trim() || '99',
    'Active': document.getElementById('gl_active').value,
  };
  // Category is fixed by which admin tab this modal was opened from —
  // Teaching Staff Designations Management always saves 'teaching',
  // Non Teaching Staff Designations Management always saves 'non_teaching'.
  if (cfg.category) rowData['Category'] = cfg.category;
  const ri  = document.getElementById('gl_rowIndex').value || null;
  const btn = document.getElementById('saveGeneralListBtn');
  btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Saving…';

  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save';
      if (res.success) {
        generalListModalInst.hide();
        showToast(res.message || 'Saved!');
        loadGeneralList(kind);
        // Keep the live forms in sync immediately — no page reload needed.
        if (kind.startsWith('designation') && typeof refreshDesignationOptions === 'function') refreshDesignationOptions();
        if (kind === 'category' && typeof refreshPrivateCategoryOptions === 'function') refreshPrivateCategoryOptions();
      } else showToast(res.message || 'Save failed.', false);
    })
    .withFailureHandler(err => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save';
      showToast('Error: ' + err.message, false);
    })
    [cfg.save](rowData, ri, currentUser);
}

function confirmDeleteGeneralRow(kind, ri) {
  pendingDeleteRow = ri;
  pendingDeleteType = kind; // 'designation_teaching' | 'designation_non_teaching' | 'category'
  deleteModalInst.show();
}

function openAdminModule() {
  // Role guard — defense in depth for #admin deep links and stale UI:
  // even if the Admin Panel nav button were somehow visible (it is now
  // explicitly hidden for non-admins in enterApp/doLogout), a non-admin
  // can never OPEN the panel. Server-side data remains protected by
  // RLS/gateway authorization regardless of this UI gate.
  if (typeof currentUser === 'undefined' || !currentUser ||
      String(currentUser.role || '').toLowerCase() !== 'admin') {
    if (typeof showToast === 'function') showToast('Admin access required.', false);
    if (typeof navigateTo === 'function') navigateTo('home');
    return;
  }
  switchGlobalTab('adminDataView', null);
  loadJurisdictionDropdowns();
}

// ═══════════════════════════════════════════════
//  JURISDICTION DROPDOWNS
// ═══════════════════════════════════════════════
function loadJurisdictionDropdowns(callback) {
  if (jLoaded) { if (callback) callback(); return; }
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast('Could not load jurisdiction data: ' + res.message, false); return; }
      jDropdowns = res;
      jDropdowns.schools = jDropdowns.schools || [];
      jLoaded    = true;
      populateStaticDropdowns();
      if (callback) callback();
    })
    .withFailureHandler(err => showToast('Jurisdiction load error: ' + err.message, false))
    .getJurisdictionDropdownData(currentUser);
}

function populateStaticDropdowns() {
  const setOptions = (id, items) => {
    const el = document.getElementById(id);
    if (!el) return;
    const existing = el.value;
    el.innerHTML = `<option value="">Select</option>` +
      items.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('');
    if (existing) el.value = existing;
  };
  setOptions('u_district', jDropdowns.districts);
  setOptions('u_tehsil',   jDropdowns.tehsils);
  setOptions('u_markaz',   jDropdowns.markazes);
}

function filterMarkazDropdown() {
  if (!jDropdowns || !jDropdowns.jMap) return;
  const selDistrict = document.getElementById('u_district').value;
  const selWing     = document.getElementById('u_wing').value;
  const selTehsil   = document.getElementById('u_tehsil').value;

  const filteredMap = jDropdowns.jMap.filter(item => {
    return (!selDistrict || item.district === selDistrict) &&
           (!selWing     || item.wing === selWing) &&
           (!selTehsil   || item.tehsil === selTehsil);
  });

  const validMarkazes = [...new Set(filteredMap.map(i => i.markaz))].sort();
  const markazEl      = document.getElementById('u_markaz');
  const currentVal    = markazEl.value;
  const optionsList   = (selDistrict || selWing || selTehsil) ? validMarkazes : jDropdowns.markazes;

  markazEl.innerHTML = '<option value="">Select Markaz</option>' +
    optionsList.map(m => `<option value="${_spEsc(m)}">${_spEsc(m)}</option>`).join('');
  if (optionsList.includes(currentVal)) markazEl.value = currentVal;
}

// ═══════════════════════════════════════════════
//  SCOPE VALUE UI – MULTI‑SELECT WITH FILTERING
// ═══════════════════════════════════════════════
function renderScopeValueUI(existingValue) {
  const type = document.getElementById('u_scope_type').value;
  const area = document.getElementById('scopeValueArea');
  const prev = document.getElementById('scopePreviewWrap');
  prev.style.display = 'none';
  area.innerHTML = '';

  // Get current user's primary jurisdiction (from the user being edited, or from currentUser if adding)
  const primary = {
    district: document.getElementById('u_district').value || (currentUser ? currentUser.district : ''),
    wing:     document.getElementById('u_wing').value || (currentUser ? currentUser.wing : ''),
    tehsil:   document.getElementById('u_tehsil').value || (currentUser ? currentUser.tehsil : ''),
    markaz:   document.getElementById('u_markaz').value || (currentUser ? currentUser.markaz : '')
  };

  // Helper: filter jMap based on primary location
  function filterMap(conditions) {
    return jDropdowns.jMap.filter(item => {
      return (!conditions.district || item.district === conditions.district) &&
             (!conditions.wing     || item.wing === conditions.wing) &&
             (!conditions.tehsil   || item.tehsil === conditions.tehsil) &&
             (!conditions.markaz   || item.markaz === conditions.markaz);
    });
  }

  // Helper: build tag input with filtered items (single-value tags —
  // used by Markaz / District scope types)
  function buildTagInput(items, placeholder, existing) {
    return `
      <div style="display:flex;gap:8px;margin-bottom:8px">
        <select id="scope_picker" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick ${placeholder} —</option>
          ${items.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('')}
        </select>
        <button type="button" onclick="addScopeTag('${placeholder}')"
          style="height:38px;padding:0 14px;background:var(--brand);color:#fff;border:none;border-radius:6px;font-size:.82rem;cursor:pointer">
          <i class="bi bi-plus-lg"></i> Add
        </button>
      </div>
      <div id="scope_tags" style="display:flex;flex-wrap:wrap;gap:6px;min-height:24px"></div>
      <input type="hidden" id="scope_value_hidden">
    `;
  }

  // Helper: build a THREE-select paired tag input — used by Tehsil
  // scope type. District narrows the Tehsil list; only Tehsil+Wing end
  // up in the stored value (District is just for filtering the pick).
  function buildDistrictFilteredTehsilInput(districts, wings) {
    return `
      <div style="display:flex;gap:8px;margin-bottom:8px">
        <select id="scope_tehsil_district" onchange="filterScopeTehsilOptions()" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick District —</option>
          ${districts.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('')}
        </select>
        <select id="scope_pair_primary" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick District first —</option>
        </select>
        <select id="scope_pair_secondary" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick Wing —</option>
          ${wings.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('')}
        </select>
        <button type="button" onclick="addScopePairTag()"
          style="height:38px;padding:0 14px;background:var(--brand);color:#fff;border:none;border-radius:6px;font-size:.82rem;cursor:pointer">
          <i class="bi bi-plus-lg"></i> Add
        </button>
      </div>
      <div id="scope_tags" style="display:flex;flex-wrap:wrap;gap:6px;min-height:24px"></div>
      <input type="hidden" id="scope_value_hidden">
    `;
  }

  // Helper: build a TWO-select paired tag input — used by Wing / Tehsil
  // scope types, which now store "Primary:Secondary" pairs (e.g.
  // "Layyah:M-EE" for Wing scope, "Kot Addu:W-EE" for Tehsil scope).
  function buildPairTagInput(primaryItems, secondaryItems, primaryLabel, secondaryLabel) {
    return `
      <div style="display:flex;gap:8px;margin-bottom:8px">
        <select id="scope_pair_primary" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick ${primaryLabel} —</option>
          ${primaryItems.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('')}
        </select>
        <select id="scope_pair_secondary" style="flex:1;height:38px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.85rem">
          <option value="">— Pick ${secondaryLabel} —</option>
          ${secondaryItems.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('')}
        </select>
        <button type="button" onclick="addScopePairTag()"
          style="height:38px;padding:0 14px;background:var(--brand);color:#fff;border:none;border-radius:6px;font-size:.82rem;cursor:pointer">
          <i class="bi bi-plus-lg"></i> Add
        </button>
      </div>
      <div id="scope_tags" style="display:flex;flex-wrap:wrap;gap:6px;min-height:24px"></div>
      <input type="hidden" id="scope_value_hidden">
    `;
  }

  if (type === 'Markaz') {
    // Filter markazes by primary wing & tehsil
    const filtered = filterMap({ wing: primary.wing, tehsil: primary.tehsil });
    const markazs = [...new Set(filtered.map(i => i.markaz).filter(Boolean))].sort();
    area.innerHTML = buildTagInput(markazs, 'markaz', existingValue);
    if (existingValue) {
      existingValue.split(',').map(s => s.trim()).filter(Boolean).forEach(v => _addScopeTag(v, 'markaz'));
    }

  } else if (type === 'Tehsil') {
    // Cascading: District (picked first) → Tehsil (filtered to that
    // district) → Wing. Only Tehsil+Wing are stored ("Tehsil:Wing"),
    // District is just there to narrow the pick since tehsil names can
    // repeat across districts.
    const wings = ['M-EE', 'W-EE', 'SE'];
    area.innerHTML = buildDistrictFilteredTehsilInput(jDropdowns.districts, wings);
    if (existingValue) {
      existingValue.split(',').map(s => s.trim()).filter(Boolean).forEach(pair => {
        const parts = pair.split(':').map(p => p.trim());
        if (parts.length === 2) _addScopePairTag(pair, `${parts[0]} → ${parts[1]}`);
      });
    }

  } else if (type === 'Wing') {
    // Paired: District + Wing — admin picks both per tag, can differ
    // from the user's own primary wing. Stored as "District:Wing".
    const wings = ['M-EE', 'W-EE', 'SE'];
    area.innerHTML = buildPairTagInput(jDropdowns.districts, wings, 'District', 'Wing');
    if (existingValue) {
      existingValue.split(',').map(s => s.trim()).filter(Boolean).forEach(pair => {
        const parts = pair.split(':').map(p => p.trim());
        if (parts.length === 2) _addScopePairTag(pair, `${parts[0]} → ${parts[1]}`);
      });
    }

  } else if (type === 'District') {
    // All districts – no filtering, full charge (all wings)
    area.innerHTML = buildTagInput(jDropdowns.districts, 'district', existingValue);
    if (existingValue) {
      existingValue.split(',').map(s => s.trim()).filter(Boolean).forEach(v => _addScopeTag(v, 'district'));
    }

  } else if (type === 'Schools') {
    // ★ Cascading picker: District → Wing → Tehsil → schools (EMIS / UID).
    // Nothing is fetched until a Tehsil is chosen, and then ONLY that tehsil's schools
    // are loaded (no more 38k-row download when "Schools" is selected).
    renderSchoolScopeUI(existingValue);
  }

  // Store the scope type for tag removal (single-value pickers only —
  // paired pickers use #scope_pair_primary/#scope_pair_secondary instead)
  if (type !== 'Schools') {
    const picker = document.getElementById('scope_picker');
    if (picker) picker.dataset.scopeType = type;
  }
}

// ── Tag management (single-value tags — Markaz / District) ───────
function _addScopeTag(value, type) {
  if (!value) return;
  const tags = document.getElementById('scope_tags');
  if (!tags || tags.querySelector(`[data-value="${value}"]`)) return;
  const d = document.createElement('div');
  d.className = 'markaz-tag'; // reuse same class
  d.setAttribute('data-value', value);
  d.innerHTML = `<i class="bi bi-geo-alt-fill"></i>${_spEsc(value)}<span class="rm" onclick="this.parentElement.remove();updateScopeValue()">×</span>`;
  tags.appendChild(d);
  updateScopeValue();
}

window.addScopeTag = function(type) {
  const picker = document.getElementById('scope_picker');
  if (!picker) return;
  const val = picker.value.trim();
  if (!val) return;
  _addScopeTag(val, type);
  picker.value = '';
};

// ── Tag management (paired tags — Wing / Tehsil) ──────────────────
// Stores raw value as "Primary:Secondary" (e.g. "Layyah:M-EE") while
// showing a friendlier "Layyah → M-EE" label in the tag itself.
function _addScopePairTag(rawValue, displayLabel) {
  if (!rawValue) return;
  const tags = document.getElementById('scope_tags');
  if (!tags || tags.querySelector(`[data-value="${rawValue}"]`)) return;
  const d = document.createElement('div');
  d.className = 'markaz-tag';
  d.setAttribute('data-value', rawValue);
  d.innerHTML = `<i class="bi bi-geo-alt-fill"></i>${_spEsc(displayLabel)}<span class="rm" onclick="this.parentElement.remove();updateScopeValue()">×</span>`;
  tags.appendChild(d);
  updateScopeValue();
}

// Narrows #scope_pair_primary (Tehsil) to the tehsils that belong to
// the district picked in #scope_tehsil_district — used only by the
// Tehsil scope-charge picker.
window.filterScopeTehsilOptions = function() {
  const districtEl = document.getElementById('scope_tehsil_district');
  const tehsilEl   = document.getElementById('scope_pair_primary');
  if (!districtEl || !tehsilEl || !jDropdowns || !jDropdowns.jMap) return;

  const selDistrict = districtEl.value;
  if (!selDistrict) {
    tehsilEl.innerHTML = '<option value="">— Pick District first —</option>';
    return;
  }
  const tehsils = [...new Set(
    jDropdowns.jMap.filter(i => i.district === selDistrict).map(i => i.tehsil)
  )].sort();

  tehsilEl.innerHTML = '<option value="">— Pick Tehsil —</option>' +
    tehsils.map(t => `<option value="${_spEsc(t)}">${_spEsc(t)}</option>`).join('');
};

window.addScopePairTag = function() {
  const primaryEl   = document.getElementById('scope_pair_primary');
  const secondaryEl = document.getElementById('scope_pair_secondary');
  if (!primaryEl || !secondaryEl) return;
  const primaryVal   = primaryEl.value.trim();
  const secondaryVal = secondaryEl.value.trim();
  if (!primaryVal || !secondaryVal) { showToast('Please select both values before adding.', false); return; }
  const rawValue     = `${primaryVal}:${secondaryVal}`;
  const displayLabel = `${primaryVal} → ${secondaryVal}`;
  _addScopePairTag(rawValue, displayLabel);
  primaryEl.value   = '';
  secondaryEl.value = '';
};

function updateScopeValue() {
  const tags  = document.querySelectorAll('#scope_tags [data-value]');
  const value = Array.from(tags).map(t => t.getAttribute('data-value')).join(', ');
  const h = document.getElementById('scope_value_hidden');
  if (h) h.value = value;
  updateScopePreview();
}

// ═══════════════════════════════════════════════
//  SCHOOLS SCOPE — cascading picker (District → Wing → Tehsil → EMIS)
// ═══════════════════════════════════════════════
let _schoolSel   = new Map();   // value (EMIS for Public, UID for Private) → { name, sheet }
let _schoolArea  = [];          // schools of the currently chosen District/Wing/Tehsil
let _schoolSheet = '';          // '', 'Public' or 'Private'

const _spEsc = v => String(v == null ? '' : v).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
// Escape a value for use INSIDE a single-quoted JS string in an inline
// handler attribute (onclick="fn('${_jsAttr(v)}')"). _spEsc alone is
// not enough there: &#39; decodes back to a raw quote before the JS
// runs and breaks out of the string literal. Mirrors window.jsAttr in
// core.js (falls back to plain String() if core hasn't loaded).
const _jsAttr = v => (window.jsAttr ? window.jsAttr(v) : String(v == null ? '' : v));
const _spOpts = (arr, ph) => `<option value="">${ph}</option>` + arr.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('');
const _spUniq = arr => [...new Set(arr.filter(Boolean))].sort();

function renderSchoolScopeUI(existingValue) {
  const area = document.getElementById('scopeValueArea');
  _schoolSel = new Map(); _schoolArea = []; _schoolSheet = '';
  const map = (jDropdowns && jDropdowns.jMap) || [];
  const districts = _spUniq(map.map(r => r.district));
  const selStyle = 'height:36px;border:1px solid var(--b0);border-radius:6px;padding:0 10px;font-size:.82rem;background:#fff;min-width:0;flex:1 1 150px';

  area.innerHTML = `
    <div style="grid-column:1/-1">
      <span class="flabel" style="display:block;margin-bottom:6px">
        Select Schools (stores EMIS for Public, UID for Private) — choose District, Wing and Tehsil first
      </span>
      <div style="display:flex;flex-wrap:wrap;gap:8px;margin-bottom:8px">
        <select id="sp_district" style="${selStyle}" onchange="onSchoolAreaChange('district')">${_spOpts(districts, '1. District')}</select>
        <select id="sp_wing"     style="${selStyle}" onchange="onSchoolAreaChange('wing')"     disabled>${_spOpts([], '2. Wing')}</select>
        <select id="sp_tehsil"   style="${selStyle}" onchange="onSchoolAreaChange('tehsil')"   disabled>${_spOpts([], '3. Tehsil')}</select>
      </div>
      <div id="schoolSelectedChips" class="markaz-tags" style="margin-bottom:8px"></div>
      <div style="display:flex;gap:8px;margin-bottom:8px">
        <input type="text" id="school_search" placeholder="Search name, EMIS, or UID…" disabled
          oninput="filterSchoolPicker(this.value)"
          style="flex:1;height:36px;border:1px solid var(--b0);border-radius:6px;padding:0 12px;font-size:.82rem;outline:none">
        <button type="button" onclick="setSchoolSheet('Public')"  style="height:36px;padding:0 10px;background:#d1fae5;color:#065f46;border:1px solid #a7f3d0;border-radius:6px;font-size:.75rem;cursor:pointer">Public</button>
        <button type="button" onclick="setSchoolSheet('Private')" style="height:36px;padding:0 10px;background:#ede9fe;color:#5b21b6;border:1px solid #c4b5fd;border-radius:6px;font-size:.75rem;cursor:pointer">Private</button>
        <button type="button" onclick="setSchoolSheet('')"        style="height:36px;padding:0 10px;background:var(--s2);color:var(--t2);border:1px solid var(--b0);border-radius:6px;font-size:.75rem;cursor:pointer">All</button>
      </div>
      <div class="school-picker-wrap" id="schoolPickerList">
        <div style="padding:18px;text-align:center;color:var(--t3);font-size:.82rem">Select District, Wing and Tehsil to list its schools.</div>
      </div>
      <div style="display:flex;gap:10px;align-items:center;margin-top:6px">
        <div id="school_count" style="font-size:.75rem;color:var(--t3)">No schools selected</div>
        <button type="button" id="sp_select_all" onclick="selectAllShownSchools()" disabled
          style="height:28px;padding:0 10px;background:var(--s2);color:var(--t2);border:1px solid var(--b0);border-radius:6px;font-size:.72rem;cursor:pointer">Select all shown</button>
      </div>
      <input type="hidden" id="scope_value_hidden">
    </div>`;

  if (existingValue) {
    const codes = existingValue.split(',').map(x => x.trim()).filter(Boolean);
    codes.forEach(c => _schoolSel.set(c, { name: '(loading…)', sheet: '' }));
    renderSchoolChips(); updateSchoolHidden();
    google.script.run
      .withSuccessHandler(res => {
        if (res && res.success) (res.schools || []).forEach(sc => {
          const key = sc.sheet === 'Public' ? sc.emis : sc.uid;
          if (_schoolSel.has(key)) _schoolSel.set(key, { name: sc.name, sheet: sc.sheet });
        });
        renderSchoolChips();
      })
      .withFailureHandler(() => renderSchoolChips())
      .getSchoolsByCodes({ codes });
  }
}

function onSchoolAreaChange(level) {
  const map = (jDropdowns && jDropdowns.jMap) || [];
  const dEl = document.getElementById('sp_district'), wEl = document.getElementById('sp_wing'), tEl = document.getElementById('sp_tehsil');
  if (level === 'district') {
    const wings = _spUniq(map.filter(r => r.district === dEl.value).map(r => r.wing));
    wEl.innerHTML = _spOpts(wings, '2. Wing'); wEl.disabled = !dEl.value;
    tEl.innerHTML = _spOpts([], '3. Tehsil');  tEl.disabled = true;
  } else if (level === 'wing') {
    const tehsils = _spUniq(map.filter(r => r.district === dEl.value && r.wing === wEl.value).map(r => r.tehsil));
    tEl.innerHTML = _spOpts(tehsils, '3. Tehsil'); tEl.disabled = !wEl.value;
  }
  _schoolArea = [];
  document.getElementById('school_search').value = ''; document.getElementById('school_search').disabled = true;
  document.getElementById('sp_select_all').disabled = true;
  const list = document.getElementById('schoolPickerList');
  if (level !== 'tehsil' || !tEl.value) {
    list.innerHTML = '<div style="padding:18px;text-align:center;color:var(--t3);font-size:.82rem">Select District, Wing and Tehsil to list its schools.</div>';
    return;
  }
  list.innerHTML = '<div style="padding:18px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading schools of ' + _spEsc(tEl.value) + '…</div>';
  const want = { district: dEl.value, wing: wEl.value, tehsil: tEl.value };
  google.script.run
    .withSuccessHandler(res => {
      // ignore a stale response if the admin already changed the area
      if (dEl.value !== want.district || wEl.value !== want.wing || tEl.value !== want.tehsil) return;
      if (!res || !res.success) { list.innerHTML = ''; showToast('Could not load schools: ' + (res && res.message), false); return; }
      _schoolArea = res.schools || [];
      document.getElementById('school_search').disabled = false;
      document.getElementById('sp_select_all').disabled = !_schoolArea.length;
      renderSchoolList();
    })
    .withFailureHandler(err => { list.innerHTML = ''; showToast('School list load error: ' + err.message, false); })
    .getSchoolsForScopeArea(want);
}

function _schoolKey(sc) { return sc.sheet === 'Public' ? (sc.emis || sc.uid) : sc.uid; }

function renderSchoolList() {
  const list = document.getElementById('schoolPickerList');
  if (!list) return;
  if (!_schoolArea.length) { list.innerHTML = '<div style="padding:18px;text-align:center;color:var(--t3);font-size:.82rem">No schools found for this Tehsil.</div>'; return; }
  list.innerHTML = _schoolArea.map(sc => {
    const key = _schoolKey(sc), id = String(key).replace(/[^a-zA-Z0-9]/g, '_');
    const cls = sc.sheet === 'Public' ? 'pub' : 'priv';
    const label = sc.sheet === 'Public' ? `EMIS: ${_spEsc(sc.emis)}` : `UID: ${_spEsc(sc.uid)}`;
    return `<div class="sp-item" id="spi_${id}">
      <input type="checkbox" value="${_spEsc(key)}" id="chk_${id}" ${_schoolSel.has(key) ? 'checked' : ''} onchange="onSchoolCheck(this)">
      <span class="sp-name">${_spEsc(sc.name)}</span><span class="sp-emis">${label}</span>
      <span class="sp-sheet ${cls}">${sc.sheet}</span></div>`;
  }).join('');
  filterSchoolPicker(document.getElementById('school_search').value || '');
}

function renderSchoolChips() {
  const box = document.getElementById('schoolSelectedChips');
  if (!box) return;
  box.innerHTML = [..._schoolSel.entries()].map(([k, v]) =>
    `<div class="markaz-tag" data-value="${_spEsc(k)}"><i class="bi bi-building"></i>${_spEsc(v.name)} · ${_spEsc(k)}<span class="rm" onclick="removeSchoolSel('${_jsAttr(k)}')">×</span></div>`).join('');
  const cnt = document.getElementById('school_count');
  if (cnt) cnt.textContent = _schoolSel.size ? `${_schoolSel.size} school(s) selected` : 'No schools selected';
}

function updateSchoolHidden() {
  const h = document.getElementById('scope_value_hidden');
  if (h) h.value = [..._schoolSel.keys()].join(', ');
  updateScopePreview();
}

function onSchoolCheck(chk) {
  if (!chk) return;
  const sc = _schoolArea.find(x => String(_schoolKey(x)) === String(chk.value));
  if (chk.checked) _schoolSel.set(chk.value, { name: sc ? sc.name : chk.value, sheet: sc ? sc.sheet : '' });
  else _schoolSel.delete(chk.value);
  renderSchoolChips(); updateSchoolHidden();
}

function removeSchoolSel(key) {
  _schoolSel.delete(key);
  const id = String(key).replace(/[^a-zA-Z0-9]/g, '_'), chk = document.getElementById('chk_' + id);
  if (chk) chk.checked = false;
  renderSchoolChips(); updateSchoolHidden();
}

function selectAllShownSchools() {
  document.querySelectorAll('#schoolPickerList .sp-item').forEach(item => {
    if (item.style.display === 'none') return;
    const chk = item.querySelector('input[type=checkbox]');
    if (chk && !chk.checked) { chk.checked = true; onSchoolCheck(chk); }
  });
}

function setSchoolSheet(sheet) { _schoolSheet = sheet; filterSchoolPicker(document.getElementById('school_search').value || ''); }

function filterSchoolPicker(q) {
  const lower = q ? q.toLowerCase().trim() : '';
  document.querySelectorAll('#schoolPickerList .sp-item').forEach(item => {
    const text  = item.textContent.toLowerCase();
    const sheet = item.querySelector('.sp-sheet') ? item.querySelector('.sp-sheet').textContent.trim() : '';
    item.style.display = ((!lower || text.includes(lower)) && (!_schoolSheet || sheet === _schoolSheet)) ? '' : 'none';
  });
}

function updateScopePreview() {
  const h    = document.getElementById('scope_value_hidden');
  const wrap = document.getElementById('scopePreviewWrap');
  const txt  = document.getElementById('scopePreviewText');
  if (!h) return;
  const val = h.value.trim();
  wrap.style.display = val ? 'block' : 'none';
  if (txt) txt.textContent = val || '—';
}

// ═══════════════════════════════════════════════
//  USER TABLE
// ═══════════════════════════════════════════════
function loadUsers() {
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast(res.message, false); return; }
      userHeaders = res.headers; userData = res.data; renderUserTable();
    })
    .withFailureHandler(err => showToast('Load error: ' + err.message, false))
    .getUsers(currentUser);
}

function renderUserTable() {
  if (!userData.length) {
    document.getElementById('userTBody').innerHTML =
      '<tr><td colspan="10" style="padding:20px;text-align:center;color:var(--t3)">No users found.</td></tr>';
    return;
  }
  const show = [UH.PERSONAL_NO, UH.NAME, UH.CNIC, UH.CELL, UH.ROLE,
                UH.DISTRICT, UH.TEHSIL, UH.WING, UH.MARKAZ,
                UH.SCOPE_TYPE, UH.SCOPE_VALUE, UH.ACCESS_TYPE,
                UH.PAGE_NO, UH.DDEO_CODE, UH.BPS_SCALE, UH.DY_OFFICE, UH.RECEIVES_BUDGET_COPY, UH.WHATSAPP_NO, UH.WHATSAPP_ENABLED];
  const cols = show.filter(h => userHeaders.includes(h));
  document.getElementById('userTHead').innerHTML =
    `<tr><th style="min-width:90px">Actions</th>${cols.map(h => `<th>${h}</th>`).join('')}</tr>`;
  document.getElementById('userTBody').innerHTML = userData.map(row => {
    const ri   = row._id;
    const cnic = row[UH.CNIC] || '';
    const name = row[UH.NAME] || 'Unknown';
    const scope  = row[UH.SCOPE_TYPE]  || 'Markaz';
    const access = row[UH.ACCESS_TYPE] || 'Editor';
    const role   = row[UH.ROLE] || '';
    return `<tr data-district="${_spEsc(row[UH.DISTRICT]||'')}" data-wing="${_spEsc(row[UH.WING]||'')}" data-tehsil="${_spEsc(row[UH.TEHSIL]||'')}">
      <td>
        <div style="display:flex;gap:4px">
          <button class="tbl-btn btn-edit" title="Edit" onclick="editUser('${_jsAttr(cnic)}')">
            <i class="bi bi-pencil"></i>
          </button>
          <button class="tbl-btn" title="Delete"
            style="border-color:var(--bad);color:var(--bad);background:var(--bad-bg)"
            onclick="confirmDeleteUser('${ri}','${_jsAttr(name)}')">
            <i class="bi bi-trash"></i>
          </button>
        </div>
      </td>
      ${cols.map(h => {
        const v = row[h] || '';
        if (h === UH.SCOPE_TYPE)  return `<td><span class="scope-badge sb-${_spEsc(v)}">${_spEsc(v)}</span></td>`;
        if (h === UH.ACCESS_TYPE) return `<td><span class="scope-badge sb-${_spEsc(v.replace(' ', '-'))}">${_spEsc(v)}</span></td>`;
        if (h === UH.ROLE)        return `<td><span class="scope-badge sb-${_spEsc(v)}">${_spEsc(v)}</span></td>`;
        if (h === UH.WHATSAPP_ENABLED) return `<td><span class="scope-badge" style="${row[h] ? 'background:#dcf8e6;color:#0a7a3d' : 'background:#eee;color:#777'}">${row[h] ? 'Enabled' : 'Off'}</span></td>`;
        return `<td>${_spEsc(v)}</td>`;
      }).join('')}
    </tr>`;
  }).join('');
  _populateUserFilterDropdowns();
   const searchInput = document.getElementById('userSearchInput');
  if (searchInput) { searchInput.value = ''; }
  const countEl = document.getElementById('userSearchCount');
  if (countEl) countEl.textContent = '';
}

function _populateUserFilterDropdowns() {
  const distSel = document.getElementById('userFilterDistrict');
  const tehSel  = document.getElementById('userFilterTehsil');
  if (!distSel || !tehSel) return;
  const districts = [...new Set(userData.map(r => r[UH.DISTRICT]).filter(Boolean))].sort();
  const tehsils   = [...new Set(userData.map(r => r[UH.TEHSIL]).filter(Boolean))].sort();
  const keepDist = distSel.value, keepTeh = tehSel.value;
  distSel.innerHTML = '<option value="">All Districts</option>' + districts.map(d => `<option value="${_spEsc(d)}">${_spEsc(d)}</option>`).join('');
  tehSel.innerHTML  = '<option value="">All Tehsils</option>'   + tehsils.map(t => `<option value="${_spEsc(t)}">${_spEsc(t)}</option>`).join('');
  if (districts.includes(keepDist)) distSel.value = keepDist;
  if (tehsils.includes(keepTeh))    tehSel.value  = keepTeh;
}

// Combined District + Wing + Tehsil + Keyword filtering, updates
// instantly with no page refresh, selections persist until changed/
// cleared (all standard <select>/<input> state, nothing resets them
// except clearUserFilters or a fresh loadUsers()).
function applyUserFilters() {
  const district = (document.getElementById('userFilterDistrict')?.value || '').toLowerCase();
  const wing     = (document.getElementById('userFilterWing')?.value || '').toLowerCase();
  const tehsil   = (document.getElementById('userFilterTehsil')?.value || '').toLowerCase();
  const q        = (document.getElementById('userSearchInput')?.value || '').trim().toLowerCase();
  const countEl  = document.getElementById('userSearchCount');

  let visible = 0;
  const rows = document.querySelectorAll('#userTBody tr');
  rows.forEach(tr => {
    const rd = (tr.dataset.district || '').toLowerCase();
    const rw = (tr.dataset.wing || '').toLowerCase();
    const rt = (tr.dataset.tehsil || '').toLowerCase();
    const matchesDropdowns = (!district || rd === district) && (!wing || rw === wing) && (!tehsil || rt === tehsil);
    const matchesKeyword   = !q || tr.textContent.toLowerCase().includes(q);
    const show = matchesDropdowns && matchesKeyword;
    tr.style.display = show ? '' : 'none';
    if (show) visible++;
  });
  if (countEl) countEl.textContent = (district || wing || tehsil || q) ? `${visible} of ${rows.length} users` : '';
}

function clearUserFilters() {
  ['userFilterDistrict', 'userFilterWing', 'userFilterTehsil'].forEach(id => { const el = document.getElementById(id); if (el) el.value = ''; });
  const searchInput = document.getElementById('userSearchInput');
  if (searchInput) searchInput.value = '';
  applyUserFilters();
}

function filterUserTable(query) {
  // Legacy name kept for any stray callers — routes through the combined filter now.
  applyUserFilters();
}

// ── User modal: add ──────────────────────────────────────────────
function openUserModal() {
  document.getElementById('userModalTitle').textContent = 'Add New User';
  clearUserForm();
  const doOpen = () => { renderScopeValueUI(); userModalInst.show(); };
  if (!jLoaded) showToast('Loading jurisdiction data…', true);
  jLoaded ? doOpen() : loadJurisdictionDropdowns(doOpen);
}

// ── User modal: edit ─────────────────────────────────────────────
function editUser(cnic) {
  const row = userData.find(u => String(u[UH.CNIC]) === String(cnic));
  if (!row) return;
  document.getElementById('userModalTitle').textContent = 'Edit User: ' + cnic;
  const doEdit = () => {
    clearUserForm();
    setVal('u_row_index',   row._id || '');
    setVal('u_personal_no', row[UH.PERSONAL_NO] || '');
    setVal('u_name',        row[UH.NAME]         || '');
    setVal('u_cell',        row[UH.CELL]         || '');
    setVal('u_cnic',        row[UH.CNIC]         || '');
    setVal('u_email',       row[UH.EMAIL]        || '');
    setVal('u_password',    row[UH.PASSWORD]     || '');
    setVal('u_role',        row[UH.ROLE]         || '');
    setVal('u_access_type', row[UH.ACCESS_TYPE]  || 'Editor');
    setVal('u_district',    row[UH.DISTRICT]     || '');
    setVal('u_wing',        row[UH.WING]         || '');
    setVal('u_tehsil',      row[UH.TEHSIL]       || '');
    filterMarkazDropdown();
    setVal('u_markaz',      row[UH.MARKAZ]       || '');
    setVal('u_markaz_ur',   row[UH.MARKAZ_UR]    || '');
    setUserDesignation(row[UH.DESIGNATION] || '');
    setVal('u_designation_ur', row[UH.DESIGNATION_UR] || '');
    setVal('u_scope_type',  row[UH.SCOPE_TYPE]   || '');
    renderScopeValueUI(row[UH.SCOPE_VALUE] || '');
    setVal('u_page_no',     row[UH.PAGE_NO]      || '');
    setVal('u_ddeo_code',   row[UH.DDEO_CODE]    || '');
    setVal('u_bps_scale',   row[UH.BPS_SCALE]    || '');
    document.getElementById('u_receives_budget_copy').checked = !!row[UH.RECEIVES_BUDGET_COPY];
    setVal('u_whatsapp_no', row[UH.WHATSAPP_NO] || '');
    document.getElementById('u_whatsapp_enabled').checked = !!row[UH.WHATSAPP_ENABLED];
    applyDesignationFieldRules(false);
    refreshDyOfficePreview();
    document.getElementById('u_is_tehsil_rep').checked = false; // reset while the lookup below resolves
    google.script.run
      .withSuccessHandler(res => {
        if (!res || !res.success || !row._id) return;
        const isRep = (res.data || []).some(r => r.user_id === row._id);
        document.getElementById('u_is_tehsil_rep').checked = isRep;
      })
      .withFailureHandler(() => {})
      .listTehsilReps();
    userModalInst.show();
  };
  if (!jLoaded) showToast('Loading jurisdiction data…', true);
  jLoaded ? doEdit() : loadJurisdictionDropdowns(doEdit);
}

// Designation dropdown: AEO (default) / Dy DEO / DEO / CEO. Dy DEO, DEO and CEO
// are non-AEO officers: they only get the School Management card (see is_aeo
// in app_users and applyNonAeoLayout() in index.js). Any legacy free-text value
// already on a user (e.g. "AEO/SST") is kept as an extra option so saving
// never silently changes it.
const USER_DESIGNATIONS = ['Assistant Education Officer', 'Dy DEO', 'DEO', 'CEO'];
function setUserDesignation(v) {
  const el = document.getElementById('u_designation');
  if (!el) return;
  el.innerHTML = USER_DESIGNATIONS.map(d => `<option value="${d}">${d === 'Assistant Education Officer' ? 'AEO — Assistant Education Officer' : d}</option>`).join('');
  v = (v || '').trim();
  if (v && !USER_DESIGNATIONS.includes(v)) {
    const opt = document.createElement('option');
    opt.value = v; opt.textContent = v;
    el.appendChild(opt);
  }
  el.value = v || 'Assistant Education Officer';
  applyDesignationFieldRules(false);
}

// Which jurisdiction fields each designation needs when adding / editing a user.
//   AEO     → District, Wing, Tehsil, Markaz (all required)
//   Dy DEO  → District, Wing, Tehsil
//   DEO     → District, Wing
//   CEO     → District only
// Fields a designation doesn't use are hidden and cleared. Dy DEO / DEO / CEO
// are non-AEO officers (School Management only) and carry no Extra Charge /
// Scope or Inspection Allowance details — their own District/Wing/Tehsil is
// what restricts the schools they can see (fn_jurisdiction_visible).
const DESIGNATION_FIELDS = {
  'Dy DEO': { district: true, wing: true,  tehsil: true,  markaz: false, level: 'Tehsil'   },
  'DEO':    { district: true, wing: true,  tehsil: false, markaz: false, level: 'Wing'     },
  'CEO':    { district: true, wing: false, tehsil: false, markaz: false, level: 'District' },
};
const AEO_FIELDS = { district: true, wing: true, tehsil: true, markaz: true, level: null };
function getDesignationRules() {
  const d = (document.getElementById('u_designation') || {}).value || '';
  return DESIGNATION_FIELDS[d] || AEO_FIELDS;
}
function applyDesignationFieldRules(clearHidden) {
  const rules = getDesignationRules();
  const nonAeo = !!rules.level;
  const map = { district: 'u_district', wing: 'u_wing', tehsil: 'u_tehsil', markaz: 'u_markaz' };
  Object.entries(map).forEach(([key, id]) => {
    const el = document.getElementById(id); if (!el) return;
    const ff = el.closest('.ff'); if (!ff) return;
    ff.style.display = rules[key] ? '' : 'none';
    if (!rules[key] && clearHidden) el.value = '';
    const lbl = ff.querySelector('.flabel');
    if (lbl) {
      lbl.querySelectorAll('.u-req').forEach(n => n.remove());
      if (rules[key]) lbl.insertAdjacentHTML('beforeend', ' <span class="u-req" style="color:var(--bad)">*</span>');
    }
  });
  const murFf = document.getElementById('u_markaz_ur') && document.getElementById('u_markaz_ur').closest('.ff');
  if (murFf) murFf.style.display = rules.markaz ? '' : 'none';
  ['uIaBillTitle','uIaBillGrid','uScopeTitle','uScopeGrid','scopeValueArea'].forEach(id => {
    const el = document.getElementById(id); if (el) el.style.display = nonAeo ? 'none' : '';
  });
  if (nonAeo) {
    const pw = document.getElementById('scopePreviewWrap'); if (pw) pw.style.display = 'none';
    const rep = document.getElementById('u_is_tehsil_rep'); if (rep) rep.checked = false;
  }
  if (typeof filterMarkazDropdown === 'function') filterMarkazDropdown();
  refreshDyOfficePreview();
}

function setVal(id, v) { const el = document.getElementById(id); if (el) el.value = v; }

// Mirrors the Postgres GENERATED column on app_users.dy_office_detail
// ('DDEO (' || wing || ') ' || tehsil) so the admin sees the exact value
// that will be saved, before it's saved. Purely visual — never submitted.
function refreshDyOfficePreview() {
  const el = document.getElementById('u_dy_office_preview');
  if (!el) return;
  const wing = document.getElementById('u_wing').value.trim();
  const tehsil = document.getElementById('u_tehsil').value.trim();
  if (!wing || !tehsil) {
    el.textContent = 'Select Wing & Tehsil above';
    el.style.color = 'var(--t2)';
    return;
  }
  el.textContent = `DDEO (${wing}) ${tehsil}`;
  el.style.color = 'var(--brand)';
}

function clearUserForm() {
  ['u_row_index','u_personal_no','u_name','u_cell','u_cnic','u_email','u_password','u_markaz_ur','u_designation_ur','u_page_no','u_ddeo_code','u_bps_scale'].forEach(id => setVal(id, ''));
  ['u_role','u_district','u_wing','u_tehsil','u_markaz','u_access_type','u_scope_type'].forEach(id => {
    const el = document.getElementById(id);
    if (el && el.options && el.options.length) el.value = el.options[0].value;
  });
  setUserDesignation('');
  document.getElementById('scopeValueArea').innerHTML = '';
  document.getElementById('scopePreviewWrap').style.display = 'none';
  document.getElementById('u_receives_budget_copy').checked = false;
  document.getElementById('u_whatsapp_no').value = '';
  document.getElementById('u_whatsapp_enabled').checked = false;
  document.getElementById('u_is_tehsil_rep').checked = false;
  refreshDyOfficePreview();
}

function submitUser() {
  // Collect tags from scope UI if not Schools
  const scopeType = document.getElementById('u_scope_type').value;
  if (scopeType !== 'Schools') {
    const tags = document.querySelectorAll('#scope_tags [data-value]');
    const values = Array.from(tags).map(t => t.getAttribute('data-value')).join(', ');
    const h = document.getElementById('scope_value_hidden');
    if (h) h.value = values;
  } else {
    // Schools already handled by onSchoolCheck
  }

  const scopeH = document.getElementById('scope_value_hidden');
  const cnic = document.getElementById('u_cnic').value.trim();
  const name = document.getElementById('u_name').value.trim();
  const email = document.getElementById('u_email').value.trim();
  if (!cnic) { showToast('CNIC is required.', false); return; }
  if (!name) { showToast('Name is required.', false); return; }
  const rules = getDesignationRules();
  const desig = document.getElementById('u_designation').value || 'AEO';
  const need = [['district','u_district','District'],['wing','u_wing','Wing'],['tehsil','u_tehsil','Tehsil'],['markaz','u_markaz','Markaz']];
  for (const [key, id, label] of need) {
    if (rules[key] && !document.getElementById(id).value.trim()) {
      showToast(`${label} is required for ${desig}.`, false); return;
    }
  }
  const waNo = document.getElementById('u_whatsapp_no').value.trim();
  const waOn = document.getElementById('u_whatsapp_enabled').checked;
  if (waNo && !/^(\+?92|0)3\d{9}$/.test(waNo.replace(/[\s-]/g, ''))) {
    showToast('WhatsApp number must look like 03XX-XXXXXXX (or +923XXXXXXXXX).', false); return;
  }
  if (waOn && !waNo) { showToast('Enter the WhatsApp number to enable the WhatsApp service for this user.', false); return; }
  if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    showToast('Please enter a valid email address.', false);
    return;
  }

  // If no extra scope was actually picked (no type chosen, or a type chosen
  // but no value selected), clear BOTH fields so the user falls back to their
  // primary jurisdiction. A scope_type saved with an empty scope_value used to
  // leave the user matching only their own markaz in the HR scope checks.
  const _rawScopeType  = document.getElementById('u_scope_type').value.trim();
  const _rawScopeValue = scopeH ? scopeH.value.trim() : '';
  const _noExtraScope  = !!rules.level || !_rawScopeType || !_rawScopeValue;
  const _finalScopeType  = rules.level ? rules.level : (_noExtraScope ? '' : _rawScopeType);
  const _finalScopeValue = _noExtraScope ? '' : _rawScopeValue;

  const dataObj = {
    _id:               document.getElementById('u_row_index').value.trim() || undefined,
    [UH.PERSONAL_NO]: document.getElementById('u_personal_no').value.trim(),
    [UH.NAME]:        name,
    [UH.MARKAZ]:      rules.markaz ? document.getElementById('u_markaz').value.trim() : '',
    [UH.MARKAZ_UR]:   rules.markaz ? document.getElementById('u_markaz_ur').value.trim() : '',
    [UH.DESIGNATION]: document.getElementById('u_designation').value.trim(),
    [UH.DESIGNATION_UR]: document.getElementById('u_designation_ur').value.trim(),
    [UH.CELL]:        document.getElementById('u_cell').value.trim(),
    [UH.CNIC]:        cnic,
    [UH.EMAIL]:       email,
    [UH.PASSWORD]:    document.getElementById('u_password').value.trim(),
    [UH.ROLE]:        document.getElementById('u_role').value.trim(),
    [UH.DISTRICT]:    document.getElementById('u_district').value.trim(),
    [UH.WING]:        rules.wing   ? document.getElementById('u_wing').value.trim()   : '',
    [UH.TEHSIL]:      rules.tehsil ? document.getElementById('u_tehsil').value.trim() : '',
    [UH.SCOPE_TYPE]:  _finalScopeType,
    [UH.SCOPE_VALUE]: _finalScopeValue,
    [UH.ACCESS_TYPE]: document.getElementById('u_access_type').value.trim(),
    [UH.PAGE_NO]:     document.getElementById('u_page_no').value.trim(),
    [UH.DDEO_CODE]:   document.getElementById('u_ddeo_code').value.trim(),
    [UH.BPS_SCALE]:   document.getElementById('u_bps_scale').value.trim() || null,
    [UH.RECEIVES_BUDGET_COPY]: document.getElementById('u_receives_budget_copy').checked,
    [UH.WHATSAPP_NO]: waNo || null,
    [UH.WHATSAPP_ENABLED]: waOn,
    isTehsilRep: rules.level ? false : document.getElementById('u_is_tehsil_rep').checked,
    // Dy Office Detail intentionally NOT sent — it's a Postgres GENERATED
    // column (wing + tehsil), writing to it would error the update.
  };

  const editedUserId = document.getElementById('u_row_index').value.trim();

  const btn = document.getElementById('saveUserBtn');
  btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Saving…';
  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save User';
      if (res.success) {
        userModalInst.hide(); showToast(res.message || 'User saved!'); loadUsers();
        // The user modal also edits the "Is this person a Tehsil
        // Representative?" toggle, which lives in a different admin
        // panel (Inspection Allowance → Tehsil Representatives). That
        // table needs to reflect the change immediately — it's a
        // static element in the DOM regardless of which tab is
        // currently visible, so it's always safe to refresh.
        if (typeof loadTehsilRepsAdmin === 'function') loadTehsilRepsAdmin();
        // If the admin just edited their OWN profile, sync currentUser
        // immediately — otherwise the write-report form (and anything
        // else that reads currentUser) would keep using the stale
        // snapshot from page load until the next reload.
        if (editedUserId && currentUser && editedUserId === currentUser.id && typeof _refreshCurrentUserFromDb === 'function') {
          _refreshCurrentUserFromDb(currentUser.id);
        }
      }
      else showToast(res.message || 'Save failed.', false);
    })
    .withFailureHandler(err => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save User';
      showToast('Server error: ' + err.message, false);
    })
    .saveUser(dataObj, currentUser);
}

function confirmDeleteUser(rowIndex, name) {
  pendingDeleteUserRow = rowIndex;
  document.getElementById('deleteUserName').textContent = 'User: ' + name;
  deleteUserModalInst.show();
}

// ═══════════════════════════════════════════════
//  LINKS & APPS
// ═══════════════════════════════════════════════
function filterLinksTable(query) {
  const q = query.trim().toLowerCase();
  const countEl = document.getElementById('linksSearchCount');

  if (!q) {
    document.querySelectorAll('#linksTBody tr').forEach(tr => tr.style.display = '');
    countEl.textContent = '';
    return;
  }

  let visible = 0;
  document.querySelectorAll('#linksTBody tr').forEach(tr => {
    const show = tr.textContent.toLowerCase().includes(q);
    tr.style.display = show ? '' : 'none';
    if (show) visible++;
  });

  const total = document.querySelectorAll('#linksTBody tr').length;
  countEl.textContent = `${visible} of ${total} rows`;
}

function loadLinksAppsTable() {
  document.getElementById('linksTBody').innerHTML =
    '<tr><td colspan="9" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast(res.message, false); return; }
      linksHeaders = res.headers; linksData = res.data; renderLinksTable();
    })
    .withFailureHandler(err => showToast('Load error: ' + err.message, false))
    .getLinksAppsAdmin(currentUser);
}

function renderLinksTable() {
  if (!linksData.length) {
    document.getElementById('linksTHead').innerHTML = '';
    document.getElementById('linksTBody').innerHTML =
      '<tr><td style="padding:20px;text-align:center;color:var(--t3)">No rows found.</td></tr>';
    return;
  }
  document.getElementById('linksTHead').innerHTML =
    `<tr><th>Actions</th><th>Type</th>${linksHeaders.map(h => `<th>${h}</th>`).join('')}<th>Visible To</th></tr>`;
  document.getElementById('linksTBody').innerHTML = linksData.map(row => {
    const ri = row._id;
    const hasLink = row['Link Name'] || row['Link URL'];
    const hasApp  = row['App Name']  || row['App URL'];
    const typeBadge = hasLink && hasApp
      ? `<span style="background:#ede9fe;color:#5b21b6;padding:2px 8px;border-radius:10px;font-size:.7rem;font-weight:700">Link + App</span>`
      : hasApp
        ? `<span style="background:var(--ok-bg);color:var(--ok);padding:2px 8px;border-radius:10px;font-size:.7rem;font-weight:700">App</span>`
        : `<span style="background:var(--teal-bg);color:var(--teal);padding:2px 8px;border-radius:10px;font-size:.7rem;font-weight:700">Link</span>`;
    return `<tr>
      <td style="display:flex;gap:4px">
        <button class="tbl-btn btn-edit" onclick="editLinksRow('${ri}')"><i class="bi bi-pencil"></i></button>
        <button class="tbl-btn" style="border-color:var(--bad);color:var(--bad);background:var(--bad-bg)"
          onclick="confirmDeleteLinksRow('${ri}')"><i class="bi bi-trash"></i></button>
      </td>
      <td>${typeBadge}</td>
      ${linksHeaders.map(h => {
        const v = row[h] || '';
        return `<td>${String(v).startsWith('http')
          ? `<a href="${v}" target="_blank" style="color:var(--brand);font-size:.75rem">${v.substring(0, 40)}…</a>`
          : v}</td>`;
      }).join('')}
      <td>${scopeVisibleToBadge(row)}</td>
    </tr>`;
  }).join('');
}

// Category options depend on what's being added — a Link only ever
// has one category, an App has two. Reduces the modal to one clear
// path instead of showing both a Link section and an App section at
// the same time regardless of which one the admin actually wants.
const LA_CATEGORY_OPTIONS = {
  link: [{ value: 'Important Link', label: 'Important Link' }],
  app:  [{ value: 'Official/Departmental', label: 'Official / Departmental' },
         { value: 'By Team AEOs',         label: 'By Team AEOs' }],
};

function onLinksTypeChange() {
  const type = document.getElementById('la_type').value;
  document.getElementById('la_nameLabel').textContent = type === 'app' ? 'App Name' : 'Link Name';
  document.getElementById('la_urlLabel').textContent  = type === 'app' ? 'App URL'  : 'Link URL';
  document.getElementById('la_catLabel').textContent  = type === 'app' ? 'App Category' : 'Link Category';
  const catSel = document.getElementById('la_cat');
  catSel.innerHTML = '<option value="">— None —</option>' +
    LA_CATEGORY_OPTIONS[type].map(o => `<option value="${o.value}">${o.label}</option>`).join('');

  // Editing an existing row: switching sides restores whatever that
  // side already had saved, instead of starting blank each time.
  const name = type === 'app' ? (_laEditingRow ? _laEditingRow['App Name'] || '' : '') : (_laEditingRow ? _laEditingRow['Link Name'] || '' : '');
  const url  = type === 'app' ? (_laEditingRow ? _laEditingRow['App URL']  || '' : '') : (_laEditingRow ? _laEditingRow['Link URL']  || '' : '');
  const cat  = type === 'app' ? (_laEditingRow ? _laEditingRow['App Category'] || '' : '') : (_laEditingRow ? _laEditingRow['Link Category'] || '' : '');
  document.getElementById('la_name').value = name;
  document.getElementById('la_url').value  = url;
  if (cat && !LA_CATEGORY_OPTIONS[type].some(o => o.value === cat)) {
    catSel.insertAdjacentHTML('beforeend', `<option value="${_spEsc(cat)}">${_spEsc(cat)}</option>`);
  }
  catSel.value = cat;
}

// Holds the full row being edited (both its link_* and app_* fields,
// even though the modal only shows one side at a time) so switching
// Type and saving never silently erases the other side's data on an
// older row that happened to have both a link and an app on it.
let _laEditingRow = null;

function openLinksModal() {
  document.getElementById('linksModalTitle').textContent = 'Add New Row';
  _laEditingRow = null;
  document.getElementById('la_type').value = 'link';
  onLinksTypeChange(); // clears Name/URL/Category since _laEditingRow is null
  document.getElementById('la_rowIndex').value = '';
  document.getElementById('la_scope_type').value = 'All';
  renderScopeHierarchyUI('la_scope');
  linksModalInst.show();
}

function editLinksRow(ri) {
  const row = linksData.find(r => String(r._id) === String(ri));
  if (!row) return;
  _laEditingRow = row;

  const hasApp = row['App Name'] || row['App URL'];
  const type = hasApp ? 'app' : 'link'; // an old row with both defaults to showing its Link side first

  document.getElementById('linksModalTitle').textContent = 'Edit Row';
  document.getElementById('la_type').value = type;
  onLinksTypeChange(); // populates Name/URL/Category from _laEditingRow for this type
  document.getElementById('la_rowIndex').value  = ri;
  document.getElementById('la_scope_type').value = row['Scope Type'] || 'All';
  renderScopeHierarchyUI('la_scope', {
    district: row['Scope District'] || '',
    wing:     row['Scope Wing']     || '',
    tehsil:   row['Scope Tehsil']   || '',
    markaz:   row['Scope Markaz']   || '',
  });
  linksModalInst.show();
}

function submitLinksRow() {
  const type = document.getElementById('la_type').value;
  const name = document.getElementById('la_name').value.trim();
  const url  = document.getElementById('la_url').value.trim();
  const cat  = document.getElementById('la_cat').value;
  if (!name || !url) { showToast('Name and URL are required.', false); return; }

  // Whichever side isn't being edited right now keeps its previously
  // saved value (blank for a brand-new row) instead of being wiped out.
  const obj = {
    'Link Name':     type === 'link' ? name : (_laEditingRow ? (_laEditingRow['Link Name'] || '') : ''),
    'Link URL':      type === 'link' ? url  : (_laEditingRow ? (_laEditingRow['Link URL']  || '') : ''),
    'Link Category': type === 'link' ? cat  : (_laEditingRow ? (_laEditingRow['Link Category'] || '') : ''),
    'App Name':      type === 'app'  ? name : (_laEditingRow ? (_laEditingRow['App Name'] || '') : ''),
    'App URL':       type === 'app'  ? url  : (_laEditingRow ? (_laEditingRow['App URL']  || '') : ''),
    'App Category':  type === 'app'  ? cat  : (_laEditingRow ? (_laEditingRow['App Category'] || '') : ''),
  };

  const scopeType = document.getElementById('la_scope_type').value;
  const hierarchyError = validateScopeHierarchy('la_scope', 'link/app');
  if (hierarchyError) { showToast(hierarchyError, false); return; }
  const h = readScopeHierarchy('la_scope');
  obj['Scope Type']     = scopeType;
  obj['Scope District']  = h.district;
  obj['Scope Wing']      = h.wing;
  obj['Scope Tehsil']    = h.tehsil;
  obj['Scope Markaz']    = h.markaz;

  const ri  = document.getElementById('la_rowIndex').value || null;
  const btn = document.getElementById('saveLinksBtn');
  btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Saving…';
  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Row';
      if (res.success) {
        linksModalInst.hide(); showToast(res.message || 'Saved!');
        loadLinksAppsTable();
        if (typeof loadDashboardLinksApps === 'function') loadDashboardLinksApps();
      } else showToast(res.message || 'Save failed.', false);
    })
    .withFailureHandler(err => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Row';
      showToast('Error: ' + err.message, false);
    })
    .saveLinksAppsRow(obj, ri, currentUser);
}

function confirmDeleteLinksRow(ri) { pendingDeleteRow = ri; pendingDeleteType = 'links'; deleteModalInst.show(); }

// ═══════════════════════════════════════════════
//  TOOLS
// ═══════════════════════════════════════════════
function filterToolsTable(query) {
  const q = query.trim().toLowerCase();
  const countEl = document.getElementById('toolsSearchCount');

  if (!q) {
    document.querySelectorAll('#toolsTBody tr').forEach(tr => tr.style.display = '');
    countEl.textContent = '';
    return;
  }

  let visible = 0;
  document.querySelectorAll('#toolsTBody tr').forEach(tr => {
    const show = tr.textContent.toLowerCase().includes(q);
    tr.style.display = show ? '' : 'none';
    if (show) visible++;
  });

  const total = document.querySelectorAll('#toolsTBody tr').length;
  countEl.textContent = `${visible} of ${total} tools`;
}

function loadToolsTableAdmin() {
  document.getElementById('toolsTBody').innerHTML =
    '<tr><td colspan="4" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast(res.message, false); return; }
      toolsHeaders = res.headers; toolsData = res.data; renderToolsTable();
    })
    .withFailureHandler(err => showToast('Load error: ' + err.message, false))
    .getToolsAdmin(currentUser);
}

function renderToolsTable() {
  if (!toolsData.length) {
    document.getElementById('toolsTHead').innerHTML = '';
    document.getElementById('toolsTBody').innerHTML =
      '<tr><td style="padding:20px;text-align:center;color:var(--t3)">No tools found.</td></tr>';
    return;
  }
  document.getElementById('toolsTHead').innerHTML =
    `<tr><th>Actions</th>${toolsHeaders.map(h => `<th>${h}</th>`).join('')}<th>Visible To</th></tr>`;
  document.getElementById('toolsTBody').innerHTML = toolsData.map(row => {
    const ri = row._id;
    return `<tr>
      <td style="display:flex;gap:4px">
        <button class="tbl-btn btn-edit" style="border-color:var(--purple);color:var(--purple);background:var(--purple-bg)"
          onclick="editToolRow('${ri}')"><i class="bi bi-pencil"></i></button>
        <button class="tbl-btn" style="border-color:var(--bad);color:var(--bad);background:var(--bad-bg)"
          onclick="confirmDeleteToolRow('${ri}')"><i class="bi bi-trash"></i></button>
      </td>
      ${toolsHeaders.map(h => {
        const v = row[h] || '';
        return `<td>${String(v).startsWith('http')
          ? `<a href="${v}" target="_blank" style="color:var(--purple)">${v.substring(0, 40)}…</a>`
          : v}</td>`;
      }).join('')}
      <td>${scopeVisibleToBadge(row)}</td>
    </tr>`;
  }).join('');
}

function openToolModal() {
  document.getElementById('toolModalTitle').textContent = 'Add New Tool';
  document.getElementById('tool_name').value     = '';
  document.getElementById('tool_url').value      = '';
  document.getElementById('tool_rowIndex').value = '';
  document.getElementById('tool_scope_type').value = 'All';
  renderScopeHierarchyUI('tool_scope');
  toolModalInst.show();
}

function editToolRow(ri) {
  const row = toolsData.find(r => String(r._id) === String(ri));
  if (!row) return;
  document.getElementById('toolModalTitle').textContent = 'Edit Tool';
  document.getElementById('tool_name').value     = row[toolsHeaders[0]] || '';
  document.getElementById('tool_url').value      = row[toolsHeaders[1]] || '';
  document.getElementById('tool_rowIndex').value = ri;
  document.getElementById('tool_scope_type').value = row['Scope Type'] || 'All';
  renderScopeHierarchyUI('tool_scope', {
    district: row['Scope District'] || '',
    wing:     row['Scope Wing']     || '',
    tehsil:   row['Scope Tehsil']   || '',
    markaz:   row['Scope Markaz']   || '',
  });
  toolModalInst.show();
}

function submitToolRow() {
  const obj = {};
  if (toolsHeaders[0]) obj[toolsHeaders[0]] = document.getElementById('tool_name').value.trim();
  if (toolsHeaders[1]) obj[toolsHeaders[1]] = document.getElementById('tool_url').value.trim();
  if (!obj[toolsHeaders[0]] || !obj[toolsHeaders[1]]) { showToast('Name and URL required.', false); return; }

  const scopeType = document.getElementById('tool_scope_type').value;
  const hierarchyError = validateScopeHierarchy('tool_scope', 'tool');
  if (hierarchyError) { showToast(hierarchyError, false); return; }
  const h = readScopeHierarchy('tool_scope');
  obj['Scope Type']     = scopeType;
  obj['Scope District']  = h.district;
  obj['Scope Wing']      = h.wing;
  obj['Scope Tehsil']    = h.tehsil;
  obj['Scope Markaz']    = h.markaz;

  const ri  = document.getElementById('tool_rowIndex').value || null;
  const btn = document.getElementById('saveToolBtn');
  btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Saving…';
  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Tool';
      if (res.success) { toolModalInst.hide(); showToast(res.message); loadToolsTableAdmin(); }
      else showToast(res.message, false);
    })
    .withFailureHandler(err => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Tool';
      showToast('Error: ' + err.message, false);
    })
    .saveToolRow(obj, ri, currentUser);
}

function confirmDeleteToolRow(ri) { pendingDeleteRow = ri; pendingDeleteType = 'tools'; deleteModalInst.show(); }

// ═══════════════════════════════════════════════
//  KPI CARDS
// ═══════════════════════════════════════════════
function loadKpiCardsTable() {
  document.getElementById('kpiTBody').innerHTML =
    '<tr><td colspan="11" style="padding:20px;text-align:center;color:var(--t3)"><span class="spinner-border spinner-border-sm"></span> Loading…</td></tr>';
  google.script.run
    .withSuccessHandler(res => {
      if (!res.success) { showToast(res.message, false); return; }
      kpiCardsData = res.data || [];
      renderKpiCardsTable(res.headers || [], kpiCardsData);
    })
    .withFailureHandler(err => showToast('Load error: ' + err.message, false))
    .getKpiCardsAdmin(currentUser);
}

const KPI_MODULE_LABEL = {
  dashboard:       '🏠 Dashboard',
  tools:           '🔧 Portal Tools',
  hr:              '👥 HR / Staff',
  public_schools:  '🏢 Public Schools',
  private_schools: '🏫 Private Schools',
};

// Shared "who can see this" badge — same look everywhere it's used
// (KPI Cards, Links & Apps, Tools Manager) so visibility reads
// consistently across the whole Admin Panel.
function scopeVisibleToBadge(row) {
  if (row['Scope Type'] && row['Scope Type'] !== 'All') {
    const parts = [row['Scope District'], row['Scope Wing'], row['Scope Tehsil'], row['Scope Markaz']]
      .filter(Boolean).join(' → ') || row['Scope Value'] || '—';
    return `<span style="background:#fef3c7;color:#92400e;padding:2px 8px;border-radius:10px;font-size:.7rem;font-weight:700">${escHtml(row['Scope Type'])}: ${escHtml(parts)}</span>`;
  }
  return `<span style="color:var(--t3);font-size:.75rem">All users</span>`;
}

function renderKpiCardsTable(headers, data) {
  if (!data.length) {
    document.getElementById('kpiTHead').innerHTML = '';
    document.getElementById('kpiTBody').innerHTML =
      '<tr><td style="padding:20px;text-align:center;color:var(--t3)">No cards yet. Click Add Card to create one.</td></tr>';
    return;
  }

  document.getElementById('kpiTHead').innerHTML = `
    <tr>
      <th>Actions</th>
      <th>Order</th>
      <th>Preview</th>
      <th>Card Title</th>
      <th>Shown On</th>
      <th>Icon</th>
      <th>Color</th>
      <th>Description</th>
      <th>Action Type</th>
      <th>Action Value</th>
      <th>Active</th>
      <th>Visible To</th>
    </tr>`;

  document.getElementById('kpiTBody').innerHTML = data.map(row => {
    const ri      = row._id;
    const color   = row['Card Color'] || 'brand';
    const icon    = row['Card Icon']  || 'grid-fill';
    const active  = String(row['Active'] || 'Yes').trim();
    const hex     = KPI_COLOR_HEX[color] || KPI_COLOR_HEX.brand;
    const aType   = row['Action Type'] || '';
    const aVal    = row['Action Value'] || '';
    const aTypeLabel = aType === 'url' ? '<span style="background:#dbeafe;color:#1e40af;padding:1px 8px;border-radius:10px;font-size:.68rem;font-weight:700">URL</span>'
                                       : '<span style="background:#d1fae5;color:#065f46;padding:1px 8px;border-radius:10px;font-size:.68rem;font-weight:700">Module</span>';

    return `<tr data-district="${_spEsc(row['Scope District']||'')}" data-wing="${_spEsc(row['Scope Wing']||'')}" data-tehsil="${_spEsc(row['Scope Tehsil']||'')}">
      <td>
        <div style="display:flex;gap:4px">
          <button class="tbl-btn btn-edit" style="border-color:#0f766e;color:#0f766e;background:#f0fdfa"
            onclick="editKpiCard('${ri}')" title="Edit">
            <i class="bi bi-pencil"></i>
          </button>
          <button class="tbl-btn" style="border-color:var(--bad);color:var(--bad);background:var(--bad-bg)"
            onclick="confirmDeleteKpiCard('${ri}')" title="Delete">
            <i class="bi bi-trash"></i>
          </button>
        </div>
      </td>
      <td style="font-weight:700;color:var(--t2);font-size:.8rem">${row['Display Order'] || '—'}</td>
      <td>
        <div style="width:36px;height:36px;border-radius:8px;background:${hex}22;display:flex;align-items:center;justify-content:center;border:2px solid ${hex}">
          <i class="bi bi-${icon}" style="color:${hex};font-size:1rem"></i>
        </div>
      </td>
      <td style="font-weight:700;color:var(--t1)">${row['Card Title'] || ''}</td>
      <td><span style="background:#eef2ff;color:#3730a3;padding:2px 8px;border-radius:10px;font-size:.7rem;font-weight:700">${KPI_MODULE_LABEL[row['Module']] || row['Module'] || 'Dashboard'}</span></td>
      <td><code>bi-${icon}</code></td>
      <td><span class="scope-badge cb-${color}">${color}</span></td>
      <td style="max-width:200px;overflow:hidden;text-overflow:ellipsis;font-size:.8rem;color:var(--t2)">${row['Card Description'] || ''}</td>
      <td>${aTypeLabel}</td>
      <td style="font-size:.75rem;color:var(--t2);max-width:150px;overflow:hidden;text-overflow:ellipsis">${aVal}</td>
      <td><span class="${active === 'Yes' ? 'active-yes' : 'active-no'}">${active}</span></td>
      <td>${scopeVisibleToBadge(row)}</td>
    </tr>`;
  }).join('');
  _populateKpiFilterDropdowns(data);
}

function _populateKpiFilterDropdowns(data) {
  const distSel = document.getElementById('kpiFilterDistrict');
  const tehSel  = document.getElementById('kpiFilterTehsil');
  if (!distSel || !tehSel) return;
  const districts = [...new Set(data.map(r => r['Scope District']).filter(Boolean))].sort();
  const tehsils   = [...new Set(data.map(r => r['Scope Tehsil']).filter(Boolean))].sort();
  const keepDist = distSel.value, keepTeh = tehSel.value;
  distSel.innerHTML = '<option value="">All Districts</option>' + districts.map(d => `<option value="${_spEsc(d)}">${_spEsc(d)}</option>`).join('');
  tehSel.innerHTML  = '<option value="">All Tehsils</option>'   + tehsils.map(t => `<option value="${_spEsc(t)}">${_spEsc(t)}</option>`).join('');
  if (districts.includes(keepDist)) distSel.value = keepDist;
  if (tehsils.includes(keepTeh))    tehSel.value  = keepTeh;
}

function applyKpiFilters() {
  const district = (document.getElementById('kpiFilterDistrict')?.value || '').toLowerCase();
  const wing     = (document.getElementById('kpiFilterWing')?.value || '').toLowerCase();
  const tehsil   = (document.getElementById('kpiFilterTehsil')?.value || '').toLowerCase();
  const q        = (document.getElementById('kpiSearchInput')?.value || '').trim().toLowerCase();
  const countEl  = document.getElementById('kpiSearchCount');

  let visible = 0;
  const rows = document.querySelectorAll('#kpiTBody tr');
  rows.forEach(tr => {
    const rd = (tr.dataset.district || '').toLowerCase();
    const rw = (tr.dataset.wing || '').toLowerCase();
    const rt = (tr.dataset.tehsil || '').toLowerCase();
    const matchesDropdowns = (!district || rd === district) && (!wing || rw === wing) && (!tehsil || rt === tehsil);
    const matchesKeyword   = !q || tr.textContent.toLowerCase().includes(q);
    const show = matchesDropdowns && matchesKeyword;
    tr.style.display = show ? '' : 'none';
    if (show) visible++;
  });
  if (countEl) countEl.textContent = (district || wing || tehsil || q) ? `${visible} of ${rows.length} cards` : '';
}

function clearKpiFilters() {
  ['kpiFilterDistrict', 'kpiFilterWing', 'kpiFilterTehsil'].forEach(id => { const el = document.getElementById(id); if (el) el.value = ''; });
  const searchInput = document.getElementById('kpiSearchInput');
  if (searchInput) searchInput.value = '';
  applyKpiFilters();
}

// ── Generic hierarchical scope picker — District → Wing → Tehsil → Markaz ──
// Originally built just for KPI Card visibility; now shared by any modal
// that needs the same "who can see this" picker (KPI Cards, Links & Apps,
// Tools Manager). Every set of fields is namespaced by a `prefix`, so a
// modal just needs a Scope Type select at `${prefix}_type`, a wrapper at
// `${prefix}_hierarchy_wrap`, and district/wing/tehsil/markaz selects at
// `${prefix}_district` etc. (with matching `${prefix}_<level>_wrap` divs) —
// see the KPI Card modal in index.html for the exact markup shape to copy.
//
// Reuses jDropdowns.jMap (the same District/Wing/Tehsil/Markaz map already
// loaded for the Admin Panel's user-scope picker) so every dropdown here
// only ever offers valid child locations for whatever parent was picked
// above it. Levels below the selected Scope Type stay hidden/disabled and
// are cleared, so no invalid partial combination can be saved.
const SCOPE_LEVELS = ['District', 'Wing', 'Tehsil', 'Markaz'];

function _scopeUniqueSorted(list) { return [...new Set(list.filter(Boolean))].sort(); }

function _scopeFillSelect(id, items, placeholder, keepValue) {
  const el = document.getElementById(id);
  if (!el) return;
  const prev = keepValue !== undefined ? keepValue : el.value;
  el.innerHTML = `<option value="">${placeholder}</option>` + items.map(v => `<option value="${_spEsc(v)}">${_spEsc(v)}</option>`).join('');
  if (prev && items.includes(prev)) el.value = prev;
}

function renderScopeHierarchyUI(prefix, existing) {
  const type = document.getElementById(`${prefix}_type`).value;
  const wrap = document.getElementById(`${prefix}_hierarchy_wrap`);
  const levelIndex = SCOPE_LEVELS.indexOf(type); // -1 for "All"

  if (type === 'All' || levelIndex === -1) {
    wrap.style.display = 'none';
    return;
  }
  wrap.style.display = '';

  ['district', 'wing', 'tehsil', 'markaz'].forEach((lvl, i) => {
    const fieldWrap = document.getElementById(`${prefix}_${lvl}_wrap`);
    if (fieldWrap) fieldWrap.style.display = (i <= levelIndex) ? '' : 'none';
  });

  // No explicit "existing" was passed (e.g. the admin just changed the
  // Scope Type dropdown) — preserve whatever is already picked in the
  // form instead of wiping it, so narrowing from Markaz to Wing (say)
  // keeps the District/Wing the admin already chose.
  const ex = existing || {
    district: document.getElementById(`${prefix}_district`) ? document.getElementById(`${prefix}_district`).value : '',
    wing:     document.getElementById(`${prefix}_wing`)     ? document.getElementById(`${prefix}_wing`).value     : '',
    tehsil:   document.getElementById(`${prefix}_tehsil`)   ? document.getElementById(`${prefix}_tehsil`).value   : '',
    markaz:   document.getElementById(`${prefix}_markaz`)   ? document.getElementById(`${prefix}_markaz`).value   : '',
  };

  _scopeFillSelect(`${prefix}_district`, jDropdowns.districts || [], '— Select District —', ex.district || '');
  document.getElementById(`${prefix}_district`).disabled = false;

  if (levelIndex >= 1) onScopeDistrictChange(prefix, ex.wing || '');
  if (levelIndex >= 2) onScopeWingChange(prefix, ex.tehsil || '');
  if (levelIndex >= 3) onScopeTehsilChange(prefix, ex.markaz || '');
}

function onScopeDistrictChange(prefix, keepWing) {
  const district = document.getElementById(`${prefix}_district`).value;
  const wingEl   = document.getElementById(`${prefix}_wing`);
  if (!wingEl) return;
  if (!district) {
    wingEl.innerHTML = '<option value="">— Select District first —</option>';
    wingEl.disabled = true;
    _scopeClearDownstream(prefix, 'wing');
    return;
  }
  const wings = _scopeUniqueSorted((jDropdowns.jMap || []).filter(r => r.district === district).map(r => r.wing));
  _scopeFillSelect(`${prefix}_wing`, wings, '— Select Wing —', keepWing);
  wingEl.disabled = false;
  if (keepWing === undefined) _scopeClearDownstream(prefix, 'wing');
}

function onScopeWingChange(prefix, keepTehsil) {
  const district = document.getElementById(`${prefix}_district`).value;
  const wing     = document.getElementById(`${prefix}_wing`).value;
  const tehsilEl = document.getElementById(`${prefix}_tehsil`);
  if (!tehsilEl) return;
  if (!wing) {
    tehsilEl.innerHTML = '<option value="">— Select Wing first —</option>';
    tehsilEl.disabled = true;
    _scopeClearDownstream(prefix, 'tehsil');
    return;
  }
  const tehsils = _scopeUniqueSorted((jDropdowns.jMap || [])
    .filter(r => r.district === district && r.wing === wing).map(r => r.tehsil));
  _scopeFillSelect(`${prefix}_tehsil`, tehsils, '— Select Tehsil —', keepTehsil);
  tehsilEl.disabled = false;
  if (keepTehsil === undefined) _scopeClearDownstream(prefix, 'tehsil');
}

function onScopeTehsilChange(prefix, keepMarkaz) {
  const district = document.getElementById(`${prefix}_district`).value;
  const wing     = document.getElementById(`${prefix}_wing`).value;
  const tehsil   = document.getElementById(`${prefix}_tehsil`).value;
  const markazEl = document.getElementById(`${prefix}_markaz`);
  if (!markazEl) return;
  if (!tehsil) {
    markazEl.innerHTML = '<option value="">— Select Tehsil first —</option>';
    markazEl.disabled = true;
    return;
  }
  const markazes = _scopeUniqueSorted((jDropdowns.jMap || [])
    .filter(r => r.district === district && r.wing === wing && r.tehsil === tehsil).map(r => r.markaz));
  _scopeFillSelect(`${prefix}_markaz`, markazes, '— Select Markaz —', keepMarkaz);
  markazEl.disabled = false;
}

// Changing a parent level clears everything below it, per the
// "changing a parent must clear lower-level selections" requirement.
function _scopeClearDownstream(prefix, fromLevel) {
  const order = ['wing', 'tehsil', 'markaz'];
  const startAt = order.indexOf(fromLevel);
  order.forEach((lvl, i) => {
    if (i < startAt) return;
    const el = document.getElementById(`${prefix}_${lvl}`);
    if (el) el.value = '';
  });
}

// Reads back the currently-selected hierarchy values, trimmed to
// whatever the active Scope Type actually requires.
function readScopeHierarchy(prefix) {
  const type = document.getElementById(`${prefix}_type`).value;
  const levelIndex = SCOPE_LEVELS.indexOf(type);
  const raw = {
    district: document.getElementById(`${prefix}_district`) ? document.getElementById(`${prefix}_district`).value : '',
    wing:     document.getElementById(`${prefix}_wing`)     ? document.getElementById(`${prefix}_wing`).value     : '',
    tehsil:   document.getElementById(`${prefix}_tehsil`)   ? document.getElementById(`${prefix}_tehsil`).value   : '',
    markaz:   document.getElementById(`${prefix}_markaz`)   ? document.getElementById(`${prefix}_markaz`).value   : '',
  };
  return {
    district: levelIndex >= 0 ? raw.district : '',
    wing:     levelIndex >= 1 ? raw.wing     : '',
    tehsil:   levelIndex >= 2 ? raw.tehsil   : '',
    markaz:   levelIndex >= 3 ? raw.markaz   : '',
  };
}

// Validates the required-selection rules before save:
//   District level -> District
//   Wing level     -> District + Wing
//   Tehsil level    -> District + Wing + Tehsil
//   Markaz level    -> District + Wing + Tehsil + Markaz
// Returns an error message string, or '' if valid.
function validateScopeHierarchy(prefix, itemLabel) {
  const type = document.getElementById(`${prefix}_type`).value;
  if (type === 'All') return '';
  const h = readScopeHierarchy(prefix);
  const requiredByType = {
    District: ['district'],
    Wing:     ['district', 'wing'],
    Tehsil:   ['district', 'wing', 'tehsil'],
    Markaz:   ['district', 'wing', 'tehsil', 'markaz'],
  };
  const labels = { district: 'District', wing: 'Wing', tehsil: 'Tehsil', markaz: 'Markaz' };
  const missing = (requiredByType[type] || []).filter(f => !h[f]).map(f => labels[f]);
  if (missing.length) {
    return `A ${type}-level ${itemLabel || 'item'} needs: ${missing.join(', ')}.`;
  }
  return '';
}

// ── Thin KPI-specific wrappers (kept so existing onchange="..." calls
//    in the KPI modal's markup keep working unchanged) ──────────────
function renderKpiScopeValueUI(existing)      { renderScopeHierarchyUI('kc_scope', existing); }
function onKpiScopeDistrictChange(keepWing)   { onScopeDistrictChange('kc_scope', keepWing); }
function onKpiScopeWingChange(keepTehsil)     { onScopeWingChange('kc_scope', keepTehsil); }
function onKpiScopeTehsilChange(keepMarkaz)   { onScopeTehsilChange('kc_scope', keepMarkaz); }
function _kpiReadScopeHierarchy()             { return readScopeHierarchy('kc_scope'); }
function _kpiValidateScopeHierarchy()         { return validateScopeHierarchy('kc_scope', 'card'); }

// ── Open KPI modal: add ──────────────────────────────────────────
function openKpiCardModal() {
  document.getElementById('kpiCardModalTitle').textContent = 'Add Dashboard Card';
  document.getElementById('kc_title').value       = '';
  document.getElementById('kc_icon').value        = 'people-fill';
  document.getElementById('kc_color').value       = 'accent';
  document.getElementById('kc_desc').value        = '';
  document.getElementById('kc_page_module').value = 'dashboard';
  document.getElementById('kc_action_type').value = 'module';
  document.getElementById('kc_module_select').value = 'openHrModule';
  document.getElementById('kc_url_input').value   = '';
  document.getElementById('kc_active').value      = 'Yes';
  document.getElementById('kc_order').value       = '10';
  document.getElementById('kc_rowIndex').value    = '';
  document.getElementById('kc_scope_type').value  = 'All';
  renderKpiScopeValueUI();
  onKpiActionTypeChange();
  updateKpiPreview();
  kpiCardModalInst.show();
}

// ── Open KPI modal: edit ─────────────────────────────────────────
function editKpiCard(ri) {
  const row = kpiCardsData.find(r => String(r._id) === String(ri));
  if (!row) return;
  document.getElementById('kpiCardModalTitle').textContent = 'Edit Dashboard Card';
  document.getElementById('kc_title').value    = row['Card Title']       || '';
  document.getElementById('kc_icon').value     = row['Card Icon']        || 'people-fill';
  document.getElementById('kc_color').value    = row['Card Color']       || 'accent';
  document.getElementById('kc_desc').value     = row['Card Description'] || '';
  document.getElementById('kc_active').value   = row['Active']           || 'Yes';
  document.getElementById('kc_order').value    = row['Display Order']    || '10';
  document.getElementById('kc_rowIndex').value = ri;
  document.getElementById('kc_page_module').value = row['Module'] || 'dashboard';
  document.getElementById('kc_scope_type').value = row['Scope Type'] || 'All';
  renderKpiScopeValueUI({
    district: row['Scope District'] || '',
    wing:     row['Scope Wing']     || '',
    tehsil:   row['Scope Tehsil']   || '',
    markaz:   row['Scope Markaz']   || '',
  });

  const aType = row['Action Type'] || 'module';
  const aVal  = row['Action Value'] || '';
  document.getElementById('kc_action_type').value = aType;
  onKpiActionTypeChange();
  if (aType === 'url') {
    document.getElementById('kc_url_input').value = aVal;
  } else {
    const sel = document.getElementById('kc_module_select');
    const opt = Array.from(sel.options).find(o => o.value === aVal);
    sel.value = opt ? aVal : sel.options[0].value;
  }
  updateKpiPreview();
  kpiCardModalInst.show();
}

// ── Toggle URL vs Module field ───────────────────────────────────
function onKpiActionTypeChange() {
  const aType = document.getElementById('kc_action_type').value;
  document.getElementById('kc_module_wrap').style.display = aType === 'module' ? '' : 'none';
  document.getElementById('kc_url_wrap').style.display    = aType === 'url'    ? '' : 'none';
}

// ── Live card preview ────────────────────────────────────────────
function updateKpiPreview() {
  const title = document.getElementById('kc_title').value  || 'Card Title';
  const icon  = document.getElementById('kc_icon').value   || 'grid-fill';
  const color = document.getElementById('kc_color').value  || 'accent';
  const desc  = document.getElementById('kc_desc').value   || 'Card description…';
  const hex   = KPI_COLOR_HEX[color] || KPI_COLOR_HEX.accent;

  document.getElementById('kpiCardPreview').innerHTML = `
    <div class="kpi-preview-card" style="border-top-color:${hex}">
      <i class="bi bi-${icon} mc-icon" style="color:${hex}"></i>
      <div class="mc-title">${title}</div>
      <div class="mc-desc">${desc}</div>
      <div class="mc-arrow" style="color:${hex}">
        <i class="bi bi-arrow-right-circle-fill"></i> Open
      </div>
    </div>`;
}

// ── Submit KPI card ──────────────────────────────────────────────
function submitKpiCard() {
  const title  = document.getElementById('kc_title').value.trim();
  const aType  = document.getElementById('kc_action_type').value;
  const aVal   = aType === 'url'
    ? document.getElementById('kc_url_input').value.trim()
    : document.getElementById('kc_module_select').value.trim();

  if (!title) { showToast('Card Title is required.', false); return; }
  if (!aVal)  { showToast('Action Value is required.', false); return; }

  const scopeType = document.getElementById('kc_scope_type').value;
  const hierarchyError = _kpiValidateScopeHierarchy();
  if (hierarchyError) { showToast(hierarchyError, false); return; }
  const h = _kpiReadScopeHierarchy();
  const scopeValue = scopeType === 'All' ? '' : (h.markaz || h.tehsil || h.wing || h.district);

  const rowData = {
    'Card Title':       title,
    'Card Icon':        document.getElementById('kc_icon').value.trim(),
    'Card Color':       document.getElementById('kc_color').value.trim(),
    'Card Description': document.getElementById('kc_desc').value.trim(),
    'Action Type':      aType,
    'Action Value':     aVal,
    'Active':           document.getElementById('kc_active').value.trim(),
    'Display Order':    document.getElementById('kc_order').value.trim() || '10',
    'Module':           document.getElementById('kc_page_module').value,
    'Scope Type':       scopeType,
    'Scope Value':      scopeValue,
    'Scope District':   h.district,
    'Scope Wing':       h.wing,
    'Scope Tehsil':     h.tehsil,
    'Scope Markaz':     h.markaz,
  };

  const ri  = document.getElementById('kc_rowIndex').value || null;
  const btn = document.getElementById('saveKpiBtn');
  btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Saving…';

  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Card';
      if (res.success) {
        kpiCardModalInst.hide();
        showToast(res.message || 'Card saved!');
        loadKpiCardsTable();
        if (typeof loadDashboardKpiCards === 'function') loadDashboardKpiCards();
      } else showToast(res.message || 'Save failed.', false);
    })
    .withFailureHandler(err => {
      btn.disabled = false; btn.innerHTML = '<i class="bi bi-floppy-fill"></i> Save Card';
      showToast('Error: ' + err.message, false);
    })
    .saveKpiCard(rowData, ri, currentUser);
}

// ── Delete KPI card ──────────────────────────────────────────────
function confirmDeleteKpiCard(ri) {
  pendingDeleteRow  = ri;
  pendingDeleteType = 'kpi';
  deleteModalInst.show();
}