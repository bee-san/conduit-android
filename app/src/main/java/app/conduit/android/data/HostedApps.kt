package app.conduit.android.data

import app.conduit.android.net.RpcError
import app.conduit.android.net.RpcSocketClosedException
import app.conduit.android.proto.ConnectionActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/** One app in the hosted catalog (`connectors.catalog`). */
data class HostedAppEntry(val slug: String, val name: String, val description: String, val category: String, val logo: String?)

/** One app's connection on this profile (`connectors.list`). */
data class HostedAppStatus(
    val slug: String,
    val enabled: Boolean,
    val connected: Boolean,
    val status: String?,
    val reason: String?,
    val disabledTools: List<String>,
)

/** One signed-in account of an app (`connectors.accounts`). */
data class HostedAppAccount(
    val id: String,
    val slug: String,
    val status: String,
    val reason: String?,
    /** The vendor's name for it, often the email. */
    val label: String,
    /** The name the person gave it. */
    val alias: String?,
    /** The one Hermes uses when an app has several. */
    val active: Boolean,
    /** Replaced by a later sign-in, and kept for the record only. */
    val retired: Boolean,
    val createdAt: String,
) {
    val name: String get() = alias ?: label
}

/**
 * Which apps and tools Hermes may use (`connectors.policy.get`): the person's own rules, which the switches change,
 * under any the organization or a role set, which they can't.
 */
data class HostedAppPolicy(val member: Rules?, val others: List<Rules> = emptyList()) {
    data class Rules(
        val revision: String,
        /** Only these apps are allowed; null allows every app. */
        val allowed: List<String>? = null,
        val denied: List<String> = emptyList(),
        /** Per app, the tools turned off. */
        val tools: Map<String, List<String>> = emptyMap(),
        val enabledTags: List<String> = emptyList(),
        val disabledTags: List<String> = emptyList(),
    ) {
        fun allows(slug: String): Boolean = allowed?.contains(slug) != false && slug !in denied
    }

    /** What a change is sent against; null when there are no rules of the person's own, so the switches only read. */
    val revision: String? get() = member?.revision

    fun organizationLocks(slug: String): Boolean = others.any { !it.allows(slug) }

    /** The app's tools the organization or a role turned off, by name or by tag. */
    fun lockedTools(slug: String, tools: List<HostedAppTool>): Set<String> = others.flatMapTo(mutableSetOf()) { rules ->
        rules.tools[slug].orEmpty() + tools.filter { tool ->
            tool.hints.any(rules.disabledTags::contains) ||
                (rules.enabledTags.isNotEmpty() && tool.hints.none(rules.enabledTags::contains))
        }.map { it.slug }
    }
}

/** One of an app's tools (`connectors.tools`). [facet] is `read`, `write`, `destructive` or `unclassified`. */
data class HostedAppTool(
    val slug: String,
    val name: String,
    val description: String = "",
    val facet: String = "unclassified",
    val hints: List<String> = emptyList(),
    val deprecated: Boolean = false,
)

/** A sign-in Hermes runs for one app (`connectors.connect`, `connectors.operation.status`). */
data class HostedAppOperation(
    val id: String,
    val settled: Boolean,
    /** `pending`, `initiated` (waits on the browser), `connected`, `skipped`, `failed`, `expired` or `not_connected`. */
    val state: String,
    /** The page to open; a web address only. */
    val connectUrl: String?,
    val accountId: String?,
    val detail: String?,
) {
    val connected: Boolean get() = state == "connected"
    val over: Boolean get() = settled || state == "failed" || state == "expired"
}

enum class HostedAppState { Connected, Expired, Broken, Connecting, Available, Off, OffByOrganization, Unknown;
    companion object {
        /** An account's status, as Hermes Desktop maps it. */
        fun of(status: String): HostedAppState = when (status) {
            "active" -> Connected
            "expired", "inactive", "revoked" -> Expired
            "failed" -> Broken
            "pending" -> Connecting
            else -> Unknown
        }
    }
}

/** One app as the pages show it: the catalog's words, its accounts and the rules, joined. */
data class HostedApp(
    val slug: String,
    val title: String,
    val description: String,
    val category: String,
    val logo: String?,
    val state: HostedAppState,
    /** An account exists, whatever its state. */
    val connected: Boolean,
    val accounts: List<HostedAppAccount>,
    val disabledTools: List<String>,
    val statusReason: String?,
) {
    /** Listed at the top of the Connectors tab, not only in Browse Apps. */
    val isYours: Boolean get() = connected || state == HostedAppState.Off
    val needsReconnect: Boolean get() = state == HostedAppState.Expired || state == HostedAppState.Broken

    fun matches(query: String): Boolean = listOf(title, slug, category, description).any { it.contains(query.trim(), ignoreCase = true) }
}

data class HostedAppsSnapshot(
    /** Hosted apps are on for this Hermes. */
    val available: Boolean = true,
    val catalog: List<HostedAppEntry> = emptyList(),
    val statuses: List<HostedAppStatus> = emptyList(),
    val accounts: List<HostedAppAccount> = emptyList(),
    val policy: HostedAppPolicy? = null,
    /** Hermes couldn't read the rules: the switches only read, and no new account is signed in. */
    val rulesFailed: Boolean = false,
) {
    val apps: List<HostedApp> get() = (catalog.map { it.slug } + statuses.map { it.slug }).distinct().map(::app)

    fun app(slug: String): HostedApp {
        val entry = catalog.firstOrNull { it.slug == slug }
        val status = statuses.firstOrNull { it.slug == slug }
        val mine = accounts.filter { it.slug == slug && !it.retired }
            .sortedWith(compareByDescending(HostedAppAccount::active).thenByDescending(HostedAppAccount::createdAt))
        val account = mine.firstOrNull()
        val connected = account != null || status?.connected == true
        return HostedApp(
            slug = slug,
            title = entry?.name ?: ConnectionActivity.title(slug),
            description = entry?.description.orEmpty(),
            category = entry?.category.orEmpty(),
            logo = HostedApps.logoUrl(slug, entry?.logo),
            state = when {
                policy?.organizationLocks(slug) == true -> HostedAppState.OffByOrganization
                // An app's switch is this profile's, in the list; older Hermes kept it in the account's rules.
                policy?.member?.allows(slug) == false || status?.enabled == false -> HostedAppState.Off
                !connected -> HostedAppState.Available
                else -> HostedAppState.of(account?.status ?: status?.status ?: "active")
            },
            connected = connected,
            accounts = mine,
            disabledTools = if (policy != null) policy.member?.tools?.get(slug).orEmpty() else status?.disabledTools.orEmpty(),
            statusReason = account?.reason ?: status?.reason,
        )
    }
}

object HostedApps {
    private val accountName = Regex("[a-z0-9][a-z0-9-]{0,31}")

    /** Why [name] can't name an account among the app's, or null. */
    fun accountNameProblem(name: String, accounts: List<HostedAppAccount>, renaming: String? = null): String? = when {
        !accountName.matches(name) ->
            tr("Use lowercase letters, digits and dashes, up to 32, starting with a letter or digit.")
        accounts.any { it.alias == name && it.id != renaming } -> tr("Another account of this app already has that name.")
        else -> null
    }

    /** The catalog's logo, else the one Hermes Desktop draws for the app. */
    fun logoUrl(slug: String, catalogLogo: String? = null): String =
        catalogLogo?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
            ?: HttpUrl.Builder().scheme("https").host("logos.composio.dev").addPathSegment("api").addPathSegment(slug).build().toString()

    fun entry(row: JsonObject): HostedAppEntry? {
        val slug = row.text("slug") ?: return null
        return HostedAppEntry(
            slug, row.text("name") ?: ConnectionActivity.title(slug), row.text("description").orEmpty(),
            row.text("category").orEmpty(), row.text("logo_url"),
        )
    }

    fun status(row: JsonObject): HostedAppStatus? = HostedAppStatus(
        slug = row.text("connector") ?: return null,
        enabled = row.flag("enabled") ?: true,
        connected = row.flag("connected") ?: false,
        status = row.text("connection_status"),
        reason = row.text("status_reason"),
        disabledTools = row.texts("gateway_disabled_tools"),
    )

    fun account(row: JsonObject): HostedAppAccount? {
        val slug = row.text("connector") ?: return null
        return HostedAppAccount(
            id = row.text("connection_id") ?: return null,
            slug = slug,
            status = row.text("status") ?: "active",
            reason = row.text("status_reason"),
            label = row.text("label") ?: slug,
            alias = row.text("alias"),
            active = row.flag("active") ?: false,
            retired = row.flag("disabled") ?: false,
            createdAt = row.text("created_at").orEmpty(),
        )
    }

    fun tool(row: JsonObject): HostedAppTool? {
        val slug = row.text("slug") ?: return null
        return HostedAppTool(
            slug, row.text("name") ?: slug, row.text("description").orEmpty(), row.text("facet") ?: "unclassified",
            row.texts("hints"), row.flag("deprecated") ?: false,
        )
    }

    fun operation(answer: JsonObject): HostedAppOperation? {
        // The Apps page signs in to one app at a time.
        val target = answer.rows("targets")?.firstOrNull() ?: JsonObject(emptyMap())
        return HostedAppOperation(
            id = answer.text("op_id") ?: return null,
            settled = answer.flag("settled") ?: false,
            state = target.text("state") ?: "pending",
            connectUrl = target.text("connect_url")?.takeIf { it.toHttpUrlOrNull() != null },
            accountId = target.text("connection_id"),
            detail = target.text("detail"),
        )
    }

    /** Null when a layer can't be read: leaving it out would show an app the organization turned off as on. */
    fun policy(answer: JsonObject): HostedAppPolicy? {
        val layers = (answer["layers"] as? JsonArray ?: return null).map { layer ->
            layer as? JsonObject ?: return null
            layer.text("kind") to (rules(layer) ?: return null)
        }
        val (member, others) = layers.partition { (kind, _) -> kind == "member" }
        return HostedAppPolicy(member.firstOrNull()?.second, others.map { it.second })
    }

    private fun rules(layer: JsonObject): HostedAppPolicy.Rules? {
        val body = layer["body"] as? JsonObject ?: return null
        val tags = body["tags"] as? JsonObject
        val rules = HostedAppPolicy.Rules(
            revision = layer.text("revision").orEmpty(),
            tools = (body["tools"] as? JsonObject)?.let { tools -> tools.keys.associateWith(tools::texts) }.orEmpty(),
            enabledTags = tags?.texts("enable").orEmpty(),
            disabledTags = tags?.texts("disable").orEmpty(),
        )
        return when (body.text("mode")) {
            "unrestricted" -> rules
            "deny-all" -> rules.copy(allowed = emptyList())
            "allow" -> rules.copy(allowed = body.texts("connectors"))
            "deny" -> rules.copy(denied = body.texts("disabled_connectors"))
            else -> null
        }
    }
}

/** A call that didn't reach Hermes or got no answer; [message] says so on screen. */
class HostedAppsException(message: String) : IOException(message)

/**
 * The apps Hermes reaches through Nous Portal (`connectors.*`, iOS `HermesClient` "Hosted apps"), for one profile's own
 * account. Hermes and the Portal hold every sign-in; only names, states and rules come to the phone.
 *
 * @param scope the dashboard and profile this belongs to; [rpc] fails once another dashboard is in use.
 */
class HostedAppsApi(val scope: String, private val rpc: suspend (method: String, params: JsonObject) -> JsonElement) {

    /** Everything the pages show. When the rules can't be read, [keptRules] still show what the organization turned off. */
    suspend fun snapshot(keptRules: HostedAppPolicy?): HostedAppsSnapshot = coroutineScope {
        val list = try {
            call("connectors.list") { account() }
        } catch (e: RpcError) {
            if (e.code == METHOD_NOT_FOUND || e.reason == "CONNECTORS_UNAVAILABLE") return@coroutineScope HostedAppsSnapshot(available = false)
            throw e
        }
        if (list.flag("available") != true) return@coroutineScope HostedAppsSnapshot(available = false)
        val catalog = async { rows("connectors.catalog", "connectors").mapNotNull(HostedApps::entry) }
        val accounts = async { rows("connectors.accounts", "accounts").mapNotNull(HostedApps::account) }
        var rulesFailed = false
        val policy = try {
            policy()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Before the first app there may be no Nous account, and so no rules.
            val none = e is RpcError && (e.reason == "NEEDS_NOUS_AUTH" || e.code == METHOD_NOT_FOUND)
            rulesFailed = !none
            keptRules.takeIf { rulesFailed }
        }
        HostedAppsSnapshot(true, catalog.await(), list.rows("connectors").orEmpty().mapNotNull(HostedApps::status), accounts.await(), policy, rulesFailed)
    }

    suspend fun tools(slug: String, refresh: Boolean): List<HostedAppTool> =
        rows("connectors.tools", "tools") { put("slug", slug); put("refresh", refresh) }.mapNotNull(HostedApps::tool)

    suspend fun policy(): HostedAppPolicy = HostedApps.policy(call("connectors.policy.get")) ?: unreadable()

    /** Turns an app on or off for this profile, against the [revision] of the rules last read. */
    suspend fun setEnabled(slug: String, enabled: Boolean, revision: String) = setPolicy(revision) {
        put("type", "connector")
        put("connector", slug)
        put("enabled", enabled)
    }

    suspend fun setDisabledTools(slug: String, disabled: Collection<String>, revision: String) = setPolicy(revision) {
        put("type", "tools")
        put("connector", slug)
        putJsonArray("disabled_tools") { disabled.forEach { add(it) } }
    }

    /** Starts a sign-in: a new account, named [alias] beside others, or the account [repairing] again. */
    suspend fun connect(slug: String, alias: String?, repairing: String?): HostedAppOperation = operation("connectors.connect") {
        putJsonArray("connectors") { add(slug) }
        put("reconnect", repairing != null)
        if (repairing != null) put("connection_id", repairing) else if (alias != null) put("alias", alias)
    }

    suspend fun operation(id: String): HostedAppOperation = operation("connectors.operation.status") { put("op_id", id) }

    /** Back from the sign-in page: Hermes looks at the account now, not at its next look. */
    suspend fun wake(id: String) {
        call("connectors.operation.wake") { account(); put("op_id", id) }
    }

    /**
     * Gives up a sign-in, as Hermes Desktop's Stop waiting does: Hermes stops waiting, and the account it started goes.
     * How far it got is read first: a finished account stays, and so does [repairing], the one that was there before.
     */
    suspend fun stop(operation: HostedAppOperation, repairing: String?) {
        val fresh = try {
            operation(operation.id)
        } catch (_: RpcError) {
            null
        }
        call("connection.respond") {
            account()
            put("op_id", operation.id)
            putJsonObject("result") {
                putJsonArray("targets") {}
                put("settled_by", "continue")
            }
        }
        if (fresh == null || fresh.connected) return
        (fresh.accountId ?: operation.accountId)?.takeIf { it != repairing }?.let { removeAccount(it) }
    }

    suspend fun renameAccount(id: String, name: String): HostedAppAccount =
        HostedApps.account(call("connectors.accounts.rename") { put("connection_id", id); put("alias", name) }) ?: unreadable()

    suspend fun removeAccount(id: String) {
        call("connectors.accounts.remove") { put("connection_id", id) }
    }

    private suspend fun setPolicy(revision: String, change: JsonObjectBuilder.() -> Unit) {
        call("connectors.policy.set") {
            putJsonObject("change", change)
            put("expected_revision", revision)
        }
    }

    private suspend fun operation(method: String, params: JsonObjectBuilder.() -> Unit): HostedAppOperation =
        HostedApps.operation(call(method) { account(); params() }) ?: unreadable()

    private suspend fun rows(method: String, key: String, params: JsonObjectBuilder.() -> Unit = {}): List<JsonObject> =
        call(method, params).rows(key) ?: unreadable()

    private fun JsonObjectBuilder.account() = putJsonObject("owner") { put("type", "account") }

    private suspend fun call(method: String, params: JsonObjectBuilder.() -> Unit = {}): JsonObject = try {
        rpc(method, buildJsonObject(params)) as? JsonObject ?: unreadable()
    } catch (_: TimeoutCancellationException) {
        throw HostedAppsException(tr("Hermes didn't answer."))
    } catch (_: RpcSocketClosedException) {
        throw HostedAppsException(tr("That was interrupted before it finished. Try again."))
    }

    private fun unreadable(): Nothing = throw HostedAppsException(tr("The dashboard answered unexpectedly. Try again."))

    companion object {
        const val METHOD_NOT_FOUND = -32601

        /** Hermes forgets a sign-in as soon as it ends, connected or not. */
        const val UNKNOWN_OPERATION = 4004
    }
}

/** Hermes' word for why it refused a `connectors.*` call. */
val RpcError.reason: String? get() = (data as? JsonObject)?.text("reason")

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }

private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.texts(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

private fun JsonObject.rows(key: String): List<JsonObject>? = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>()
