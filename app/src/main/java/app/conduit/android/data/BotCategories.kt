package app.conduit.android.data

import app.conduit.android.proto.BotCategoryTag
import app.conduit.android.proto.BotProfile
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One heading's bots: [name] is null for Other (iOS `BotCategorySection`). */
data class BotCategorySection<T>(val name: String?, val items: List<T>) {
    val id: String get() = name?.let(BotCategories::key) ?: BotCategories.OTHER_KEY
}

/**
 * Bot categories: folders the person makes for their bots, drawn as headings
 * on Bots Home (iOS `BotCategories`). Hermes Desktop keeps a bot's on the bot
 * itself, `sectionId` and `sectionName` in `ui_meta['hermes-bots']`, so a bot
 * filed in either app shows filed in the other. A category is its name, in
 * any case; bots in none come last, under Other.
 */
object BotCategories {
    const val ID_FIELD = "sectionId"
    const val NAME_FIELD = "sectionName"

    /** Other's key among the headings: no category's name can take it. */
    const val OTHER_KEY = "\u0001other"
    const val MAX_NAME_LENGTH = 40

    /** The name a category goes by, trimmed; null when blank. */
    fun clean(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() }?.let(::limited)

    /** At most [MAX_NAME_LENGTH] characters as people count them (iOS `prefix`), so an emoji is never cut in two. */
    fun limited(name: String): String {
        var end = 0
        repeat(MAX_NAME_LENGTH) { if (end < name.length) end = MiniAppParse.clusterEnd(name, end) }
        return name.substring(0, end)
    }

    /** Two names are one category in any case. */
    fun key(name: String): String = name.trim().lowercase()

    fun same(a: String?, b: String?): Boolean = when {
        a == null && b == null -> true
        a != null && b != null -> key(a) == key(b)
        else -> false
    }

    /** A bot's category from its `ui_meta['hermes-bots']`; a section with no name reads as Other. */
    fun tag(meta: JsonObject?): BotCategoryTag? {
        meta ?: return null
        val id = (meta[ID_FIELD] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val name = clean((meta[NAME_FIELD] as? JsonPrimitive)?.contentOrNull) ?: return null
        return BotCategoryTag(id, name)
    }

    /** The two `hermes-bots` fields for [tag]; null values delete them (iOS `BotCategories.patch`). */
    fun patch(tag: BotCategoryTag?): Map<String, JsonElement?> =
        mapOf(ID_FIELD to tag?.id?.let(::JsonPrimitive), NAME_FIELD to tag?.name?.let(::JsonPrimitive))

    /**
     * The patch Edit Bot and New Bot write for the Category the person left:
     * null when it is the bot's own already; the bot's id kept for a name it
     * already has in another case, else the host's id for it.
     */
    fun editPatch(current: BotCategoryTag?, to: String?, among: List<BotProfile>): Map<String, JsonElement?>? {
        val name = clean(to)
        if (current?.name == name) return null
        if (name == null) return patch(null)
        if (current != null && same(current.name, name)) return patch(BotCategoryTag(current.id, name))
        return patch(tag(name, among))
    }

    /**
     * The tag a bot on one host takes for [name]: the id another of that
     * host's bots already files that name under, else a new one in Hermes
     * Desktop's shape.
     */
    fun tag(name: String, among: List<BotProfile>, nowMillis: Long = System.currentTimeMillis()): BotCategoryTag {
        among.mapNotNull { it.category }.firstOrNull { same(it.name, name) }?.let { return BotCategoryTag(it.id, name) }
        return BotCategoryTag(newId(nowMillis), name)
    }

    /** `sec-<millis in base 36>-<5 random lowercase letters or digits>`. */
    fun newId(nowMillis: Long = System.currentTimeMillis(), random: kotlin.random.Random = kotlin.random.Random.Default): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val suffix = (0 until 5).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        return "sec-${nowMillis.toString(36)}-$suffix"
    }

    /** The category names Bots Home shows, first-seen order, for the editor's picker. */
    fun names(bots: List<BotProfile>): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (b in bots) b.category?.name?.let { seen.putIfAbsent(key(it), it) }
        return seen.values.toList()
    }

    /**
     * The headings for [items], in [order] (names it doesn't hold yet in the
     * order their first bot shows), each with its bots in the order they came,
     * Other last. Null when nothing is in a category: Bots Home then draws no
     * headings at all.
     */
    fun <T> sections(items: List<T>, order: BotOrder, category: (T) -> String?): List<BotCategorySection<T>>? {
        val names = ArrayList<String>()
        val buckets = HashMap<String, MutableList<T>>()
        val other = ArrayList<T>()
        for (item in items) {
            val name = clean(category(item))
            if (name == null) {
                other += item
                continue
            }
            val k = key(name)
            if (buckets[k] == null) names += name
            buckets.getOrPut(k) { ArrayList() } += item
        }
        if (names.isEmpty()) return null
        val sections = order.arrange(names) { it }
            .map { BotCategorySection(it, buckets[key(it)] ?: emptyList()) }
            .toMutableList()
        if (other.isNotEmpty()) sections += BotCategorySection(null, other)
        return sections
    }
}
