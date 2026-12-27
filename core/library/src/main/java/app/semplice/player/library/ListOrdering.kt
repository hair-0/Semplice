package app.semplice.player.library

import app.semplice.player.data.ListRank

internal data class OrderedItems<T>(val entries: List<T>, val alphabet: Map<String, Int> = emptyMap())

private data class SortRow<T>(val item: T, val id: String, val title: String, val rank: ListRank?)

/** Compute each locale-dependent key once. The rail and the rows use the same sorted snapshot. */
internal fun <T> orderItems(items: List<T>, ranks: Map<String, ListRank>, order: TrackOrder,
    id: (T) -> String, name: (T) -> String, checkActive: () -> Unit = {}): OrderedItems<T> {
    if (order == TrackOrder.RECENT) {
        // The download history arrives newest first, including ties in the same second.
        return OrderedItems(items.sortedByDescending { ranks[id(it)]?.pinned == true })
    }
    val rows = items.map { item ->
        checkActive()
        val key = id(item)
        SortRow(item, key, alphabetSortKey(name(item)), ranks[key])
    }.sortedWith(compareByDescending<SortRow<T>> { it.rank?.pinned == true }
        .thenBy { if (order == TrackOrder.CUSTOM) it.rank?.position ?: Int.MAX_VALUE else 0 }
        .thenBy { it.title }.thenBy { it.id })
    val alphabet = linkedMapOf<String, Int>()
    val entries = rows.mapIndexed { index, row ->
        if (order == TrackOrder.TITLE && row.rank?.pinned != true) {
            val letter = row.title.first().let { if (it == '~') "#" else it.toString() }
            alphabet.putIfAbsent(letter, index)
        }
        row.item
    }
    return OrderedItems(entries, alphabet)
}
