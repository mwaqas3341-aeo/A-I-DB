// Only active inside the Android app. On the normal website it does nothing.
// Android WebView cannot save files created in the browser (Excel/PDF exports),
// so this hands them to the phone's Share sheet (Save to device, WhatsApp, Drive...).
(function () {
  var C = window.Capacitor;
  if (!C || !C.isNativePlatform || !C.isNativePlatform()) return;
  var P = C.Plugins || {};
  var FS = P.Filesystem, SH = P.Share;
  var BR = P.Browser, APP = P.App;
  if (!FS || !SH) return;

  function toBase64(blob) {
    return new Promise(function (res, rej) {
      var r = new FileReader();
      r.onload = function () { res(String(r.result).split(',')[1]); };
      r.onerror = function () { rej(new Error('Read failed')); };
      r.readAsDataURL(blob);
    });
  }

  async function saveAndShare(url, name) {
    var blob = await (await fetch(url)).blob();
    var b64 = await toBase64(blob);
    var safe = String(name || 'download').replace(/[\\/:*?"<>|]+/g, '_');
    var file = await FS.writeFile({ path: safe, data: b64, directory: 'CACHE' });
    await SH.share({ title: safe, url: file.uri, dialogTitle: 'Save or share ' + safe });
  }

  function isBlobDownload(a) {
    return a && a.hasAttribute && a.hasAttribute('download') && /^(blob:|data:)/.test(a.href || '');
  }
  function run(a) {
    saveAndShare(a.href, a.getAttribute('download')).catch(function (e) {
      console.error(e);
      alert('Could not save file: ' + (e && e.message ? e.message : e));
    });
  }

  // Libraries (SheetJS, jsPDF, FileSaver) usually call a.click() on a detached link.
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (isBlobDownload(this)) { run(this); return; }
    return origClick.apply(this, arguments);
  };

  /* ── Printing: window.print() opens Android's print / Save-as-PDF screen ── */
  if (window.AndroidPrint && window.AndroidPrint.print) {
    window.print = function () { window.AndroidPrint.print(document.title || 'A-I-DB'); };
  }

  /* ── Google sign-in (Drive connect) ──
     Google refuses sign-in inside an embedded WebView, so it opens in the phone's
     browser. oauth-callback.html then returns to the app via aidb://oauth?code=...
     and the code is finished inside the app (same login session). */
  var origOpen = window.open;
  window.open = function (url) {
    var u = String(url || '');
    if (/^https:\/\/accounts\.google\.com\//.test(u)) {
      if (u.indexOf('state=') < 0) u += (u.indexOf('?') > -1 ? '&' : '?') + 'state=aidb_app';
      if (BR && BR.open) BR.open({ url: u }); else window.location.href = u;
      return { closed: false, close: function () {}, focus: function () {} };
    }
    return origOpen.apply(window, arguments);
  };
  if (APP && APP.addListener) {
    APP.addListener('appUrlOpen', function (ev) {
      var u; try { u = new URL(ev.url); } catch (e) { return; }
      if (u.protocol !== 'aidb:') return;
      try { if (BR && BR.close) BR.close(); } catch (e) {}
      var f = document.createElement('iframe');
      f.style.display = 'none';
      f.src = location.href.replace(/[?#].*$/, '').replace(/[^/]*$/, '') + 'oauth-callback.html?' + u.searchParams.toString();
      document.body.appendChild(f);
      var done = function () { try { f.remove(); } catch (e) {} window.removeEventListener('message', onMsg); };
      var onMsg = function (m) { if (m.data && m.data.type === 'google-connected') setTimeout(done, 500); };
      window.addEventListener('message', onMsg);
      setTimeout(done, 60000);
    });
  }

  // jsPDF's doc.save() clicks a detached link via dispatchEvent instead.
  var origDispatch = EventTarget.prototype.dispatchEvent;
  EventTarget.prototype.dispatchEvent = function (ev) {
    if (ev && ev.type === 'click' && this instanceof HTMLAnchorElement && isBlobDownload(this)) { run(this); return true; }
    return origDispatch.apply(this, arguments);
  };
  // Real taps on download links.
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
    if (isBlobDownload(a)) { e.preventDefault(); run(a); }
  }, true);
})();
