/* ════════════════════════════════════════════════════════════
   ANDROID APP UPDATES (no Play Store)
   Runs ONLY inside the Android app - the web portal never runs this.

   Reads two small public files from the website:
     app-update/update.json  (written by the build: versionCode, apkUrl, sha256)
     app-update/config.json  (edited by hand: release notes, minimum version,
                              force-update switch, notice, maintenance message)
   Shows an optional banner (Update now / Later), a blocking screen when the
   installed version is below the minimum, a progress screen while the APK is
   downloaded, and hands the verified file to Android's installer. Android
   always asks the user to confirm the installation.
   ════════════════════════════════════════════════════════════ */
(function () {
  'use strict';
  var C = window.Capacitor;
  if (!(C && C.isNativePlatform && C.isNativePlatform())) return;
  var A = C.Plugins && C.Plugins.App;
  if (!A || !A.getInfo) return;

  var EVERY_MS = 15 * 60 * 1000;           // re-check when returning to the app (the files are tiny static pages)
  var LATER_MS = 24 * 60 * 60 * 1000;      // how long "Later" hides an optional update
  var K_LAST = 'aidb_upd_checked2', K_CACHE = 'aidb_upd_cache2', K_LATER = 'aidb_upd_later', K_NOTICE = 'aidb_notice_seen';
  try { localStorage.removeItem('aidb_upd_checked'); localStorage.removeItem('aidb_upd_cache'); } catch (e) {}
  var installed = { code: 0, name: '' };
  var current = null;                       // { upd, cfg }
  var busy = false;

  function ls(k, v) {
    try { if (v === undefined) return localStorage.getItem(k); if (v === null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (e) {}
    return null;
  }
  function el(tag, css, html) { var e = document.createElement(tag); if (css) e.style.cssText = css; if (html != null) e.innerHTML = html; return e; }
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]; }); }
  function base() { return location.href.replace(/[?#].*$/, '').replace(/[^/]*$/, ''); }
  // The manifest workflow numbers builds as (real versionCode + offset); config.json says which offset.
  function realCode(upd, cfg) { return upd.versionCode - (+(cfg && cfg.versionCodeOffset) || 0); }
  function shownName(upd, cfg) { return (cfg && +cfg.versionCodeOffset) ? '1.0.' + realCode(upd, cfg) : (upd.versionName || upd.versionCode); }
  function validUpd(u) {
    return u && typeof u.versionCode === 'number' && typeof u.apkUrl === 'string' && /^[0-9a-f]{64}$/i.test(u.sha256 || '');
  }
  function fetchJson(path) {
    return fetch(base() + path + '?t=' + Date.now(), { cache: 'no-store' }).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); });
  }
  function bridge() { return window.AndroidUpdater || null; }
  function remove(id) { var e = document.getElementById(id); if (e) e.remove(); }

  /* ── screens ───────────────────────────────────────────── */
  function notesHtml(cfg) {
    var n = (cfg && Array.isArray(cfg.releaseNotes)) ? cfg.releaseNotes.slice(0, 4) : [];
    return n.length ? '<ul style="margin:8px 0 0;padding-left:18px;font-size:.8rem;opacity:.9">' + n.map(function (x) { return '<li>' + esc(x) + '</li>'; }).join('') + '</ul>' : '';
  }

  function showOptional(upd, cfg) {
    if (document.getElementById('appUpdateBanner') || document.getElementById('appUpdateFull')) return;
    var d = el('div', 'position:fixed;left:12px;right:12px;bottom:14px;z-index:1100;background:#0f172a;color:#fff;border-radius:14px;padding:14px;box-shadow:0 8px 28px rgba(0,0,0,.35);font-size:.88rem');
    d.id = 'appUpdateBanner';
    d.innerHTML = '<div style="display:flex;gap:10px;align-items:flex-start"><i class="bi bi-arrow-down-circle-fill" style="font-size:1.5rem;color:#f97316"></i>' +
      '<div style="flex:1;min-width:0"><b style="letter-spacing:.04em">NEW UPDATE AVAILABLE</b>' +
      '<div style="opacity:.85;font-size:.8rem;margin-top:2px">A newer version of this application is available.<br>Version: <b>' + esc(shownName(upd, cfg)) + '</b></div>' +
      notesHtml(cfg) + '</div></div>' +
      '<div style="display:flex;gap:10px;margin-top:12px"><button id="updNow" style="flex:1;background:#f97316;color:#fff;border:none;border-radius:10px;padding:11px;font-weight:800">Update Now</button>' +
      '<button id="updLater" style="flex:1;background:rgba(255,255,255,.12);color:#fff;border:none;border-radius:10px;padding:11px;font-weight:700">Later</button></div>';
    document.body.appendChild(d);
    document.getElementById('updNow').onclick = function () { d.remove(); startUpdate(upd, cfg, false); };
    document.getElementById('updLater').onclick = function () { ls(K_LATER, JSON.stringify({ code: realCode(upd, cfg), at: Date.now() })); d.remove(); };
  }

  function fullScreen(inner, id) {
    remove('appUpdateFull');
    var o = el('div', 'position:fixed;inset:0;z-index:3000;background:#0f172a;color:#fff;display:flex;align-items:center;justify-content:center;padding:24px;text-align:center;overflow:auto');
    o.id = id || 'appUpdateFull';
    o.innerHTML = '<div style="max-width:380px;width:100%">' + inner + '</div>';
    document.body.appendChild(o);
    return o;
  }

  function showMandatory(upd, cfg, why) {
    var o = fullScreen('<i class="bi bi-shield-exclamation" style="font-size:3rem;color:#f97316"></i>' +
      '<h2 style="font-size:1.25rem;margin:10px 0 6px">Update required</h2>' +
      '<p style="opacity:.85;font-size:.9rem">' + esc(why || 'This version of the app is no longer supported. Please update to continue.') + '</p>' +
      '<p style="font-size:.85rem">Version <b>' + esc(shownName(upd, cfg)) + '</b></p>' + notesHtml(cfg) +
      '<div id="updMsg" style="margin:14px 0 4px;font-size:.85rem;min-height:20px"></div>' +
      '<button id="updGo" style="width:100%;background:#f97316;color:#fff;border:none;border-radius:12px;padding:13px;font-weight:800;font-size:1rem;margin-top:8px">Update Now</button>');
    document.getElementById('updGo').onclick = function () { startUpdate(upd, cfg, true); };
    return o;
  }

  function showProgress(upd, cfg, mandatory) {
    fullScreen('<i class="bi bi-cloud-arrow-down-fill" style="font-size:2.6rem;color:#f97316"></i>' +
      '<h2 style="font-size:1.15rem;margin:10px 0 4px">Updating A-I-DB</h2>' +
      '<div id="updStatus" style="font-size:.88rem;opacity:.9;min-height:22px">Starting download...</div>' +
      '<div style="height:8px;background:rgba(255,255,255,.15);border-radius:6px;margin:14px 0;overflow:hidden"><div id="updBar" style="height:100%;width:0;background:#f97316;transition:width .25s"></div></div>' +
      '<div id="updBtns" style="display:flex;gap:10px;justify-content:center"></div>');
    setButtons([['Cancel', function () { try { bridge().cancel(); } catch (e) {} }]]);
  }
  function setButtons(list) {
    var box = document.getElementById('updBtns'); if (!box) return; box.innerHTML = '';
    list.forEach(function (b) {
      var btn = el('button', 'background:' + (b[2] || 'rgba(255,255,255,.14)') + ';color:#fff;border:none;border-radius:10px;padding:11px 18px;font-weight:700', esc(b[0]));
      btn.onclick = b[1]; box.appendChild(btn);
    });
  }
  function setStatus(msg, pct) {
    var s = document.getElementById('updStatus'); if (s) s.textContent = msg;
    var b = document.getElementById('updBar'); if (b && pct != null) b.style.width = pct + '%';
  }

  /* ── update flow ───────────────────────────────────────── */
  function startUpdate(upd, cfg, mandatory) {
    var B = bridge();
    if (!B || !B.start) { window.location.href = upd.apkUrl; return; }        // older app build: open the download link
    busy = true;
    showProgress(upd, cfg, mandatory);
    window.__aidbUpd = function (ev) {
      if (!ev) return;
      if (ev.status === 'downloading') { setStatus(ev.pct ? 'Downloading... ' + ev.pct + '%' : 'Downloading...', ev.pct); }
      else if (ev.status === 'verifying') { setStatus('Checking the file...', 100); setButtons([]); }
      else if (ev.status === 'installing') {
        setStatus('Confirm the installation on the next screen.', 100);
        setButtons([['Install again', function () { B.install(); }, '#f97316'], mandatory ? null : ['Close', function () { remove('appUpdateFull'); busy = false; }]].filter(Boolean));
      }
      else if (ev.status === 'need_permission') {
        setStatus('Android needs your permission to install updates from this app. Tap Allow, switch it on, then come back.', 100);
        setButtons([['Allow', function () { B.openInstallSettings(); }, '#f97316']]);
      }
      else if (ev.status === 'canceled') {
        busy = false; remove('appUpdateFull');
        if (mandatory) showMandatory(upd, cfg); else showOptional(upd, cfg);
      }
      else if (ev.status === 'error') {
        busy = false;
        setStatus(ev.msg || 'Update failed.', 0);
        setButtons([['Try again', function () { startUpdate(upd, cfg, mandatory); }, '#f97316'], mandatory ? null : ['Close', function () { remove('appUpdateFull'); }]].filter(Boolean));
      }
    };
    B.start(upd.apkUrl, upd.sha256);
  }

  /* ── notice / maintenance (remote configuration) ───────── */
  function showMaintenance(cfg) {
    var m = cfg.maintenance;
    var o = fullScreen('<i class="bi bi-tools" style="font-size:3rem;color:#f97316"></i><h2 style="font-size:1.2rem;margin:10px 0 6px">Maintenance</h2>' +
      '<p style="opacity:.9;font-size:.92rem">' + esc(m.message || 'The portal is temporarily under maintenance. Please try again shortly.') + '</p>' +
      '<button id="mtRetry" style="margin-top:14px;background:#f97316;color:#fff;border:none;border-radius:12px;padding:12px 26px;font-weight:800">Try again</button>', 'appMaintenance');
    document.getElementById('mtRetry').onclick = function () { o.remove(); check(true); };
  }
  function showNotice(cfg) {
    var n = cfg.notice;
    if (!n || !n.message) return;
    if (n.expires && Date.now() > Date.parse(n.expires)) return;
    var id = String(n.id || n.message).slice(0, 60);
    if (ls(K_NOTICE) === id || document.getElementById('appNotice')) return;
    var d = el('div', 'position:fixed;left:12px;right:12px;top:70px;z-index:1090;background:#fff7ed;color:#7c2d12;border:1px solid #fdba74;border-radius:12px;padding:12px 14px;font-size:.86rem;box-shadow:0 6px 20px rgba(0,0,0,.15)');
    d.id = 'appNotice';
    d.innerHTML = (n.title ? '<b>' + esc(n.title) + '</b><br>' : '') + esc(n.message) +
      '<div style="text-align:right;margin-top:6px"><button id="ntOk" style="background:#f97316;color:#fff;border:none;border-radius:8px;padding:6px 14px;font-weight:700">OK</button></div>';
    document.body.appendChild(d);
    document.getElementById('ntOk').onclick = function () { ls(K_NOTICE, id); d.remove(); };
  }

  /* ── decide what to show ───────────────────────────────── */
  function evaluate(upd, cfg) {
    cfg = cfg || {};
    window.__aidbConfig = cfg;
    if (cfg.maintenance && cfg.maintenance.enabled) { showMaintenance(cfg); return; }
    showNotice(cfg);
    if (!validUpd(upd) || busy) return;
    var remote = realCode(upd, cfg);
    if (remote <= installed.code) return;
    var min = +cfg.minimumSupportedVersionCode || 0;
    if (cfg.forceUpdate === true || installed.code < min) {
      if (!document.getElementById('appUpdateFull')) {
        var online = navigator.onLine !== false;
        showMandatory(upd, cfg, online ? null : 'Please connect to the internet to install the required update.');
      }
      return;
    }
    try {
      var later = JSON.parse(ls(K_LATER) || 'null');
      if (later && later.code === remote && Date.now() - later.at < LATER_MS) return;
    } catch (e) {}
    showOptional(upd, cfg);
  }

  async function check(force) {
    if (busy) return;
    var last = +ls(K_LAST) || 0;
    if (!force && Date.now() - last < EVERY_MS) {
      try { var c = JSON.parse(ls(K_CACHE) || 'null'); if (c) evaluate(c.upd, c.cfg); } catch (e) {}   // enforce minimum version from the saved copy
      return;
    }
    try {
      var info = await A.getInfo();
      installed.code = parseInt(info.build, 10) || 0;
      installed.name = info.version || '';
      if (!installed.code) return;
      var res = await Promise.all([fetchJson('app-update/update.json'), fetchJson('app-update/config.json').catch(function () { return {}; })]);
      ls(K_LAST, String(Date.now()));
      ls(K_CACHE, JSON.stringify({ upd: res[0], cfg: res[1] }));
      current = { upd: res[0], cfg: res[1] };
      window.__aidbConfig = res[1] || {};
      evaluate(res[0], res[1]);
    } catch (e) {
      try { var c2 = JSON.parse(ls(K_CACHE) || 'null'); if (c2) evaluate(c2.upd, c2.cfg); } catch (e2) {}   // offline: keep enforcing what we last knew
    }
  }

  function start() {
    A.getInfo().then(function (i) { installed.code = parseInt(i.build, 10) || 0; installed.name = i.version || ''; }).catch(function () {})
      .then(function () { setTimeout(function () { check(true); }, 3000); });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
  if (A.addListener) A.addListener('appStateChange', function (s) {
    if (!s || !s.isActive) return;
    var B = bridge();
    // came back from the "install unknown apps" settings page: continue the install
    if (busy && B && B.canInstall && B.canInstall() && document.getElementById('appUpdateFull')) { try { B.install(); } catch (e) {} return; }
    check(false);
  });
  window.__aidbCheckUpdate = function () { return check(true); };
})();
