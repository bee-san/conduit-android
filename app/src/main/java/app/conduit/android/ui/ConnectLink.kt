package app.conduit.android.ui

import app.conduit.android.computer.ComputerHost
import app.conduit.android.computer.ComputerPairing
import app.conduit.android.net.DashboardUrl
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parsed `conduit://connect?...` link, compatible with the iOS app.
 *
 * `url` is required and normalized via [DashboardUrl.normalize]; `username`,
 * `password` and `token` are optional.
 */
data class ConnectLink(
    val url: String,
    val username: String?,
    val password: String?,
    val token: String?,
    /** A Cloudflare Access service token, only from a computer that signs this phone in. */
    val cfClientId: String? = null,
    val cfClientSecret: String? = null,
) {
    override fun toString() = "ConnectLink($url)"

    companion object {
        /** The sign-in a computer sent for one dashboard. */
        fun of(host: ComputerHost): ConnectLink {
            val access = ComputerPairing.cloudflareAccess(host)
            return ConnectLink(
                url = DashboardUrl.normalize(host.url),
                username = host.username,
                password = host.password,
                token = host.token,
                cfClientId = access?.first,
                cfClientSecret = access?.second,
            )
        }

        /**
         * Parse a `conduit://connect?...` URI. Returns `null` unless the scheme
         * is `conduit`, the host is `connect` and a non-blank `url` param is
         * present. Query values are URL-decoded; `url` is normalized.
         */
        fun parse(uri: String): ConnectLink? {
            val parsed = try {
                URI(uri)
            } catch (e: Exception) {
                return null
            }
            if (parsed.scheme != "conduit") return null
            if (parsed.host != "connect") return null

            val params = parseQuery(parsed.rawQuery ?: parsed.query)
            val rawUrl = params["url"]?.takeIf { it.isNotBlank() } ?: return null
            val normalizedUrl = try {
                DashboardUrl.normalize(rawUrl)
            } catch (e: IllegalArgumentException) {
                return null
            }

            return ConnectLink(
                url = normalizedUrl,
                username = params["username"],
                password = params["password"],
                token = params["token"],
            )
        }

        private fun parseQuery(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (part in raw.split("&")) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val key: String
                val value: String
                if (eq < 0) {
                    key = part
                    value = ""
                } else {
                    key = part.substring(0, eq)
                    value = part.substring(eq + 1)
                }
                val decodedKey = try {
                    URLDecoder.decode(key, "UTF-8")
                } catch (e: Exception) {
                    key
                }
                val decodedValue = try {
                    URLDecoder.decode(value, "UTF-8")
                } catch (e: Exception) {
                    value
                }
                // first occurrence wins
                if (!result.containsKey(decodedKey)) result[decodedKey] = decodedValue
            }
            return result
        }
    }
}

/**
 * Process-wide holder for a pending connect link delivered via an intent.
 */
object ConnectLinkBus {
    private val _pending = kotlinx.coroutines.flow.MutableStateFlow<ConnectLink?>(null)
    val pending: kotlinx.coroutines.flow.StateFlow<ConnectLink?> = _pending.asStateFlow()

    fun set(link: ConnectLink) {
        _pending.value = link
    }

    fun consume() {
        _pending.value = null
    }
}