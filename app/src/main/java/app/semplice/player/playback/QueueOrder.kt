package app.semplice.player.playback

/** Moving a selection treats it as a block and preserves playback-list order within the block. */
internal fun moveQueueGroup(order: List<String>, selected: Set<String>, grabbed: String, delta: Int): List<String> {
    if (delta == 0 || grabbed !in order) return order
    val moving = if (grabbed in selected) selected else setOf(grabbed)
    val first = order.indexOfFirst { it in moving }
    val group = order.filter { it in moving }
    val remainder = order.filterNot { it in moving }.toMutableList()
    val target = (first + delta).coerceIn(0, remainder.size)
    remainder.addAll(target, group)
    return remainder
}
