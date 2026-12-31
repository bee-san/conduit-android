package app.conduit.android.launch

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.conduit.android.ConduitApp
import app.conduit.android.MainActivity
import app.conduit.android.data.Credentials
import app.conduit.android.net.AuthMode
import app.conduit.android.net.SocketState
import app.conduit.android.ui.theme.AppearanceSettings
import app.conduit.android.ui.theme.ThemePreference
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A Live Page's home-screen shortcut on a real emulator: add, tap, sign-in, App Lock, delete, light and dark. Throwaway. */
@RunWith(AndroidJUnit4::class)
class PageShortcutDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)
    private val context get() = inst.targetContext
    private val app get() = context.applicationContext as ConduitApp

    private fun pinnedShortcuts() =
        ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)

    /** A fresh launch starts with the unlock not remembered yet. */
    private fun forgetThisLaunchUnlock() {
        val field = app.appLock.javaClass.getDeclaredField("unlockedThisLaunch").apply { isAccessible = true }
        field.setBoolean(app.appLock, false)
    }

    private fun note(text: String) = Log.i("Probe", text)

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command)).bufferedReader().readText()

    private fun shots() = File(context.filesDir, "shots").apply { mkdirs() }

    private fun shot(name: String): Bitmap? {
        SystemClock.sleep(800)
        val bitmap = inst.uiAutomation.takeScreenshot()
        bitmap?.let { b -> File(shots(), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return bitmap
    }

    /** Mean brightness of the page's body, below the header and its content. */
    private fun pageBrightness(bitmap: Bitmap?): Double {
        if (bitmap == null) return -1.0
        var total = 0.0
        var count = 0
        for (y in (bitmap.height * 60 / 100) until (bitmap.height * 85 / 100) step 8) {
            for (x in (bitmap.width * 15 / 100) until (bitmap.width * 85 / 100) step 8) {
                val p = bitmap.getPixel(x, y)
                total += (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3.0
                count++
            }
        }
        return total / count
    }

    private fun waitFor(what: String, timeoutMs: Long = 30_000, done: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!done()) {
            if (SystemClock.uptimeMillis() >= end) {
                device.dumpWindowHierarchy(File(shots(), "fail-${what.replace(Regex("[^a-z0-9]+"), "-")}.xml"))
                throw AssertionError("waited for: $what")
            }
            SystemClock.sleep(100)
        }
    }

    private fun waitText(text: String, timeoutMs: Long = 30_000) =
        device.wait(Until.hasObject(By.textContains(text)), timeoutMs)

    private fun tapText(text: String): Boolean {
        val node = device.wait(Until.findObject(By.text(text)), 8_000) ?: return false
        node.click()
        return true
    }

    private fun tapDesc(desc: String): Boolean {
        val node = device.wait(Until.findObject(By.desc(desc)), 8_000) ?: return false
        node.click()
        return true
    }

    private fun tapAny(vararg texts: String): String? {
        for (text in texts) {
            val node = device.findObject(By.text(text))
            if (node != null) {
                node.click()
                return text
            }
        }
        return null
    }

    private fun shortcutIntent(link: PageLink): Intent = PageShortcuts.shortcut(context, link, "Habit tracker").intent

    private fun tapLink(link: PageLink) {
        context.startActivity(shortcutIntent(link))
    }

    private fun plainIntent(): Intent =
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun waitConnected() = waitFor("connected", 40_000) { app.connection.state.value == SocketState.Open }

    private val pageHtml = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Habit tracker</title>
<style>
body{margin:0;padding:28px 24px;background:var(--card,#f6f7fb);color:var(--foreground,#111);font-family:system-ui,sans-serif}
h1{font-size:1.5rem;margin:0 0 4px}
.n{font-size:3rem;font-weight:700;margin:18px 0}
button{font-size:1.05rem;padding:14px 24px;border-radius:14px;border:0;background:var(--accent,#3b7cff);color:#fff;font-weight:600}
#saved{color:#2c9c5a;font-weight:600;min-height:1.5rem}
</style></head><body>
<h1>Habit tracker</h1>
<p>One tap is one day.</p>
<p class="n" id="n">0</p>
<button id="add">Log one</button>
<p id="saved"></p>
<script>
function show(n){document.getElementById('n').textContent=String(n);}
var h=window.hermes;
if(h&&h.storage){h.storage.get('done').then(function(v){show(v||0);}).catch(function(){});}
document.getElementById('add').onclick=function(){
  var n=Number(document.getElementById('n').textContent)+1;show(n);
  if(h&&h.storage){h.storage.set('done',n).then(function(){document.getElementById('saved').textContent='Saved';}).catch(function(e){document.getElementById('saved').textContent=e.message;});}
};
</script></body></html>"""

    /** A tiny fake Hermes dashboard: plugin pages over HTTP and a gateway socket that answers RPCs. */
    private inner class RawHermes {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${server.localPort}"
        val requests = CopyOnWriteArrayList<String>()

        @Volatile var deleted = false
        private val meta = """{"id":"habit-1a2b3c","title":"Habit tracker","description":"Daily","updated_at":1,"current":1,"version_count":1}"""

        init {
            Thread {
                while (!server.isClosed) {
                    try {
                        val socket = server.accept()
                        Thread { serve(socket) }.start()
                    } catch (e: Exception) {
                        if (!server.isClosed) Log.i("Probe", "accept failed $e")
                    }
                }
            }.apply { isDaemon = true; name = "raw-hermes"; start() }
        }

        fun stop() {
            runCatching { server.close() }
        }

        private fun serve(socket: Socket) {
            runCatching {
                socket.use { s ->
                    s.soTimeout = 120_000
                    val input = BufferedInputStream(s.getInputStream())
                    val out = s.getOutputStream()
                    while (true) {
                        val requestLine = readLine(input) ?: return
                        if (requestLine.isEmpty()) continue
                        val parts = requestLine.split(" ")
                        val method = parts[0]
                        val path = parts.getOrElse(1) { "/" }.substringBefore('?')
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = readLine(input) ?: return
                            if (line.isEmpty()) break
                            val i = line.indexOf(':')
                            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                        }
                        requests += "$method $path"
                        if (requests.size <= 80) note("hermes $method $path")
                        val key = headers["sec-websocket-key"]
                        if (key != null && path.startsWith("/api/ws")) {
                            val accept = Base64.encodeToString(
                                MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()),
                                Base64.NO_WRAP,
                            )
                            out.write(
                                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                                    "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
                            )
                            out.flush()
                            sendFrame(out, 0x1, """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready"}}""".toByteArray())
                            socketLoop(input, out)
                            return
                        }
                        val length = headers["content-length"]?.toIntOrNull() ?: 0
                        if (length > 0) {
                            val body = ByteArray(length)
                            var read = 0
                            while (read < length) {
                                val n = input.read(body, read, length - read)
                                if (n < 0) break
                                read += n
                            }
                        }
                        val (status, body) = answer(method, path)
                        val bytes = body.toByteArray()
                        out.write(
                            ("HTTP/1.1 $status OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(),
                        )
                        out.write(bytes)
                        out.flush()
                        socket.close()
                        return
                    }
                }
            }.onFailure { Log.i("Probe", "serve failed $it") }
        }

        private fun answer(method: String, path: String): Pair<Int, String> {
            if (path.contains("/capabilities")) return 200 to """{"ok":true,"version":"0.300.0","capabilities":["pages","dashboard-profiles"]}"""
            if (path.contains("/conduit-prefs")) return 200 to """{"values":{}}"""
            val pages = "/api/plugins/conduit_push/pages"
            if (path.startsWith(pages)) {
                if (deleted) return 404 to """{"detail":"No page"}"""
                val rest = path.substring(pages.length)
                return when {
                    method == "GET" && rest.startsWith("/habit-1a2b3c/html") -> 200 to pageHtml
                    method == "PUT" && rest.startsWith("/habit-1a2b3c/data/") -> 200 to """{"ok":true}"""
                    method == "GET" && rest.startsWith("/habit-1a2b3c/data") -> 200 to """{"data":{}}"""
                    method == "GET" && rest.startsWith("/habit-1a2b3c") -> 200 to """{"page":$meta}"""
                    method == "GET" && (rest == "" || rest == "/") -> 200 to """{"pages":[$meta]}"""
                    else -> 200 to """{"ok":true}"""
                }
            }
            return 200 to """{"ok":true}"""
        }

        private fun socketLoop(input: BufferedInputStream, out: OutputStream) {
            while (true) {
                val b0 = input.read()
                if (b0 < 0) return
                val opcode = b0 and 0x0F
                val b1 = input.read()
                if (b1 < 0) return
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = ((input.read() shl 8) or input.read()).toLong()
                } else if (len == 127L) {
                    var v = 0L
                    repeat(8) { v = (v shl 8) or input.read().toLong() }
                    len = v
                }
                val mask = if (masked) ByteArray(4).also { input.read(it) } else null
                val payload = ByteArray(len.toInt()).also { bytes ->
                    var read = 0
                    while (read < bytes.size) {
                        val n = input.read(bytes, read, bytes.size - read)
                        if (n < 0) return
                        read += n
                    }
                }
                if (mask != null) for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                when (opcode) {
                    0x8 -> return
                    0x9 -> sendFrame(out, 0xA, payload)
                    0x1 -> {
                        val text = String(payload)
                        val id = Regex("\"id\":(\\d+|\"[^\"]*\")").find(text)?.groupValues?.get(1) ?: continue
                        sendFrame(out, 0x1, """{"jsonrpc":"2.0","id":$id,"result":{}}""".toByteArray())
                    }
                }
            }
        }

        @Synchronized
        private fun sendFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
            val header = when {
                payload.size < 126 -> byteArrayOf((0x80 or opcode).toByte(), payload.size.toByte())
                payload.size < 65536 -> byteArrayOf(
                    (0x80 or opcode).toByte(), 126,
                    (payload.size shr 8).toByte(), payload.size.toByte(),
                )
                else -> byteArrayOf(
                    (0x80 or opcode).toByte(), 127, 0, 0, 0, 0,
                    (payload.size shr 24).toByte(), (payload.size shr 16).toByte(),
                    (payload.size shr 8).toByte(), payload.size.toByte(),
                )
            }
            out.write(header)
            out.write(payload)
            out.flush()
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val bytes = ArrayList<Byte>(64)
        while (true) {
            val b = input.read()
            if (b < 0) return if (bytes.isEmpty()) null else String(bytes.toByteArray())
            if (b == '\n'.code) return String(bytes.toByteArray()).trimEnd('\r')
            bytes += b.toByte()
        }
    }

    @Test
    fun theWholeWay() {
        File(context.filesDir, "shots").deleteRecursively()
        shots()
        shell("wm dismiss-keyguard")
        shell("cmd uimode night no")
        inst.runOnMainSync { AppearanceSettings.setPreference(context, ThemePreference.LIGHT) }
        device.pressHome()
        SystemClock.sleep(1500)
        val hermes = RawHermes()
        val base = hermes.base
        val creds = Credentials(base, AuthMode.Token("t"), "ada")
        try {
            note("server=$base")
            // 1. Tapped while signed out: sign-in screen, and the tap is dropped for good.
            val unsigned = PageLink.create("habit-1a2b3c", "00000000-0000-4000-8000-000000000000", "ada")!!
            tapLink(unsigned)
            waitFor("sign-in screen", 45_000) {
                device.hasObject(By.text("Connect to Hermes")) || device.hasObject(By.textContains("Dashboard address")) ||
                    device.hasObject(By.text("Sign in with browser"))
            }
            SystemClock.sleep(1500)
            shot("01-signed-out")
            assertFalse("no page while signed out", device.hasObject(By.textContains("Habit tracker")))
            assertNull("a tap made while signed out is dropped", PageLinkBus.pending.value)
            note("signed out: no page, tap dropped")

            // 2. Sign in later (the app's saved sign-in, as Sign in leaves it): the old tap stays dropped.
            inst.runOnMainSync {
                app.credentialStore.save(creds)
                app.dashboardRegistry.upsert(creds)
                app.connection.resumeSaved(creds)
            }
            SystemClock.sleep(500)
            val dashboard = app.dashboardRegistry.activeId()!!
            val link = PageLink.create("habit-1a2b3c", dashboard, "ada")!!
            // Close the sign-in screen and open the app on its saved sign-in again.
            device.pressBack()
            SystemClock.sleep(800)
            context.startActivity(plainIntent())
            waitConnected()
            waitText("Chats", 40_000)
            SystemClock.sleep(2500)
            shot("02-signed-in-no-page")
            assertFalse("a later sign-in does not open the page", device.hasObject(By.textContains("Habit tracker")))
            note("signed in later: page not opened")

            // 3. The shortcut opens the newest version full screen, with More.
            tapLink(link)
            waitFor("page title") { device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done")) }
            SystemClock.sleep(1500)
            val lightBrightness = pageBrightness(shot("03-page-light"))
            note("light page brightness=$lightBrightness")
            assertTrue("the page is light in the light theme ($lightBrightness)", lightBrightness > 150)
            assertTrue("More in the page", tapDesc("More"))
            waitFor("Add to home screen") { device.hasObject(By.text("Add to home screen")) }
            shot("04-more-light")
            assertTrue(tapText("Add to home screen"))
            waitFor("pin dialog", 15_000) { device.hasObject(By.text("Cancel")) && device.hasObject(By.text("Add to home screen")) }
            SystemClock.sleep(800)
            shot("05-pin-dialog")
            note("pin dialog texts=" + device.findObjects(By.text(Pattern.compile("(?i).*add.*"))).map { it.text })
            assertTrue("confirm pin", tapAny("Add to home screen", "Add", "Add automatically", "ADD") != null)
            waitFor("the page's icon is pinned", 15_000) {
                pinnedShortcuts().any { it.id == "live-page:$dashboard:ada:habit-1a2b3c" }
            }
            shot("06-after-pin")
            note("pinned=" + pinnedShortcuts().map { it.id + "=" + it.shortLabel })

            // Leave the page open, go home, and tap the icon there.
            assertTrue(tapText("Done"))
            SystemClock.sleep(1000)
            device.pressHome()
            SystemClock.sleep(2000)
            shot("07-home")
            val icon = device.wait(Until.findObject(By.text("Habit tracker")), 8000)
                ?: device.wait(Until.findObject(By.desc("Habit tracker")), 3000)
            note("home icon found=" + (icon != null))
            if (icon != null) {
                icon.click()
                waitFor("page from the icon") { device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done")) }
                note("launcher icon tap opened the page")
            } else {
                // The launcher put it on another page: open it the way a tap does.
                tapLink(link)
                waitFor("page from the link") { device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done")) }
                note("launcher icon not on the first page; opened by its link")
            }
            SystemClock.sleep(1500)
            shot("08-tapped-light")

            // Saving still works: the page's own button writes to the host.
            val logOne = device.wait(Until.findObject(By.text("Log one")), 8000)
            note("page button found=" + (logOne != null))
            if (logOne != null) logOne.click()
            waitFor("save to reach the host", 8000) { hermes.requests.any { it.startsWith("PUT /api/plugins/conduit_push/pages/habit-1a2b3c/data/done") } }
            SystemClock.sleep(1200)
            shot("09-saved")
            note("saved: PUT seen, Saved text=" + device.hasObject(By.text("Saved")))

            // Dark: the page and More.
            shell("cmd uimode night yes")
            inst.runOnMainSync { AppearanceSettings.setPreference(context, ThemePreference.DARK) }
            SystemClock.sleep(2500)
            waitFor("page in dark") { device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done")) }
            SystemClock.sleep(1200)
            val darkBrightness = pageBrightness(shot("10-page-dark"))
            note("dark page brightness=$darkBrightness")
            assertTrue("the page is dark in the dark theme ($darkBrightness)", darkBrightness < 90)
            assertTrue(tapDesc("More"))
            waitFor("Add to home screen in dark") { device.hasObject(By.text("Add to home screen")) }
            shot("11-more-dark")
            device.pressBack()
            shell("cmd uimode night no")
            inst.runOnMainSync { AppearanceSettings.setPreference(context, ThemePreference.LIGHT) }
            SystemClock.sleep(2000)

            // 4. App Lock: the lock screen, no page and nothing in Recents, then the tap survives unlocking.
            assertTrue(tapText("Done"))
            SystemClock.sleep(800)
            val lockedCreds = creds.copy(requireBiometric = true)
            forgetThisLaunchUnlock()
            inst.runOnMainSync {
                app.credentialStore.save(lockedCreds)
                app.dashboardRegistry.upsert(lockedCreds)
                app.appLock.lockIfNeeded(lockedCreds)
            }
            waitFor("lock screen") { device.hasObject(By.textContains("Unlock")) || device.hasObject(By.textContains("screen lock")) }
            tapLink(link)
            SystemClock.sleep(2000)
            shot("12-lock-screen")
            assertFalse("no page behind the lock", device.hasObject(By.textContains("Habit tracker")))
            assertEquals("the tap waits behind the lock", link, PageLinkBus.pending.value?.link)
            device.pressRecentApps()
            SystemClock.sleep(2000)
            shot("13-recents-locked")
            assertFalse("nothing of the page in Recents", device.hasObject(By.textContains("Habit tracker")))
            note("App Lock: no page, Recents clear, tap held")
            context.startActivity(plainIntent())
            SystemClock.sleep(1500)
            inst.runOnMainSync {
                app.appLock.unlocked()
                app.connection.resumeSaved(lockedCreds)
            }
            waitFor("page after unlocking") { device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done")) }
            SystemClock.sleep(1200)
            shot("14-after-unlock")
            note("tap survived unlocking")

            // 5. A shortcut to another dashboard that asks for App Lock shows the lock first, then opens its page.
            assertTrue(tapText("Done"))
            SystemClock.sleep(800)
            val hermesB = RawHermes()
            try {
                val bCreds = Credentials(hermesB.base, AuthMode.Token("t"), "ada", requireBiometric = true)
                inst.runOnMainSync {
                    app.credentialStore.save(creds)
                    app.dashboardRegistry.upsert(creds)
                    app.dashboardRegistry.upsert(bCreds)
                    app.dashboardRegistry.setActive(dashboard)
                    app.connection.resumeSaved(creds)
                }
                forgetThisLaunchUnlock()
                SystemClock.sleep(800)
                val bId = app.dashboardRegistry.find(hermesB.base)!!.id
                val linkB = PageLink.create("habit-1a2b3c", bId, "ada")!!
                tapLink(linkB)
                waitFor("lock screen for the other dashboard") { device.hasObject(By.textContains("Unlock")) || device.hasObject(By.textContains("screen lock")) }
                SystemClock.sleep(1200)
                shot("17-switch-lock")
                assertFalse("no page from the other dashboard behind the lock", device.hasObject(By.textContains("Habit tracker")))
                assertEquals("the other dashboard's tap waits behind the lock", linkB, PageLinkBus.pending.value?.link)
                // Unlocking connects the dashboard on screen; the waiting tap then switches to its own and opens.
                inst.runOnMainSync {
                    app.appLock.unlocked()
                    app.connection.resumeSaved(creds)
                }
                waitFor("the other dashboard's page after unlocking") {
                    device.hasObject(By.textContains("Habit tracker")) && device.hasObject(By.text("Done"))
                }
                assertTrue("switched to the other dashboard", app.dashboardRegistry.activeId() == bId)
                shot("18-switch-unlocked")
                note("switch-lock: lock first, then the other dashboard opened")
            } finally {
                hermesB.stop()
            }

            // 6. The page is deleted on the host: a clear message, no other page.
            assertTrue(tapText("Done"))
            SystemClock.sleep(800)
            hermes.deleted = true
            tapLink(link)
            waitText("Page no longer on the host")
            shot("15-gone-light")
            assertFalse("the deleted page is not drawn", device.hasObject(By.textContains("Habit tracker")))
            shell("cmd uimode night yes")
            inst.runOnMainSync { AppearanceSettings.setPreference(context, ThemePreference.DARK) }
            SystemClock.sleep(2500)
            waitText("Page no longer on the host")
            shot("16-gone-dark")
            assertFalse("the deleted page is not drawn in dark", device.hasObject(By.textContains("Habit tracker")))
            note("deleted page: clear message")
            note("all done")
        } finally {
            note("requests=" + hermes.requests.takeLast(16))
            hermes.stop()
        }
    }

    private companion object {
        const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    }
}
