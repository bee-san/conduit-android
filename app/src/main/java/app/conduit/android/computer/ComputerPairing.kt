package app.conduit.android.computer

import app.conduit.android.data.SavedDashboardEntry
import app.conduit.android.net.AuthMode
import app.conduit.android.net.CustomHeaderStore
import app.conduit.android.net.DashboardUrl
import app.conduit.android.push.NotificationE2E
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.X25519
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

/**
 * A QR code Conduit for desktop shows, `conduit://pair?v=1&m=<mailbox>&i=<inbox>&t=<send token>&k=<key>&e=<expiry, s>`
 * or the same with `signin` (iOS `ComputerPairingLink`). The send token is a secret, so [toString] leaves it out.
 */
class ComputerLink private constructor(
    val kind: Kind,
    val mailbox: HttpUrl,
    val inbox: String,
    val token: String,
    /** The computer's X25519 public key. */
    val key: ByteArray,
    private val expiresAtSeconds: Long,
) {
    enum class Kind(val prefix: String) {
        /** Pair a Computer: this phone sends its sign-ins to the computer. */
        Pair("conduit://pair?"),

        /** Sign In from Your Computer: the computer sends its sign-ins to this phone. */
        SignIn("conduit://signin?"),
    }

    fun hasExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs / 1000 >= expiresAtSeconds

    override fun toString() = "ComputerLink($kind, ${mailbox.host})"

    companion object {
        private val BASE64_URL = Regex("[A-Za-z0-9_-]+")

        /** The send token goes to the mailbox: over https, or without leaving this device. */
        private fun isPrivate(mailbox: HttpUrl) = mailbox.isHttps || DashboardUrl.isLoopbackHost(mailbox.host)

        /** The code in [text], or null when it isn't one Conduit can read. */
        fun parse(text: String): ComputerLink? {
            val trimmed = text.trim()
            if (trimmed.length > 2_048) return null
            val kind = Kind.entries.firstOrNull { trimmed.startsWith(it.prefix, ignoreCase = true) } ?: return null
            val query = "https://code/?${trimmed.drop(kind.prefix.length)}".toHttpUrlOrNull() ?: return null
            if (query.queryParameter("v") != "1") return null
            return ComputerLink(
                kind = kind,
                mailbox = query.queryParameter("m")?.toHttpUrlOrNull()?.takeIf(::isPrivate) ?: return null,
                inbox = query.queryParameter("i")?.takeIf { it.length == 43 && BASE64_URL.matches(it) } ?: return null,
                token = query.queryParameter("t")?.takeIf(BASE64_URL::matches) ?: return null,
                key = query.queryParameter("k")?.let(NotificationE2E::base64UrlDecoded)?.takeIf(ComputerPairing::isUsable) ?: return null,
                expiresAtSeconds = query.queryParameter("e")?.toLongOrNull() ?: return null,
            )
        }
    }
}

/** A computer's code opened from the camera app or read by a scanner, until its screen takes it. */
object ComputerLinkBus {
    private val _pending = MutableStateFlow<ComputerLink?>(null)
    val pending: StateFlow<ComputerLink?> = _pending.asStateFlow()

    fun set(link: ComputerLink) { _pending.value = link }

    fun consume() { _pending.value = null }
}

/** One dashboard's sign-in as the phone and the desktop app send it to each other, secrets included. */
@Serializable
data class ComputerHost(
    val url: String,
    /** `password`, `token` (Hermes' session token), or how the computer signs in where only the address is sent. */
    val method: String,
    val username: String? = null,
    val password: String? = null,
    val token: String? = null,
    val name: String? = null,
    /** What a proxy in front of the dashboard asks for: its Cloudflare Access service token and its extra headers. */
    val headers: Map<String, String>? = null,
) {
    /**
     * What the computer calls this dashboard, as a label: one line, nothing invisible, at most 40 characters. Null
     * for a dashboard without a name, which the computer calls by its address.
     */
    val displayName: String?
        get() = name.orEmpty().replace(UNPRINTED, " ").trim()
            .takeUnless { it.isEmpty() || it == SavedDashboardEntry.hostOf(url) }?.take(40)

    /** Its address names the computer itself, which the phone can't reach by it. */
    val isLoopback: Boolean
        get() = url.toHttpUrlOrNull()?.let { DashboardUrl.isLoopbackHost(it.host) } == true

    override fun toString() = "ComputerHost($url, $method)"

    private companion object {
        val UNPRINTED = Regex("[\\p{Cc}\\p{Cf}\\p{Z}]+")
    }
}

@Serializable
private data class ComputerHosts(val v: Int, val hosts: List<ComputerHost>)

/** A saved dashboard as Pair a Computer lists it; [host] is null when the computer has to sign in itself. */
data class ComputerPairingChoice(val id: String, val label: String, val isActive: Boolean, val host: ComputerHost?)

/**
 * What the phone and Conduit for desktop seal for each other (iOS `ComputerPairing` and `ComputerSignIn`; the
 * desktop's `src/main/pairCrypto.ts`): X25519 with an ephemeral key, HKDF-SHA256, then AES-256-GCM with the inbox in
 * the associated data. Each direction has its own HKDF info, so a box can't be sent back as the other kind.
 */
object ComputerPairing {
    private val SALT = "conduit-pair-v1".toByteArray()
    private val TO_COMPUTER = "conduit-pair-v1 phone-to-computer".toByteArray()
    private val TO_PHONE = "conduit-pair-v1 computer-to-phone".toByteArray()
    private val WORDS_LABEL = "conduit-pair-words-v1\n".toByteArray()
    private const val NONCE_BYTES = 12
    private const val CF_ID = "CF-Access-Client-Id"
    private const val CF_SECRET = "CF-Access-Client-Secret"
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Serializable
    private class Envelope(val v: Int, val epk: String, val n: String, val c: String)

    class Sealed(val envelope: ByteArray, val ephemeralPublic: ByteArray)

    /** Seals [plaintext] to the computer's key, for its inbox. */
    fun seal(plaintext: ByteArray, computerKey: ByteArray, inbox: String): Sealed {
        val ephemeral = X25519.generatePrivateKey()
        val epk = X25519.publicFromPrivate(ephemeral)
        // Tink puts its random nonce first; the envelope carries it apart.
        val box = cipher(ephemeral, computerKey, TO_COMPUTER + epk + computerKey).encrypt(plaintext, aad(inbox))
        val envelope = Envelope(
            v = 1,
            epk = NotificationE2E.base64Url(epk),
            n = NotificationE2E.base64Url(box.copyOfRange(0, NONCE_BYTES)),
            c = NotificationE2E.base64Url(box.copyOfRange(NONCE_BYTES, box.size)),
        )
        return Sealed(json.encodeToString(envelope).toByteArray(), epk)
    }

    /** Opens an envelope the computer sealed to this phone, or null when it isn't for this key and inbox. */
    fun open(envelope: ByteArray, privateKey: ByteArray, inbox: String): ByteArray? = runCatching {
        fun decoded(text: String) = requireNotNull(NotificationE2E.base64UrlDecoded(text))
        val sealed = json.decodeFromString<Envelope>(envelope.decodeToString())
        val epk = decoded(sealed.epk)
        cipher(privateKey, epk, TO_PHONE + epk + X25519.publicFromPrivate(privateKey))
            .decrypt(decoded(sealed.n) + decoded(sealed.c), aad(inbox))
    }.getOrNull()

    /** Whether [key] is an X25519 public key; the few that give everyone the same secret are refused. */
    internal fun isUsable(key: ByteArray): Boolean = runCatching { X25519.computeSharedSecret(X25519.generatePrivateKey(), key) }.isSuccess

    private fun cipher(privateKey: ByteArray, publicKey: ByteArray, info: ByteArray) =
        AesGcmJce(Hkdf.computeHkdf("HmacSha256", X25519.computeSharedSecret(privateKey, publicKey), SALT, info, 32))

    private fun aad(inbox: String) = "conduit-pair/1\n$inbox".toByteArray()

    /** The four words both screens show: the first 44 bits of a hash of both public keys. */
    fun words(computerKey: ByteArray, ephemeralPublic: ByteArray): List<String> {
        val digest = sha256(WORDS_LABEL + computerKey + ephemeralPublic)
        val bits = digest.take(6).fold(0L) { acc, byte -> acc shl 8 or (byte.toLong() and 0xFF) } shr 4
        return listOf(33, 22, 11, 0).map { BIP39_WORDS[(bits shr it and 0x7FF).toInt()] }
    }

    internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun payload(hosts: List<ComputerHost>): ByteArray = json.encodeToString(ComputerHosts(1, hosts)).toByteArray()

    /** The sign-ins in an opened answer; empty when it isn't one. */
    fun hosts(plaintext: ByteArray): List<ComputerHost> =
        runCatching { json.decodeFromString<ComputerHosts>(plaintext.decodeToString()) }.getOrNull()
            ?.takeIf { it.v == 1 }?.hosts.orEmpty().filter { runCatching { DashboardUrl.normalize(it.url) }.isSuccess }

    /**
     * The saved dashboards, the one in use first. A saved password or Hermes' session token goes; a browser
     * sign-in's tokens and cookies belong to this phone and stay.
     */
    fun choices(dashboards: List<SavedDashboardEntry>, activeId: String?): List<ComputerPairingChoice> =
        dashboards.sortedByDescending { it.id == activeId }.map { dashboard ->
            val name = dashboard.name.trim().ifEmpty { null }
            val host = when (val mode = dashboard.credentials()?.mode) {
                is AuthMode.Password -> ComputerHost(dashboard.baseUrl, "password", mode.user, mode.pass, name = name)
                    .takeIf { mode.user.isNotEmpty() && mode.pass.isNotEmpty() }
                is AuthMode.Token -> ComputerHost(dashboard.baseUrl, "token", token = mode.token, name = name)
                    .takeIf { mode.token.isNotEmpty() }
                else -> null
            }
            ComputerPairingChoice(dashboard.id, dashboard.displayName, dashboard.id == activeId, host?.copy(headers = proxyHeaders(dashboard)))
        }

    /**
     * What the computer needs to get past the dashboard's proxy, over https only, as the phone itself sends it: its
     * extra headers and its Cloudflare Access service token, which wins over an extra header of the same name.
     */
    private fun proxyHeaders(dashboard: SavedDashboardEntry): Map<String, String>? {
        if (!dashboard.baseUrl.startsWith("https://")) return null
        val id = dashboard.cfClientId.trim()
        val secret = dashboard.cfClientSecret.trim()
        val access = if (id.isEmpty() || secret.isEmpty()) emptyMap() else mapOf(CF_ID to id, CF_SECRET to secret)
        val extra = CustomHeaderStore.shared.sendable(dashboard.baseUrl)
            .filter { header -> access.keys.none { it.equals(header.name, ignoreCase = true) } }
        return (extra.associate { it.name to it.value } + access).ifEmpty { null }
    }

    /** The Cloudflare Access Client ID and secret a computer sent with [host]; null without both, or without https. */
    fun cloudflareAccess(host: ComputerHost): Pair<String, String>? {
        if (!DashboardUrl.normalize(host.url).startsWith("https://")) return null
        fun header(name: String) = host.headers?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.ifEmpty { null }
        return (header(CF_ID) ?: return null) to (header(CF_SECRET) ?: return null)
    }
}
