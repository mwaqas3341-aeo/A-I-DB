// ══════════════════════════════════════════════════════════════════════
//  Combined PDF download of school certificates / Fard Malikiat records
// ══════════════════════════════════════════════════════════════════════
//  Private schools : E-License · Health & Hygiene · Building Fitness  → one combined PDF per ticked type
//  Public schools  : Fard Malikiat records (pictures AND uploaded PDFs) → one combined PDF
//
//  Scope: "current filtered view" (the rows on screen) or "all" (everything the user may see —
//  the same jurisdiction rules as the Excel export, since the list comes from getSchoolExportData).
//
//  The files themselves live on Google Drive, so they are fetched through the read-only
//  `school-cert-fetch` Edge Function (RLS decides which schools the caller may see) and merged
//  here in the browser with pdf-lib. Every school's pictures start with a small header line
//  (school name · ID · document type) so the combined file can be read page by page.
//
//  Depends on: PDFLib (pdf-lib, loaded in index.html), _sb, CONFIG, showToast. Load before school-export.js.
// ══════════════════════════════════════════════════════════════════════
(function (root) {
  'use strict';

  const TYPES = {
    private: [
      { key: 'e_license',        label: 'E-License',                     header: 'E-License Pictures' },
      { key: 'health_hygiene',   label: 'Health & Hygiene Certificate',  header: 'Health & Hygiene Certificate Pictures' },
      { key: 'building_fitness', label: 'Building Fitness Certificate',  header: 'Building Fitness Certificate Pictures' },
    ],
    public: [
      { key: 'fard_malikiat',    label: 'Fard Malikiat Records',         header: 'Fard Malikiat Pictures' },
    ],
  };
  const ALL_CATS = { private: ['PRIVATE_SCHOOL', 'PRIVATE_ACADEMY'], public: ['SED', 'OUTSOURCED'] };
  const BATCH = 10;          // schools per Edge Function call (server cap)
  const PARALLEL = 3;        // calls in flight at once
  const MAX_TOTAL_BYTES = 300 * 1024 * 1024; // stop adding files past this (browser memory safety)

  const toast = (m, ok) => { if (typeof showToast === 'function') showToast(m, ok === undefined ? true : ok); else alert(m); };

  function normalizePics(v) {
    if (Array.isArray(v)) return v;
    if (typeof v === 'string' && v) { try { const a = JSON.parse(v); return Array.isArray(a) ? a : []; } catch { return []; } }
    return [];
  }
  const b64ToBytes = b64 => Uint8Array.from(atob(b64), c => c.charCodeAt(0));
  // Standard PDF fonts only cover Latin-1; replace anything else so drawText never throws.
  const latin = s => String(s == null ? '' : s).replace(/[^\x20-\x7E\xA0-\xFF]/g, '?');

  // ── 1. Which schools are in scope? → [{ key, name }] (only those that actually have files) ──
  function listFromRows(headers, rows, kind, type) {
    const objs = rows.map(r => Array.isArray(r) ? Object.fromEntries(headers.map((h, i) => [h, r[i]])) : r);
    const idH = headers.find(h => /^(unique\s*id|emis)$/i.test(String(h).trim()));
    const nameH = headers.find(h => /^school\s*name$/i.test(String(h).trim()));
    if (!idH) return { error: 'The school list has no ID column, so pictures cannot be matched to schools.' };
    const out = [];
    objs.forEach(o => {
      const id = String(o[idH] == null ? '' : o[idH]).trim();
      if (!id) return;
      if (normalizePics(o[type.header]).length) out.push({ key: id, name: nameH ? String(o[nameH] || '') : '' });
    });
    return { list: out };
  }

  function fetchAllSheets(kind, user, myJurisdictionOnly, categories) {
    return new Promise((resolve, reject) => {
      google.script.run
        .withSuccessHandler(res => (res && res.success) ? resolve(res.sheets || []) : reject(new Error((res && res.message) || 'Could not load the school list.')))
        .withFailureHandler(err => reject(new Error(err && err.message || 'Could not load the school list.')))
        .getSchoolExportData([user, (categories && categories.length) ? categories : ALL_CATS[kind], { myJurisdictionOnly: !!myJurisdictionOnly }]);
    });
  }

  // ── 2. Fetch the files for a list of schools (batched, a few calls in parallel) ──
  async function fetchFiles(certKey, list, onProgress) {
    const results = new Map();
    const queue = [];
    for (let i = 0; i < list.length; i += BATCH) queue.push(list.slice(i, i + BATCH).map(s => s.key));
    let done = 0, failed = 0, bytes = 0, capped = false;
    async function worker() {
      while (queue.length && !capped) {
        const keys = queue.shift();
        const { data: { session } } = await _sb.auth.getSession();
        if (!session || !session.access_token) throw new Error('Your session has expired — please sign in again.');
        const res = await fetch(CONFIG.SUPABASE_URL + '/functions/v1/school-cert-fetch', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + session.access_token },
          body: JSON.stringify({ cert_type: certKey, school_keys: keys }),
        });
        const data = await res.json().catch(() => null);
        if (!res.ok || !data || !data.success) { failed += keys.length; continue; }
        data.schools.forEach(s => {
          results.set(s.key, s);
          s.files.forEach(f => { bytes += f.content_base64.length * 0.75; });
        });
        if (data.pending && data.pending.length) queue.unshift(data.pending);   // size cap hit → ask again for the rest
        done += keys.length - (data.pending ? data.pending.length : 0);
        if (bytes > MAX_TOTAL_BYTES) capped = true;
        if (onProgress) onProgress(`Fetching files… ${Math.min(done, list.length)}/${list.length} schools`);
      }
    }
    await Promise.all(Array.from({ length: PARALLEL }, worker));
    return { results, failed, capped };
  }

  // ── 3. Merge into ONE PDF ──
  async function buildPdf(label, list, results, onProgress) {
    const { PDFDocument, StandardFonts, rgb } = root.PDFLib;
    const pdf = await PDFDocument.create();
    const font = await pdf.embedFont(StandardFonts.Helvetica);
    const A4 = [595.28, 841.89], M = 36, HEADER = 30;
    let files = 0, skipped = 0;

    const stamp = (page, text) => {
      const { height } = page.getSize();
      page.drawText(latin(text).slice(0, 110), { x: 10, y: height - 12, size: 8, font, color: rgb(0.25, 0.25, 0.25) });
    };

    for (let si = 0; si < list.length; si++) {
      const s = results.get(list[si].key);
      if (!s || !s.files.length) continue;
      const title = `${s.school_name || list[si].name || ''}  |  ${list[si].key}  |  ${label}`;
      for (let fi = 0; fi < s.files.length; fi++) {
        const f = s.files[fi];
        const tag = s.files.length > 1 ? `  (${fi + 1}/${s.files.length})` : '';
        try {
          const bytes = b64ToBytes(f.content_base64);
          if (f.type === 'pdf') {
            const src = await PDFDocument.load(bytes, { ignoreEncryption: true });
            const pages = await pdf.copyPages(src, src.getPageIndices());
            pages.forEach((p, pi) => { pdf.addPage(p); if (pi === 0) stamp(p, title + tag); });
          } else {
            let img;
            try { img = await pdf.embedJpg(bytes); } catch { img = await pdf.embedPng(bytes); }
            const landscape = img.width > img.height * 1.2;
            const [pw, ph] = landscape ? [A4[1], A4[0]] : A4;
            const page = pdf.addPage([pw, ph]);
            const scale = Math.min((pw - 2 * M) / img.width, (ph - 2 * M - HEADER) / img.height, 4);
            const w = img.width * scale, h = img.height * scale;
            stamp(page, title + tag);
            page.drawImage(img, { x: (pw - w) / 2, y: (ph - HEADER - h) / 2 + M / 2, width: w, height: h });
          }
          files++;
        } catch (e) { skipped++; console.error('CertBundle: skipped a file for', list[si].key, e); }
      }
      if (onProgress && si % 20 === 0) onProgress(`Building PDF… ${si + 1}/${list.length} schools`);
    }
    return { bytes: files ? await pdf.save() : null, files, skipped };
  }

  function download(bytes, name) {
    const url = URL.createObjectURL(new Blob([bytes], { type: 'application/pdf' }));
    const a = document.createElement('a');
    a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
  }

  /**
   * run({ kind:'private'|'public', certKeys:['e_license',…], scope:'filtered'|'all',
   *       filtered:{ headers, rows }, categories:['PRIVATE_SCHOOL',…] (scope 'all': which school lists), user,
   *       myJurisdictionOnly, onProgress })
   * One combined PDF is downloaded per ticked certificate type.
   */
  async function run(o) {
    // pdf-lib loads on first use now — fetch it if it is not there yet.
    try {
      await window.ensurePdfLib();
    } catch (e) {
      toast('PDF library could not be loaded — check your internet connection.', false);
      return;
    }
    const types = TYPES[o.kind].filter(t => o.certKeys.includes(t.key));
    if (!types.length) { toast('Tick at least one document type.', false); return; }
    const day = new Date().toISOString().slice(0, 10);
    let sheets = null;
    if (o.scope === 'all') {
      o.onProgress && o.onProgress('Loading school list…');
      sheets = await fetchAllSheets(o.kind, o.user, o.myJurisdictionOnly, o.categories);
    }
    for (const t of types) {
      let list = [];
      if (o.scope === 'all') {
        for (const sh of sheets) { const r = listFromRows(sh.headers, sh.rows, o.kind, t); if (r.error) { toast(r.error, false); return; } list = list.concat(r.list); }
      } else {
        const f = o.filtered;
        if (!f || !f.rows || !f.rows.length) { toast('There is no filtered list on screen. Apply a filter first, or choose "All".', false); return; }
        const r = listFromRows(f.headers, f.rows, o.kind, t); if (r.error) { toast(r.error, false); return; } list = r.list;
      }
      const seen = new Set(); list = list.filter(s => !seen.has(s.key) && seen.add(s.key));
      if (!list.length) { toast(`No ${t.label} files uploaded for the selected schools.`, false); continue; }

      const { results, failed, capped } = await fetchFiles(t.key, list, o.onProgress);
      const built = await buildPdf(t.label, list, results, o.onProgress);
      if (!built.bytes) { toast(`No ${t.label} files could be downloaded.`, false); continue; }
      download(built.bytes, t.label.replace(/[^A-Za-z0-9]+/g, '_') + '_' + (o.scope === 'all' ? 'All' : 'Filtered') + '_' + day + '.pdf');
      toast(`${t.label}: ${built.files} file(s) from ${results.size} school(s) in one PDF.` +
            (built.skipped ? ` ${built.skipped} unreadable file(s) skipped.` : '') +
            (failed ? ` ${failed} school(s) could not be fetched — try again.` : '') +
            (capped ? ' Stopped early because the file got very large — use a filter and download in parts.' : ''), !(failed || capped));
    }
  }

  root.CertBundle = { run, TYPES };
})(window);
