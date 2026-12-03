package app.semplice.player.library

import app.semplice.player.data.ListRank

internal fun <T> orderItems(items: List<T>, ranks: Map<String, ListRank>, order: TrackOrder,
    id: (T) -> String, name: (T) -> String): List<T> {
    val keys = items.associate { id(it) to alphabetSortKey(name(it)) }
    return items.sortedWith(compareByDescending<T> { ranks[id(it)]?.pinned == true }
        .thenBy { if (order == TrackOrder.CUSTOM) ranks[id(it)]?.position ?: Int.MAX_VALUE else 0 }
        .thenBy { keys[id(it)] }.thenBy(id))
}
