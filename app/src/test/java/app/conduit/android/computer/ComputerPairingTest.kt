package app.conduit.android.computer

import app.conduit.android.data.InMemoryRegistryStorage
import app.conduit.android.data.SavedDashboardEntry
import app.conduit.android.net.CustomHeader
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.push.NotificationE2E
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.X25519
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val INBOX = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"

internal fun computerCode(
    kind: String = "pair",
    key: ByteArray = ByteArray(32) { 2 },
    mailbox: String = "https%3A%2F%2Frooms.example",
    inbox: String = INBOX,
    expires: Long = 4_102_444_800,
) = "conduit://$kind?v=1&m=$mailbox&i=$inbox&t=tok_en-1&k=${NotificationE2E.base64Url(key)}&e=$expires"

/** What the phone sealed for the computer with this private key, as the desktop opens it. */
internal fun openedByComputer(envelope: ByteArray, computer: ByteArray, inbox: String = INBOX): ByteArray {
    val sealed = Json.parseToJsonElement(envelope.decodeToString()).jsonObject
    fun field(name: String) = NotificationE2E.base64UrlDecoded(sealed.getValue(name).jsonPrimitive.content)!!
    val info = "conduit-pair-v1 phone-to-computer".toByteArray() + field("epk") + X25519.publicFromPrivate(computer)
    val key = Hkdf.computeHkdf("HmacSha256", X25519.computeSharedSecret(computer, field("epk")), "conduit-pair-v1".toByteArray(), info, 32)
    return Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, field("n")))
        updateAAD("conduit-pair/1\n$inbox".toByteArray())
        doFinal(field("c"))
    }
}

/** The mailbox's page with [plaintext] in it, sealed to the phone as the desktop's `sealForPhone` does. */
internal fun pageFromComputer(plaintext: String, computer: ByteArray, phoneKey: ByteArray, inbox: String): String {
    val epk = X25519.publicFromPrivate(computer)
    val info = "conduit-pair-v1 computer-to-phone".toByteArray() + epk + phoneKey
    val key = Hkdf.computeHkdf("HmacSha256", X25519.computeSharedSecret(computer, phoneKey), "conduit-pair-v1".toByteArray(), info, 32)
    val box = AesGcmJce(key).encrypt(plaintext.toByteArray(), "conduit-pair/1\n$inbox".toByteArray())
    val b64 = NotificationE2E::base64Url
    val envelope = """{"v":1,"epk":"${b64(epk)}","n":"${b64(box.copyOfRange(0, 12))}","c":"${b64(box.copyOfRange(12, box.size))}"}"""
    return """{"envelopes":[{"seq":5,"body":"${Base64.getEncoder().encodeToString(envelope.toByteArray())}","at":1}],"next":5}"""
}

/** The codes, seal and words must agree with Conduit for desktop (`src/main/pairCrypto.ts`); iOS has the same vectors. */
class ComputerPairingTest {
    @After fun tearDown() {
        CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }
    }

    @Test
    fun `a desktop code is read with what it is for`() {
        val link = ComputerLink.parse(" ${computerCode()} ")!!
        assertEquals(ComputerLink.Kind.Pair, link.kind)
        assertEquals("https://rooms.example/".toHttpUrl(), link.mailbox)
        assertEquals("tok_en-1", link.token)
        assertArrayEquals(ByteArray(32) { 2 }, link.key)
        assertFalse(link.hasExpired())
        assertFalse("tok_en-1" in link.toString())
        assertTrue(ComputerLink.parse(computerCode(expires = 1_000))!!.hasExpired())
        assertEquals(ComputerLink.Kind.SignIn, ComputerLink.parse(computerCode("signin"))?.kind)
        assertEquals(ComputerLink.Kind.Pair, ComputerLink.parse(computerCode().replace("conduit://pair", "CONDUIT://PAIR"))?.kind)
    }

    @Test
    fun `anything else is no desktop code`() {
        listOf(
            "conduit://connect?url=https://dash.example",
            "conduit://pair",
            "conduit://pair?v=1",
            "https://rooms.example",
            computerCode().replace("v=1", "v=2"),
            computerCode(mailbox = "ftp%3A%2F%2Frooms.example"),
            // The send token would travel in the clear.
            computerCode(mailbox = "http%3A%2F%2Frooms.example"),
            computerCode(mailbox = "http%3A%2F%2F192.168.1.20%3A8080"),
            computerCode(inbox = "short"),
            computerCode(key = ByteArray(31)),
            // Gives everyone the same shared secret.
            computerCode(key = ByteArray(32)),
            computerCode().replace("t=tok_en-1", "t="),
            computerCode().replace("e=4102444800", "e=soon"),
            computerCode() + "&x=" + "a".repeat(2_048),
        ).forEach { assertNull(it, ComputerLink.parse(it)) }
    }

    @Test
    fun `the words match the desktop's vector`() {
        assertEquals(2_048, BIP39_WORDS.size)
        assertEquals(listOf("only", "notable", "gym", "rescue"), ComputerPairing.words(ByteArray(32), ByteArray(32) { 1 }))
    }

    @Test
    fun `a box for the computer opens with its key and inbox only`() {
        val computer = X25519.generatePrivateKey()
        val sealed = ComputerPairing.seal("sign-ins".toByteArray(), X25519.publicFromPrivate(computer), INBOX)
        val envelope = Json.parseToJsonElement(sealed.envelope.decodeToString()).jsonObject
        assertEquals("1", envelope.getValue("v").toString())
        assertEquals(NotificationE2E.base64Url(sealed.ephemeralPublic), envelope.getValue("epk").jsonPrimitive.content)
        assertEquals("sign-ins", openedByComputer(sealed.envelope, computer).decodeToString())
        assertTrue(runCatching { openedByComputer(sealed.envelope, computer, "another") }.isFailure)
        // The other direction has a key of its own, so the box can't be turned round.
        assertNull(ComputerPairing.open(sealed.envelope, computer, INBOX))
    }

    @Test
    fun `sign-ins the desktop sealed are read`() {
        // Sealed by the desktop's sealForPhone to the key whose private bytes are 1 to 32.
        val key = ByteArray(32) { (it + 1).toByte() }
        assertEquals("B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9_AsrhtHHw", NotificationE2E.base64Url(X25519.publicFromPrivate(key)))
        val envelope = """{"v":1,"epk":"pMEPW7HaQ5WoW7DTMBVWdvns3INYvoq5TvjebWvBl0M","n":"FsObpK_x-QNROrW1","c":"I7xIIjdLtE1lrkAStwVf_Ha045D5wso9uo5vyrY8mEL1_HhUle6KTSq3EdQBUrlEpjGs90-Dw6a4pUfUyYx-EVoNDEo_XdQn0xbNwGed0y5H_-6KfCFM2HT39aZU03PZW2JBOwgHgs8Z70c6qlW958wlqxcQgGcG_n6ewgfVEgs1en3Ga4cQlrCmWLh730CEfYOxugvA1fC-B2vj_7cOG_MJ74AG40vjsKTogYKJ0QCr-h1cgAXL0R4arYc8Vrbt6PGQVg9A7erhxiRAVUZ492RrIMK00EHOP1AF6hnQnMcjaUOPQ3bp9h3drN9JbP1mPoRUV3kxvD4yO2DMf011dF1nMkpViEbLtv6_ABxqfTVBjy6FmA"}""".toByteArray()

        val hosts = ComputerPairing.hosts(ComputerPairing.open(envelope, key, "inbox-for-tests")!!)
        assertEquals(listOf("https://hermes.example", "http://100.64.0.2:9119"), hosts.map { it.url })
        assertEquals("eric" to "pw", hosts[0].username to hosts[0].password)
        assertEquals("id" to "secret", ComputerPairing.cloudflareAccess(hosts[0]))
        assertNull(ComputerPairing.cloudflareAccess(hosts[1]))
        assertFalse("pw" in hosts.toString())

        assertNull(ComputerPairing.open(envelope, key, "another-inbox"))
        assertNull(ComputerPairing.open("{}".toByteArray(), key, "inbox-for-tests"))
        assertEquals(emptyList<ComputerHost>(), ComputerPairing.hosts("""{"v":2,"hosts":[]}""".toByteArray()))
        listOf("file:///x", "http:a.example", "").forEach {
            assertEquals(emptyList<ComputerHost>(), ComputerPairing.hosts("""{"v":1,"hosts":[{"url":"$it","method":"open"}]}""".toByteArray()))
        }
    }

    @Test
    fun `saved passwords and session tokens go, the dashboard in use first`() {
        val home = SavedDashboardEntry("home", "https://home.example", name = "Home", username = "eric", modeType = "password", password = "pw")
        val work = SavedDashboardEntry("work", "https://work.example:9443", modeType = "token", token = "deploy-token")
        val office = SavedDashboardEntry("office", "https://office.example", modeType = "native_oauth", token = "a", oauthRefresh = "r")
        val gone = SavedDashboardEntry("gone", "https://gone.example", username = "eric", signedIn = false)
        val choices = ComputerPairing.choices(listOf(home, work, office, gone), activeId = "work")

        assertEquals(listOf("work", "home", "office", "gone"), choices.map { it.id })
        assertEquals(listOf(true, false, false, false), choices.map { it.isActive })
        assertEquals("work.example:9443", choices[0].label)
        assertEquals(ComputerHost("https://work.example:9443", "token", token = "deploy-token"), choices[0].host)
        assertEquals(ComputerHost("https://home.example", "password", "eric", "pw", name = "Home"), choices[1].host)
        // A browser sign-in's tokens stay on this phone.
        assertNull(choices[2].host)
        assertNull(choices[3].host)
        assertEquals(
            """{"v":1,"hosts":[{"url":"https://home.example","method":"password","username":"eric","password":"pw","name":"Home"}]}""",
            ComputerPairing.payload(listOfNotNull(choices[1].host)).decodeToString(),
        )
    }

    @Test
    fun `a Cloudflare Access token goes along over https only`() {
        val secure = SavedDashboardEntry("a", "https://a.example", modeType = "token", token = "t", cfClientId = " id.access ", cfClientSecret = "shh")
        val headers = { dashboard: SavedDashboardEntry -> ComputerPairing.choices(listOf(dashboard), null).single().host?.headers }
        assertEquals(mapOf("CF-Access-Client-Id" to "id.access", "CF-Access-Client-Secret" to "shh"), headers(secure))
        assertNull(headers(secure.copy(baseUrl = "http://192.168.1.20:9119")))
        assertNull(headers(secure.copy(cfClientSecret = "")))
    }

    @Test
    fun `a proxy's extra headers go along over https only, and the Cloudflare Access token wins`() {
        val server = "https://a.example"
        CustomHeaderStore.shared = CustomHeaderStore { InMemoryRegistryStorage() }.apply {
            setHeaders(server, listOf(CustomHeader(" X-Pangolin ", "p"), CustomHeader("cf-access-client-id", "stale"), CustomHeader("Cookie", "x")))
        }
        val plain = SavedDashboardEntry("a", server, modeType = "token", token = "t")
        val headers = { dashboard: SavedDashboardEntry -> ComputerPairing.choices(listOf(dashboard), null).single().host?.headers }

        // A name Conduit refuses (Cookie) stays here.
        assertEquals(mapOf("X-Pangolin" to "p", "cf-access-client-id" to "stale"), headers(plain))
        assertEquals(
            mapOf("X-Pangolin" to "p", "CF-Access-Client-Id" to "id.access", "CF-Access-Client-Secret" to "shh"),
            headers(plain.copy(cfClientId = "id.access", cfClientSecret = "shh")),
        )
        assertNull(headers(plain.copy(baseUrl = "http://a.example")))
        assertNull(headers(plain.copy(baseUrl = "https://b.example")))
    }

    @Test
    fun `a computer's name for a dashboard is one clean line`() {
        fun name(raw: String?) = ComputerHost("https://a.example", "open", name = raw).displayName
        assertEquals("Kitchen Mac 2", name(" Kitchen\nMac\u202E\t 2 "))
        assertEquals("a".repeat(40), name("a".repeat(50)))
        listOf(null, "", " \n\u202E", "\u200D", "a.example").forEach { assertNull(name(it)) }
        val long = "hermes-dashboard-production.tail1234ab.ts.net:9119"
        assertNull(ComputerHost("http://$long", "open", name = long).displayName)
    }
}
