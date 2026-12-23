// ═══════════════════════════════════════════════════════════════════
//  PRIVATE SCHOOL REGISTRATION / RENEWAL REPORTS (AEO module)
//  Checklist and rules are hard-coded from the reporting skill v1.0.
//  Read-only on private_schools (RLS scoped). Draft stays in this browser.
// ═══════════════════════════════════════════════════════════════════
(function () {
  'use strict';
  // [title, applies: B=both N=new R=renewal C=conditional]
  const ITEMS = [
    ['Application to CEO (Education) for Approval', 'B'],
    ['Fitness Certificate by AEO (Concerned Markaz)', 'B'],
    ['School Information Performa (Principal & Tehsil Committee)', 'B'],
    ['Copy of Principal / Owner CNIC', 'B'],
    ['Challan of Fee', 'B'],
    ['Staff Statement with Qualification', 'B'],
    ['Map of School Building', 'B'],
    ['Ownership / Rent Deed', 'B'],
    ['Building Fitness Certificate (Concerned Authority)', 'B'],
    ['Hygienic Certificate (Concerned Authority)', 'B'],
    ['Previous E-License (In Case of Extension)', 'R'],
    ['Affidavit (For New School)', 'N'],
    ['10% Students Free Education Performa', 'B'],
    ['Agreement Letter (PEEF Deed / Organization / Branch)', 'C'],
    ['Registration Book (For New School)', 'N']
  ];
  const KEY = 'aidb_prr_draft2';
  const $ = id => document.getElementById(id);
  const val = id => ($(id).value || '').trim();
  const esc = s => String(s == null ? '' : s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const ph = (v, label) => v ? esc(v) : `[${label}]`;
  const dmy = v => v ? v.split('-').reverse().join('-') : '';
  let built = false, ownerId = null;

  const applies = (code, type, cond) => code === 'B' || (code === 'N' && type === 'new') ||
    (code === 'R' && type === 'renewal') || (code === 'C' && cond);

  function field(id, label, type = 'text', col = 4) {
    return `<div class="col-md-${col}"><label class="form-label" for="${id}">${label}</label><input type="${type}" class="form-control" id="${id}"></div>`;
  }
  function select(id, label, opts, col = 4) {
    return `<div class="col-md-${col}"><label class="form-label" for="${id}">${label}</label><select class="form-select" id="${id}">${opts.map(o => `<option value="${o[0]}">${o[1]}</option>`).join('')}</select></div>`;
  }

  function build() {
    const u = currentUser || {};
    $('prrRoot').innerHTML = `
    <div class="row g-2">
      ${select('prrType', 'Case type', [['new', 'New Registration'], ['renewal', 'Renewal Registration']])}
      <div class="col-md-8"><label class="form-label" for="prrFind">Fill from Private Schools record</label>
        <div class="input-group"><input class="form-control" id="prrFind" placeholder="Type part of the school name">
        <button class="btn btn-outline-primary" type="button" id="prrFindBtn">Search</button></div>
        <select class="form-select mt-1" id="prrHits" style="display:none"></select></div>
      ${field('prrSchool', 'School name', 'text', 6)}${field('prrAddress', 'Address', 'text', 6)}
      ${field('prrRef', 'Diary / Ref No.')}${field('prrDate', 'Report date', 'date')}${field('prrOffice', 'Deputy DEO office (tehsil / district)')}
      ${field('prrMarkaz', 'Markaz')}${field('prrTehsil', 'Tehsil')}${field('prrDistrict', 'District')}
      ${field('prrName', 'Your name', 'text', 6)}${field('prrDesig', 'Designation', 'text', 6)}
      ${field('prrV1', 'Initial safety visit', 'date')}${field('prrV2', 'Follow-up visit(s): dates, comma separated')}${field('prrV3', 'Registration / renewal visit', 'date')}
      ${select('prrMap', 'Building map', [['same', 'Unchanged'], ['changed', 'Changed (revised map needed)']])}
      <div class="col-12 form-check ms-2"><input class="form-check-input" type="checkbox" id="prrUC"> <label class="form-check-label" for="prrUC">Building is under construction or works are pending</label></div>
      <div class="col-12" id="prrUCBox"><div class="row g-2">${field('prrPct', 'Completion %', 'number')}${field('prrWorks', 'Pending works', 'text', 8)}</div></div>
      <div class="col-12"><label class="form-label" for="prrNotes">Other findings (optional)</label><textarea class="form-control" id="prrNotes" rows="2"></textarea></div>
      <div class="col-12 form-check ms-2"><input class="form-check-input" type="checkbox" id="prrCond"> <label class="form-check-label" for="prrCond">School is under PEEF, a trust, an organization or is a branch (item 14 applies)</label></div>
    </div>
    <h6 class="mt-3">Checklist</h6>
    <div class="table-responsive"><table class="table table-sm align-middle"><thead><tr><th>#</th><th>Document</th><th>Status</th><th>Remarks</th></tr></thead><tbody>
      ${ITEMS.map((it, i) => `<tr id="prrRow${i}"><td>${i + 1}</td><td>${esc(it[0])}</td>
        <td><select class="form-select form-select-sm" id="prrS${i}" aria-label="Status of item ${i + 1}" style="min-width:120px"><option>Not Attached</option><option>Attached</option></select></td>
        <td><input class="form-control form-control-sm" id="prrR${i}" aria-label="Remarks for item ${i + 1}" style="min-width:160px"></td></tr>`).join('')}
      <tr><td>16</td><td><input class="form-control form-control-sm" id="prrExtra" placeholder="Other office-specific document (optional)"></td><td colspan="2"><input class="form-control form-control-sm" id="prrExtraR" placeholder="Status / remarks"></td></tr>
    </tbody></table></div>
    <div class="row g-2 mb-3">${select('prrRec', 'Recommendation (can be edited in Word)', [['yes', 'Recommended'], ['no', 'Not recommended'], ['visit', 'Request inspection by Deputy DEO']], 6)}</div>
    <button class="btn btn-primary me-2" type="button" id="prrWord">Download report (Word)</button>
    <button class="btn btn-outline-primary me-2" type="button" id="prrPrint">Print / Save PDF</button>
    <button class="btn btn-outline-secondary" type="button" id="prrClear">Clear form</button>`;

    $('prrDate').value = new Date().toLocaleDateString('en-CA');
    $('prrName').value = u.name || '';
    $('prrDesig').value = u.designation || 'Assistant Education Officer';
    $('prrMarkaz').value = u.markaz_name || u.markaz || '';
    $('prrTehsil').value = u.tehsil || '';
    $('prrDistrict').value = u.district || '';
    $('prrOffice').value = [u.tehsil, u.district].filter(Boolean).join(', ');
    restore();
    $('prrRoot').addEventListener('input', refresh);
    $('prrRoot').addEventListener('change', refresh);
    $('prrFindBtn').onclick = find;
    $('prrPrint').onclick = printReport;
    $('prrWord').onclick = wordReport;
    $('prrClear').onclick = () => { if (confirm('Clear this report form?')) { try { localStorage.removeItem(draftKey()); } catch (e) {} build(); } };
    refresh();
  }

  const draftKey = () => KEY + '_' + ((currentUser && currentUser.id) || '');
  const inputs = () => [...$('prrRoot').querySelectorAll('input[id],select[id],textarea[id]')].filter(e => e.id !== 'prrHits' && e.id !== 'prrFind');
  function save() {
    const d = {};
    inputs().forEach(e => { d[e.id] = e.type === 'checkbox' ? e.checked : e.value; });
    try { localStorage.setItem(draftKey(), JSON.stringify(d)); } catch (e) {}
  }
  function restore() {
    let d = null;
    try { d = JSON.parse(localStorage.getItem(draftKey())); } catch (e) {}
    if (d) inputs().forEach(e => { if (e.id in d) { if (e.type === 'checkbox') e.checked = d[e.id]; else e.value = d[e.id]; } });
  }

  function refresh() {
    const type = val('prrType'), cond = $('prrCond').checked;
    ITEMS.forEach((it, i) => {
      const on = applies(it[1], type, cond);
      $('prrS' + i).disabled = $('prrR' + i).disabled = !on;
      $('prrRow' + i).style.opacity = on ? '' : '.5';
    });
    $('prrUCBox').style.display = $('prrUC').checked ? '' : 'none';
    save();
  }

  async function find() {
    const q = val('prrFind'), hits = $('prrHits');
    if (q.length < 2) { alert('Type at least 2 letters of the school name.'); return; }
    const { data, error } = await _sb.from('private_schools')
      .select('school_name, physical_address, markaz_name, tehsil, district')
      .ilike('school_name', '%' + q.replace(/[%_]/g, '\\$&') + '%').limit(20);
    if (error) { alert('Search failed: ' + error.message); return; }
    hits.style.display = '';
    hits.innerHTML = `<option value="">${data.length ? 'Choose a school' : 'No match. Type the details below.'}</option>` +
      data.map((s, i) => `<option value="${i}">${esc(s.school_name)} (${esc(s.markaz_name)})</option>`).join('');
    hits.onchange = () => {
      const s = data[hits.value]; if (!s) return;
      $('prrSchool').value = s.school_name || ''; $('prrAddress').value = s.physical_address || '';
      $('prrMarkaz').value = s.markaz_name || ''; $('prrTehsil').value = s.tehsil || ''; $('prrDistrict').value = s.district || '';
      refresh();
    };
  }

  function reportBody() {
    refresh();
    const type = val('prrType'), cond = $('prrCond').checked, isNew = type === 'new', uc = $('prrUC').checked;
    const caseName = isNew ? 'New Registration' : 'Renewal Registration';
    const rows = ITEMS.map((it, i) => {
      const on = applies(it[1], type, cond);
      return `<tr><td>${i + 1}</td><td>${esc(it[0])}</td><td>${on ? val('prrS' + i) : 'N/A'}</td><td>${on ? esc(val('prrR' + i)) : ''}</td></tr>`;
    }).join('') + (val('prrExtra') ? `<tr><td>16</td><td>${esc(val('prrExtra'))}</td><td colspan="2">${esc(val('prrExtraR'))}</td></tr>` : '');
    const visits = [
      val('prrV1') && `initial safety visit on ${dmy(val('prrV1'))}`,
      val('prrV2') && `follow-up visit(s) on ${esc(val('prrV2'))}`,
      val('prrV3') && `${isNew ? 'registration' : 'renewal'} verification visit on ${dmy(val('prrV3'))}`
    ].filter(Boolean).join(', ');
    const building = uc
      ? `The building is under construction or has pending works${val('prrPct') ? ` (${esc(val('prrPct'))}% complete)` : ''}${val('prrWorks') ? `: ${esc(val('prrWorks'))}` : ''}.`
      : '';
    const map = val('prrMap') === 'changed' ? 'The building map has changed and a revised map is required.' : '';
    const findings = [visits && `The undersigned conducted the ${visits}.`, building, map, esc(val('prrNotes'))].filter(Boolean).join(' ');
    const rec = val('prrRec'), what = caseName.toLowerCase();
    const action = rec === 'yes' ? `In view of the above, the case for ${what} is recommended.`
      : rec === 'no' ? `In view of the above, the case for ${what} is not recommended.`
      : `It is requested that a detailed physical inspection be carried out by the Deputy District Education Officer (Convener, Registration Committee) before a decision on the case.`;
    return `<p class="c"><b>OFFICE OF THE ASSISTANT EDUCATION OFFICER</b><br>
      Markaz ${ph(val('prrMarkaz'), 'Markaz')}, Tehsil ${ph(val('prrTehsil'), 'Tehsil')}, District ${ph(val('prrDistrict'), 'District')}<br>
      School Education Department, Government of Punjab</p>
      <p>No. ${ph(val('prrRef'), 'Ref No.')} &nbsp;&nbsp;&nbsp;&nbsp; Dated: ${ph(dmy(val('prrDate')), 'Date')}</p>
      <p>To<br>The Deputy District Education Officer<br>(Convener, Registration Committee)<br>${ph(val('prrOffice'), 'Tehsil / District Office')}</p>
      <p><b>Subject: ${caseName}</b></p>
      <p>The case for ${what} of ${ph(val('prrSchool'), 'School Name')}, ${ph(val('prrAddress'), 'Address')}, is submitted herewith. The position of the attached documents is as under:</p>
      <table border="1" cellspacing="0" cellpadding="3" width="100%"><tr><th>Sr.</th><th>Document</th><th>Attached / Not Attached</th><th>Remarks</th></tr>${rows}</table>
      ${findings ? `<p>${findings}</p>` : ''}
      <p>${action}</p>
      <p class="r" style="margin-top:60px">${ph(val('prrName'), 'Name')}<br>${ph(val('prrDesig'), 'Designation')}<br>
      Markaz ${ph(val('prrMarkaz'), 'Markaz')}, Tehsil ${ph(val('prrTehsil'), 'Tehsil')}<br>District ${ph(val('prrDistrict'), 'District')}</p>`;
  }

  const page = () => `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Private school report</title><style>
    @page{size:A4;margin:16mm}body{font:11pt 'Times New Roman',serif;color:#000}.c{text-align:center}.r{text-align:right}
    table{border-collapse:collapse;width:100%}th,td{border:1px solid #000;padding:2px 5px;text-align:left;font-size:10pt}tr{page-break-inside:avoid}
    </style></head><body>${reportBody()}</body></html>`;

  function printReport() {
    const w = window.open('', '_blank');
    if (!w) { alert('Allow pop-ups for this site, then press Print again.'); return; }
    w.document.write(page()); w.document.close(); w.focus();
    setTimeout(() => w.print(), 300);
  }
  function wordReport() {
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob(['\ufeff' + page()], { type: 'application/msword' }));
    a.download = 'Registration_Report_' + (val('prrSchool') || 'School').replace(/[^\w]+/g, '_') + '.doc';
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1000);
    setTimeout(() => alert('Report downloaded.\n\nPlease check the Word document and edit it if needed, especially the recommendation, before submitting.'), 300);
  }

  function open() {
    switchGlobalTab('privRegReportView', null);
    const uid = currentUser && currentUser.id;
    if (!built || ownerId !== uid) { build(); built = true; ownerId = uid; }
  }
  try { ROUTES['private-reg-report'] = open; } catch (e) { window.addEventListener('load', () => { ROUTES['private-reg-report'] = open; }); }
})();
