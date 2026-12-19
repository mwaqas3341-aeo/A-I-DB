// ═══════════════════════════════════════════════════════════════════
//  SCHOOL LIST EXPORT — "which list do you want?" dialog
//  Categories: SED · PEF · PIEMA · Private Schools · Private Academies · Outsourced
//  Every exported school list carries a "Category" column right after "School Name".
//  One Excel workbook is produced, one sheet per ticked list.
//  Data comes from the getSchoolExportData API action (already filtered to the
//  logged-in user's jurisdiction), so users only ever download their own schools.
// ═══════════════════════════════════════════════════════════════════
(function (root) {
  'use strict';

  const CATS = [
    { key: 'SED',             label: 'SED (Govt / Public)',  sum: 'sed' },
    { key: 'PEF',             label: 'PEF Schools',          sum: 'pef' },
    { key: 'PIEMA',           label: 'PIEMA Schools',        sum: 'piema' },
    { key: 'PRIVATE_SCHOOL',  label: 'Private Schools',      sum: 'privateSchools' },
    { key: 'PRIVATE_ACADEMY', label: 'Private Academies',    sum: 'academies' },
    { key: 'OUTSOURCED',      label: 'Outsourced Schools',   sum: 'outsourced' },
  ];
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const toast = (m, ok) => { if (typeof showToast === 'function') showToast(m, ok === undefined ? true : ok); else alert(m); };

  // Insert "Category" after "School Name" in a client-side grid (array of objects keyed by header)
  function addCategory(headers, objRows, catFn) {
    let idx = headers.findIndex(h => /^school\s*name$/i.test(String(h).trim()));
    idx = idx >= 0 ? idx + 1 : 1;
    const h2 = [...headers.slice(0, idx), 'Category', ...headers.slice(idx)];
    const rows = objRows.map(r => Object.assign({}, r, { Category: catFn(r) }));
    return { headers: h2, rows };
  }

  // Merge the ticked lists into ONE table. Columns = union of every list's columns (matched by header
  // name); Emis / Unique ID / School Name / Category come first so the Category column sits by the name.
  function mergeSheets(sheets) {
    const seen = new Map();
    sheets.forEach(sh => sh.headers.forEach(h => { const k = String(h).trim().toLowerCase(); if (!seen.has(k)) seen.set(k, h); }));
    const front = ['emis', 'unique id', 'school name', 'category'].filter(k => seen.has(k));
    const order = [...front, ...[...seen.keys()].filter(k => !front.includes(k))];
    const rows = [];
    sheets.forEach(sh => {
      const pos = order.map(k => sh.headers.findIndex(h => String(h).trim().toLowerCase() === k));
      sh.rows.forEach(r => rows.push(pos.map(i => (i >= 0 && r[i] != null ? r[i] : ''))));
    });
    return { headers: order.map(k => seen.get(k)), rows };
  }

  // Ask the user which columns (by name) they want; returns { headers, rows } with only those, or null if cancelled.
  async function pickColumns(headers, rows, storageKey) {
    if (!root.ColumnPicker) return { headers, rows };
    const cols = await root.ColumnPicker.choose({ title: 'Select columns to download', columns: headers, storageKey });
    if (!cols) return null;
    const idx = cols.map(c => headers.indexOf(c));
    return { headers: cols, rows: rows.map(r => idx.map(i => r[i])) };
  }

  // Keep only the named columns (case-insensitive), in the order given; a column a list doesn't have stays blank.
  function projectColumns(merged, cols) {
    const lower = merged.headers.map(h => String(h).trim().toLowerCase());
    const idx = cols.map(c => lower.indexOf(String(c).trim().toLowerCase()));
    return { headers: cols, rows: merged.rows.map(r => idx.map(i => (i >= 0 && r[i] != null ? r[i] : ''))) };
  }

  // Which document types (for the PDF box) belong to which school lists.
  const PDF_GROUPS = [
    { kind: 'private', cats: ['PRIVATE_SCHOOL', 'PRIVATE_ACADEMY'], title: 'Private schools & academies' },
    { kind: 'public',  cats: ['SED', 'OUTSOURCED'],                  title: 'Public schools (SED / Outsourced)' },
  ];

  function sheetName(label, used) {
    let n = label.replace(/[\\/?*\[\]:]/g, ' ').slice(0, 31) || 'Sheet';
    let k = 1; while (used.has(n.toLowerCase())) n = n.slice(0, 28) + '_' + (++k);
    used.add(n.toLowerCase()); return n;
  }

  function writeWorkbook(sheets, fileBase) {
    if (typeof XLSX === 'undefined') { toast('Excel library not loaded.', false); return; }
    const wb = XLSX.utils.book_new(), used = new Set();
    sheets.forEach(sh => {
      const aoa = [sh.headers, ...sh.rows];
      const ws = XLSX.utils.aoa_to_sheet(aoa);
      ws['!cols'] = sh.headers.map((h, i) => ({ wch: Math.min(Math.max(String(h).length, ...sh.rows.slice(0, 300).map(r => String(r[i] == null ? '' : r[i]).length)) + 2, 50) }));
      XLSX.utils.book_append_sheet(wb, ws, sheetName(sh.label, used));
    });
    XLSX.writeFile(wb, fileBase.replace(/[^A-Za-z0-9_\-]/g, '_') + '.xlsx');
  }

  function ensureModal() {
    let el = document.getElementById('schoolExportModal');
    if (el) return el;
    el = document.createElement('div');
    el.id = 'schoolExportModal';
    el.className = 'modal fade';
    el.tabIndex = -1;
    el.innerHTML = `
      <div class="modal-dialog modal-dialog-centered">
        <div class="modal-content">
          <div class="modal-hdr">
            <div class="modal-hdr-icon"><i class="bi bi-file-earmark-excel"></i></div>
            <div style="flex:1"><div class="modal-hdr-title" id="seTitle">Download School Lists</div></div>
            <button class="btn-mclose" data-bs-dismiss="modal"><i class="bi bi-x-lg"></i></button>
          </div>
          <div class="modal-bdy">
            <div id="seIntro" style="font-size:.82rem;color:var(--t2);margin-bottom:10px">
              Tick the list(s) you want. All ticked lists are combined into <b>one sheet</b>, with a <b>Category</b> column after School Name.
              Users only receive schools inside their own jurisdiction; admins can choose.
            </div>
            <div id="seScopeBox" style="display:none;margin-bottom:12px;padding:10px 12px;border:1px solid var(--brand);background:var(--brand-light);border-radius:8px">
              <label style="display:flex;align-items:flex-start;gap:10px;cursor:pointer;margin:0">
                <input type="checkbox" id="seMine" style="width:18px;height:18px;margin-top:2px">
                <span><b>Only my jurisdiction</b><br><span id="seMineHint" style="font-size:.75rem;color:var(--t2)"></span></span>
              </label>
            </div>
            <div id="seList" style="display:flex;flex-direction:column;gap:8px"></div>
            <div id="seListTools" style="margin-top:10px"><a href="#" id="seAll" style="font-size:.78rem">Select all</a> · <a href="#" id="seNone" style="font-size:.78rem">Clear</a></div>
            <div id="seBundleBox" style="display:none;margin-top:16px;padding:12px;border:1px dashed var(--b0);border-radius:8px">
              <div id="seBundleHead"><div style="font-weight:700;margin-bottom:4px"><i class="bi bi-file-earmark-pdf"></i> Download documents as PDF</div>
              <div style="font-size:.76rem;color:var(--t2);margin-bottom:8px">Works on the school list(s) ticked above — no filter needed. Each ticked document type is downloaded as its <b>own separate PDF</b> (school name and ID printed above every picture).</div></div>
              <div id="seBundleTypes" style="display:flex;flex-direction:column;gap:6px;margin-bottom:8px"></div>
              <div style="display:flex;gap:16px;flex-wrap:wrap;font-size:.82rem;margin-bottom:10px">
                <label style="display:flex;align-items:center;gap:6px;cursor:pointer;margin:0"><input type="radio" name="seBundleScope" value="all" checked> All schools in the ticked list(s)</label>
                <label style="display:flex;align-items:center;gap:6px;cursor:pointer;margin:0"><input type="radio" name="seBundleScope" value="filtered"> Only the current filtered view</label>
              </div>
              <button class="btn-save" id="seBundleGo" type="button"><i class="bi bi-file-earmark-pdf"></i> Download PDF</button>
            </div>
          </div>
          <div class="modal-ftr" style="gap:8px;flex-wrap:wrap">
            <button class="btn-cancel" data-bs-dismiss="modal">Cancel</button>
            <button class="btn-cancel" id="seFiltered" style="display:none">Current filtered view</button>
            <button class="btn-save" id="seGo"><i class="bi bi-file-earmark-excel"></i> Download Excel</button>
          </div>
        </div>
      </div>`;
    document.body.appendChild(el);
    el.querySelector('#seAll').onclick  = e => { e.preventDefault(); el.querySelectorAll('#seList input').forEach(i => { i.checked = true; }); };
    el.querySelector('#seNone').onclick = e => { e.preventDefault(); el.querySelectorAll('#seList input').forEach(i => { i.checked = false; }); };
    return el;
  }

  /**
   * open({ preselect:['SED'], filtered:{ headers, rows:[objects], name, category } })
   */
  function open(opts) {
    opts = opts || {};
    const el = ensureModal();
    const pre = new Set(opts.preselect || []);
    const u = (typeof currentUser !== 'undefined' && currentUser) || {};
    const isAdmin = String(u.role || '').toLowerCase() === 'admin';
    // Admins would otherwise download every school in the system → offer "only my jurisdiction" (ticked by default).
    const place = [u.district, u.wing, u.tehsil, u.markaz_name || u.markaz].filter(Boolean).join(' › ');
    const hasPlace = !!place || (!!u.scope_type && !!u.scope_value);
    const box = el.querySelector('#seScopeBox'), mine = el.querySelector('#seMine');
    box.style.display = isAdmin ? '' : 'none';
    mine.disabled = !hasPlace;
    mine.checked = isAdmin && hasPlace;
    el.querySelector('#seMineHint').textContent = hasPlace
      ? ('Your posting: ' + (place || 'extra scope only') + (u.scope_type && u.scope_value ? ' + ' + u.scope_type + ' scope' : '') + '. Untick to download the whole system.')
      : 'No district / wing / tehsil / markaz is assigned to your profile, so the whole system will be exported.';
    const drawList = () => {
      const sum = (isAdmin && mine.checked ? root._schoolSummaryMine : root._schoolSummary) || {};
      const checked = new Set([...el.querySelectorAll('#seList input:checked')].map(i => i.value));
      const first = !el.querySelector('#seList input');
      el.querySelector('#seList').innerHTML = CATS.map(c => {
        const n = sum[c.sum];
        return `<label style="display:flex;align-items:center;gap:10px;padding:8px 10px;border:1px solid var(--b0);border-radius:8px;cursor:pointer">
          <input type="checkbox" value="${c.key}" ${(first ? pre.has(c.key) : checked.has(c.key)) ? 'checked' : ''} style="width:18px;height:18px">
          <span style="flex:1;font-weight:600">${esc(c.label)}</span>
          ${n == null ? '' : `<span class="count-chip" style="font-family:var(--mono)">${n}</span>`}</label>`;
      }).join('');
    };
    mine.onchange = drawList;
    drawList();
    if (isAdmin && hasPlace && !root._schoolSummaryMine) {
      google.script.run.withSuccessHandler(r => { if (r && r.success) { root._schoolSummaryMine = r; drawList(); } })
        .getSchoolSummary([u, { myJurisdictionOnly: true }]);
    }
    const fBtn = el.querySelector('#seFiltered');
    if (opts.filtered && opts.filtered.rows && opts.filtered.rows.length) {
      fBtn.style.display = '';
      fBtn.onclick = async () => {
        const f = opts.filtered, catFn = f.perRow ? (r => /academy/i.test(String(r['School Category'] || '')) ? 'Private Academy' : 'Private School') : (() => f.category);
        const out = addCategory(f.headers, f.rows, catFn);
        const rows2d = out.rows.map(r => out.headers.map(h => r[h] !== undefined ? r[h] : ''));
        const sel = await pickColumns(out.headers, rows2d, 'school-export:' + (f.category || 'list'));
        if (!sel) return;                                   // user cancelled the column picker
        writeWorkbook([{ label: f.name || f.category, headers: sel.headers, rows: sel.rows }], (f.name || f.category) + '_filtered');
        bootstrap.Modal.getInstance(el).hide();
      };
    } else fBtn.style.display = 'none';

    // ── PDF downloads (certificates / Fard Malikiat) — always offered next to the Excel export, driven by the
    //    school list(s) ticked above; the on-screen filter is optional ("Only the current filtered view"). ──
    const bBox = el.querySelector('#seBundleBox');
    if (root.CertBundle) {
      const viewKind = (opts.bundle && opts.bundle.kind) || ([...pre].some(k => /^PRIVATE_/.test(k)) ? 'private' : 'public');
      const filteredOf = kind => (opts.bundle && opts.bundle.kind === kind && opts.bundle.filtered && opts.bundle.filtered.rows && opts.bundle.filtered.rows.length) ? opts.bundle.filtered : null;
      const onlyPdf = opts.mode === 'pdf';
      el.querySelector('#seBundleTypes').innerHTML = PDF_GROUPS.filter(g => !onlyPdf || g.kind === viewKind).map(g => {
        const types = root.CertBundle.TYPES[g.kind] || [];
        return (onlyPdf ? '' : `<div style="font-size:.74rem;font-weight:700;color:var(--t2);margin-top:2px">${esc(g.title)}</div>`) + types.map(t =>
          onlyPdf
            ? `<label style="display:flex;align-items:center;gap:10px;padding:10px 12px;border:1px solid var(--b0);border-radius:8px;cursor:pointer;margin:0"><input type="checkbox" data-kind="${g.kind}" value="${esc(t.key)}" checked style="width:18px;height:18px"><i class="bi bi-file-earmark-pdf" style="color:#dc2626"></i><span style="flex:1;font-weight:600">${esc(t.label)}</span></label>`
            : `<label style="display:flex;align-items:center;gap:8px;cursor:pointer;margin:0"><input type="checkbox" data-kind="${g.kind}" value="${esc(t.key)}" ${g.kind === viewKind ? 'checked' : ''} style="width:16px;height:16px"> ${esc(t.label)}</label>`).join('');
      }).join('');
      const radios = [...el.querySelectorAll('input[name="seBundleScope"]')];
      radios.forEach(r => { r.checked = (r.value === 'all'); });   // default: every school in the ticked lists
      radios.find(r => r.value === 'filtered').disabled = !filteredOf(viewKind);
      const bGo = el.querySelector('#seBundleGo');
      const bLabel = '<i class="bi bi-file-earmark-pdf"></i> Download PDF';
      bGo.disabled = false; bGo.innerHTML = bLabel;
      bGo.onclick = async () => {
        const picked = [...el.querySelectorAll('#seBundleTypes input:checked')].map(i => ({ kind: i.dataset.kind, key: i.value }));
        if (!picked.length) { toast('Tick at least one document type.', false); return; }
        const listKeys = [...el.querySelectorAll('#seList input:checked')].map(i => i.value);
        const scope = (radios.find(r => r.checked) || {}).value || 'all';
        const mineBox = el.querySelector('#seMine');
        const byKind = {};
        picked.forEach(p => { (byKind[p.kind] = byKind[p.kind] || []).push(p.key); });
        bGo.disabled = true; bGo.innerHTML = '<span class="spinner-border spinner-border-sm"></span> Preparing…';
        try {
          for (const g of PDF_GROUPS) {
            if (!byKind[g.kind]) continue;
            const cats = opts.mode === 'pdf' ? g.cats : g.cats.filter(c => listKeys.includes(c));
            const filtered = filteredOf(g.kind);
            if (scope === 'all' && !cats.length) { toast('Tick ' + g.title + ' in the school list above to download these documents.', false); continue; }
            if (scope === 'filtered' && !filtered) { toast('No filtered ' + g.title + ' list is on screen — choose "All schools in the ticked list(s)".', false); continue; }
            await root.CertBundle.run({
              kind: g.kind, certKeys: byKind[g.kind], scope, filtered, categories: cats,
              user: (typeof currentUser !== 'undefined') ? currentUser : null,
              myJurisdictionOnly: !!(mineBox && mineBox.checked && !mineBox.disabled),
              onProgress: m => { bGo.innerHTML = '<span class="spinner-border spinner-border-sm"></span> ' + esc(m); },
            });
          }
        } catch (e) { toast('PDF download failed: ' + (e && e.message || e), false); }
        bGo.disabled = false; bGo.innerHTML = bLabel;
      };
      bBox.style.display = '';
    } else { bBox.style.display = 'none'; }

    const go = el.querySelector('#seGo');
    const goLabel = '<i class="bi bi-file-earmark-excel"></i> Download Excel';
    const spin = t => '<span class="spinner-border spinner-border-sm"></span> ' + t;
    go.disabled = false; go.innerHTML = goLabel;
    go.onclick = async () => {
      const mine = el.querySelector('#seMine');
      const keys = [...el.querySelectorAll('#seList input:checked')].map(i => i.value);
      if (!keys.length) { toast('Select at least one school list.', false); return; }
      const storageKey = 'school-export:' + keys.slice().sort().join('+');
      const reset = () => { go.disabled = false; go.innerHTML = goLabel; };
      go.disabled = true; go.innerHTML = spin('Opening…');

      // 1) Column selection opens straight away (the column names are known without loading any school).
      let wanted = null;            // column names the user ticked
      try {
        const colRes = await new Promise(resolve => google.script.run
          .withSuccessHandler(resolve).withFailureHandler(() => resolve(null)).getSchoolExportColumns([keys]));
        if (colRes && colRes.success && root.ColumnPicker) {
          const cm = mergeSheets((colRes.sheets || []).map(s => ({ headers: s.headers, rows: [] })));
          wanted = await root.ColumnPicker.choose({ title: 'Select columns to download', columns: cm.headers, storageKey });
          if (!wanted) { reset(); return; }               // user cancelled the column picker
        }
      } catch (e) { wanted = null; }                       // fall back: ask after the data has loaded

      // 2) Load the schools, then write the workbook with only the chosen columns.
      go.innerHTML = spin('Preparing…');
      google.script.run
        .withSuccessHandler(async res => {
          if (!res || !res.success) { reset(); toast('Export failed: ' + (res && res.message || 'unknown error'), false); return; }
          const sheets = (res.sheets || []).filter(s => s.rows.length);
          const empty = (res.sheets || []).filter(s => !s.rows.length).map(s => s.label);
          if (!sheets.length) { reset(); toast('No schools found in the selected list(s).', false); return; }
          const day = new Date().toISOString().slice(0, 10);
          const merged = mergeSheets(sheets);          // ONE sheet — the Category column tells the lists apart
          const sel = wanted ? projectColumns(merged, wanted) : await pickColumns(merged.headers, merged.rows, storageKey);
          reset();
          if (!sel) return;                                 // user cancelled the column picker
          writeWorkbook([{ label: 'School List', headers: sel.headers, rows: sel.rows }],
                        (sheets.length === 1 ? sheets[0].label : 'School_List') + '_' + day);
          toast(merged.rows.length + ' school(s) exported (' + sel.headers.length + ' column(s)).', true);
          if (empty.length) toast('No schools in: ' + empty.join(', '), false);
          bootstrap.Modal.getInstance(el).hide();
        })
        .withFailureHandler(err => { reset(); toast('Export error: ' + (err && err.message || err), false); })
        .getSchoolExportData([typeof currentUser !== 'undefined' ? currentUser : null, keys, { myJurisdictionOnly: !!(mine && mine.checked && !mine.disabled) }]);
    };
    // Two entry points: the page's "Export" button (Excel only) and its "PDFs" button (documents only).
    const pdfMode = opts.mode === 'pdf';
    const intro = el.querySelector('#seIntro');
    if (!el._introHtml) el._introHtml = intro.innerHTML;
    el.querySelector('#seTitle').textContent = pdfMode ? ('Download PDFs — ' + (((opts.bundle && opts.bundle.kind) === 'private') ? 'Private Schools' : 'Public Schools')) : 'Download School Lists';
    intro.innerHTML = pdfMode ? 'Tick the school list(s) whose documents you want, then choose the document type(s) below.' : el._introHtml;
    go.style.display = pdfMode ? 'none' : '';
    // PDF mode shows ONLY the available document types (cards) — no school list, no Excel controls.
    el.querySelector('#seList').style.display = pdfMode ? 'none' : 'flex';
    el.querySelector('#seListTools').style.display = pdfMode ? 'none' : '';
    intro.style.display = pdfMode ? 'none' : '';
    const bb = el.querySelector('#seBundleBox');
    bb.style.border = pdfMode ? '0' : '1px dashed var(--b0)'; bb.style.padding = pdfMode ? '0' : '12px'; bb.style.marginTop = pdfMode ? '0' : '16px';
    el.querySelector('#seBundleHead').style.display = pdfMode ? 'none' : '';
    if (pdfMode) fBtn.style.display = 'none';
    if (el.querySelector('#seBundleBox')) el.querySelector('#seBundleBox').style.display = (pdfMode && root.CertBundle) ? '' : 'none';
    bootstrap.Modal.getOrCreateInstance(el).show();
  }

  root.SchoolExport = { open, addCategory, writeWorkbook, mergeSheets, CATS };
})(window);
