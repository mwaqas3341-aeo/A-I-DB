/* "Update available" banner for the Android app.
   Every APK build gets versionCode = the GitHub Actions run number.
   On open (and when the app returns to the foreground, at most every 6 h)
   we ask GitHub for the newest successful build; if it is newer than the
   installed one, we show a banner with an Update button. Website changes
   never need this - only changes inside android-app/ produce a new APK. */
(function () {
  'use strict';
  var C = window.Capacitor;
  if (!(C && C.isNativePlatform && C.isNativePlatform())) return;
  var A = C.Plugins && C.Plugins.App;
  if (!A || !A.getInfo) return;            // older APK without the App plugin

  var RUNS_URL = 'https://api.github.com/repos/mwaqas3341-aeo/A-I-DB/actions/workflows/build-gradle.yml/runs?status=success&per_page=1';
  var APK_URL  = 'https://github.com/mwaqas3341-aeo/A-I-DB/releases/download/apk-latest/A-I-DB.apk';
  var EVERY_MS = 6 * 60 * 60 * 1000;
  var K_LAST = 'aidb_update_checked', K_SKIP = 'aidb_update_skipped';

  function ls(k, v) {
    try { if (v === undefined) return localStorage.getItem(k); localStorage.setItem(k, v); } catch (e) {}
    return null;
  }

  function showBanner(latest) {
    if (document.getElementById('appUpdateBanner')) return;
    var d = document.createElement('div');
    d.id = 'appUpdateBanner';
    d.style.cssText = 'position:fixed;left:12px;right:12px;bottom:14px;z-index:1100;background:#0f172a;color:#fff;' +
      'border-radius:14px;padding:12px 14px;display:flex;align-items:center;gap:10px;box-shadow:0 8px 28px rgba(0,0,0,.35);font-size:.88rem';
    d.innerHTML = '<i class="bi bi-arrow-down-circle-fill" style="font-size:1.4rem;color:#4ade80"></i>' +
      '<div style="flex:1;min-width:0"><b>Update available</b><div style="opacity:.8;font-size:.78rem">A newer version of the app is ready.</div></div>' +
      '<button id="appUpdateBtn" style="background:#22c55e;color:#04210f;border:none;border-radius:10px;padding:9px 14px;font-weight:800">Update</button>' +
      '<button id="appUpdateX" aria-label="Dismiss" style="background:none;border:none;color:#fff;font-size:1.2rem;padding:4px 6px">&times;</button>';
    document.body.appendChild(d);
    document.getElementById('appUpdateBtn').onclick = function () { window.location.href = APK_URL; };
    document.getElementById('appUpdateX').onclick = function () { ls(K_SKIP, String(latest)); d.remove(); };
  }

  async function check(force) {
    var last = +ls(K_LAST) || 0;
    if (!force && Date.now() - last < EVERY_MS) return;
    try {
      var info = await A.getInfo();
      var installed = parseInt(info.build, 10);
      if (!installed) return;
      var res = await fetch(RUNS_URL, { headers: { Accept: 'application/vnd.github+json' } });
      if (!res.ok) return;
      var data = await res.json();
      var run = data.workflow_runs && data.workflow_runs[0];
      if (!run) return;
      ls(K_LAST, String(Date.now()));
      var latest = run.run_number + 100;   // workflow builds versionCode = 100 + run number
      if (latest > installed && String(latest) !== ls(K_SKIP)) showBanner(latest);
    } catch (e) { /* offline or rate-limited: try again next time */ }
  }

  function start() { setTimeout(function () { check(false); }, 4000); }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
  if (A.addListener) A.addListener('appStateChange', function (s) { if (s && s.isActive) check(false); });
  window.__aidbCheckUpdate = function () { return check(true); };
})();
