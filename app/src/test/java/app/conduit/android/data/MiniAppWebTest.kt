package app.conduit.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppWebTest {
    private val inst = "0123456789abcdef"
    private fun record(html: String = """<!doctype html><html><head><meta name="conduit-app-id" content="timer"><title>Pomodoro timer</title></head><body>x</body></html>""") =
        MiniAppRecord("timer", MiniAppParse.parse(html)!!, "dash", "ada", 0L, instance = inst)

    @Test
    fun addressIsPerAppAndInstance() {
        assertEquals("timer-$inst.localhost", MiniAppWeb.host(record()))
        assertEquals("http://timer-$inst.localhost:47417/", MiniAppWeb.url(record()))
        assertEquals("http://timer-$inst.localhost:9000", MiniAppWeb.origin(record(), 9000))
    }

    @Test
    fun hostHeadersMustNameAnAppOnThisPort() {
        assertEquals("timer" to inst, MiniAppWeb.parseHost("timer-$inst.localhost:47417"))
        assertEquals("my-timer" to inst, MiniAppWeb.parseHost("My-Timer-$inst.LOCALHOST:47417"))
        assertNull(MiniAppWeb.parseHost("timer-$inst.localhost:47418"))
        assertNull(MiniAppWeb.parseHost("timer-$inst.localhost"))
        assertNull(MiniAppWeb.parseHost("127.0.0.1:47417"))
        assertNull(MiniAppWeb.parseHost("localhost:47417"))
        assertNull(MiniAppWeb.parseHost("timer-0123.localhost:47417"))
        assertNull(MiniAppWeb.parseHost("timer-$inst.localhost.evil.com:47417"))
        assertNull(MiniAppWeb.parseHost("evil.com:47417"))
        assertNull(MiniAppWeb.parseHost(null))
    }

    @Test
    fun pageGetsManifestThemeShimAndServiceWorkerFirst() {
        val page = MiniAppWeb.page(record(), 0xFF336699.toInt())
        assertTrue(page.startsWith("<!doctype html><link rel=\"manifest\" href=\"/manifest.webmanifest\">"))
        assertTrue(page.contains("<meta name=\"theme-color\" content=\"#336699\">"))
        assertTrue(page.contains("window.hermes=Object.freeze"))
        assertTrue(page.contains("/api/ask"))
        assertTrue(page.contains("navigator.serviceWorker.register('/sw.js',{updateViaCache:'none'})"))
        assertTrue(page.endsWith("<body>x</body></html>"))
    }

    @Test
    fun aPagesOwnThemeColorIsKept() {
        val r = record("""<meta name="theme-color" content="#c0392b"><title>T</title><p>x</p>""")
        val page = MiniAppWeb.page(r, 0)
        assertEquals(1, Regex("theme-color").findAll(page).count())
    }

    @Test
    fun manifestMakesItInstallable() {
        val m = Json.parseToJsonElement(MiniAppWeb.manifest(record(), 0xFF336699.toInt())).jsonObject
        assertEquals("Pomodoro timer", m["name"]!!.jsonPrimitive.content)
        assertEquals("Pomodoro tim", m["short_name"]!!.jsonPrimitive.content)
        assertEquals("/", m["start_url"]!!.jsonPrimitive.content)
        assertEquals("/", m["scope"]!!.jsonPrimitive.content)
        assertEquals("standalone", m["display"]!!.jsonPrimitive.content)
        assertEquals("#336699", m["theme_color"]!!.jsonPrimitive.content)
        val icons = m["icons"]!!.jsonArray.map { it.jsonObject }
        assertTrue(icons.any { it["sizes"]!!.jsonPrimitive.content == "192x192" })
        assertTrue(icons.any { it["sizes"]!!.jsonPrimitive.content == "512x512" && it["purpose"]!!.jsonPrimitive.content == "any" })
        assertTrue(icons.any { it["purpose"]!!.jsonPrimitive.content == "maskable" })
        for (icon in icons) assertTrue(MiniAppWeb.iconFor(icon["src"]!!.jsonPrimitive.content) != null)
    }

    @Test
    fun titlesAreSafelyEncodedInTheManifest() {
        val r = record("""<title>"quoted" \ </title><p>x</p>""")
        val m = Json.parseToJsonElement(MiniAppWeb.manifest(r, 0)).jsonObject
        assertEquals("\"quoted\" \\", m["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun serviceWorkerVersionFollowsThePage() {
        val a = record()
        val b = record(a.spec.html.replace("<body>x", "<body>y"))
        assertNotEquals(MiniAppWeb.version(a, 0), MiniAppWeb.version(b, 0))
        assertEquals(MiniAppWeb.version(a, 0), MiniAppWeb.version(a.copy(sessionTurns = 3), 0))
        val sw = MiniAppWeb.serviceWorker(a, 0)
        assertTrue(sw.contains("const CACHE = \"app-${MiniAppWeb.version(a, 0)}\";"))
        assertTrue(sw.contains("res.status === 401 || res.status === 410 || res.status === 423"))
        assertTrue(sw.contains("const OFFLINE_DAYS = ${MiniAppWeb.OFFLINE_DAYS};"))
        assertTrue(sw.contains("registration.unregister()"))
        assertFalse(sw.contains("\${"))
    }

    @Test
    fun installPrecachesEachFileOnItsOwn() {
        val sw = MiniAppWeb.serviceWorker(record(), 0)
        // One missing icon must not stop the worker installing, so no addAll over the whole list.
        assertFalse(sw.contains("addAll(FILES)"))
        assertTrue(sw.contains("FILES.map(f =>"))
        assertTrue(sw.contains("c.add(new Request(f, { cache: 'reload' })).then(() => true, () => false)"))
        // Without the page the install fails, so the old worker and its cached page stay.
        assertTrue(sw.contains("if (!ok[0]) throw new Error('page not cached')"))
        assertTrue(sw.contains("await c.put('/__seen', new Response(String(Date.now())));"))
    }

    @Test
    fun aBusyOrBrokenConduitFallsBackToTheCachedPage() {
        val sw = MiniAppWeb.serviceWorker(record(), 0)
        assertTrue(sw.contains("if (res.status >= 500) return (await cached()) || res;"))
        assertTrue(sw.contains("res.redirected"))
        assertTrue(sw.contains("new Response(res.clone().body, { status: res.status, statusText: res.statusText, headers: res.headers })"))
    }

    @Test
    fun cacheErrorsNeverBreakThePageOrTheAsset() {
        val sw = MiniAppWeb.serviceWorker(record(), 0)
        // A full cache (quota) still returns the page and the CDN asset.
        assertTrue(sw.contains("await c.put('/', copy);"))
        assertTrue(sw.contains("} catch (_) {}"))
        assertTrue(sw.contains("caches.open(RUNTIME).then(c => c.put(req, copy).then(() => trim(c))).catch(() => {})"))
        assertTrue(sw.contains("caches.match(req).then(hit => hit || fetch(req)).catch(() => new Response('', { status: 503 }))"))
    }

    @Test
    fun theRuntimeCacheIsCapped() {
        val sw = MiniAppWeb.serviceWorker(record(), 0)
        assertTrue(sw.contains("const MAX_RUNTIME = 60;"))
        assertTrue(sw.contains("if (ks.length > MAX_RUNTIME)"))
    }

    @Test
    fun theOfflineWindowReadsOnlyThisAppsCache() {
        val sw = MiniAppWeb.serviceWorker(record(), 0)
        assertTrue(sw.contains("const c = await caches.open(CACHE);"))
        assertTrue(sw.contains("const seen = await c.match('/__seen');"))
        assertTrue(sw.contains("Date.now() - at < OFFLINE_DAYS * 86400000 ? await c.match('/') : null"))
        assertTrue(sw.contains("Open Conduit to load this app."))
    }

    @Test
    fun theShimReloadsAnOpenPageWhenTheWorkerUpdates() {
        val page = MiniAppWeb.page(record(), 0)
        assertTrue(page.contains("var had=!!navigator.serviceWorker.controller;"))
        // The first claim only sets had, so a later update still reloads this page.
        assertTrue(page.contains("addEventListener('controllerchange',function(){if(had){had=false;location.reload();}else{had=true;}})"))
        assertTrue(page.contains("{updateViaCache:'none'}"))
    }

    @Test
    fun theShimRetiresTheCopyOnALockedOrRemovedApp() {
        val page = MiniAppWeb.page(record(), 0)
        assertTrue(page.contains("r.status===401||r.status===410||r.status===423"))
    }

    @Test
    fun noticesEscapeTheirText() {
        assertTrue(MiniAppWeb.removedPage().contains("This app was removed"))
        assertTrue(MiniAppWeb.removedPage().contains("localStorage.clear()"))
        assertTrue(MiniAppWeb.retiredPage().contains("App Lock"))
        assertTrue(MiniAppWeb.retiredPage().contains("localStorage.clear()"))
    }

    @Test
    fun theShimRetiresTheCopyWhenAnAskIsRefused() {
        val page = MiniAppWeb.page(record(), 0)
        assertTrue(page.contains("r.status===401||r.status===410||r.status===423"))
        assertTrue(page.contains("location.reload()"))
        assertTrue(page.contains("reg.unregister()"))
    }
}
