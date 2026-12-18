// Offline support. App shell: network first, so a home-screen install picks up updates
// whenever it's online. Maps and radars: served from cache, refreshed in the background.
const CACHE = 'cs2-utility-v12';
const SHELL = ['./', 'index.html', 'style.css?v=12', 'team.css?v=12', 'app.js?v=12', 'manifest.webmanifest', 'icons/apple-touch-icon.png', 'icons/icon-192.png'];

// Every map, so all of them open offline from the first install. Must match Maps.all (core) and data/radars.
const MAPS = ['de_dust2', 'de_mirage', 'de_inferno', 'de_nuke', 'de_ancient', 'de_anubis', 'de_cache'];
const DATA = MAPS.flatMap(m => [`maps/${m}.json`, `radars/${m}.png`]).concat(['radars/de_nuke_lower.png']);

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE)
    // Map data second and allowed to fail, so one missing file can't stop the app installing.
    .then(c => c.addAll(SHELL).then(() => c.addAll(DATA).catch(() => {})))
    .then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(caches.keys()
    .then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== location.origin) return;
  const data = /\/(maps|radars)\//.test(req.url);
  e.respondWith(data ? cachedThenRefresh(req, e) : networkFirst(req));
});

// Answer from cache right away, refresh the copy in the background for next time (new lineups arrive on the next visit).
async function cachedThenRefresh(req, e) {
  const hit = await caches.match(req);
  const update = fetch(req).then(async res => {
    if (res.ok) await (await caches.open(CACHE)).put(req, res.clone());
    return res;
  });
  if (hit) { e.waitUntil(update.catch(() => {})); return hit; }
  return update;
}

async function networkFirst(req) {
  try {
    const res = await fetch(req.url, { cache: 'no-cache' });
    if (res.ok) (await caches.open(CACHE)).put(req, res.clone());
    return res;
  } catch (err) {
    return (await caches.match(req)) || (await caches.match('index.html')) || Response.error();
  }
}
