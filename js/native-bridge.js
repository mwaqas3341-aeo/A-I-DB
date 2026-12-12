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

  var MIMES = { xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', xls: 'application/vnd.ms-excel',
    csv: 'text/csv', pdf: 'application/pdf', docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    doc: 'application/msword', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', txt: 'text/plain', json: 'application/json', zip: 'application/zip' };
  function mimeFor(name, blob) {
    if (blob && blob.type) return blob.type;
    var m = /\.([a-z0-9]+)$/i.exec(name || ''); return (m && MIMES[m[1].toLowerCase()]) || 'application/octet-stream';
  }

  // Small bar after saving: where it went + Open / Share
  function savedBar(name, uri, mime) {
    var old = document.getElementById('fileSavedBar'); if (old) old.remove();
    var D = window.AndroidDownloads;
    var d = document.createElement('div'); d.id = 'fileSavedBar';
    d.style.cssText = 'position:fixed;left:12px;right:12px;bottom:14px;z-index:2000;background:#0f172a;color:#fff;border-radius:14px;padding:12px 14px;' +
      'display:flex;align-items:center;gap:10px;box-shadow:0 8px 28px rgba(0,0,0,.35);font-size:.86rem';
    var txt = document.createElement('div'); txt.style.cssText = 'flex:1;min-width:0';
    var t1 = document.createElement('b'); t1.textContent = 'Saved to Downloads';
    var t2 = document.createElement('div'); t2.style.cssText = 'opacity:.85;font-size:.78rem;overflow-wrap:anywhere'; t2.textContent = name;
    txt.appendChild(t1); txt.appendChild(t2); d.appendChild(txt);
    function btn(label, fn) {
      var b = document.createElement('button'); b.textContent = label;
      b.style.cssText = 'background:#22c55e;color:#04210f;border:none;border-radius:10px;padding:8px 12px;font-weight:800';
      b.onclick = function () { try { fn(); } catch (e) {} }; d.appendChild(b);
    }
    btn('Open', function () { D.openFile(uri, mime); d.remove(); });
    btn('Share', function () { D.shareFile(uri, mime); });
    var x = document.createElement('button'); x.innerHTML = '&times;'; x.setAttribute('aria-label', 'Dismiss');
    x.style.cssText = 'background:none;border:none;color:#fff;font-size:1.3rem;padding:2px 6px'; x.onclick = function () { d.remove(); };
    d.appendChild(x); document.body.appendChild(d);
    setTimeout(function () { if (d.parentNode) d.remove(); }, 9000);
  }

  async function saveAndShare(url, name) {
    var blob = await (await fetch(url)).blob();
    var b64 = await toBase64(blob);
    var safe = String(name || 'download').replace(/[\\/:*?"<>|]+/g, '_');
    var mime = mimeFor(safe, blob);
    var D = window.AndroidDownloads;
    if (D && D.saveToDownloads) {                       // new app: save straight to Downloads, same file name
      var r = D.saveToDownloads(safe, mime, b64);
      if (r && r.indexOf('ERR:') !== 0) {
        var parts = r.split('\n');
        savedBar(parts[0] || safe, parts[1], mime);
        return;
      }
    }
    // older app / fallback: Share sheet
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
