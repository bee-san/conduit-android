package app.conduit.android

import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import app.conduit.android.data.Credentials
import app.conduit.android.net.AuthMode
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The categories a host keeps show after a sign-in, with the callbacks as
 * [ConduitApp] sets them: signing in never reports a reconnect.
 *
 * [ConduitApp] sets hooks in many of the app's objects. A package name no
 * other test instruments gives this class its own copy of them, so none stay
 * for the tests that run after it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ConduitApp::class, instrumentedPackages = ["app.conduit.android.signintest"])
class ChatCategoriesSignInTest {
    private val app get() = RuntimeEnvironment.getApplication() as ConduitApp
    private val hosts = mutableListOf<Host>()

    /** A Hermes host that keeps one chat filed under [category]. */
    private inner class Host(@Volatile var category: String) {
        val prefs = CopyOnWriteArrayList<String>()
        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path.startsWith("/api/ws")) return MockResponse().withWebSocketUpgrade(Ready())
                    val body = when {
                        "/conduit-prefs" in path -> {
                            prefs += request.method.orEmpty()
                            """{"values":{"chats.categories":{"value":{"order":["$category"],"chats":{"default":{"a":"$category"}}}}}}"""
                        }
                        "/capabilities" in path -> """{"ok":true,"version":"0.300.0","capabilities":[]}"""
                        else -> """{"ok":true}"""
                    }
                    return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
                }
            }
            start()
        }
        val credentials = Credentials(server.url("/").toString().trimEnd('/'), AuthMode.Token("t"))

        init { hosts += this }

        fun stop() = server.shutdown()
    }

    private class Ready : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready"}}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val id = Regex("\"id\":(\\d+|\"[^\"]*\")").find(text)?.groupValues?.get(1) ?: return
            webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{}}""")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }

    @After fun tearDown() {
        app.connection.signOut()
        app.appScope.cancel()
        hosts.forEach { runCatching { it.stop() } }
    }

    private fun signIn(host: Host) {
        var signedIn: Result<Unit>? = null
        CoroutineScope(Dispatchers.Main).launch { signedIn = runCatching { app.connection.signIn(host.credentials) } }
        waitUntil { signedIn != null }
        signedIn!!.getOrThrow()
    }

    private fun waitUntil(done: () -> Boolean): Boolean {
        val end = System.nanoTime() + 10_000_000_000
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return done()
    }

    private fun assertShows(category: String) {
        waitUntil { app.chatCategories.categories.value.names == listOf(category) }
        assertEquals(listOf(category), app.chatCategories.categories.value.names)
    }

    @Test fun `a first sign-in shows the categories on the host`() {
        val host = Host("Work")
        signIn(host)
        assertShows("Work")
        assertTrue(host.prefs.all { it == "GET" })
    }

    @Test fun `signing in to another dashboard shows its categories, and going back shows what changed there`() {
        val first = Host("Work")
        val second = Host("Home")
        signIn(first)
        assertShows("Work")
        signIn(second)
        assertShows("Home")

        first.category = "Garden"
        signIn(first)
        assertShows("Garden")
    }

    companion object {
        /** Robolectric has no Android Keystore, which the saved sign-in is encrypted with. */
        @JvmStatic @BeforeClass fun addKeystore() {
            Security.addProvider(FakeKeystore())
        }

        @JvmStatic @AfterClass fun removeKeystore() {
            Security.removeProvider(KEYSTORE)
            keys.clear()
        }
    }
}

private const val KEYSTORE = "AndroidKeyStore"
private val keys = ConcurrentHashMap<String, Key>()

private class FakeKeystore : Provider(KEYSTORE, 1.0, "Keys in memory") {
    init {
        put("KeyStore.$KEYSTORE", FakeKeyStoreSpi::class.java.name)
        put("KeyGenerator.AES", FakeAesSpi::class.java.name)
    }
}

class FakeAesSpi : KeyGeneratorSpi() {
    private var alias = ""
    override fun engineInit(random: SecureRandom?) = Unit
    override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
    override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
        alias = (params as KeyGenParameterSpec).keystoreAlias
    }

    override fun engineGenerateKey(): SecretKey =
        SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also { keys[alias] = it }
}

class FakeKeyStoreSpi : KeyStoreSpi() {
    override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
    override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) {
        keys[alias] = key
    }

    override fun engineDeleteEntry(alias: String) { keys.remove(alias) }
    override fun engineContainsAlias(alias: String) = keys.containsKey(alias)
    override fun engineIsKeyEntry(alias: String) = keys.containsKey(alias)
    override fun engineAliases() = Collections.enumeration(keys.keys)
    override fun engineSize() = keys.size
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
    override fun engineIsCertificateEntry(alias: String?) = false
    override fun engineGetCertificate(alias: String?): Certificate? = null
    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineGetCreationDate(alias: String?): Date = Date()
}
