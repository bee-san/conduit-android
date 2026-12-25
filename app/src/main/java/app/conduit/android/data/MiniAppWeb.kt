package app.conduit.android.data

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What Conduit's local web server ([app.conduit.android.launch.MiniAppServer])
 * serves for a mini app, so Chrome can install it as a real PWA.
 *
 * Each app lives at `http://<id>-<instance>.localhost:47417/`. Chrome sends
 * every `*.localhost` name to the phone itself and treats it as a secure
 * context, so the app gets a service worker, a manifest and an install
 * prompt without a certificate, and each app is its own origin (its own
 * storage). The 64-bit instance makes the address unguessable: the server
 * only answers a Host it knows, so another app on the phone or a website
 * can't find or read an app's page.
 *
 * Kept free of Android classes so it can be unit tested on the JVM.
 */
object MiniAppWeb {
    const val PORT = 47417

    /** An installed copy opens offline for this long after Conduit last served it. */
    const val OFFLINE_DAYS = 14

    /** Bump when the worker's own code changes, so installed copies pick up a new cache. */
    private const val WORKER = 2
    private const val SUFFIX = ".localhost"
    private val HOST = Regex("""^([a-z0-9](?:[a-z0-9-]*[a-z0-9])?)-([0-9a-f]{16})\.localhost(?::(\d+))?$""")
    private val THEME_META = Regex("""<meta\b[^>]*name\s*=\s*["']theme-color["']""", RegexOption.IGNORE_CASE)
    private val json = Json { prettyPrint = false }

    fun host(record: MiniAppRecord): String = "${record.id}-${record.instance}$SUFFIX"

    fun origin(record: MiniAppRecord, port: Int = PORT): String = "http://${host(record)}:$port"

    fun url(record: MiniAppRecord, port: Int = PORT): String = origin(record, port) + "/"

    /** The (id, instance) a request's Host header names, or null if it isn't a mini app host on [port]. */
    fun parseHost(hostHeader: String?, port: Int = PORT): Pair<String, String>? {
        val match = HOST.matchEntire(hostHeader?.trim()?.lowercase().orEmpty()) ?: return null
        val hostPort = match.groupValues[3].ifEmpty { "80" }.toIntOrNull()
        if (hostPort != port) return null
        val id = match.groupValues[1].takeIf(MiniAppParse::isSafeId) ?: return null
        return id to match.groupValues[2]
    }

    /** The color the manifest and status bar use: the page's `theme-color`, else Conduit's accent. */
    fun themeHex(record: MiniAppRecord, fallback: Int): String = hex(record.spec.color ?: fallback)

    /**
     * The app's page with what makes it an installable PWA added first: the
     * manifest link, a theme color if the page has none, the `hermes` shim
     * that calls this server, and service worker registration.
     */
    fun page(record: MiniAppRecord, fallbackColor: Int): String {
        val head = buildString {
            append("""<link rel="manifest" href="/manifest.webmanifest">""")
            if (!THEME_META.containsMatchIn(record.spec.html)) {
                append("""<meta name="theme-color" content="${themeHex(record, fallbackColor)}">""")
            }
            append("<script>").append(SHIM).append("</script>")
        }
        return MiniAppParse.withHead(record.spec.html, head)
    }

    /**
     * `hermes.ask` over HTTP: a same-origin POST, which the server only
     * accepts with this app's own Origin. One call at a time per app, like
     * in Conduit's own viewer. A 410 or 423 answer (removed, or App Lock
     * turned on) also clears this copy's caches, unregisters the worker and
     * reloads to the server's notice, so it can't reopen from cache.
     */
    private val SHIM = """
        (function(){var q=Promise.resolve();
        function forget(){return caches.keys().then(function(ks){return Promise.all(ks.map(function(k){return caches.delete(k);}));}).then(function(){return navigator.serviceWorker?navigator.serviceWorker.getRegistration():null;}).then(function(reg){return reg?reg.unregister():null;}).catch(function(){});}
        function call(p){return fetch('/api/ask',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({prompt:String(p)})})
        .then(function(r){if(r.status===401||r.status===410||r.status===423){forget().then(function(){location.reload();});}return r.json().catch(function(){throw new Error('Conduit sent an answer this app can\'t read')});},function(){throw new Error('Open Conduit, then try again')})
        .then(function(j){if(!j.ok)throw new Error(j.text);return j.text;});}
        window.hermes=Object.freeze({ask:function(p){var r=q.then(function(){return call(p);});q=r.catch(function(){});return r;}});
        if('serviceWorker' in navigator){
        var had=!!navigator.serviceWorker.controller;
        navigator.serviceWorker.addEventListener('controllerchange',function(){if(had){had=false;location.reload();}else{had=true;}});
        window.addEventListener('load',function(){navigator.serviceWorker.register('/sw.js',{updateViaCache:'none'}).catch(function(){});});
        }
        })();
    """.trimIndent().replace("\n", "")

    fun manifest(record: MiniAppRecord, fallbackColor: Int): String {
        val color = themeHex(record, fallbackColor)
        return json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            buildJsonObject {
                put("id", "/")
                put("name", record.spec.title)
                put("short_name", record.spec.title.take(12).trimEnd())
                put("start_url", "/")
                put("scope", "/")
                put("display", "standalone")
                put("background_color", color)
                put("theme_color", color)
                put("icons", buildJsonArray {
                    add(icon("/icon-192.png", 192, "any"))
                    add(icon("/icon-512.png", 512, "any"))
                    add(icon("/icon-maskable-512.png", 512, "maskable"))
                })
            },
        )
    }

    private fun icon(src: String, size: Int, purpose: String) = buildJsonObject {
        put("src", src)
        put("sizes", "${size}x$size")
        put("type", "image/png")
        put("purpose", purpose)
    }

    /** Which icon a path asks for: (size, maskable), or null. */
    fun iconFor(path: String): Pair<Int, Boolean>? = when (path) {
        "/icon-192.png" -> 192 to false
        "/icon-512.png" -> 512 to false
        "/icon-maskable-512.png" -> 512 to true
        else -> null
    }

    /** Changes whenever anything the app's files are made from changes, so the service worker updates. */
    fun version(record: MiniAppRecord, fallbackColor: Int): String =
        MessageDigest.getInstance("SHA-256")
            .digest("${record.spec.html}\n${record.spec.title}\n${record.spec.icon}\n${themeHex(record, fallbackColor)}\n$WORKER".toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    /**
     * The service worker. Same-origin navigations go to Conduit first and
     * fall back to the cached page, so an installed app opens even when
     * Conduit isn't running, and picks up a new version when it is. The
     * app's own files are served from cache. Scripts, styles, fonts and
     * images from other sites are fetched fresh and cached as a fallback, so
     * a CDN library still works offline. Other requests (APIs, `hermes.ask`)
     * pass straight through. When Conduit answers 401, 410 (the app was
     * removed) or 423 (its dashboard now uses App Lock), the worker deletes
     * its caches and unregisters.
     */
    fun serviceWorker(record: MiniAppRecord, fallbackColor: Int): String {
        val cache = "app-" + version(record, fallbackColor)
        return """
            const CACHE = ${JsonPrimitive(cache)};
            const RUNTIME = 'runtime';
            const FILES = ['/', '/manifest.webmanifest', '/icon-192.png', '/icon-512.png', '/icon-maskable-512.png'];
            const KEEP = ['script', 'style', 'font', 'image'];
            const OFFLINE_DAYS = $OFFLINE_DAYS;
            const MAX_RUNTIME = 60;
            self.addEventListener('install', e => {
              e.waitUntil((async () => {
                const c = await caches.open(CACHE);
                // Each file on its own: a missing icon must not stop the worker installing.
                const ok = await Promise.all(FILES.map(f =>
                  c.add(new Request(f, { cache: 'reload' })).then(() => true, () => false)));
                // Without the page there is nothing to open offline: keep the old worker and its cache.
                if (!ok[0]) throw new Error('page not cached');
                await c.put('/__seen', new Response(String(Date.now())));
                await self.skipWaiting();
              })());
            });
            self.addEventListener('activate', e => {
              e.waitUntil((async () => {
                const ks = await caches.keys();
                await Promise.all(ks.filter(k => k.startsWith('app-') && k !== CACHE).map(k => caches.delete(k)));
                await self.clients.claim();
              })());
            });
            async function forget() {
              const ks = await caches.keys();
              await Promise.all(ks.map(k => caches.delete(k)));
              await self.registration.unregister().catch(() => {});
            }
            // The cached page, while Conduit served it within OFFLINE_DAYS.
            async function cached() {
              try {
                const c = await caches.open(CACHE);
                const seen = await c.match('/__seen');
                const at = seen ? Number(await seen.text()) : 0;
                return Date.now() - at < OFFLINE_DAYS * 86400000 ? await c.match('/') : null;
              } catch (_) {
                return null;
              }
            }
            async function offline() {
              return (await cached()) || new Response('Open Conduit to load this app.', { status: 503, headers: { 'Content-Type': 'text/plain; charset=utf-8' } });
            }
            async function page(req) {
              try {
                const res = await fetch(req, { cache: 'no-store' });
                if (res.status === 401 || res.status === 410 || res.status === 423) { await forget(); return res; }
                if (res.ok) {
                  // A redirected response can't answer a navigation whose redirect mode is manual.
                  const copy = res.redirected
                    ? new Response(res.clone().body, { status: res.status, statusText: res.statusText, headers: res.headers })
                    : res.clone();
                  try {
                    const c = await caches.open(CACHE);
                    await c.put('/', copy);
                    await c.put('/__seen', new Response(String(Date.now())));
                  } catch (_) {}
                  return res;
                }
                // Conduit is up but busy or broken: the cached copy beats an error page.
                if (res.status >= 500) return (await cached()) || res;
                return res;
              } catch (_) {
                return offline();
              }
            }
            async function trim(c) {
              const ks = await c.keys();
              if (ks.length > MAX_RUNTIME) await Promise.all(ks.slice(0, ks.length - MAX_RUNTIME).map(k => c.delete(k)));
            }
            self.addEventListener('fetch', e => {
              const req = e.request;
              if (req.method !== 'GET') return;
              const url = new URL(req.url);
              if (url.origin === self.location.origin) {
                if (req.mode === 'navigate') { e.respondWith(page(req)); return; }
                if (url.pathname.startsWith('/api/')) return;
                e.respondWith(caches.match(req).then(hit => hit || fetch(req)).catch(() => new Response('', { status: 503 })));
                return;
              }
              if (!KEEP.includes(req.destination)) return;
              e.respondWith(fetch(req).then(res => {
                if (res.ok || res.type === 'opaque') {
                  const copy = res.clone();
                  caches.open(RUNTIME).then(c => c.put(req, copy).then(() => trim(c))).catch(() => {});
                }
                return res;
              }).catch(() => caches.match(req).then(hit => hit || Response.error())));
            });
        """.trimIndent()
    }

    /**
     * Shown instead of the app once it's removed from Conduit. Served only at
     * the removed instance's own origin, so its script clears that installed
     * copy's `localStorage`, `sessionStorage` and IndexedDB; the service
     * worker drops its caches and unregisters on seeing the 410.
     */
    fun removedPage(): String = notice(
        tr("This app was removed"),
        tr("It was removed in Conduit. You can uninstall it from your home screen."),
        script = WIPE,
    )

    private const val WIPE =
        "try{localStorage.clear();sessionStorage.clear();}catch(e){}" +
            "try{indexedDB.databases().then(function(ds){ds.forEach(function(d){indexedDB.deleteDatabase(d.name);});});}catch(e){}"


    /**
     * Shown instead of the app once its dashboard uses App Lock: like
     * [removedPage], it clears this installed copy's storage (the service
     * worker forgets it on seeing the 423).
     */
    fun retiredPage(): String = notice(
        tr("This app now opens inside Conduit"),
        tr("Its dashboard uses App Lock, so it can't run outside Conduit. Open it from Conduit, and uninstall this copy from your home screen."),
        script = WIPE,
    )

    private fun notice(title: String, body: String, script: String = ""): String =
        """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
            "<title>${escape(title)}</title><style>:root{color-scheme:light dark;font-family:system-ui,sans-serif}" +
            "body{margin:0;padding:32px;text-align:center}</style></head><body><h2>${escape(title)}</h2><p>${escape(body)}</p>" +
            (if (script.isEmpty()) "" else "<script>$script</script>") + "</body></html>"

    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun hex(color: Int): String = "#%06x".format(color and 0xFFFFFF)
}
