// site.mjs supplies the version and the two lists of public, same-origin resources.
const prefix = 'ishara-web-';
const cacheName = prefix + version;
const base = self.registration.scope;
const resources = new Set([...shell, ...runtime].map(path => new URL(path,base).href));

self.addEventListener('install', event => {
  event.waitUntil(caches.open(cacheName).then(cache => cache.addAll(shell)));
});
self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter(key => key.startsWith(prefix) && key !== cacheName).map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});

async function localAsset(url) {
  const cache = await caches.open(cacheName);
  const cached = await cache.match(url);
  if (cached) return cached;
  const response = await fetch(url);
  if (response.status === 200) {
    // Don't block a camera session if storage space is low.
    try { await cache.put(url,response.clone()); } catch (_) {}
  }
  return response;
}
self.addEventListener('fetch', event => {
  const request = event.request;
  if (request.method !== 'GET' || request.headers.has('Range')) return;
  const url = new URL(request.url);
  if (request.mode === 'navigate') url.search = '';
  const asset = url.href === base ? new URL('index.html',base).href : url.href;
  if (resources.has(asset)) event.respondWith(localAsset(asset));
});
