// Only active inside the Android app. On the normal website it does nothing.
// Android WebView cannot save files created in the browser (Excel/PDF exports),
// so this hands them to the phone's Share sheet (Save to device, WhatsApp, Drive...).
(function () {
  var C = window.Capacitor;
  if (!C || !C.isNativePlatform || !C.isNativePlatform()) return;
  var P = C.Plugins || {};
  var FS = P.Filesystem, SH = P.Share;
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
