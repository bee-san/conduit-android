package app.conduit.android.data

import app.conduit.android.net.BoundDestinationChangedException
import app.conduit.android.net.DashboardHttpException
import app.conduit.android.push.DashboardRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/*
 * Inbox feeds (notifier capability `feeds`): the streams a user's own scripts and services post
 * reports to. Port of iOS `Feeds.swift`. A feed's sender token never enters these models.
 */

enum class FeedSeverity(val wire: String) {
    INFO("info"), WARNING("warning"), CRITICAL("critical");

    val title: String
        get() = when (this) {
            INFO -> tr("Info")
            WARNING -> tr("Warning")
            CRITICAL -> tr("Critical")
        }

    companion object {
        fun of(wire: String?): FeedSeverity? = entries.firstOrNull { it.wire == wire }
    }
}

/** How a feed's new reports reach the phone. A critical one notifies on a [BADGE] feed too. */
enum class FeedPush(val wire: String) {
    OFF("off"), BADGE("badge"), NOTIFY("notify"), TIME_SENSITIVE("time-sensitive");

    val title: String
        get() = when (this) {
            OFF -> tr("Off")
            BADGE -> tr("Badge only")
            NOTIFY -> tr("Notify")
            TIME_SENSITIVE -> tr("Time-sensitive")
        }

    companion object {
        fun of(wire: String?): FeedPush = entries.firstOrNull { it.wire == wire } ?: BADGE
    }
}

data class FeedLink(val title: String, val url: String)

data class Feed(
    val id: String,
    val name: String,
    val group: String = "",
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val push: FeedPush = FeedPush.BADGE,
    /** How many days the host keeps a report. */
    val keepDays: Int = 30,
    /** Where senders post, below the listener's address; null when the listener can't reach this profile. */
    val path: String? = null,
    /** After a rotate that kept the old token: when it stops working. */
    val oldTokenUntil: Double? = null,
    val unread: Int = 0,
    val criticalUnread: Int = 0,
    val latestTitle: String? = null,
    val latestAt: Double? = null,
) {
    /** How hard a new report interrupts, as the notifier's own pushes do; null for not at all. */
    fun pushLevel(severity: FeedSeverity): String? = when {
        muted || push == FeedPush.OFF -> null
        push == FeedPush.TIME_SENSITIVE -> "time-sensitive"
        push == FeedPush.NOTIFY || severity == FeedSeverity.CRITICAL -> "active"
        else -> null
    }

    companion object {
        private val ID = Regex("f_[0-9a-f]{12}")

        fun isId(id: String?): Boolean = id != null && ID.matches(id)

        fun parse(raw: JsonObject): Feed? {
            val id = raw.string("id")?.takeIf(::isId) ?: return null
            val latest = raw["latest"] as? JsonObject
            return Feed(
                id = id,
                name = raw.string("name") ?: return null,
                group = raw.string("group").orEmpty().trim(),
                pinned = raw.flag("pinned"),
                muted = raw.flag("muted"),
                push = FeedPush.of(raw.string("push")),
                keepDays = raw.int("keep_days") ?: 30,
                path = raw.string("path"),
                oldTokenUntil = raw.number("old_token_until"),
                unread = raw.int("unread") ?: 0,
                criticalUnread = raw.int("critical_unread") ?: 0,
                latestTitle = latest?.string("title"),
                latestAt = latest?.number("at"),
            )
        }
    }
}

/** The one listener on the Hermes host that takes every feed's reports. */
data class FeedListener(
    val enabled: Boolean = false,
    val port: Int = 8650,
    /** auto, local or network. */
    val bind: String = "auto",
    /** The address it binds. */
    val host: String = "127.0.0.1",
    /** listening, taken (another program has the port) or off. */
    val state: String = "off",
) {
    val listening: Boolean get() = enabled && state == "listening"

    /** Only programs on the Hermes host itself can reach it. */
    val hostOnly: Boolean get() = host in setOf("127.0.0.1", "localhost", "::1")

    /** Where a sender posts: this host's loopback, or the dashboard's host when every interface listens. */
    fun address(path: String, dashboardUrl: String?): String {
        val name = when {
            hostOnly -> "127.0.0.1"
            host == "0.0.0.0" || host == "::" ->
                dashboardUrl?.toHttpUrlOrNull()?.host ?: "127.0.0.1"
            else -> host
        }.removeSurrounding("[", "]")
        return "http://${if (':' in name) "[$name]" else name}:$port$path"
    }

    companion object {
        val PORTS = 1024..65535

        fun parse(raw: JsonObject?): FeedListener? = raw?.let {
            FeedListener(
                enabled = it.flag("enabled"),
                port = it.int("port") ?: return null,
                bind = it.string("bind") ?: "auto",
                host = it.string("host") ?: "127.0.0.1",
                state = it.string("state") ?: "off",
            )
        }
    }
}

/** What one profile's `GET /feeds` answers. */
data class FeedsListing(val feeds: List<Feed>, val listener: FeedListener?)

/** A line for a terminal or script that posts one report. */
fun feedTestCommand(address: String, token: String): String =
    "curl -H \"Authorization: Bearer $token\" -H \"Content-Type: application/json\" " +
        "-d '{\"title\": \"Hello from my script\", \"severity\": \"info\"}' '$address'"

data class FeedReport(
    val id: String,
    val feedId: String,
    val feedName: String,
    /** Epoch seconds, as the host files it. */
    val at: Double,
    val title: String,
    /** Markdown from outside Conduit; draw it with `ReportMarkdown` only. */
    val body: String,
    val severity: FeedSeverity,
    val links: List<FeedLink>,
    val read: Boolean,
) {
    /** A list keeps the body's first line of words, still Markdown, not up to 64K for every row. */
    fun forList(): FeedReport = copy(
        body = body.take(EXCERPT_SOURCE).lineSequence().map { it.trim() }
            .firstOrNull { line -> !line.startsWith("```") && line.any(Char::isLetterOrDigit) }.orEmpty()
            .let { if (it.length > EXCERPT) it.take(EXCERPT) + "..." else it },
    )

    companion object {
        private val ID = Regex("r_[0-9a-f]{16}")
        private const val EXCERPT = 200
        private const val EXCERPT_SOURCE = 600

        fun isId(id: String?): Boolean = id != null && ID.matches(id)

        fun parse(raw: JsonObject): FeedReport? = FeedReport(
            id = raw.string("id")?.takeIf(::isId) ?: return null,
            feedId = raw.string("feed")?.takeIf(Feed::isId) ?: return null,
            feedName = raw.string("feed_name").orEmpty(),
            at = raw.number("at") ?: 0.0,
            title = raw.string("title") ?: return null,
            body = raw.string("body").orEmpty(),
            severity = FeedSeverity.of(raw.string("severity")) ?: FeedSeverity.INFO,
            links = (raw["links"] as? JsonArray).orEmpty().mapNotNull { link ->
                val url = (link as? JsonObject)?.string("url")?.takeIf(::isWebLink) ?: return@mapNotNull null
                FeedLink(link.string("title")?.ifBlank { null } ?: url, url)
            },
            read = raw.flag("read"),
        )
    }
}

/** Only the web: a sender's link never opens another app's scheme. */
fun isWebLink(url: String): Boolean = url.toHttpUrlOrNull() != null

/** A page of reports, newest first, and the cursor for the next. */
data class FeedReportsPage(val reports: List<FeedReport>, val next: String?)

/** What a report list asks for; [feed] null reads every feed of the profile but its muted ones. */
data class FeedReportsFilter(
    val feed: String? = null,
    val unread: Boolean = false,
    val severity: FeedSeverity? = null,
    val query: String = "",
)

/** The host has no such feed or report, any more or ever (404, 410). */
class FeedGoneException : IOException("gone")

/** An answer this version of the app can't use. */
class FeedUnreadableException : IOException("unreadable")

/** The host may or may not have made the feed: its answer was lost, and looking didn't settle it. */
class FeedUncertainException : IOException("uncertain")

/** The notifier's `/feeds` routes. [request] is already bound to one dashboard sign-in. */
class FeedsApi(private val request: DashboardRequest) {

    suspend fun list(profile: String): FeedsListing {
        val answer = send("GET", profile)
        return FeedsListing(rows(answer).mapNotNull(Feed::parse), FeedListener.parse(answer["listener"] as? JsonObject))
    }

    /** The feed's sender token, read when the user copies it and kept nowhere else, and the listener as it is now. */
    suspend fun token(profile: String, id: String): Pair<String, FeedListener?> {
        val answer = send("GET", profile)
        val token = rows(answer).firstOrNull { it.string("id") == id }?.string("token") ?: throw FeedGoneException()
        return token to FeedListener.parse(answer["listener"] as? JsonObject)
    }

    suspend fun create(profile: String, name: String, push: FeedPush): Feed =
        feed(send("POST", profile, body = buildJsonObject { put("name", name); put("push", push.wire) }))

    /** Changes only the fields named: name, group, pinned, muted, push, keep_days. */
    suspend fun update(profile: String, id: String, changes: JsonObject): Feed =
        feed(send("PATCH", profile, "/$id", body = changes))

    /** A new sender token. The old one stops at once, or with [keepOld] a day later. */
    suspend fun rotate(profile: String, id: String, keepOld: Boolean): Feed =
        feed(send("POST", profile, "/$id/rotate", body = buildJsonObject { put("keep_old", keepOld) }))

    /** The feed and all its reports. One already gone is as good as deleted. */
    suspend fun delete(profile: String, id: String) {
        try { send("DELETE", profile, "/$id") } catch (_: FeedGoneException) {}
    }

    /** enabled, bind or port, for every feed on the host; the plugin takes it from the host's owner only. */
    suspend fun saveListener(profile: String, changes: JsonObject) {
        send("PUT", profile, "/listener", body = changes)
    }

    private fun rows(answer: JsonObject): List<JsonObject> =
        (answer["feeds"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: throw FeedUnreadableException()

    private fun feed(answer: JsonObject): Feed =
        (answer["feed"] as? JsonObject)?.let(Feed::parse) ?: throw FeedUnreadableException()

    suspend fun reports(
        profile: String,
        filter: FeedReportsFilter,
        before: String? = null,
        limit: Int = PAGE,
    ): FeedReportsPage {
        val answer = send(
            "GET", profile, "/reports",
            query = buildList {
                add("limit" to "$limit")
                if (filter.feed != null) add("feed" to filter.feed) else add("unmuted" to "true")
                if (filter.unread) add("unread" to "true")
                filter.severity?.let { add("severity" to it.wire) }
                if (filter.query.isNotBlank()) add("q" to filter.query.trim())
                before?.let { add("before" to it) }
            },
        )
        val rows = answer["reports"] as? JsonArray ?: throw FeedUnreadableException()
        return FeedReportsPage(
            reports = rows.mapNotNull { (it as? JsonObject)?.let(FeedReport::parse)?.forList() },
            next = answer.string("next"),
        )
    }

    suspend fun report(profile: String, id: String): FeedReport =
        (send("GET", profile, "/reports/$id")["report"] as? JsonObject)?.let(FeedReport::parse)
            ?: throw FeedUnreadableException()

    suspend fun mark(profile: String, id: String, read: Boolean) {
        send("POST", profile, "/reports/mark", body = buildJsonObject {
            putJsonArray("ids") { add(id) }
            put("read", read)
        })
    }

    /** Marks read what was filed up to [upTo]; [feed] null covers every feed but the muted ones. */
    suspend fun readAll(profile: String, feed: String?, upTo: Double) {
        send("POST", profile, "/reports/read-all", body = buildJsonObject {
            put("up_to", upTo)
            if (feed != null) put("feed", feed) else put("unmuted", true)
        })
    }

    private suspend fun send(
        method: String,
        profile: String,
        path: String = "",
        query: List<Pair<String, String>> = emptyList(),
        body: JsonObject? = null,
    ): JsonObject = try {
        request.request(method, PATH + path, profile, query, body)
    } catch (e: DashboardHttpException) {
        throw if (e.status == 404 || e.status == 410) FeedGoneException() else e
    }

    companion object {
        const val PATH = "${NotifierPluginCapabilities.CONDUIT_PUSH_PREFIX}feeds"
        const val PAGE = 50
    }
}

/** What went wrong, in words for the screen. */
fun feedErrorText(error: Throwable): String = when (error) {
    is FeedGoneException -> tr("This feed is gone from its host.")
    is FeedUncertainException -> tr("Hermes didn't answer, so the feed may exist already. Look in the Inbox before you make it again.")
    is FeedUnreadableException -> tr("The host's answer couldn't be read. Update the Conduit plugin and try again.")
    is BoundDestinationChangedException -> tr("These feeds are on another dashboard. Open that dashboard in Settings, then try again.")
    // The plugin's own refusals ("A profile keeps at most 50 feeds") read better than a guess from the status.
    is DashboardHttpException -> if (error.status == 409) error.detail else error.userMessage
    else -> tr(DashboardHttpException.NETWORK_MESSAGE)
}

/** One profile's feeds. [label] names the profile, and is null for the one in use. */
data class FeedSource(val profile: String, val label: String? = null)

/** A feed with the profile that keeps it: two profiles may each have a "Backups". */
data class FeedRow(val source: FeedSource, val feed: Feed) {
    val key: String get() = "${source.profile}|${feed.id}"
}

/** A report in a list, with its profile. */
data class FeedReportRow(val profile: String, val report: FeedReport) {
    val key: String get() = "$profile|${report.id}"
}

data class FeedSections(
    val pinned: List<FeedRow>,
    val groups: List<Pair<String, List<FeedRow>>>,
    val loose: List<FeedRow>,
    val muted: List<FeedRow>,
)

object FeedLists {
    private val order = compareByDescending<FeedRow> { it.feed.unread > 0 }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.feed.name }
        .thenBy { it.key }

    /**
     * Pinned feeds, each group (any casing, any profile), the ungrouped, then the muted. A list
     * the reader arranged in [arranged] keeps their order; muted feeds are never arranged.
     */
    fun sections(rows: List<FeedRow>, arranged: FeedOrder = FeedOrder()): FeedSections {
        val (muted, active) = rows.sortedWith(order).partition { it.feed.muted }
        val (pinned, rest) = active.partition { it.feed.pinned }
        val (loose, grouped) = rest.partition { it.feed.group.isEmpty() }
        val groups = grouped.groupBy { it.feed.group.lowercase() }
            .map { (folder, inside) -> inside.first().feed.group to arrange(inside, arranged.inside[folder]) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
        return FeedSections(
            pinned = arrange(pinned, arranged.pinned),
            groups = FeedOrder.arrange(groups, arranged.folders) { it.first.lowercase() },
            loose = arrange(loose, arranged.inside[FeedOrder.LOOSE]),
            muted = muted,
        )
    }

    private fun arrange(rows: List<FeedRow>, saved: List<String>?) =
        FeedOrder.arrange(rows, saved.orEmpty()) { it.key }

    /** Whether any list has two entries to put in order. */
    fun canReorder(sections: FeedSections): Boolean =
        sections.pinned.size > 1 || sections.loose.size > 1 || sections.groups.size > 1 || sections.groups.any { it.second.size > 1 }

    /** The search over feed names, their groups and their profile's name. */
    fun matching(rows: List<FeedRow>, query: String): List<FeedRow> {
        val words = query.trim()
        return rows.filter { row ->
            listOfNotNull(row.feed.name, row.feed.group, row.source.label).any { it.contains(words, ignoreCase = true) }
        }
    }

    private fun oldest(rows: List<FeedReportRow>, profile: String): Double? =
        rows.filter { it.profile == profile }.minOfOrNull { it.report.at }

    /**
     * What a list over several profiles may show: a profile with more pages hides nothing older
     * than its oldest report read, so another profile's older ones wait for its next page.
     */
    fun shown(loaded: List<FeedReportRow>, cursors: Map<String, String>): List<FeedReportRow> {
        val floor = cursors.keys.mapNotNull { oldest(loaded, it) }.maxOrNull() ?: return loaded
        return loaded.filter { it.report.at >= floor }
    }

    /** The profiles to page next: those holding the list at its floor, and any with no row yet. */
    fun profilesToPage(loaded: List<FeedReportRow>, cursors: Map<String, String>): List<String> {
        val floors = cursors.keys.associateWith { oldest(loaded, it) }
        val floor = floors.values.filterNotNull().maxOrNull()
        return cursors.keys.filter { floors[it] == null || floors[it] == floor }
    }

    fun merged(rows: List<FeedReportRow>): List<FeedReportRow> = rows.distinctBy { it.key }
        .sortedWith(compareByDescending<FeedReportRow> { it.report.at }.thenByDescending { it.report.id })
}

/**
 * The words Ask Hermes puts in a new chat's composer (iOS `feedReportPrompt`): which feed, then the
 * report as its sender wrote it. The user adds to them and sends them.
 */
fun feedReportPrompt(report: FeedReport): String = buildString {
    appendLine(trf("About this report from my %s feed:", report.feedName))
    appendLine()
    appendLine("${report.title} (${report.severity.title})")
    val body = report.body.trim()
    if (body.isNotEmpty()) appendLine().appendLine(body.take(PROMPT_BODY_CHARS))
    report.links.forEach { appendLine(if (it.title == it.url) it.url else "${it.title}: ${it.url}") }
}

private const val PROMPT_BODY_CHARS = 4_000

private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
private fun JsonObject.string(key: String): String? = primitive(key)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.flag(key: String): Boolean = primitive(key)?.booleanOrNull == true
private fun JsonObject.int(key: String): Int? = primitive(key)?.intOrNull
private fun JsonObject.number(key: String): Double? = primitive(key)?.doubleOrNull
