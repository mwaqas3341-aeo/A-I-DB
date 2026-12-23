/* ════════════════════════════════════════════════════════════
   MOBILE / ANDROID APP LAYER
   - Side drawer listing every menu with icons
   - Back arrow in the top bar + Android hardware Back button
   - "Press back again to exit" on the dashboard
   Works on phones (<= 768px) and inside the Android app.
   Desktop behaviour is untouched.
   ════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  var C = window.Capacitor;
  var isNative = !!(C && C.isNativePlatform && C.isNativePlatform());
  if (isNative) document.documentElement.classList.add('native-app');

  function isMobile() { return window.matchMedia('(max-width: 768px)').matches; }
  function $(id) { return document.getElementById(id); }
  function user() { try { return (typeof currentUser !== 'undefined') ? currentUser : null; } catch (e) { return null; } }
  function fn(name) { return typeof window[name] === 'function' ? window[name] : null; }
  function toast(msg) { var f = fn('showToast'); if (f) { try { f(msg, 'info'); return; } catch (e) {} } }

  /* ── Where are we? ─────────────────────────────────────── */
  function activeViewId() {
    var v = document.querySelector('.app-view.active-view');
    return v ? v.id : 'homeView';
  }
  function subCardsOpen() {
    var s = $('subKpiContainer');
    return !!s && s.style.display === 'block';
  }
  function atRoot() { return activeViewId() === 'homeView' && !subCardsOpen(); }

  /* ── Navigation helpers ────────────────────────────────── */
  function goHome() {
    var t = fn('toggleKpiCards'); if (t) t(false);
    var n = fn('navigateTo');
    if (n) n('home'); else if (fn('switchGlobalTab')) switchGlobalTab('homeView', null);
  }
  function goRoute(route) {
    if (route === 'home') { goHome(); return; }
    // School-data cards live on the home view
    if (route === 'school-data' && fn('switchGlobalTab')) switchGlobalTab('homeView', null);
    var n = fn('navigateTo');
    if (n) n(route); else toast('Menu not available');
  }

  // Screen -> the screen "one level up"
  var PARENT = {
    publicDataView: 'school-data', privateDataView: 'school-data',
    fundNsbView: 'fund', fundFtfView: 'fund', fundArchivesView: 'fund',
    seatManagementView: 'hr', awaitingPostingView: 'hr', temporaryDutyView: 'hr'
  };

  function closeTopOverlay() {
    if (window.AidbOffline && AidbOffline.isOpen()) { AidbOffline.closeSheet(); return true; }
    var modals = [].slice.call(document.querySelectorAll('.modal.show'));
    if (modals.length) {
      var m = modals[modals.length - 1];
      try { bootstrap.Modal.getInstance(m).hide(); }
      catch (e) { var x = m.querySelector('[data-bs-dismiss="modal"]'); if (x) x.click(); }
      return true;
    }
    var dm = $('detailModal');
    if (dm && !dm.classList.contains('hidden')) { if (fn('closeModal')) closeModal(); else dm.classList.add('hidden'); return true; }
    var np = $('navNotifPanel');
    if (np && !np.classList.contains('hidden') && fn('toggleNotificationsPanel')) { toggleNotificationsPanel(); return true; }
    return false;
  }

  // One step back. Returns false when already at the dashboard.
  function goUp() {
    if (drawerOpen()) { closeDrawer(); return true; }
    if (closeTopOverlay()) return true;
    if (atRoot()) return false;
    var vid = activeViewId();
    var parent = PARENT[vid];
    if (vid === 'homeView') { goHome(); return true; }   // school-data cards -> dashboard
    if (parent) { goRoute(parent); return true; }
    goHome();
    return true;
  }

  /* ── Top bar: hamburger + back arrow ───────────────────── */
  var backBtn;
  function buildBackBtn() {
    var nav = document.querySelector('.top-nav');
    if (!nav || $('navBackBtn')) return;
    backBtn = document.createElement('button');
    backBtn.id = 'navBackBtn';
    backBtn.className = 'nav-back';
    backBtn.setAttribute('aria-label', 'Back');
    backBtn.innerHTML = '<i class="bi bi-arrow-left"></i>';
    backBtn.addEventListener('click', function () { goUp(); });
    nav.appendChild(backBtn);
  }
  function updateBackBtn() {
    if (!backBtn) return;
    backBtn.classList.toggle('show', !atRoot());
  }
  function watchViews() {
    var mo = new MutationObserver(updateBackBtn);
    document.querySelectorAll('.app-view').forEach(function (v) { mo.observe(v, { attributes: true, attributeFilter: ['class'] }); });
    var s = $('subKpiContainer'); if (s) mo.observe(s, { attributes: true, attributeFilter: ['style'] });
    updateBackBtn();
  }

  /* ── Side drawer ───────────────────────────────────────── */
  var drawer, scrim;
  function drawerOpen() { return document.body.classList.contains('drawer-open'); }
  function openDrawer() { buildDrawerContent(); document.body.classList.add('drawer-open'); }
  function closeDrawer() { document.body.classList.remove('drawer-open'); }

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]; }); }

  function menuDefs() {
    var u = user();
    var nonAeo = fn('isNonAeoUser') ? isNonAeoUser(u) : false;
    var adminBtn = $('navAdminBtn');
    var isAdmin = !!adminBtn && adminBtn.style.display !== 'none';
    function tabVisible(id) { var e = $(id); return !!e && e.style.display !== 'none'; }

    var items = [];
    items.push({ label: 'Dashboard', icon: 'grid-1x2-fill', route: 'home' });
    items.push({
      label: 'School General Data', icon: 'folder-fill', route: 'school-data', kids: [
        { label: 'Govt / Public Schools', icon: 'bank', route: 'public-Public' },
        { label: 'Outsourced Schools', icon: 'arrow-repeat', route: 'public-OutSourced' },
        { label: 'PEF Schools', icon: 'mortarboard-fill', route: 'public-PEF' },
        { label: 'PIEMA Schools', icon: 'buildings-fill', route: 'public-PIEMA' },
        { label: 'Private Schools', icon: 'building-fill', route: 'private-Private' },
        { label: 'Inactive Private', icon: 'archive-fill', route: 'private-Inactive' }
      ]
    });

    if (!nonAeo) {
      items.push({
        label: 'Staff Statement', icon: 'people-fill', route: 'hr', kids: [
          { label: 'Active Staff', icon: 'person-lines-fill', route: 'hr-Staff' },
          { label: 'Awaiting Posting', icon: 'person-fill-exclamation', route: 'hr-AwaitingPosting' },
          { label: 'Temporary Duty', icon: 'clock-history', route: 'hr-TemporaryDuty' },
          { label: 'Seats: Teaching', icon: 'easel2-fill', route: 'hr-seats-teaching' },
          { label: 'Seats: Non-Teaching', icon: 'person-workspace', route: 'hr-seats-non_teaching' },
          { label: 'Retirements', icon: 'box-arrow-right', route: 'hr-Retirement' },
          { label: 'Transfer History', icon: 'arrow-left-right', route: 'hr-Transfer_History' }
        ]
      });

      var ia = [
        { label: 'My Bill', icon: 'person-fill', route: 'inspection-allowance-my-bill' },
        { label: 'Performance Certificate', icon: 'clipboard-data-fill', route: 'inspection-allowance-performance' }
      ];
      if (tabVisible('iaTabBudgetPrepBtn')) ia.push({ label: 'Prepare Budget', icon: 'cash-coin', route: 'inspection-allowance-budgetprep' });
      if (tabVisible('iaTabAeoBillBtn')) ia.push({ label: 'AEO Bills & Performance', icon: 'download', route: 'inspection-allowance-aeobill' });
      items.push({ label: 'Inspection Allowance', icon: 'file-earmark-medical-fill', route: 'inspection-allowance', kids: ia });

      items.push({ label: 'Visit Planner', icon: 'calendar2-week-fill', route: 'visit-planner' });
      items.push({ label: 'Private School Reports', icon: 'building-check', route: 'private-reg-report' });
      items.push({
        label: 'FUND Records', icon: 'cash-coin', route: 'fund', kids: [
          { label: 'NSB', icon: 'bank2', route: 'fund-nsb' },
          { label: 'FTF', icon: 'wallet2', route: 'fund-ftf' },
          { label: 'Annual Archives', icon: 'archive-fill', route: 'fund-archives' }
        ]
      });
      items.push({ label: 'Portal Tools', icon: 'tools', route: 'tools' });
      items.push({ label: 'Official Performas', icon: 'file-earmark-text-fill', url: 'https://mwaqas3341-aeo.github.io/OfficialPerformas/' });
    }

    // Admin-configured Quick Access cards from the dashboard
    var quick = [];
    document.querySelectorAll('#dynamicKpiGrid .module-card').forEach(function (card) {
      var t = card.querySelector('.mc-title');
      var ic = card.querySelector('.mc-icon');
      var m = ic && /bi-([a-z0-9-]+)/.exec(ic.className.replace('bi-mc-icon', ''));
      if (t && t.textContent.trim()) quick.push({ label: t.textContent.trim(), icon: (m && m[1]) || 'grid-fill', card: card });
    });

    return { items: items, quick: quick, isAdmin: isAdmin };
  }

  function itemHtml(it, cls) {
    return '<button type="button" class="app-drawer-item ' + (cls || '') + '"' +
      (it.route ? ' data-go="' + esc(it.route) + '"' : '') +
      (it.url ? ' data-url="' + esc(it.url) + '"' : '') +
      (it.qidx != null ? ' data-q="' + it.qidx + '"' : '') +
      '><i class="bi bi-' + esc(it.icon) + ' ic"></i><span class="lbl">' + esc(it.label) + '</span></button>';
  }

  function buildDrawerContent() {
    var u = user() || {};
    var def = menuDefs();
    var av = $('navAvatar'), nm = $('userName'), mk = $('userMarkaz');
    var h = '';
    h += '<div class="app-drawer-head"><div class="app-drawer-avatar">' + esc(av ? av.textContent : '') + '</div>' +
      '<div class="app-drawer-who"><div class="app-drawer-name">' + esc((nm && nm.textContent) || u.name || 'AEO Portal') + '</div>' +
      '<div class="app-drawer-sub">' + esc((mk && mk.textContent) || '') + '</div></div></div>';
    h += '<div class="app-drawer-body">';

    def.items.forEach(function (it) {
      if (it.kids) {
        h += '<div class="app-drawer-group"><button type="button" class="app-drawer-item" data-toggle="1">' +
          '<i class="bi bi-' + esc(it.icon) + ' ic"></i><span class="lbl">' + esc(it.label) + '</span>' +
          '<i class="bi bi-chevron-down chev"></i></button><div class="app-drawer-kids">';
        h += itemHtml({ label: 'Open ' + it.label, icon: 'box-arrow-in-right', route: it.route });
        it.kids.forEach(function (k) { h += itemHtml(k); });
        h += '</div></div>';
      } else {
        h += itemHtml(it);
      }
    });

    if (def.quick.length) {
      h += '<div class="app-drawer-sec">Quick Links</div>';
      def.quick.forEach(function (q, i) { q.qidx = i; h += itemHtml(q); });
    }
    drawer._quick = def.quick;

    h += '<div class="app-drawer-div"></div>';
    if (def.isAdmin) h += itemHtml({ label: 'Admin Panel', icon: 'shield-lock-fill', route: 'admin' });
    h += itemHtml({ label: 'My Profile', icon: 'person-circle', route: 'profile' });
    if (window.AndroidShell && window.AndroidShell.openNativeShell && window.__aidbConfig && window.__aidbConfig.nativePreview === true) {
      h += '<button type="button" class="app-drawer-item" data-fn="native"><i class="bi bi-phone ic"></i><span class="lbl">Native app preview (beta)</span></button>';
    }
    h += '<button type="button" class="app-drawer-item" data-fn="sync"><i class="bi bi-arrow-repeat ic"></i><span class="lbl">Sync &amp; Offline</span></button>';
    h += itemHtml({ label: 'WhatsApp Support', icon: 'whatsapp', url: 'https://wa.me/923466507640' });
    h += '</div>';
    h += '<div class="app-drawer-foot"><button type="button" class="app-drawer-item danger" data-logout="1">' +
      '<i class="bi bi-box-arrow-right ic"></i><span class="lbl">Logout</span></button></div>';

    drawer.innerHTML = h;
    markActive();
  }

  function markActive() {
    var cur = (history.state && history.state.route) || (location.hash || '').replace('#', '') || 'home';
    if (atRoot()) cur = 'home';
    drawer.querySelectorAll('[data-go]').forEach(function (b) {
      b.classList.toggle('active', b.getAttribute('data-go') === cur);
      if (b.classList.contains('active')) { var g = b.closest('.app-drawer-group'); if (g) g.classList.add('open'); }
    });
  }

  function onDrawerClick(e) {
    var t = e.target.closest('.app-drawer-item');
    if (!t) return;
    if (t.hasAttribute('data-toggle')) { t.parentElement.classList.toggle('open'); return; }
    if (t.getAttribute('data-fn') === 'native') { closeDrawer(); setTimeout(function () { try { window.AndroidShell.openNativeShell(); } catch (e) {} }, 60); return; }
    if (t.getAttribute('data-fn') === 'sync') { closeDrawer(); setTimeout(function () { if (window.AidbOffline) AidbOffline.openSheet(); }, 60); return; }
    if (t.hasAttribute('data-logout')) { closeDrawer(); if (fn('doLogout')) doLogout(); return; }
    var go = t.getAttribute('data-go'), url = t.getAttribute('data-url'), q = t.getAttribute('data-q');
    closeDrawer();
    if (go) { setTimeout(function () { goRoute(go); }, 60); }
    else if (url) { window.open(url, '_blank', 'noopener'); }
    else if (q != null && drawer._quick && drawer._quick[+q]) { var c = drawer._quick[+q].card; setTimeout(function () { c.click(); }, 60); }
  }

  function buildDrawer() {
    if ($('appDrawer')) return;
    scrim = document.createElement('div');
    scrim.className = 'app-drawer-scrim'; scrim.id = 'appDrawerScrim';
    scrim.addEventListener('click', closeDrawer);
    drawer = document.createElement('aside');
    drawer.className = 'app-drawer'; drawer.id = 'appDrawer';
    drawer.addEventListener('click', onDrawerClick);
    document.body.appendChild(scrim);
    document.body.appendChild(drawer);
  }

  // The existing hamburger calls toggleMobileNav(); on phones it now opens the drawer.
  function hookHamburger() {
    var orig = window.toggleMobileNav;
    window.toggleMobileNav = function () {
      if (isMobile()) { drawerOpen() ? closeDrawer() : openDrawer(); }
      else if (orig) orig.apply(this, arguments);
    };
    window.addEventListener('resize', function () { if (!isMobile()) closeDrawer(); });
  }

  /* ── Android hardware Back button ──────────────────────── */
  var lastBack = 0;
  function onHardwareBack() {
    if (!user()) { exitApp(); return; }            // on the login screen
    if (goUp()) return;
    var now = Date.now();
    if (now - lastBack < 2000) { exitApp(); return; }
    lastBack = now;
    toast('Press back again to exit');
  }
  function exitApp() {
    var A = C && C.Plugins && C.Plugins.App;
    if (A && A.exitApp) A.exitApp();
  }
  function hookBackButton() {
    var A = C && C.Plugins && C.Plugins.App;
    if (isNative && A && A.addListener) A.addListener('backButton', onHardwareBack);
  }

  /* ── Route requested by the native Kotlin shell ───────────── */
  function consumePendingRoute() {
    try {
      if (!window.AndroidShell || !window.AndroidShell.getPendingRoute || !user()) return false;
      var r = window.AndroidShell.getPendingRoute();
      if (r) { goRoute(r); return true; }
    } catch (e) {}
    return false;
  }
  function prefillCnic() {
    try {
      if (!window.AndroidShell || !window.AndroidShell.getPendingCnic || user()) return;
      var c = window.AndroidShell.getPendingCnic();
      var el = $('cnic');
      if (c && el && !el.value) { el.value = c; var p = $('pass'); if (p) p.focus(); }
    } catch (e) {}
  }
  /* Native preview entry on the web sign-in screen (only while config.json has nativePreview: true) */
  function ensureLoginPreviewLink() {
    try {
      var lv = $('loginView');
      var cfg = window.__aidbConfig;
      var show = !!(lv && lv.offsetParent !== null && !user() && window.AndroidShell && window.AndroidShell.openNativeShell && cfg && cfg.nativePreview === true);
      var b = $('loginPreviewLink');
      if (show && !b) {
        b = document.createElement('button');
        b.id = 'loginPreviewLink'; b.type = 'button';
        b.textContent = 'Open the native app preview (beta)';
        b.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);bottom:22px;z-index:900;background:#F97316;color:#fff;border:none;border-radius:24px;padding:11px 22px;font-weight:700;font-size:.9rem;box-shadow:0 6px 18px rgba(0,0,0,.3)';
        b.onclick = function () { try { window.AndroidShell.openNativeShell(); } catch (e) {} };
        document.body.appendChild(b);
      } else if (!show && b) { b.remove(); }
    } catch (e) {}
  }
  function watchLoginPreviewLink() {
    var tries = 0, t = setInterval(function () { ensureLoginPreviewLink(); if (++tries > 120) clearInterval(t); }, 1500);
    var A = C && C.Plugins && C.Plugins.App;
    if (A && A.addListener) A.addListener('appStateChange', function (s) { if (s && s.isActive) setTimeout(ensureLoginPreviewLink, 800); });
  }
  function watchPendingRoute() {
    if (!(window.AndroidShell && window.AndroidShell.getPendingRoute)) return;
    setTimeout(prefillCnic, 800);
    var tries = 0, t = setInterval(function () { if (consumePendingRoute() || ++tries > 300) clearInterval(t); }, 2000);  /* waits up to ~10 min for the web sign-in */
    var A = C && C.Plugins && C.Plugins.App;
    if (A && A.addListener) A.addListener('appStateChange', function (s) { if (s && s.isActive) { setTimeout(prefillCnic, 300); setTimeout(consumePendingRoute, 400); } });
  }

  /* ── Boot ──────────────────────────────────────────────── */
  function init() {
    buildDrawer();
    buildBackBtn();
    watchViews();
    hookHamburger();
    hookBackButton();
    watchPendingRoute();
    watchLoginPreviewLink();
    // keep drawer highlight/back arrow in sync with history changes
    window.addEventListener('popstate', function () { setTimeout(updateBackBtn, 0); });
    window.__aidbGoUp = goUp;   // handy for debugging
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
