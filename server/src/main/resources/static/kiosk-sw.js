// Keeps the kiosk page usable without a connection: the page, its style and script come from the cache when offline.
// The kiosk's API calls always go to the network (the page saves check-ins itself when they can't be sent).
const CACHE = "pointehq-kiosk-v1", FILES = ["/kiosk", "/static/app.css", "/static/kiosk.js", "/theme.css"];
self.addEventListener("install", (e) => e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))));
self.addEventListener("activate", (e) => e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))));
self.addEventListener("fetch", (e) => {
    const url = new URL(e.request.url);
    if (e.request.method !== "GET" || url.pathname.startsWith("/kiosk/api/") || !FILES.includes(url.pathname)) return;
    e.respondWith(fetch(e.request).then((reply) => {
        const copy = reply.clone();
        caches.open(CACHE).then((c) => c.put(e.request, copy));
        return reply;
    }).catch(() => caches.match(e.request)));
});
