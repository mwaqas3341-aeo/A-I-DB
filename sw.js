/* A-I-DB service worker: lets the app open with no signal.
   Always tries the network first (so users get the newest GitHub version),
   and falls back to the last saved copy when offline or the connection is too slow.
   Supabase / Google / API calls are never touched. */
const CACHE = 'aidb-shell-v1';
const TIMEOUT_MS = 5000;
const CDN_HOSTS = ['cdn.jsdelivr.net', 'cdnjs.cloudflare.com', 'fonts.googleapis.com',
                   'fonts.gstatic.com', 'unpkg.com', 'code.jquery.com'];

self.addEventListener('install', () => self.skipWaiting());

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k.startsWith('aidb-shell-') && k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('message', (event) => {
  const d = event.data || {};
  if (d.type === 'warm') event.waitUntil(warm(d.urls || []));
  if (d.type === 'clear') event.waitUntil(caches.delete(CACHE));
});

// The page tells us which files it loaded so they are saved even on the very first visit.
async function warm(urls) {
  const cache = await caches.open(CACHE);
  for (const u of urls.slice(0, 150)) {
    try {
      const url = new URL(u);
      const same = url.origin === self.location.origin;
      if (!same && !CDN_HOSTS.includes(url.hostname)) continue;
      if (await cache.match(u)) continue;
      const res = await fetch(u, same ? { cache: 'no-cache' } : {});
      if (res && (res.ok || res.type === 'opaque')) await cache.put(u, res);
    } catch (e) { /* skip */ }
  }
}

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  const same = url.origin === self.location.origin;
  if (!same && !CDN_HOSTS.includes(url.hostname)) return;   // Supabase, Google, GitHub API...
  if (same && /\.(apk|mp4)$/i.test(url.pathname)) return;
  event.respondWith(networkFirst(req, same));
});

async function networkFirst(req, same) {
  const cache = await caches.open(CACHE);
  const isNav = req.mode === 'navigate';
  const net = (same ? (isNav ? fetch(req.url, { cache: 'no-cache', credentials: 'same-origin' })
                              : fetch(req, { cache: 'no-cache' }))
                    : fetch(req))
    .then((res) => {
      if (res && (res.ok || res.type === 'opaque') && !(isNav && res.redirected)) {
        cache.put(req, res.clone()).catch(() => {});
      }
      return res;
    });
  const saved = () => cache.match(req, { ignoreSearch: isNav })
    .then((r) => r || (isNav ? cache.match(new URL('index.html', self.registration.scope).href) : undefined));
  try {
    return await Promise.race([net, new Promise((_, rej) => setTimeout(() => rej(new Error('slow')), TIMEOUT_MS))]);
  } catch (e) {
    const hit = await saved();
    if (hit) { net.catch(() => {}); return hit; }   // keep downloading in the background
    return net;                                      // nothing saved: wait for the network
  }
}
