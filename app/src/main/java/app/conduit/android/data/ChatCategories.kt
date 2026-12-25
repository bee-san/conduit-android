package app.conduit.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Chat categories: folders the person makes for their chats, drawn as headings
 * in the Chats list (iOS `ChatCategories`). A category is its name, in any
 * case, as a bot's is ([BotCategories]), and exists while a chat is in it.
 *
 * Hermes has no field for it on a chat, so the filing is kept beside the chats
 * as `chats.categories`, one value for every profile of a dashboard, which
 * Conduit for iOS and desktop read and write too:
 *
 * ```
 * {"order": ["Work", "Home"], "chats": {"default": {"<pin id>": "Work"}}}
 * ```
 *
 * A chat is named by its pin id, the root of its compaction lineage, so a
 * compacted chat stays filed.
 */
class ChatCategories(
    /** The headings' order, by name. */
    val order: BotOrder = BotOrder(),
    chats: Map<String, Map<String, String>> = emptyMap(),
) {
    /** Profile to pin id to category name. */
    val chats: Map<String, Map<String, String>> = chats.filterValues { it.isNotEmpty() }

    val isEmpty: Boolean get() = chats.isEmpty() && order.isEmpty

    /** The value kept and synced; null when nothing is filed or ordered. */
    fun toJson(): JsonObject? {
        if (isEmpty) return null
        return JsonObject(
            mapOf(
                "order" to JsonArray(order.names.map(::JsonPrimitive)),
                "chats" to JsonObject(chats.mapValues { (_, filed) -> JsonObject(filed.mapValues { JsonPrimitive(it.value) }) }),
            ),
        )
    }

    /** The key [profile]'s chats are kept under: the one that names it in any case, else its own. */
    private fun profileKey(profile: String): String =
        if (profile in chats) profile else chats.keys.firstOrNull { sameProfile(it, profile) } ?: profile

    /** The category of the chat known by any of [ids]. */
    fun name(ids: Set<String>, profile: String): String? {
        val filed = chats[profileKey(profile)] ?: return null
        return ids.firstNotNullOfOrNull { filed[it] }
    }

    /** With a chat filed under [name] (null: taken out), by its [pinId] alone. */
    fun filing(ids: Set<String>, pinId: String, profile: String, name: String?): ChatCategories {
        val key = profileKey(profile)
        val filed = chats[key].orEmpty() - ids - pinId
        val clean = BotCategories.clean(name)
        return ChatCategories(order, chats + (key to if (clean == null) filed else filed + (pinId to clean)))
    }

    /** Every category a chat is in, in the headings' order; names the order doesn't hold come last, by name. */
    val names: List<String>
        get() = order.arrange(
            chats.values.flatMap { it.values }
                .sortedWith(String.CASE_INSENSITIVE_ORDER.then(naturalOrder()))
                .distinctBy(BotCategories::key),
        ) { it }

    /** With [name] moved one place ([step] -1 or 1) among the [shown] headings. */
    fun moving(name: String, step: Int, shown: List<String>): ChatCategories =
        ChatCategories(BotCategoryOps.moving(order, name, step, shown), chats)

    /**
     * With [old] renamed to [new] on every chat it holds, in every profile, or
     * deleted (null). A renamed heading keeps its place; one given another's
     * name joins it.
     */
    fun refiling(old: String, new: String?): ChatCategories {
        val name = BotCategories.clean(new)
        val refiled = chats.mapValues { (_, filed) ->
            if (name == null) filed.filterValues { !BotCategories.same(it, old) }
            else filed.mapValues { (_, was) -> if (BotCategories.same(was, old)) name else was }
        }
        val names = if (name == null) BotOrder(order.names.filterNot { BotCategories.same(it, old) })
        else BotCategoryOps.renaming(order, old, name)
        return ChatCategories(names, refiled)
    }

    /** Without a deleted profile's chats. */
    fun forgetting(profile: String): ChatCategories =
        ChatCategories(order, chats.filterKeys { !sameProfile(it, profile) })

    override fun equals(other: Any?): Boolean = other is ChatCategories && other.order == order && other.chats == chats
    override fun hashCode(): Int = 31 * order.hashCode() + chats.hashCode()
    override fun toString(): String = "ChatCategories(${toJson()})"

    companion object {
        const val SYNC_KEY = "chats.categories"

        private fun sameProfile(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

        /** From a kept or synced value; blank names and anything malformed are dropped. */
        fun parse(value: JsonElement?): ChatCategories {
            val source = value as? JsonObject ?: return ChatCategories()
            fun name(element: JsonElement?) = BotCategories.clean((element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull)
            val chats = (source["chats"] as? JsonObject).orEmpty()
                .filterKeys { it.isNotEmpty() }
                .mapValues { (_, filed) ->
                    val named = LinkedHashMap<String, String>()
                    (filed as? JsonObject).orEmpty().forEach { (id, category) ->
                        if (id.isNotEmpty()) name(category)?.let { named[id] = it }
                    }
                    named
                }
            return ChatCategories(BotOrder((source["order"] as? JsonArray).orEmpty().mapNotNull(::name)), chats)
        }

        /**
         * This phone's changes since [base], the copy it last agreed on with
         * the host, laid over [host]'s copy now. A chat filed, moved or taken
         * out here keeps that; every other chat is as the host has it, so
         * filings made on another device stay (iOS `ChatCategories.merging`).
         */
        fun merging(local: ChatCategories, base: ChatCategories, host: ChatCategories): ChatCategories {
            val merged = LinkedHashMap(host.chats)
            // One profile spelled two ways is merged once.
            fun filed(from: ChatCategories, profile: String): Map<String, String> =
                from.chats.filterKeys { sameProfile(it, profile) }.values.fold(emptyMap()) { all, more -> all + more }
            (local.chats.keys + base.chats.keys).distinctBy { it.trim().lowercase() }.forEach { profile ->
                val mine = filed(local, profile)
                val was = filed(base, profile)
                val key = host.profileKey(profile)
                val chats = LinkedHashMap(merged[key].orEmpty())
                (mine.keys + was.keys).filter { mine[it] != was[it] }.forEach { id ->
                    val name = mine[id]
                    if (name == null) chats.remove(id) else chats[id] = name
                }
                merged[key] = chats
            }
            return ChatCategories(if (local.order != base.order) local.order else host.order, merged)
        }
    }
}

/**
 * The Chats list's day sections around the category headings, once a chat is
 * filed (iOS `ChatListSection.categorized`): today's chats come first, filed
 * or not, so the list opens on what just happened. The older filed ones go
 * under their headings, and the older ones in no category stay in their day
 * sections below. [D] names a day.
 */
data class CategorizedChats<D, T>(
    val above: List<Pair<D, List<T>>>,
    val headings: List<BotCategorySection<T>>,
    val below: List<Pair<D, List<T>>>,
) {
    companion object {
        /** How many of a heading's chats are listed until Show more (iOS `AllProfilesChats.groupPreviewCount`). */
        const val PREVIEW_COUNT = 5

        /** [days], newest first, split up; as they were when nothing is filed. */
        fun <D, T> of(
            days: List<Pair<D, List<T>>>,
            categories: ChatCategories,
            isToday: (D) -> Boolean,
            category: (T) -> String?,
        ): CategorizedChats<D, T> {
            if (categories.chats.isEmpty()) return CategorizedChats(days, emptyList(), emptyList())
            val (today, older) = days.partition { isToday(it.first) }
            return CategorizedChats(
                above = today,
                headings = BotCategories.sections(older.flatMap { it.second }, categories.order, category)
                    .orEmpty().filter { it.name != null },
                below = older.map { (day, rows) -> day to rows.filter { category(it) == null } }
                    .filter { it.second.isNotEmpty() },
            )
        }
    }
}
