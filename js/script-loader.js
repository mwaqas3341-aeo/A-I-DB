/* Runtime CDN library loader.
   Lets the heavy PDF bundles (html2canvas, jsPDF, pdf-lib) load on first
   use instead of on every page load — saves ~1MB of download+parse at
   startup. ensureScript() never double-injects a URL and returns the
   same promise to concurrent callers; an optional test() short-circuits
   when the library is already present. */
(function () {
  'use strict';

  const loaded = window.__loadedScripts = (window.__loadedScripts || {});

  window.ensureScript = function (url, test) {
    if (typeof test === 'function' && test()) return Promise.resolve();
    if (loaded[url]) return loaded[url];
    loaded[url] = new Promise((resolve, reject) => {
      const s = document.createElement('script');
      s.src = url;
      s.async = true;
      s.onload = () => resolve();
      s.onerror = () => {
        delete loaded[url]; // allow a later retry
        reject(new Error('Failed to load ' + url));
      };
      document.head.appendChild(s);
    });
    return loaded[url];
  };

  // html2canvas + jsPDF — the "render DOM to PDF" pair.
  window.ensurePdfRenderLibs = function () {
    return Promise.all([
      window.ensureScript(
        'https://cdn.jsdelivr.net/npm/html2canvas@1.4.1/dist/html2canvas.min.js',
        () => window.html2canvas
      ),
      window.ensureScript(
        'https://cdn.jsdelivr.net/npm/jspdf@2.5.1/dist/jspdf.umd.min.js',
        () => window.jspdf && window.jspdf.jsPDF
      ),
    ]);
  };

  // pdf-lib — used for form-flattening / merging flows.
  window.ensurePdfLib = function () {
    return window.ensureScript(
      'https://cdn.jsdelivr.net/npm/pdf-lib@1.17.1/dist/pdf-lib.min.js',
      () => window.PDFLib
    );
  };
})();
