// ── Public module JS ──
// ══════════════════════════════════════════════════════════════════════
//  STATE
// ══════════════════════════════════════════════════════════════════════
let pubHeaders        = [];
let pubData           = [];
let currentPubSheet   = '';
let pubFilteredCache  = [];
let pubModal;
let pubDataLoaded     = false;

// Pagination state
let pubPageSize       = 50;
let pubCurrentPage    = 1;

// ── Row Editing Mode state ──────────────────────────────────────────
let pubRowEditModeEnabled = false;
let pubEditingRowKey      = null;   // Emis of the row currently being edited inline

// Master (read-only) column count A-I
const PUB_MASTER_COUNT = 9;

// System-managed Drive reference columns — set only by the cert-upload
// widget (school-cert-upload Edge Function), never by hand. Editing one
// directly would desync it from the actual Drive file: the next photo
// upload deletes whatever file the CURRENT drive-id points to before
// creating the replacement, so a hand-edited id/url here can point
// uploads at deleting/orphaning the wrong file. Always locked in Row
// Editing Mode, regardless of the generic `hidden` flag (also used for
// ordinary conditionally-shown fields that ARE editable, e.g. FTF bank
// details, Caregiver details).
const PUB_SYSTEM_REF_HEADERS = ['Fard Malikiat Pictures'];

// Editable field definitions J → AO
const PUB_EDITABLE_FIELDS = [
  { header: 'Physical Address of School', col: 'physical_address',            id: 'pub_PA' },
  { header: 'Latitude', col: 'latitude',            hint: 'Latitude (Number Only)',                                                                        id: 'pub_Lat',         type: 'number' },
  { header: 'Longitude', col: 'longitude',           hint: 'Longitude (Number Only)',                                                                        id: 'pub_Long',        type: 'number' },
  { header: 'Uc Name', col: 'uc_name',                                                                                                                     id: 'pub_UCName' },
  { header: 'Uc No.', col: 'uc_no',              hint: 'Uc No. (Number Only)',                                                                           id: 'pub_UCNo',        type: 'number' },
  { header: 'Na', col: 'na_no',                  hint: 'Na (Number Only)',                                                                               id: 'pub_NA',          type: 'number' },
  { header: 'Pp', col: 'pp_no',                  hint: 'Pp (Number Only)',                                                                               id: 'pub_PP',          type: 'number' },
  { header: 'Kanal', col: 'kanal',               hint: 'Kanal (Number Only)',                                                                            id: 'pub_Kanal',       type: 'number',  oninput: 'calcPubLand()' },
  { header: 'Marlas', col: 'marlas',              hint: 'Marlas (Number Only)',                                                                           id: 'pub_Marla',       type: 'number',  oninput: 'calcPubLand()' },
  { header: 'Sarsai', col: 'sarsai',              hint: 'Sarsai (Number Only)',                                                                           id: 'pub_Sarsai',      type: 'number',  oninput: 'calcPubLand()' },
  { header: 'Total Area Square Feet', col: 'total_area_sqft', hint: 'Total Area Square Feet (Auto Calculated by converting Kanal to Square Feets, marlas To square feet and sarsai and adding them together)', id: 'pub_TotalArea', readonly: true },
  { header: 'Total Covered Area Square Feet', col: 'total_covered_area_sqft', hint: 'Total Covered Area Square Feet (Number Only)',                                        id: 'pub_Covered',     type: 'number',  oninput: 'calcPubUncovered()' },
  { header: 'Total Uncovered Area Square Feet', col: 'total_uncovered_area_sqft', hint: 'Total Uncovered Area Square Feet (Number Only) Auto Calculated',                    id: 'pub_Uncovered',   readonly: true },
  { header: 'Total rooms', col: 'total_rooms',         hint: 'Total rooms (Number Only)',                                                                      id: 'pub_Rooms',       type: 'number',  oninput: 'calcPubRooms()' },
  { header: 'Used For Teaching', col: 'used_for_teaching',   hint: 'Used For Teaching (Number Only)',                                                                id: 'pub_Teaching',    type: 'number',  oninput: 'calcPubRooms()' },
  { header: 'Non Teaching Activities', col: 'non_teaching_activities', hint: 'Non Teaching Activities (Number Only)',                                                      id: 'pub_NonTeaching', readonly: true },
  { header: 'Total Washrooms', col: 'total_washrooms',     hint: 'Total Washrooms (Number Only)',                                                                  id: 'pub_Washrooms',   type: 'number' },
  { header: 'Electricity Source', col: 'electricity_source',  hint: 'Electricity Source (Wapda, Solar, Both)',                                                        id: 'pub_Elect',       type: 'select',  options: ['Wapda', 'Solar', 'Both'] },
  { header: 'Boundary Wall', col: 'boundary_wall_status',       hint: 'Boundary Wall (Complete/Partial)',                                                               id: 'pub_BWStatus',    type: 'select',  options: ['Complete', 'Partial'], onchange: 'handlePubBW()' },
  { header: 'Required Boundary Wall', col: 'required_boundary_wall', hint: 'Required Boundary Wall (Number Only) — only applies if Partial',                              id: 'pub_BWFeet',      type: 'number',  hidden: true },
  { header: 'Total Furniture', col: 'total_furniture',     hint: 'Total Furniture (Write no of students for which available) (Number Only)',                       id: 'pub_Furniture',   type: 'number' },
  { header: 'Total Enrollment', col: 'total_enrollment',    hint: 'Total Enrollment (Number Only)',                                                                 id: 'pub_Enroll',      type: 'number',  oninput: 'calcPubLand()' },
  { header: 'School Category', col: 'school_category',     hint: 'School Category (Auto Calculated on Front End)',                                                 id: 'pub_Category',    readonly: true },
  { header: 'ECCE Room Available', col: 'ecce_room_available', hint: 'Is ECCE Room Available (Yes/No)',                                                                id: 'pub_ECCEAvail',   type: 'select',  options: ['Yes', 'No'], onchange: 'handlePubECCE()' },
  { header: 'ECCE Under Project', col: 'ecce_under_project',  hint: 'Under Project — only applies if ECCE Room Available is Yes',                                    id: 'pub_ECCEProject', type: 'select',  options: ['PHCIP', 'QAED', 'Prepared by School', 'Other'], hidden: true },
  { header: 'Caregiver Name', col: 'ecce_caregiver_name',      hint: 'Care Giver Name — only applies if ECCE Room Available is Yes',                                  id: 'pub_CGName',      hidden: true },
  { header: 'Caregiver Gender', col: 'ecce_caregiver_gender',    hint: 'Care Giver Gender — only applies if ECCE Room Available is Yes',                                 id: 'pub_CGGender',    type: 'select',  options: ['Male', 'Female'], hidden: true },
  { header: 'Caregiver CNIC', col: 'ecce_caregiver_cnic',      hint: 'Care Giver CNIC — only applies if ECCE Room Available is Yes',                                   id: 'pub_CGCnic',      hidden: true },
  { header: 'Caregiver Cell No', col: 'ecce_caregiver_cell_no',   hint: 'Care Giver Cell No — only applies if ECCE Room Available is Yes',                                id: 'pub_CGCell',      hidden: true },
  { header: 'Bank Name', col: 'bank_name',                                                                                                                   id: 'pub_Bank' },
  { header: 'Address', col: 'bank_address',                                                                                                                     id: 'pub_BankAddr' },
  { header: 'Branch Code', col: 'branch_code',                                                                                                                 id: 'pub_Branch' },
  { header: 'IBAN NO.', col: 'iban_no',                                                                                                                    id: 'pub_IBAN' },
  { header: 'Does School Have FTF Account', col: 'has_ftf_account', hint: 'Does School Have FTF Account? (Yes/No)',                                        id: 'pub_FTFAvail',    type: 'select',  options: ['Yes', 'No'], onchange: 'handlePubFTF()' },
  { header: 'FTF Bank Name', col: 'ftf_bank_name',                  hint: 'FTF Bank Name — only applies if FTF Account is Yes',                              id: 'pub_FTFBank',     hidden: true },
  { header: 'FTF Bank Branch', col: 'ftf_bank_branch',                hint: 'FTF Bank Branch — only applies if FTF Account is Yes',                            id: 'pub_FTFBranch',   hidden: true },
  { header: 'FTF IBAN No. / Account No.', col: 'ftf_iban_account_no',    hint: 'FTF IBAN No. / Account No. — only applies if FTF Account is Yes',                  id: 'pub_FTFIban',     hidden: true },
  { header: 'Fard Malikiat Pictures', col: 'fard_malikiat_pics', id: 'pub_fard_malikiat_pic', photo: true, wide: true, maxPhotos: 6 },
  { header: 'Status', col: 'status',              hint: 'Status (Active/Out Sourced)',                                                                    id: 'pub_Status',      type: 'select',  options: ['Active', 'Out Sourced'] }
];

// Header key tracking for cascade filters
let pubFHeaders = { district: '', tehsil: '', wing: '', markaz: '', emis: '' };

// ── NEW: Store filtered school hierarchy for dropdowns ──────────────
let pubSchoolHierarchy = [];

// ══════════════════════════════════════════════════════════════════════
//  INIT
// ══════════════════════════════════════════════════════════════════════
window.addEventListener('DOMContentLoaded', () => {
  pubModal = new bootstrap.Modal(document.getElementById('publicSchoolModal'));
  // Page size dropdown
  document.getElementById('pubPageSize').addEventListener('change', function() {
    pubPageSize = parseInt(this.value);
    pubCurrentPage = 1;
    applyPubFilters();
  });
});

// ══════════════════════════════════════════════════════════════════════
//  OPEN MODULE
//  sheetName: 'Public'  → Active schools
//             'Out Sourced School' → Outsourced schools
// ══════════════════════════════════════════════════════════════════════
function openPublicModule(sheetName) {
  currentPubSheet   = sheetName;
  pubDataLoaded     = false;
  pubData           = [];
  pubHeaders        = [];
  pubFilteredCache  = [];
  pubSchoolHierarchy = [];

  document.getElementById('pubCurrentSheet').textContent = (typeof PUB_SHEET_LABEL !== 'undefined' && PUB_SHEET_LABEL[sheetName]) || sheetName;
  document.getElementById('pubRecordCount').innerHTML    = '<i class="bi bi-database"></i> —';
  const catEl = document.getElementById('pubFltCategory');
  if (catEl) catEl.value = sheetName;

  // ★ HIDE THE ADD SCHOOL BUTTON ALWAYS (removed from public module)
  document.getElementById('btnPubAdd').style.display = 'none';

  if (typeof switchGlobalTab === 'function') switchGlobalTab('publicDataView', null);
  if (typeof loadKpiCardsForModule === 'function') {
    loadKpiCardsForModule('public_schools', 'publicKpiGrid', 'publicKpiSection');
  }

  _pubShowEmptyState('Loading data…', true);

  ['pubFltDistrict','pubFltTehsil','pubFltWing','pubFltMarkaz','pubFltEmis','pubSearchInput']
    .forEach(id => {
      const el = document.getElementById(id);
      if (el) el.tagName === 'SELECT' ? (el.innerHTML = '<option value="">All</option>') : (el.value = '');
    });

  // Leaving/re-entering the module always resets Row Editing Mode.
  pubRowEditModeEnabled = false;
  pubEditingRowKey = null;
  const rowEditToggle = document.getElementById('pubRowEditToggle');
  if (rowEditToggle) rowEditToggle.checked = false;

  // Step 1: Load filtered school hierarchy for dropdowns
  google.script.run
    .withSuccessHandler(function(schools) {
      pubSchoolHierarchy = schools || [];
      // Step 2: Load the actual data rows
      google.script.run
        .withSuccessHandler(res => {
          if (!res || !res.success) {
            _pubShowEmptyState('Error loading data. Please try again.', false);
            return;
          }
          pubHeaders       = res.headers;
          pubData          = res.data;
          pubDataLoaded    = true;

          setupPubFilterHeaders();
          // Populate dropdowns from schoolHierarchy (not from pubData)
          populatePubFiltersFromHierarchy();
          // Lock/grey out dropdowns per the user's jurisdiction level.
          // Option restriction itself comes from RLS on `schools` —
          // this only controls which selects are interactive.
          if (typeof applyJurisdictionLock === 'function') {
            applyJurisdictionLock(
              { district: 'pubFltDistrict', wing: 'pubFltWing', tehsil: 'pubFltTehsil', markaz: 'pubFltMarkaz' },
              typeof currentUser !== 'undefined' ? currentUser : null
            );
          }

          buildPublicForm();

          _pubShowEmptyState('Select your filters above and click Filter Data to load records.', false);
          document.getElementById('pubRecordCount').innerHTML =
            `<i class="bi bi-database"></i> ${pubData.length} Total`;
        })
        .withFailureHandler(err => {
          _pubShowEmptyState('Server error: ' + err.message, false);
        })
        .getPublicDashboardData(currentUser, sheetName);
    })
    .withFailureHandler(err => {
      _pubShowEmptyState('Error loading school hierarchy: ' + err.message, false);
    })
    .getSchoolHierarchyForUser(currentUser);
}

// Helper: toggle between empty-state div and table
function _pubShowEmptyState(msg, isLoading) {
  const empty = document.getElementById('pubEmptyState');
  const wrap  = document.getElementById('pubTableWrap');
  if (empty) {
    empty.style.display = 'block';
    empty.innerHTML = isLoading
      ? `<span class="spinner-border spinner-border-sm"></span> <span style="margin-left:8px">${msg}</span>`
      : `<i class="bi bi-funnel"></i><p>${msg}</p>`;
  }
  if (wrap) wrap.style.display = 'none';
  document.getElementById('pubTHead').innerHTML = '';
  document.getElementById('pubTBody').innerHTML = '';
}

// ══════════════════════════════════════════════════════════════════════
//  FILTER HEADER MAPPING
// ══════════════════════════════════════════════════════════════════════
function setupPubFilterHeaders() {
  const findH = (keys) =>
    pubHeaders.find(h => keys.some(k => String(h).toLowerCase().includes(k))) || '';
  pubFHeaders.district = findH(['district', 'distr']);
  pubFHeaders.tehsil   = findH(['tehsil']);
  pubFHeaders.wing     = findH(['wing']);
  pubFHeaders.markaz   = findH(['markaz name', 'markaz']);
  pubFHeaders.emis     = findH(['emis', 'reg no']);
}

// ── NEW: Populate filters from schoolHierarchy ──────────────────────
function populatePubFiltersFromHierarchy() {
  const dists = [...new Set(pubSchoolHierarchy.map(s => s.d).filter(Boolean))].sort();
  const wings = [...new Set(pubSchoolHierarchy.map(s => s.w).filter(Boolean))].sort();
  const tehsils = [...new Set(pubSchoolHierarchy.map(s => s.t).filter(Boolean))].sort();
  const markazs = [...new Set(pubSchoolHierarchy.map(s => s.m).filter(Boolean))].sort();

  const popSelect = (id, items) => {
    const el = document.getElementById(id);
    if (!el) return;
    const cur = el.value;
    el.innerHTML = '<option value="">All</option>' +
      items.map(v => `<option value="${escHtml(v)}">${escHtml(v)}</option>`).join('');
    if (items.includes(cur)) el.value = cur;
  };

  popSelect('pubFltDistrict', dists);
  popSelect('pubFltWing', wings);
  popSelect('pubFltTehsil', tehsils);
  popSelect('pubFltMarkaz', markazs);
}

// ══════════════════════════════════════════════════════════════════════
//  CASCADE FILTER – uses schoolHierarchy (not pubData)
// ══════════════════════════════════════════════════════════════════════
function updatePubCascades(trigger) {
  const d = document.getElementById('pubFltDistrict').value;
  const t = document.getElementById('pubFltTehsil').value;
  const w = document.getElementById('pubFltWing').value;

  let filteredSchools = [...pubSchoolHierarchy];

  if (trigger === 'District') {
    if (d) filteredSchools = filteredSchools.filter(s => s.d === d);
    const wings = [...new Set(filteredSchools.map(s => s.w).filter(Boolean))].sort();
    const tehsils = [...new Set(filteredSchools.map(s => s.t).filter(Boolean))].sort();
    const markazs = [...new Set(filteredSchools.map(s => s.m).filter(Boolean))].sort();

    popSelect('pubFltWing', wings);
    document.getElementById('pubFltWing').value = '';
    popSelect('pubFltTehsil', tehsils);
    document.getElementById('pubFltTehsil').value = '';
    popSelect('pubFltMarkaz', markazs);
    document.getElementById('pubFltMarkaz').value = '';
    return;
  }

  if (d) filteredSchools = filteredSchools.filter(s => s.d === d);
  if (trigger === 'Tehsil') {
    if (t) filteredSchools = filteredSchools.filter(s => s.t === t);
    const wings = [...new Set(filteredSchools.map(s => s.w).filter(Boolean))].sort();
    const markazs = [...new Set(filteredSchools.map(s => s.m).filter(Boolean))].sort();

    popSelect('pubFltWing', wings);
    document.getElementById('pubFltWing').value = '';
    popSelect('pubFltMarkaz', markazs);
    document.getElementById('pubFltMarkaz').value = '';
    return;
  }

  if (t) filteredSchools = filteredSchools.filter(s => s.t === t);
  if (trigger === 'Wing') {
    if (w) filteredSchools = filteredSchools.filter(s => s.w === w);
    const markazs = [...new Set(filteredSchools.map(s => s.m).filter(Boolean))].sort();
    popSelect('pubFltMarkaz', markazs);
    document.getElementById('pubFltMarkaz').value = '';
  }
}

function popSelect(id, items) {
  const el = document.getElementById(id);
  if (!el) return;
  const cur = el.value;
  el.innerHTML = '<option value="">All</option>' +
    items.map(v => `<option value="${escHtml(v)}">${escHtml(v)}</option>`).join('');
  if (items.includes(cur)) el.value = cur;
}

// ══════════════════════════════════════════════════════════════════════
//  APPLY FILTERS – uses pubData (filtered rows)
// ══════════════════════════════════════════════════════════════════════
function applyPubFilters() {
  if (!pubDataLoaded) {
    if (typeof showToast === 'function') showToast('Data is still loading, please wait.', false);
    return;
  }

  const d = document.getElementById('pubFltDistrict').value;
  const t = document.getElementById('pubFltTehsil').value;
  const w = document.getElementById('pubFltWing').value;
  const m = document.getElementById('pubFltMarkaz').value;
  const e = document.getElementById('pubFltEmis').value.toLowerCase().trim();
  const q = document.getElementById('pubSearchInput').value.toLowerCase().trim();

  let fData = [...pubData];
  if (d && pubFHeaders.district) fData = fData.filter(r => r[pubFHeaders.district] === d);
  if (t && pubFHeaders.tehsil)   fData = fData.filter(r => r[pubFHeaders.tehsil]   === t);
  if (w && pubFHeaders.wing)     fData = fData.filter(r => r[pubFHeaders.wing]     === w);
  if (m && pubFHeaders.markaz)   fData = fData.filter(r => r[pubFHeaders.markaz]   === m);
  if (e && pubFHeaders.emis)     fData = fData.filter(r => String(r[pubFHeaders.emis]).toLowerCase().includes(e));
  if (q) fData = fData.filter(r => Object.values(r).some(v => String(v).toLowerCase().includes(q)));

  // ★ NEW: Sort by Markaz Name (A → Z), then EMIS Code (ascending)
  if (pubFHeaders.markaz && pubFHeaders.emis) {
    fData.sort((a, b) => {
      const markazA = (a[pubFHeaders.markaz] || '').toString().toLowerCase();
      const markazB = (b[pubFHeaders.markaz] || '').toString().toLowerCase();
      if (markazA < markazB) return -1;
      if (markazA > markazB) return 1;
      const emisA = parseInt((a[pubFHeaders.emis] || '').toString(), 10) || 0;
      const emisB = parseInt((b[pubFHeaders.emis] || '').toString(), 10) || 0;
      return emisA - emisB;
    });
  }

  pubFilteredCache = fData;

  // Pagination
  const totalRecords = fData.length;
  const totalPages = Math.ceil(totalRecords / pubPageSize);
  if (pubCurrentPage > totalPages) pubCurrentPage = totalPages || 1;
  const start = (pubCurrentPage - 1) * pubPageSize;
  const pageData = fData.slice(start, start + pubPageSize);

  document.getElementById('pubEmptyState').style.display  = 'none';
  document.getElementById('pubTableWrap').style.display   = 'block';

  document.getElementById('pubRecordCount').innerHTML =
    `<i class="bi bi-database"></i> ${totalRecords} Records (Page ${pubCurrentPage}/${totalPages})`;

  if (!fData.length) {
    document.getElementById('pubTHead').innerHTML = '';
    document.getElementById('pubTBody').innerHTML =
      `<tr><td colspan="10" style="text-align:center;padding:30px;color:var(--t3)">
         No records match the selected filters.
       </td></tr>`;
    return;
  }

  document.getElementById('pubTHead').innerHTML =
    `<tr><th>Actions</th>${pubHeaders.map(h => `<th>${escHtml(h)}</th>`).join('')}</tr>`;

  document.getElementById('pubTBody').innerHTML = pageData.map(row => {
    const keyVal = String(row[pubHeaders[0]] || '');
    const keyValJs = _pubJsEsc(keyVal);
    const isEditingThisRow = pubRowEditModeEnabled && pubEditingRowKey === keyVal;

    if (isEditingThisRow) {
      return `<tr class="pub-row-editing">
        <td class="pub-row-edit-actions">
          <button class="tbl-btn btn-save" title="Save" onclick="savePubRowEdit('${keyValJs}')">
            <i class="bi bi-check-lg"></i>
          </button>
          <button class="tbl-btn btn-cancel" title="Cancel" onclick="cancelPubRowEdit()">
            <i class="bi bi-x-lg"></i>
          </button>
        </td>
        ${pubHeaders.map((h, i) => _renderPubRowEditCell(h, i, row, keyVal)).join('')}
      </tr>`;
    }

    // ── Incomplete-data highlighting: any blank field (other than the
    // photo/system-ref columns, which already show their own "no
    // photos" state) marks its cell orange and flags the whole row.
    let rowIncomplete = false;
    const cellsHtml = pubHeaders.map(h => {
      if (PUB_SYSTEM_REF_HEADERS.includes(h)) {
        return `<td>${certPhotoCellHtml(row[h])}</td>`;
      }
      const isEmpty = _pubIsBlank(row[h]);
      if (isEmpty) rowIncomplete = true;
      return `<td${isEmpty ? ' class="cell-missing" title="Missing / not yet updated"' : ''}>${escHtml(String(row[h] || ''))}</td>`;
    }).join('');

    return `<tr${rowIncomplete ? ' class="row-incomplete" title="This school has one or more missing/incomplete fields"' : ''}>
      <td>
        <button class="tbl-btn btn-edit" title="Edit in form" onclick="editPublic('${keyValJs}')">
          <i class="bi bi-pencil-square"></i>
        </button>
        ${pubRowEditModeEnabled ? `
        <button class="tbl-btn btn-row-edit" title="Edit row inline" onclick="startPubRowEdit('${keyValJs}')">
          <i class="bi bi-pencil-square"></i>
        </button>` : ''}
      </td>
      ${cellsHtml}
    </tr>`;
  }).join('');

  // Add pagination controls
  const paginationHtml = totalPages > 1 ? `
    <div style="display:flex; justify-content:center; align-items:center; gap:10px; margin-top:15px;">
      <button class="btn btn-outline-secondary btn-sm" onclick="pubGoPage(${pubCurrentPage - 1})" ${pubCurrentPage === 1 ? 'disabled' : ''}>Previous</button>
      <span>Page ${pubCurrentPage} of ${totalPages}</span>
      <button class="btn btn-outline-secondary btn-sm" onclick="pubGoPage(${pubCurrentPage + 1})" ${pubCurrentPage === totalPages ? 'disabled' : ''}>Next</button>
    </div>
  ` : '';
  const tblWrap = document.getElementById('pubTableWrap');
  const existingPagination = tblWrap.querySelector('.pub-pagination');
  if (existingPagination) existingPagination.remove();
  if (paginationHtml) {
    const div = document.createElement('div');
    div.className = 'pub-pagination';
    div.innerHTML = paginationHtml;
    tblWrap.appendChild(div);
  }
}

function pubGoPage(page) {
  const total = Math.ceil(pubFilteredCache.length / pubPageSize);
  if (page < 1 || page > total) return;
  pubCurrentPage = page;
  applyPubFilters();
}

// ══════════════════════════════════════════════════════════════════════
//  ROW EDITING MODE — inline table editing without opening the full form
//  Locked columns = the Master fields (A-I: Emis, School Name, District,
//  Wing, Tehsil, Markaz Name, Level, Type, Area) — same set that's
//  already read-only in the full Add/Edit form (buildPublicForm above).
//  Only fields in PUB_EDITABLE_FIELDS can ever be changed here.
// ══════════════════════════════════════════════════════════════════════

function togglePubRowEditMode() {
  pubRowEditModeEnabled = document.getElementById('pubRowEditToggle').checked;
  pubEditingRowKey = null;
  if (pubFilteredCache.length || pubDataLoaded) applyPubFilters();
}

function startPubRowEdit(keyVal) {
  pubEditingRowKey = keyVal;
  applyPubFilters();
}

function cancelPubRowEdit() {
  pubEditingRowKey = null;
  applyPubFilters();
}

// Build a single <td> for a row in inline-edit mode.
// i < PUB_MASTER_COUNT → always locked/read-only (master/identity column).
function _renderPubRowEditCell(header, i, row, keyVal) {
  const val = row[header] != null ? row[header] : '';

  if (i < PUB_MASTER_COUNT) {
    return `<td class="pub-row-locked" title="Locked — cannot be changed here">${escHtml(String(val))} <i class="bi bi-lock-fill" style="opacity:.5;font-size:.7em"></i></td>`;
  }

  if (PUB_SYSTEM_REF_HEADERS.includes(header)) {
    // "View" buttons only — never the raw Drive file id/url/JSON as
    // visible text, here or anywhere else. See certPhotoCellHtml.
    return `<td class="pub-row-locked" title="Uploaded via the certificate picture widget — cannot be edited here">${certPhotoCellHtml(val)}</td>`;
  }

  const f = PUB_EDITABLE_FIELDS.find(fc => fc.header === header);
  if (!f) {
    return `<td>${escHtml(String(val))}</td>`;
  }

  const cellId = `pre_${f.id}_${_pubSafeIdPart(keyVal)}`;

  if (f.readonly) {
    // Computed fields (Total Area, Total Uncovered Area, etc.)
    return `<td><input type="text" id="${cellId}" data-header="${escHtml(header)}" value="${escHtml(String(val))}" readonly style="width:100%;background:transparent;border:none"></td>`;
  }

  if (f.type === 'select') {
    const opts = f.options.map(o =>
      `<option ${o === val ? 'selected' : ''}>${escHtml(o)}</option>`).join('');
    return `<td><select id="${cellId}" data-header="${escHtml(header)}" style="width:100%">
              <option value="">Select</option>${opts}
            </select></td>`;
  }

  return `<td><input type="${f.type || 'text'}" id="${cellId}" data-header="${escHtml(header)}" value="${escHtml(String(val))}" style="width:100%"></td>`;
}

function _pubSafeIdPart(v) {
  return String(v).replace(/[^a-zA-Z0-9_-]/g, '_');
}

function _pubJsEsc(v) {
  return String(v).replace(/\\/g, '\\\\').replace(/'/g, "\\'");
}

// Treats null/undefined/whitespace-only as "blank" — used to flag
// missing/not-yet-updated values in the table (orange highlighting).
function _pubIsBlank(v) {
  return v === null || v === undefined || String(v).trim() === '';
}

function savePubRowEdit(keyVal) {
  const safe = _pubSafeIdPart(keyVal);
  const dataObj = { 'Emis': keyVal }; // identifier only — master/locked columns are never included, so they can never be overwritten

  PUB_EDITABLE_FIELDS.forEach(f => {
    if (f.readonly) return; // computed fields aren't user-editable here either
    if (PUB_SYSTEM_REF_HEADERS.includes(f.header)) return; // never touch Drive reference columns — cert-upload widget owns these
    const el = document.getElementById(`pre_${f.id}_${safe}`);
    if (el) dataObj[f.header] = el.value;
  });

  const btn = event?.currentTarget;
  if (btn) { btn.disabled = true; btn.innerHTML = '<span class="spinner-border spinner-border-sm"></span>'; }

  const activeUser = (typeof currentUser !== 'undefined') ? currentUser : null;

  google.script.run
    .withSuccessHandler(res => {
      if (res && res.success) {
        if (typeof showToast === 'function') showToast('Row saved successfully', true);
        pubEditingRowKey = null;
        // Reload from the database so the table reflects the
        // authoritative saved state (same pattern the full form uses).
        openPublicModule(currentPubSheet);
      } else {
        alert('Save Failed: ' + (res ? res.message : 'Unknown error'));
        if (btn) { btn.disabled = false; btn.innerHTML = '<i class="bi bi-check-lg"></i>'; }
      }
    })
    .withFailureHandler(err => {
      alert('Row save crash: ' + err.message);
      if (btn) { btn.disabled = false; btn.innerHTML = '<i class="bi bi-check-lg"></i>'; }
    })
    .savePublicSchool(dataObj, activeUser, currentPubSheet);
}

// ══════════════════════════════════════════════════════════════════════
//  FORM BUILD
// ══════════════════════════════════════════════════════════════════════
function buildPublicForm() {
  // Master fields (A-I) — read-only
  const mGrid = document.getElementById('pubMasterGrid');
  mGrid.innerHTML = '';
  for (let i = 0; i < PUB_MASTER_COUNT; i++) {
    if (pubHeaders[i]) {
      mGrid.innerHTML +=
        `<div class="ff ff-locked" id="wrap_pub_m_${i}">
           <span class="flabel">${escHtml(pubHeaders[i])}</span>
           <input type="text" id="pub_m_${i}" readonly>
         </div>`;
    }
  }

  // Editable fields (J-AO)
  const eGrid = document.getElementById('pubEditableGrid');
  eGrid.innerHTML = '';
  PUB_EDITABLE_FIELDS.forEach(f => {
    if (f.photo) {
      eGrid.innerHTML += renderCertField(f);
      return;
    }
    const input = f.type === 'select'
      ? `<select id="${f.id}" data-header="${f.header}" ${f.onchange ? `onchange="${f.onchange}"` : ''}>
           <option value="">Select</option>
           ${f.options.map(o => `<option>${o}</option>`).join('')}
         </select>`
      : `<input
           type="${f.type || 'text'}"
           id="${f.id}"
           data-header="${f.header}"
           ${f.readonly ? 'readonly' : ''}
           ${f.oninput  ? `oninput="${f.oninput}"` : ''}
         >`;

    eGrid.innerHTML +=
      `<div class="ff${f.readonly ? ' ff-locked' : ''}" id="wrap_${f.id}" ${f.hidden ? 'style="display:none"' : ''}>
         <span class="flabel" title="${f.hint || f.header}">${f.hint || f.header}</span>
         ${input}
         <div class="field-error">Invalid value</div>
       </div>`;
  });
  certWidgetSyncAll();
}

function _pubApplyAltSheetUi() {
  const alt = (currentPubSheet === 'PEF' || currentPubSheet === 'PIEMA');
  ['wrap_pub_Status', 'wrap_pub_FardMalikiat'].forEach(id => { const w = document.getElementById(id); if (w) w.style.display = alt ? 'none' : ''; });
  PUB_EDITABLE_FIELDS.filter(f => f.photo).forEach(f => { const w = document.getElementById('wrap_' + f.id); if (w) w.style.display = alt ? 'none' : ''; });
  const t = document.querySelector('#publicSchoolModal .modal-hdr-title');
  if (t) t.textContent = alt ? ('Manage ' + currentPubSheet + ' School Record') : 'Manage Public/Outsourced Record';
}

function editPublic(keyVal) {
  const row = pubData.find(r => String(r[pubHeaders[0]]) === String(keyVal));
  if (!row) return;
  _pubApplyAltSheetUi();

  document.getElementById('pubEditId').value = keyVal;
  for (let i = 0; i < PUB_MASTER_COUNT; i++) {
    const el = document.getElementById('pub_m_' + i);
    if (el && pubHeaders[i]) el.value = row[pubHeaders[i]] || '';
  }
  PUB_EDITABLE_FIELDS.forEach(f => {
    const el = document.getElementById(f.id);
    if (!el) return;
    if (f.photo) {
      // Same fix as editPrivate() in private_schools.js — row[f.header]
      // is jsonb (a real Array) from Supabase, not a JSON string.
      // Assigning it straight into el.value would let the DOM silently
      // coerce it to "[object Object]", losing every already-uploaded
      // picture the moment the form was reopened.
      el.value = JSON.stringify(_certNormalizePhotos(row[f.header]));
      return;
    }
    el.value = row[f.header] || '';
  });
  handlePubBW();
  handlePubECCE();
  handlePubFTF();
  document.querySelectorAll('.ff-invalid').forEach(el => el.classList.remove('ff-invalid'));
  certWidgetSyncAll();
  pubModal.show();
}

function openPublicModal() {
  document.getElementById('pubEditId').value = '';
  for (let i = 0; i < PUB_MASTER_COUNT; i++) {
    const el = document.getElementById('pub_m_' + i);
    if (el) el.value = '';
  }
  PUB_EDITABLE_FIELDS.forEach(f => {
    const el = document.getElementById(f.id);
    if (el) el.value = '';
  });
  document.querySelectorAll('.ff-invalid').forEach(el => el.classList.remove('ff-invalid'));
  certWidgetSyncAll();
  pubModal.show();
}

// ══════════════════════════════════════════════════════════════════════
//  CALCULATIONS
// ══════════════════════════════════════════════════════════════════════
function calcPubLand() {
  const k = parseFloat(document.getElementById('pub_Kanal')?.value  || 0);
  const m = parseFloat(document.getElementById('pub_Marla')?.value  || 0);
  const s = parseFloat(document.getElementById('pub_Sarsai')?.value || 0);
  const tSqFt = (k * 5445) + (m * 272.25) + (s * 30.25);
  const totEl = document.getElementById('pub_TotalArea');
  if (totEl) totEl.value = (isNaN(tSqFt) || tSqFt === 0) ? '' : tSqFt.toFixed(2);
  calcPubUncovered();

  const enrol  = parseInt(document.getElementById('pub_Enroll')?.value || 0);
  const catEl  = document.getElementById('pub_Category');
  if (catEl) {
    if      (enrol > 2000) catEl.value = 'A+';
    else if (enrol >= 500) catEl.value = 'A';
    else if (enrol > 0)    catEl.value = 'B';
    else                   catEl.value = '';
  }
}

function calcPubUncovered() {
  const total = parseFloat(document.getElementById('pub_TotalArea')?.value || 0);
  const cov   = parseFloat(document.getElementById('pub_Covered')?.value   || 0);
  const el    = document.getElementById('pub_Uncovered');
  if (el) el.value = (!isNaN(total) && !isNaN(cov)) ? Math.max(0, total - cov).toFixed(2) : '';
}

function calcPubRooms() {
  const t  = parseInt(document.getElementById('pub_Rooms')?.value    || 0);
  const u  = parseInt(document.getElementById('pub_Teaching')?.value || 0);
  const el = document.getElementById('pub_NonTeaching');
  if (el) el.value = (!isNaN(t) && !isNaN(u)) ? Math.max(0, t - u) : '';
}

function handlePubBW() {
  const stat = document.getElementById('pub_BWStatus')?.value;
  const wrap = document.getElementById('wrap_pub_BWFeet');
  if (wrap) {
    wrap.style.display = (stat === 'Partial') ? 'block' : 'none';
    if (stat !== 'Partial') {
      const feetEl = document.getElementById('pub_BWFeet');
      if (feetEl) feetEl.value = '';
    }
  }
}

function handlePubECCE() {
  const avail = document.getElementById('pub_ECCEAvail')?.value;
  const show  = avail === 'Yes';
  const ids   = ['pub_ECCEProject', 'pub_CGName', 'pub_CGGender', 'pub_CGCnic', 'pub_CGCell'];
  ids.forEach(id => {
    const wrap = document.getElementById('wrap_' + id);
    if (wrap) wrap.style.display = show ? 'block' : 'none';
    if (!show) {
      const el = document.getElementById(id);
      if (el) el.value = '';
    }
  });
}

function handlePubFTF() {
  const avail = document.getElementById('pub_FTFAvail')?.value;
  const show  = avail === 'Yes';
  const ids   = ['pub_FTFBank', 'pub_FTFBranch', 'pub_FTFIban'];
  ids.forEach(id => {
    const wrap = document.getElementById('wrap_' + id);
    if (wrap) wrap.style.display = show ? 'block' : 'none';
    if (!show) {
      const el = document.getElementById(id);
      if (el) el.value = '';
    }
  });
}

// ══════════════════════════════════════════════════════════════════════
//  SAVE
// ══════════════════════════════════════════════════════════════════════
function submitPublicForm() {
  const emisVal = document.getElementById('pub_m_0')?.value.trim();
  const nameVal = document.getElementById('pub_m_1')?.value.trim();
  if (!emisVal) {
    if (typeof showToast === 'function') showToast('Emis code is required.', false);
    return;
  }
  if (!nameVal) {
    if (typeof showToast === 'function') showToast('School Name is required.', false);
    return;
  }

  const iban = document.getElementById('pub_IBAN')?.value.trim().replace(/\s/g, '') || '';
  if (iban.length > 0 && iban.length !== 24) {
    document.getElementById('wrap_pub_IBAN').classList.add('ff-invalid');
    if (typeof showToast === 'function') showToast('IBAN must be exactly 24 characters', false);
    return;
  }

  const ftfAvail = document.getElementById('pub_FTFAvail')?.value;
  if (ftfAvail === 'Yes') {
    const ftfBankEl   = document.getElementById('pub_FTFBank');
    const ftfBranchEl = document.getElementById('pub_FTFBranch');
    const ftfIbanEl   = document.getElementById('pub_FTFIban');
    const ftfBank   = ftfBankEl?.value.trim() || '';
    const ftfBranch = ftfBranchEl?.value.trim() || '';
    const ftfIban   = ftfIbanEl?.value.trim().replace(/\s/g, '') || '';
    if (!ftfBank) {
      document.getElementById('wrap_pub_FTFBank').classList.add('ff-invalid');
      if (typeof showToast === 'function') showToast('FTF Bank Name is required when FTF Account is Yes.', false);
      return;
    }
    if (!ftfBranch) {
      document.getElementById('wrap_pub_FTFBranch').classList.add('ff-invalid');
      if (typeof showToast === 'function') showToast('FTF Bank Branch is required when FTF Account is Yes.', false);
      return;
    }
    if (!ftfIban) {
      document.getElementById('wrap_pub_FTFIban').classList.add('ff-invalid');
      if (typeof showToast === 'function') showToast('FTF IBAN No. / Account No. is required when FTF Account is Yes.', false);
      return;
    }
    if (ftfIban.length !== 24) {
      document.getElementById('wrap_pub_FTFIban').classList.add('ff-invalid');
      if (typeof showToast === 'function') showToast('FTF IBAN No. / Account No. must be exactly 24 characters', false);
      return;
    }
  }

  let dataObj = {};
  dataObj._isNew = !document.getElementById('pubEditId').value;
  dataObj[pubHeaders[0]] = document.getElementById('pubEditId').value;
  for (let i = 0; i < PUB_MASTER_COUNT; i++) {
    if (pubHeaders[i]) dataObj[pubHeaders[i]] = document.getElementById('pub_m_' + i).value;
  }
  PUB_EDITABLE_FIELDS.forEach(f => {
    if (PUB_SYSTEM_REF_HEADERS.includes(f.header)) return; // never touch Drive reference columns — cert-upload widget owns these (same exclusion savePubRowEdit already applies)
    const el = document.getElementById(f.id);
    if (el) dataObj[f.header] = el.value;
  });

  const btn = document.getElementById('pubSaveBtn');
  btn.disabled = true;
  btn.innerHTML = 'Saving…';

  google.script.run
    .withSuccessHandler(res => {
      btn.disabled = false;
      btn.innerHTML = '<i class="bi bi-save2"></i> Save Record';
      if (res.success) {
        if (typeof showToast === 'function') showToast(res.message, true);
        pubModal.hide();
        openPublicModule(currentPubSheet);
        if (typeof loadKPIs === 'function') loadKPIs();
      } else {
        if (typeof showToast === 'function') showToast(res.message, false);
      }
    })
    .withFailureHandler(err => {
      btn.disabled = false;
      btn.innerHTML = '<i class="bi bi-save2"></i> Save Record';
      if (typeof showToast === 'function') showToast('Server error: ' + err.message, false);
      else alert('Server error: ' + err.message);
    })
    .savePublicSchool(dataObj, currentUser, currentPubSheet);
}

// ══════════════════════════════════════════════════════════════════════
//  EXPORT
// ══════════════════════════════════════════════════════════════════════
const PUB_SHEET_CATEGORY = { 'Public': 'SED', 'Out Sourced School': 'OUTSOURCED', 'PEF': 'PEF', 'PIEMA': 'PIEMA' };
const PUB_SHEET_LABEL    = { 'Public': 'Active Public Schools (SED)', 'Out Sourced School': 'Outsourced Schools', 'PEF': 'PEF Schools', 'PIEMA': 'PIEMA Schools' };
const PUB_CATEGORY_NAME  = { 'SED': 'SED', 'OUTSOURCED': 'Outsourced', 'PEF': 'PEF', 'PIEMA': 'PIEMA' };

function exportPubView() {
  const key = PUB_SHEET_CATEGORY[currentPubSheet || 'Public'] || 'SED';
  if (window.SchoolExport) {
    SchoolExport.open({
      preselect: [key],
      filtered: (pubFilteredCache.length > 0 && pubHeaders.length > 0)
        ? { headers: pubHeaders, rows: pubFilteredCache, name: (currentPubSheet || 'Public'), category: PUB_CATEGORY_NAME[key] }
        : null,
      // Fard Malikiat exists for SED / Outsourced public schools only (PEF & PIEMA have no such records)
      bundle: (key === 'SED' || key === 'OUTSOURCED')
        ? { kind: 'public', filtered: (pubFilteredCache.length > 0 && pubHeaders.length > 0) ? { headers: pubHeaders, rows: pubFilteredCache } : null }
        : null
    });
    return;
  }
  // fallback (export dialog script missing)
  if (pubFilteredCache.length > 0 && pubHeaders.length > 0) {
    _triggerExcelDownload(pubHeaders, pubFilteredCache, currentPubSheet || 'Public');
    return;
  }
  exportPubDirect(currentPubSheet || 'Public');
}

// PDF documents (Fard Malikiat) — own toolbar button next to Export
function exportPubPdf() {
  const key = PUB_SHEET_CATEGORY[currentPubSheet || 'Public'] || 'SED';
  if (!window.SchoolExport) { alert('PDF download is not available (export script missing).'); return; }
  SchoolExport.open({
    mode: 'pdf',
    preselect: [key === 'PEF' || key === 'PIEMA' ? 'SED' : key],
    bundle: { kind: 'public', filtered: (pubFilteredCache.length > 0 && pubHeaders.length > 0) ? { headers: pubHeaders, rows: pubFilteredCache } : null }
  });
}

function exportPubDirect(sheetName) {
  _showExportToast('Fetching ' + sheetName + ' data…');
  google.script.run
    .withSuccessHandler(function(res) {
      _hideExportToast();
      if (!res || !res.success) {
        alert('Export failed: ' + (res ? res.message : 'Unknown error'));
        return;
      }
      if (!res.rows || res.rows.length === 0) {
        alert('No records to export for: ' + sheetName);
        return;
      }
      const objRows = res.rows.map(row => {
        const obj = {};
        res.headers.forEach((h, i) => { obj[h] = row[i] !== undefined ? row[i] : ''; });
        return obj;
      });
      _triggerExcelDownload(res.headers, objRows, sheetName);
    })
    .withFailureHandler(function(err) {
      _hideExportToast();
      alert('Export server error: ' + err.message);
    })
    .exportSheetData(sheetName, currentUser);
}

// Shared helpers (defined in Index.html, aliased here for safety)
if (typeof _triggerExcelDownload === 'undefined') {
  function _triggerExcelDownload(headers, objRows, filename) {
    try {
      const ws_data = [
        headers,
        ...objRows.map(row => headers.map(h => row[h] !== undefined ? row[h] : ''))
      ];
      if (typeof XLSX !== 'undefined') {
        const wb = XLSX.utils.book_new();
        const ws = XLSX.utils.aoa_to_sheet(ws_data);
        ws['!cols'] = headers.map(h => ({
          wch: Math.min(
            Math.max(String(h).length, ...objRows.map(r => String(r[h] || '').length)) + 2, 50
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
    } catch (e) { alert('Download error: ' + e.message); }
  }
}
if (typeof _showExportToast === 'undefined') {
  function _showExportToast(msg) {
    const t = document.getElementById('exportToast');
    if (t) { document.getElementById('exportToastMsg').textContent = msg; t.style.display = 'flex'; }
  }
  function _hideExportToast() {
    const t = document.getElementById('exportToast');
    if (t) t.style.display = 'none';
  }
}
if (typeof downloadExcel === 'undefined') {
  function downloadExcel(h, r, f) { _triggerExcelDownload(h, r, f); }
}
if (typeof escHtml === 'undefined') {
  function escHtml(str) {
    return String(str || '')
      .replace(/&/g, '&amp;').replace(/</g, '&lt;')
      .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }
}
