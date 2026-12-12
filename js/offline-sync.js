/* ════════════════════════════════════════════════════════════
   OFFLINE MODE + SYNC
   - App opens with no signal (service worker, sw.js)
   - Every screen you open while online is saved on the phone and shown
     again when offline (read-only; changes need internet)
   - Sync button + "last synced" panel
   Loaded after cache-service.js. Data is kept per user and wiped on logout.
   ════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  /* ── Safety switch: add ?nosw=1 to the address to remove the service worker ── */
  if (/[?&]nosw=1/.test(location.search) && 'serviceWorker' in navigator) {
    navigator.serviceWorker.getRegistrations().then(function (rs) { rs.forEach(function (r) { r.unregister(); }); });
    if (window.caches) caches.keys().then(function (ks) { ks.forEach(function (k) { caches.delete(k); }); });
  }

  var DB_NAME = 'aidb_offline', STORE = 'reads', META_PREFIX = 'aidb_sync_meta:';
  var MAX_AGE_MS = 45 * 24 * 3600 * 1000;
  var READ_RE = /^(get|load|list)[A-Z]/;
  var STOP = { record: 1, row: 1, data: 1, for: 1, client: 1, list: 1, my: 1, all: 1, info: 1, by: 1, id: 1, and: 1, the: 1, of: 1, admin: 1, user: 1, scope: 1 };
  var inner = null;
  var state = { syncing: false, progress: '', servedStaleAt: 0 };

  /* ── helpers ─────────────────────────────────────────────── */
  function sessionUser() {
    try { var k = (window.CONFIG && CONFIG.SESSION_KEY) || 'portalUser'; return JSON.parse(localStorage.getItem(k) || 'null'); } catch (e) { return null; }
  }
  function uid() { var u = sessionUser(); return u && u.id ? String(u.id) : null; }
  function meta() { var u = uid(); if (!u) return {}; try { return JSON.parse(localStorage.getItem(META_PREFIX + u) || '{}'); } catch (e) { return {}; } }
  function setMeta(p) { var u = uid(); if (!u) return; var m = meta(); for (var k in p) m[k] = p[k]; try { localStorage.setItem(META_PREFIX + u, JSON.stringify(m)); } catch (e) {} }
  function online() { return navigator.onLine !== false; }
  function isRead(a) { return READ_RE.test(a); }
  function toast(msg, ok) {
    if (typeof window.showToast === 'function') { try { window.showToast(msg, ok !== false); return; } catch (e) {} }
    var t = document.createElement('div'); t.textContent = msg;
    t.style.cssText = 'position:fixed;left:50%;bottom:80px;transform:translateX(-50%);background:#0f172a;color:#fff;padding:10px 16px;border-radius:12px;z-index:3000;font-size:.88rem';
    document.body.appendChild(t); setTimeout(function () { t.remove(); }, 2600);
  }
  function looksOffline(x) {
    if (!online()) return true;
    var m = x && (x.message || (x.error && x.error.message) || (typeof x === 'string' ? x : ''));
    return /failed to fetch|networkerror|network request failed|load failed|fetch failed|err_internet|timed? ?out/i.test(String(m || ''));
  }
  function when(ts) {
    if (!ts) return 'Never';
    var d = new Date(ts), ago = Math.max(0, Date.now() - ts), s;
    if (ago < 60000) s = 'just now';
    else if (ago < 3600000) s = Math.round(ago / 60000) + ' min ago';
    else if (ago < 86400000) s = Math.round(ago / 3600000) + ' h ago';
    else s = Math.round(ago / 86400000) + ' d ago';
    return d.toLocaleString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit', hour12: true }) + ' (' + s + ')';
  }
  function shortTime(ts) { return ts ? new Date(ts).toLocaleString('en-GB', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit', hour12: true }) : '—'; }

  /* ── IndexedDB store of saved read results ───────────────── */
  var dbp = null;
  function db() {
    if (dbp) return dbp;
    dbp = new Promise(function (res, rej) {
      var r = indexedDB.open(DB_NAME, 1);
      r.onupgradeneeded = function () { var s = r.result.createObjectStore(STORE, { keyPath: 'k' }); s.createIndex('user', 'user'); };
      r.onsuccess = function () { res(r.result); };
      r.onerror = function () { rej(r.error); };
    });
    return dbp;
  }
  function tx(mode, fn) {
    return db().then(function (d) {
      return new Promise(function (res, rej) {
        var t = d.transaction(STORE, mode), s = t.objectStore(STORE), out = fn(s);
        t.oncomplete = function () { res(out && typeof out === 'object' && 'result' in out ? out.result : undefined); };
        t.onerror = function () { rej(t.error); };
      });
    });
  }
  function idbGet(k) { return tx('readonly', function (s) { return s.get(k); }); }
  function idbPut(rec) { return tx('readwrite', function (s) { s.put(rec); }); }
  function idbAllForUser(u) { return tx('readonly', function (s) { return s.index('user').getAll(u); }); }
  function idbDeleteWhere(pred) {
    return db().then(function (d) {
      return new Promise(function (res) {
        var t = d.transaction(STORE, 'readwrite'), s = t.objectStore(STORE), n = 0, c = s.openCursor();
        c.onsuccess = function () { var cur = c.result; if (!cur) return; if (pred(cur.value)) { cur.delete(); n++; } cur.continue(); };
        t.oncomplete = function () { res(n); }; t.onerror = function () { res(n); };
      });
    });
  }
  function keyOf(u, action, payload) { return u + '|' + action + '|' + JSON.stringify(payload === undefined ? null : payload); }
  function saveRead(action, payload, result) {
    var u = uid(); if (!u || result === undefined) return Promise.resolve();
    try {
      var json = JSON.stringify(result); if (json.length > 12 * 1024 * 1024) return Promise.resolve();
      return idbPut({ k: keyOf(u, action, payload), user: u, action: action, payload: JSON.stringify(payload === undefined ? null : payload), result: json, savedAt: Date.now(), size: json.length }).catch(function () {});
    } catch (e) { return Promise.resolve(); }
  }

  /* ── API wrapper ─────────────────────────────────────────── */
  function words(a) { return a.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().split(' ').slice(1).filter(function (w) { return !STOP[w]; }); }
  function dropRelated(writeAction) {
    var ws = words(writeAction); if (!ws.length) return;
    idbDeleteWhere(function (r) { var rw = words(r.action); return rw.some(function (w) { return ws.indexOf(w) > -1; }); });
  }

  function wrap(innerFn) {
    var w = async function (action, payload) {
      if (action === 'login' || action === 'logout') return innerFn(action, payload);

      if (!isRead(action)) {                                   // WRITE
        if (!online()) {
          toast('You are offline. Connect to the internet to save changes.', false);
          return { success: false, offline: true, message: 'You are offline. Connect to the internet to save changes.' };
        }
        var r = await innerFn(action, payload);
        if (!(r && r.success === false)) dropRelated(action);
        return r;
      }

      var u = uid(), key = u ? keyOf(u, action, payload) : null;
      async function fromSaved() {
        if (!key) return undefined;
        try { var hit = await idbGet(key); if (hit) { state.servedStaleAt = hit.savedAt; paint(); return { v: JSON.parse(hit.result) }; } } catch (e) {}
        return undefined;
      }

      if (!online()) { var h0 = await fromSaved(); if (h0) return h0.v; return innerFn(action, payload); }

      try {
        var res = await innerFn(action, payload);
        if (res && res.success === false && looksOffline(res)) { var h1 = await fromSaved(); if (h1) return h1.v; return res; }
        if (!(res && res.success === false)) {
          saveRead(action, payload, res);
          setMeta({ lastData: Date.now() });
          if (state.servedStaleAt) { state.servedStaleAt = 0; paint(); }
        }
        return res;
      } catch (e) {
        if (looksOffline(e)) { var h2 = await fromSaved(); if (h2) return h2.v; }
        throw e;
      }
    };
    w.__offline = true;
    return w;
  }

  function install() {
    if (typeof window.apiCall !== 'function' || window.apiCall.__offline) return;
    inner = window.apiCall;
    window.apiCall = wrap(inner);
    var origLogout = window.doLogout;
    if (typeof origLogout === 'function' && !origLogout.__offline) {
      window.doLogout = function () { if (online()) clearMine(); return origLogout.apply(this, arguments); };
      window.doLogout.__offline = true;
    }
    purgeOthers();
  }

  /* ── housekeeping ────────────────────────────────────────── */
  function purgeOthers() {
    var u = uid(); var cutoff = Date.now() - MAX_AGE_MS;
    idbDeleteWhere(function (r) { return (u && r.user !== u) || r.savedAt < cutoff; }).catch(function () {});
  }
  function clearMine() {
    var u = uid(); if (!u) return Promise.resolve();
    try { localStorage.removeItem(META_PREFIX + u); } catch (e) {}
    return idbDeleteWhere(function (r) { return r.user === u; });
  }
  function stats() {
    var u = uid(); if (!u) return Promise.resolve({ count: 0, bytes: 0 });
    return idbAllForUser(u).then(function (rows) {
      return { count: rows.length, bytes: rows.reduce(function (a, r) { return a + (r.size || 0); }, 0) };
    }).catch(function () { return { count: 0, bytes: 0 }; });
  }

  /* ── SYNC NOW ────────────────────────────────────────────── */
  async function syncAll(opts) {
    opts = opts || {};
    if (state.syncing) return;
    if (!online()) { toast('You are offline. Sync needs internet.', false); return; }
    if (!inner) install();
    var u = uid(); if (!u || !inner) return;
    state.syncing = true; state.progress = 'Starting…'; paint();
    var ok = 0, failed = 0, total = 0;
    try {
      if (window.CacheService && typeof CacheService.clear === 'function') CacheService.clear();
      var rows = (await idbAllForUser(u)).sort(function (a, b) { return b.savedAt - a.savedAt; }).slice(0, 250);
      total = rows.length; var i = 0, aborted = false;
      async function worker() {
        while (i < rows.length && !aborted) {
          var rec = rows[i++];
          if (!online()) { aborted = true; break; }
          try {
            var res = await inner(rec.action, JSON.parse(rec.payload));
            if (res && res.success === false) { failed++; }
            else { await saveRead(rec.action, JSON.parse(rec.payload), res); ok++; }
          } catch (e) { failed++; if (looksOffline(e)) aborted = true; }
          state.progress = 'Syncing ' + (ok + failed) + ' of ' + total + '…'; paint();
        }
      }
      await Promise.all([worker(), worker(), worker()]);
      if (ok > 0 || total === 0) setMeta({ lastFull: Date.now(), lastData: Date.now(), lastResult: { ok: ok, failed: failed, total: total } });
      else setMeta({ lastResult: { ok: ok, failed: failed, total: total } });
      state.servedStaleAt = 0;
      refreshVisibleScreen();
      if (!opts.silent) toast(total === 0 ? 'Nothing saved yet. Open screens while online first.' : (failed ? 'Synced ' + ok + ', ' + failed + ' could not refresh.' : 'Synced ' + ok + ' screens.'), failed === 0);
    } catch (e) {
      if (!opts.silent) toast('Sync failed. Try again.', false);
    } finally { state.syncing = false; state.progress = ''; paint(); refreshSheet(); }
  }
  function refreshVisibleScreen() {
    ['loadKPIs', 'loadDashboardLinksApps', 'loadDashboardKpiCards'].forEach(function (f) {
      try { if (typeof window[f] === 'function') window[f](); } catch (e) {}
    });
  }

  /* ── UI: nav button, offline bar, sync sheet ─────────────── */
  var navBtn, bar, sheet;
  function build() {
    var nav = document.querySelector('.top-nav');
    if (nav && !document.getElementById('navSyncBtn')) {
      navBtn = document.createElement('button');
      navBtn.id = 'navSyncBtn'; navBtn.className = 'nav-sync'; navBtn.setAttribute('aria-label', 'Sync and offline');
      navBtn.innerHTML = '<i class="bi bi-arrow-repeat"></i><span class="sdot"></span>';
      navBtn.addEventListener('click', openSheet);
      var bell = document.getElementById('navNotifWrap');
      nav.insertBefore(navBtn, bell || nav.querySelector('.nav-avatar'));
      bar = document.createElement('div'); bar.id = 'offlineBar'; bar.className = 'offline-bar';
      nav.parentNode.insertBefore(bar, nav.nextSibling);
    }
    if (!document.getElementById('syncSheet')) {
      sheet = document.createElement('div'); sheet.id = 'syncSheet'; sheet.className = 'sync-sheet';
      sheet.innerHTML =
        '<div class="sync-scrim" data-close="1"></div><div class="sync-card" role="dialog" aria-label="Sync and offline">' +
        '<div class="sync-head"><b>Sync &amp; Offline</b><button class="sync-x" data-close="1" aria-label="Close">&times;</button></div>' +
        '<div class="sync-rows" id="syncRows"></div><div class="sync-prog"><div id="syncBar"></div></div>' +
        '<div class="sync-actions"><button id="syncNowBtn" class="sync-primary"><i class="bi bi-arrow-repeat"></i> Sync now</button>' +
        '<button id="syncClearBtn" class="sync-ghost">Clear saved data</button></div>' +
        '<p class="sync-note">Open a screen once while online and it is saved on this phone for offline use. Changes can only be saved while online.</p></div>';
      document.body.appendChild(sheet);
      sheet.addEventListener('click', function (e) { if (e.target.getAttribute && e.target.getAttribute('data-close')) closeSheet(); });
      document.getElementById('syncNowBtn').addEventListener('click', function () { syncAll(); });
      document.getElementById('syncClearBtn').addEventListener('click', function () {
        if (!window.confirm('Remove all data saved on this phone? You will need internet to load screens again.')) return;
        clearMine().then(function () { toast('Saved data cleared.'); refreshSheet(); });
      });
    }
    paint();
  }
  function paint() {
    if (!navBtn) return;
    navBtn.classList.toggle('syncing', state.syncing);
    navBtn.classList.toggle('is-offline', !online());
    var off = !online(), stale = state.servedStaleAt;
    if (bar) {
      var last = meta().lastFull;
      if (off) bar.innerHTML = '<i class="bi bi-wifi-off"></i> Offline · showing saved data' + (last ? ' · last synced ' + shortTime(last) : '');
      else if (stale) bar.innerHTML = '<i class="bi bi-exclamation-triangle-fill"></i> Weak connection · showing data saved ' + shortTime(stale);
      bar.classList.toggle('show', off || !!stale);
    }
    var sb = document.getElementById('syncNowBtn');
    if (sb) { sb.disabled = off || state.syncing; sb.innerHTML = '<i class="bi bi-arrow-repeat"></i> ' + (state.syncing ? (state.progress || 'Syncing…') : 'Sync now'); }
  }
  function row(label, val, cls) { return '<div class="sync-row"><span>' + label + '</span><b class="' + (cls || '') + '">' + val + '</b></div>'; }
  function refreshSheet() {
    var box = document.getElementById('syncRows'); if (!box) return;
    var m = meta();
    stats().then(function (s) {
      var res = m.lastResult ? (m.lastResult.ok + ' refreshed' + (m.lastResult.failed ? ', ' + m.lastResult.failed + ' failed' : '')) : '—';
      box.innerHTML =
        row('Status', online() ? '● Online' : '● Offline', online() ? 'ok' : 'warn') +
        row('Last full sync', when(m.lastFull)) +
        row('Latest data received', when(m.lastData)) +
        row('Last sync result', res) +
        row('Saved on this phone', s.count + ' screens · ' + (s.bytes / 1048576).toFixed(2) + ' MB');
      var pb = document.getElementById('syncBar'); if (pb) pb.style.width = state.syncing ? '60%' : '0';
    });
    paint();
  }
  var tick = null;
  function openSheet() { build(); refreshSheet(); sheet.classList.add('open'); clearInterval(tick); tick = setInterval(refreshSheet, 15000); }
  function closeSheet() { if (sheet) sheet.classList.remove('open'); clearInterval(tick); }

  /* ── service worker + connectivity events ────────────────── */
  function registerSW() {
    if (!('serviceWorker' in navigator) || !/^https:|^http:\/\/localhost/.test(location.href) || /[?&]nosw=1/.test(location.search)) return;
    navigator.serviceWorker.register('sw.js').then(function () { return navigator.serviceWorker.ready; }).then(function (reg) {
      var urls = performance.getEntriesByType('resource').map(function (e) { return e.name; });
      urls.push(location.href.replace(/[?#].*$/, ''));
      var target = reg.active || navigator.serviceWorker.controller;
      if (target) target.postMessage({ type: 'warm', urls: urls });
    }).catch(function () {});
  }

  window.addEventListener('online', function () {
    paint(); toast('Back online.');
    var last = meta().lastFull || 0;
    if (Date.now() - last > 15 * 60 * 1000) setTimeout(function () { syncAll({ silent: true }); }, 1500);
  });
  window.addEventListener('offline', function () { paint(); toast('You are offline. Saved data is available.', false); });

  window.AidbOffline = { openSheet: openSheet, closeSheet: closeSheet, syncAll: syncAll, clear: clearMine, isOpen: function () { return !!sheet && sheet.classList.contains('open'); }, _wrap: wrap, _meta: meta, _stats: stats, _state: state };

  function boot() {
    build(); registerSW();
    setTimeout(install, 0);
    // the nav is revealed after login; make sure the button exists then
    var tries = 0, t = setInterval(function () { build(); if (++tries > 20) clearInterval(t); }, 1500);
  }
  if (document.readyState === 'complete') boot(); else window.addEventListener('load', boot);
})();
