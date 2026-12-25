package app.conduit.android.ui.theme

/**
 * The tab bar's order and which tabs it shows (Settings > Appearance > Tabs),
 * with iOS `V2TabLayout`'s rules. The first tab shown is the one Conduit opens
 * on. Kept on this device.
 */
data class V2TabLayout(val order: List<V2Tab>, val hidden: Set<V2Tab>) {

    /** The tabs the bar lists, in order. */
    val shown: List<V2Tab> get() = order.filterNot { it in hidden }

    /** The first tab shown that this dashboard has. */
    fun first(without: Set<V2Tab> = emptySet()): V2Tab = shown.firstOrNull { it !in without } ?: V2Tab.CHATS

    /**
     * The bar's tabs while [selected] is showing: a hidden one, or one this
     * dashboard lacks, stands in its place until the reader leaves it.
     */
    fun bar(selected: V2Tab, without: Set<V2Tab> = emptySet()): List<V2Tab> =
        order.filter { (it !in hidden && it !in without) || it == selected }

    /** The bar as nobody has changed it, wherever the hidden pages wait. */
    val isStandard: Boolean get() = shown == V2Tab.standardOrder

    fun canHide(tab: V2Tab): Boolean = tab !in V2Tab.alwaysShown

    /**
     * Whether [tab]'s switch can be flipped: a hidden tab goes on only when the
     * bar has room and this dashboard has the page; a shown one comes off anywhere.
     */
    fun canSwitch(tab: V2Tab, without: Set<V2Tab> = emptySet()): Boolean =
        canHide(tab) && (tab !in hidden || (shown.size < V2Tab.MAX_SHOWN && tab !in without))

    fun withShown(tab: V2Tab, show: Boolean): V2TabLayout = when {
        !show && canHide(tab) -> copy(hidden = hidden + tab)
        show && shown.size < V2Tab.MAX_SHOWN -> copy(hidden = hidden - tab)
        else -> this
    }

    /** [tab] one place earlier (-1) or later (+1). */
    fun moved(tab: V2Tab, by: Int): V2TabLayout {
        val from = order.indexOf(tab)
        val to = from + by
        if (from < 0 || to !in order.indices) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Every tab's token in order, a hidden one written with a leading "-" (iOS `conduit.v2.tabs`). */
    val stored: String get() = order.joinToString(",") { if (it in hidden) "-${it.token}" else it.token }

    companion object {
        val standard: V2TabLayout = parse(null)

        /**
         * Reads a stored list, forgiving anything odd in it: unknown names are
         * dropped, a name twice counts once, a tab that can't be hidden isn't, a
         * standard tab the list leaves out is shown, an optional one is hidden,
         * and tabs past the most the bar shows are hidden from the end.
         */
        fun parse(stored: String?): V2TabLayout {
            val order = mutableListOf<V2Tab>()
            val hidden = mutableSetOf<V2Tab>()
            for (word in stored.orEmpty().split(',')) {
                val token = word.trim()
                val tab = V2Tab.fromToken(token.removePrefix("-")) ?: continue
                if (tab in order) continue
                order += tab
                if (token.startsWith("-") && tab !in V2Tab.alwaysShown) hidden += tab
            }
            for (tab in V2Tab.standardOrder) if (tab !in order) order += tab
            for (tab in V2Tab.optional) {
                if (tab in order) continue
                order.add(if (order.last() == V2Tab.SETTINGS) order.lastIndex else order.size, tab)
                hidden += tab
            }
            for (tab in order.asReversed()) {
                if (order.size - hidden.size <= V2Tab.MAX_SHOWN) break
                if (tab !in V2Tab.alwaysShown) hidden += tab
            }
            return V2TabLayout(order, hidden)
        }
    }
}
