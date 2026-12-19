// ══════════════════════════════════════════════════════════════════════
//  Column picker — lets a user choose WHICH columns (by name) go into a download
// ══════════════════════════════════════════════════════════════════════
//  Used by: school list Excel export, Staff Statement (Active Staff) download, Head Teachers list.
//
//    ColumnPicker.choose({ title, columns:[names], storageKey, confirmLabel }) → Promise<string[] | null>
//
//  • Resolves with the ticked column names in their ORIGINAL order, or null if the user cancels.
//  • Every column starts ticked, except that the last selection made for the same storageKey is
//    remembered in this browser (columns that no longer exist are ignored, new ones start ticked).
//  • "Select all" / "Clear" links and a name search box help with the wide staff / school sheets.
// ══════════════════════════════════════════════════════════════════════
(function (root) {
  'use strict';

  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const LS = 'colpick:';

  function save(key, obj) { try { localStorage.setItem(LS + key, JSON.stringify(obj)); } catch { /* storage unavailable — fine */ } }

  function choose(opts) {
    opts = opts || {};
    const columns = [...new Set((opts.columns || []).map(String))];
    if (!columns.length) return Promise.resolve([]);
    const key = opts.storageKey || 'default';
    // saved = { picked:[…], known:[…] } — a column not in `known` is new since the last time → ticked by default
    const raw = (() => { try { return JSON.parse(localStorage.getItem(LS + key + ':v2') || 'null'); } catch { return null; } })();
    const isOn = c => (raw && Array.isArray(raw.known) && raw.known.includes(c)) ? raw.picked.includes(c) : true;

    return new Promise(resolve => {
      const wrap = document.createElement('div');
      wrap.setAttribute('role', 'dialog');
      wrap.style.cssText = 'position:fixed;inset:0;z-index:20000;background:rgba(0,0,0,.45);display:flex;align-items:center;justify-content:center;padding:12px';
      wrap.innerHTML = `
        <div style="background:var(--s0,#fff);color:var(--t1,#222);border-radius:12px;max-width:520px;width:100%;max-height:88vh;display:flex;flex-direction:column;box-shadow:0 10px 40px rgba(0,0,0,.3)">
          <div style="padding:14px 16px;border-bottom:1px solid var(--b0,#ddd);display:flex;align-items:center;gap:10px">
            <i class="bi bi-layout-three-columns"></i>
            <div style="flex:1;font-weight:700">${esc(opts.title || 'Select columns to download')}</div>
            <button type="button" data-x style="border:0;background:none;font-size:1.1rem;cursor:pointer;color:inherit" aria-label="Close">&times;</button>
          </div>
          <div style="padding:10px 16px 6px">
            <input type="text" data-q placeholder="Search column name…" style="width:100%;padding:7px 10px;border:1px solid var(--b0,#ccc);border-radius:6px;background:transparent;color:inherit">
            <div style="margin-top:8px;font-size:.78rem;display:flex;gap:12px;align-items:center">
              <a href="#" data-all>Select all</a><a href="#" data-none>Clear</a>
              <span data-count style="margin-left:auto;opacity:.7"></span>
            </div>
          </div>
          <div data-list style="padding:4px 16px 10px;overflow:auto;flex:1;display:flex;flex-direction:column;gap:2px"></div>
          <div style="padding:12px 16px;border-top:1px solid var(--b0,#ddd);display:flex;gap:8px;justify-content:flex-end">
            <button type="button" class="btn-cancel" data-cancel>Cancel</button>
            <button type="button" class="btn-save" data-ok><i class="bi bi-download"></i> ${esc(opts.confirmLabel || 'Download')}</button>
          </div>
        </div>`;
      // Open INSIDE a Bootstrap modal when one is showing: otherwise its focus trap pulls focus back out of
      // this window (search box unusable) and Escape would close the modal underneath as well.
      (document.querySelector('.modal.show') || document.body).appendChild(wrap);

      const list = wrap.querySelector('[data-list]');
      list.innerHTML = columns.map((c, i) =>
        `<label data-row="${i}" style="display:flex;align-items:center;gap:8px;padding:4px 2px;cursor:pointer;margin:0;font-size:.85rem">
           <input type="checkbox" data-i="${i}" ${isOn(c) ? 'checked' : ''} style="width:16px;height:16px"> <span>${esc(c)}</span></label>`).join('');
      const boxes = [...list.querySelectorAll('input[type=checkbox]')];
      const countEl = wrap.querySelector('[data-count]');
      const upd = () => { countEl.textContent = boxes.filter(b => b.checked).length + ' of ' + columns.length + ' selected'; };
      boxes.forEach(b => b.addEventListener('change', upd)); upd();

      const visible = () => boxes.filter(b => list.querySelector(`[data-row="${b.dataset.i}"]`).style.display !== 'none');
      wrap.querySelector('[data-q]').addEventListener('input', e => {
        const q = e.target.value.trim().toLowerCase();
        boxes.forEach(b => { list.querySelector(`[data-row="${b.dataset.i}"]`).style.display = (!q || columns[b.dataset.i].toLowerCase().includes(q)) ? 'flex' : 'none'; });
      });
      wrap.querySelector('[data-all]').onclick  = e => { e.preventDefault(); visible().forEach(b => { b.checked = true; });  upd(); };
      wrap.querySelector('[data-none]').onclick = e => { e.preventDefault(); visible().forEach(b => { b.checked = false; }); upd(); };

      const close = val => { document.removeEventListener('keydown', onKey, true); wrap.remove(); resolve(val); };
      // capture phase + stopPropagation: Escape closes only this window, not the dialog behind it
      const onKey = e => { if (e.key === 'Escape') { e.stopPropagation(); e.preventDefault(); close(null); } };
      document.addEventListener('keydown', onKey, true);
      wrap.querySelector('[data-x]').onclick = () => close(null);
      wrap.querySelector('[data-cancel]').onclick = () => close(null);
      wrap.addEventListener('mousedown', e => { if (e.target === wrap) close(null); });
      wrap.querySelector('[data-ok]').onclick = () => {
        const picked = columns.filter((c, i) => boxes[i].checked);
        if (!picked.length) { if (typeof showToast === 'function') showToast('Tick at least one column.', false); return; }
        save(key + ':v2', { picked, known: columns });
        close(picked);
      };
    });
  }

  root.ColumnPicker = { choose };
})(window);
