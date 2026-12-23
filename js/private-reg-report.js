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
      <div class="col-12"><b>Find the school</b> (filters the name suggestions)</div>
      ${select('prrFD', 'Filter: District', [['', 'All']])}${select('prrFT', 'Filter: Tehsil', [['', 'All']])}${select('prrFM', 'Filter: Markaz', [['', 'All']])}
      <div class="col-md-6"><label class="form-label" for="prrSchool">School name (choose or type)</label><input class="form-control" id="prrSchool" list="prrList" autocomplete="off"><datalist id="prrList"></datalist></div>${field('prrAddress', 'Address', 'text', 6)}
      ${field('prrRef', 'Diary / Ref No.')}${field('prrDate', 'Report date', 'date')}${field('prrOffice', 'Deputy DEO office (tehsil / district)')}
      ${field('prrMarkaz', 'Markaz')}${field('prrTehsil', 'Tehsil')}${field('prrDistrict', 'District')}
      ${field('prrName', 'Your name', 'text', 6)}${field('prrDesig', 'Designation', 'text', 6)}
      ${select('prrRoof', 'Building detail (roof type)', [['', 'Select'], ['RCC', 'RCC'], ['Slab roof', 'Slab roof'], ['T-Iron / Girders', 'T-Iron / Girders'], ['Other', 'Other']])}
      <div class="col-md-8" id="prrRoofBox"><label class="form-label" for="prrRoofOther">Building details (for Other)</label><input class="form-control" id="prrRoofOther"></div>
      ${select('prrSafe', 'Does the building look safe overall?', [['', 'Select'], ['yes', 'Yes'], ['no', 'No']])}
      ${select('prrVent', 'Are the rooms properly ventilated?', [['', 'Select'], ['yes', 'Yes'], ['no', 'No']])}
      ${select('prrUse', 'Is the building used for any other purpose?', [['', 'Select'], ['no', 'No'], ['Academy', 'Academy'], ['Tuition centre', 'Tuition centre'], ['Other', 'Other']])}
      <div class="col-12" id="prrUseBox"><div class="row g-2"><div class="col-md-8"><label class="form-label" for="prrUseOther">Other purpose (for Other)</label><input class="form-control" id="prrUseOther"></div>
      ${select('prrWhen', 'When is it used?', [['', 'Select'], ['during school time', 'During school time'], ['after school time', 'After school time'], ['during and after school time', 'Both']])}</div></div>
      <div class="col-12"><b>Visit</b> (add a follow-up only if work was recommended and needed another visit)<div id="prrVisits"></div><button type="button" class="btn btn-sm btn-outline-primary" id="prrAddVisit">Add follow-up visit</button></div>
      <div class="col-12"><b>Pending works</b> (leave empty if none)</div>
      ${[1, 2, 3, 4].map(n => field('prrW' + n, 'Pending work ' + n, 'text', 6)).join('')}
      ${field('prrPct', 'Completion % (optional)', 'number')}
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
    addVisit();
    restore();
    $('prrAddVisit').onclick = () => { addVisit(); save(); };
    $('prrSchool').addEventListener('change', fillSchool);
    ['prrFD', 'prrFT', 'prrFM'].forEach(id => $(id).addEventListener('change', filterSchools));
    loadSchools();
    $('prrRoot').addEventListener('input', refresh);
    $('prrRoot').addEventListener('change', refresh);
    $('prrPrint').onclick = printReport;
    $('prrWord').onclick = wordReport;
    $('prrClear').onclick = () => { if (confirm('Clear this report form?')) { try { localStorage.removeItem(draftKey()); } catch (e) {} build(); } };
    refresh();
  }

  const draftKey = () => KEY + '_' + ((currentUser && currentUser.id) || '');
  const inputs = () => [...$('prrRoot').querySelectorAll('input[id],select[id],textarea[id]')].filter(e => !e.id.startsWith('prrF'));
  function save() {
    const d = {};
    inputs().forEach(e => { d[e.id] = e.type === 'checkbox' ? e.checked : e.value; });
    d.visits = visits();
    try { localStorage.setItem(draftKey(), JSON.stringify(d)); } catch (e) {}
  }
  function restore() {
    let d = null;
    try { d = JSON.parse(localStorage.getItem(draftKey())); } catch (e) {}
    if (d && d.visits && d.visits.length) { $('prrVisits').innerHTML = ''; d.visits.forEach(x => addVisit(x.date, x.remarks)); }
    if (d) inputs().forEach(e => { if (e.id in d) { if (e.type === 'checkbox') e.checked = d[e.id]; else e.value = d[e.id]; } });
  }

  function refresh() {
    const type = val('prrType'), cond = $('prrCond').checked;
    ITEMS.forEach((it, i) => {
      const on = applies(it[1], type, cond);
      $('prrS' + i).disabled = $('prrR' + i).disabled = !on;
      $('prrRow' + i).style.opacity = on ? '' : '.5';
    });
    $('prrRoofBox').style.display = val('prrRoof') === 'Other' ? '' : 'none';
    const used = !['', 'no'].includes(val('prrUse'));
    $('prrUseBox').style.display = used ? '' : 'none';
    $('prrUseOther').parentElement.style.display = val('prrUse') === 'Other' ? '' : 'none';
    const unsafe = val('prrSafe') === 'no', rec = $('prrRec');
    if (unsafe) rec.value = 'no';
    [...rec.options].forEach(o => { o.disabled = unsafe && o.value !== 'no'; });
    save();
  }

  function addVisit(date = '', remarks = '') {
    const row = document.createElement('div');
    row.className = 'row g-2 mb-2 prr-visit';
    row.innerHTML = `<div class="col-md-3"><input type="date" class="form-control" aria-label="Visit date"></div>
      <div class="col-md-8"><input class="form-control" placeholder="Remarks of visit" aria-label="Remarks of visit"></div>
      <div class="col-md-1"><button type="button" class="btn btn-outline-danger">Remove</button></div>`;
    const [d, r] = row.querySelectorAll('input');
    d.value = date; r.value = remarks;
    row.querySelector('button').onclick = () => { row.remove(); save(); };
    $('prrVisits').appendChild(row);
  }
  const visits = () => [...$('prrVisits').children].map(row => {
    const [d, r] = row.querySelectorAll('input');
    return { date: d.value, remarks: r.value.trim() };
  });

  // Names come from private_schools (RLS scoped). Any name not in the list can simply be typed.
  let schools = [], shown = [];
  async function loadSchools() {
    schools = [];
    for (let from = 0; ; from += 1000) {
      const { data, error } = await _sb.from('private_schools')
        .select('school_name, physical_address, markaz_name, tehsil, district')
        .order('school_name').range(from, from + 999);
      if (error) { console.warn('School list not loaded:', error.message); break; }
      schools.push(...data);
      if (data.length < 1000) break;
    }
    const u = currentUser || {};
    [['prrFD', 'district', u.district], ['prrFT', 'tehsil', u.tehsil], ['prrFM', 'markaz_name', u.markaz_name || u.markaz]].forEach(([id, col, mine]) => {
      $(id).dataset.want = mine || '';
      $(id).value = '';
    });
    filterSchools(true);
  }
  function filterSchools(first) {
    let list = schools;
    [['prrFD', 'district'], ['prrFT', 'tehsil'], ['prrFM', 'markaz_name']].forEach(([id, col]) => {
      const el = $(id), opts = [...new Set(list.map(s => s[col]).filter(Boolean))].sort();
      const want = String(first === true ? el.dataset.want : el.value).toLowerCase();
      el.innerHTML = '<option value="">All</option>' + opts.map(o => `<option value="${esc(o)}">${esc(o)}</option>`).join('');
      el.value = opts.find(o => o.toLowerCase() === want) || '';
      if (el.value) list = list.filter(s => s[col] === el.value);
    });
    shown = list;
    $('prrList').innerHTML = list.map(s => `<option value="${esc(s.school_name)}">${esc(s.markaz_name)}</option>`).join('');
  }
  function fillSchool() {
    const s = shown.find(x => x.school_name === $('prrSchool').value);
    if (s) { $('prrAddress').value = s.physical_address || ''; save(); }
  }

  function reportBody() {
    refresh();
    const type = val('prrType'), cond = $('prrCond').checked, isNew = type === 'new';
    const caseName = isNew ? 'New Registration' : 'Renewal Registration';
    const rows = ITEMS.map((it, i) => {
      const on = applies(it[1], type, cond);
      return `<tr><td>${i + 1}</td><td>${esc(it[0])}</td><td>${on ? val('prrS' + i) : 'N/A'}</td><td>${on ? esc(val('prrR' + i)) : ''}</td></tr>`;
    }).join('') + (val('prrExtra') ? `<tr><td>16</td><td>${esc(val('prrExtra'))}</td><td colspan="2">${esc(val('prrExtraR'))}</td></tr>` : '');
    const visitText = visits().filter(v => v.date || v.remarks).map((v, i) =>
      `<p>${i ? 'A follow-up visit was made to the school' : 'The undersigned visited the school'}${v.date ? ' on ' + dmy(v.date) : ''}${i ? ' to check the recommended work' : ''}.${v.remarks ? ' Remarks: ' + esc(v.remarks) : ''}</p>`).join('');
    const pending = [1, 2, 3, 4].map(n => val('prrW' + n)).filter(Boolean);
    const pendingHtml = (pending.length ? `<p><b>Pending works:</b></p><ul>${pending.map(w => `<li><b>${esc(w)}</b></li>`).join('')}</ul>` : '')
      + (val('prrPct') ? `<p>Completion of the building: ${esc(val('prrPct'))}%.</p>` : '');
    const findings = esc(val('prrNotes'));
    const rec = val('prrRec'), what = caseName.toLowerCase();
    const action = rec === 'yes' ? `In view of the above, the case for ${what} is recommended.`
      : rec === 'no' ? `In view of the above, the case for ${what} is not recommended.`
      : `It is requested that a detailed physical inspection be carried out by the Deputy District Education Officer (Convener, Registration Committee) before a decision on the case.`;
    const safe = val('prrSafe') === 'yes' ? 'On visual observation by the undersigned, the overall condition of the building appears safe.' + (val('prrS8') === 'Attached' ? ' Technical and structural safety certificates issued by the concerned department / firm are attached in the file.' : ' Technical and structural safety is to be certified by the concerned department / firm.')
     
      : val('prrSafe') === 'no' ? 'On visual observation by the undersigned, the overall condition of the building does not appear safe. A technical assessment by the competent authority is required.' : '[overall look of the building]';
    const vent = val('prrVent') === 'yes' ? 'The rooms are properly ventilated.'
      : val('prrVent') === 'no' ? 'The rooms are not properly ventilated.' : '[ventilation of rooms]';
    const useName = val('prrUse') === 'Other' ? ph(val('prrUseOther'), 'other purpose') : val('prrUse') === 'Academy' ? 'an academy' : 'a tuition centre';
    const use = val('prrUse') === 'no' ? 'The building is not being used for any other purpose.'
      : val('prrUse') ? `The building is also being used for ${useName} ${ph(val('prrWhen'), 'during / after school time')}.` : '[use of building for other purpose]';
    return `<p class="c"><b>OFFICE OF THE ASSISTANT EDUCATION OFFICER</b><br>
      Markaz ${ph(val('prrMarkaz'), 'Markaz')}, Tehsil ${ph(val('prrTehsil'), 'Tehsil')}, District ${ph(val('prrDistrict'), 'District')}</p>
      <p>No. ${ph(val('prrRef'), 'Ref No.')} &nbsp;&nbsp;&nbsp;&nbsp; Dated: ${ph(dmy(val('prrDate')), 'Date')}</p>
      <p>To<br>The Deputy District Education Officer<br>(Convener, Registration Committee)<br>${ph(val('prrOffice'), 'Tehsil / District Office')}</p>
      <p><b>Subject: ${caseName} of ${ph(val('prrSchool'), 'School Name')}, ${ph(val('prrAddress'), 'Address')}</b></p>
      <p>The case for ${what} of ${ph(val('prrSchool'), 'School Name')}, ${ph(val('prrAddress'), 'Address')}, is submitted herewith. The position of the attached documents is as under:</p>
      <table border="1" cellspacing="0" cellpadding="3" width="100%"><tr><th>Sr.</th><th>Document</th><th>Attached / Not Attached</th><th>Remarks</th></tr>${rows}</table>
      <p style="margin-top:12px"><b>Building detail:</b></p>
      <ul>
      <li><b>Roof type:</b> <b>${val('prrRoof') === 'Other' ? ph(val('prrRoofOther'), 'building details') : ph(val('prrRoof'), 'roof type')}</b></li>
      <li><b>Overall look of the building:</b> ${safe}</li>
      <li><b>Ventilation of rooms:</b> ${vent}</li>
      <li><b>Use for other purpose:</b> ${use}</li>
      </ul>
      ${pendingHtml}
      ${visitText}
      ${findings ? `<p>${findings}</p>` : ''}
      <p>${action}</p>
      <p class="r" style="margin-top:60px">${ph(val('prrName'), 'Name')}<br>${ph(val('prrDesig'), 'Designation')}<br>
      Markaz ${ph(val('prrMarkaz'), 'Markaz')}, Tehsil ${ph(val('prrTehsil'), 'Tehsil')}</p>`;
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
