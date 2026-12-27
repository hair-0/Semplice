package app.semplice.player.data

import app.semplice.player.playback.planQueue
import app.semplice.player.playback.validate
import app.semplice.player.plugins.onlineMediaId
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

internal data class RestoredQueue(val queue: QueueSet, val members: List<QueueMember>)

internal fun QueueSet.remap(
    members: List<QueueMember>,
    ids: Map<String, String>,
    targetId: String = UUID.randomUUID().toString(),
): RestoredQueue? {
    // A queue is positional. Repeated tracks remain separate, even if the current occurrence was removed.
    val mapping = members.mapNotNull { m ->
        val next = ids[m.mediaId] ?: m.mediaId.takeIf { onlineMediaId(it) != null }
        next?.let { m.mediaId to it }
    }.toMap()
    val plan = planQueue(this, members, mapping.keys) ?: return null
    val next = copy(id = targetId, current = plan.current, atMs = plan.atMs)
    val ranks = IntArray(plan.order.size)
    plan.order.forEachIndexed { rank, position -> ranks[position] = rank }
    val entries = plan.positions.mapIndexed { i, before ->
        val old = members[before]
        old.copy(owner = next.id, position = i, mediaId = mapping.getValue(old.mediaId), playOrder = ranks[i])
    }
    next.validate(entries)
    return RestoredQueue(next, entries)
}

internal fun uniqueArchiveName(raw: String, used: MutableSet<String>, limit: Int = 100): String {
    val base = raw.trim().take(limit)
    require(base.isNotEmpty())
    if (used.add(base)) return base
    var n = 2
    while (true) {
        val suffix = " (${n++})"
        val candidate = base.take(limit - suffix.length).trimEnd() + suffix
        if (used.add(candidate)) return candidate
    }
}

internal fun validateCollections(rules: List<SmartRule>, queues: List<QueueSet>) {
    require(rules.size <= 1_000 && rules.distinctBy { it.id }.size == rules.size)
    require(queues.size <= 1_000 && queues.distinctBy { it.id }.size == queues.size)
    rules.forEach { it.validate() }
}

internal suspend fun ZipOutputStream.writeQueues(queues: List<QueueSet>, dao: FeatureDao) {
    for ((index, saved) in queues.withIndex()) {
        val members = dao.members(saved.id)
        saved.validate(members)
        entry("queue-$index.jsonl") { stream ->
            for (member in members) {
                currentCoroutineContext().ensureActive()
                stream.write((Json.encodeToString(member) + "\n").encodeToByteArray())
            }
        }
    }
}

internal suspend fun ZipFile.queueMembers(index: Int, saved: QueueSet): List<QueueMember> {
    val members = ArrayList<QueueMember>()
    rows("queue-$index.jsonl") {
        require(members.size < 50_000)
        members.add(Json.decodeFromString<QueueMember>(it))
    }
    saved.validate(members)
    return members
}

internal suspend fun FeatureDao.restoreCollections(
    zip: ZipFile,
    rules: List<SmartRule>,
    queues: List<QueueSet>,
    mapping: Map<String, String>,
) {
    if (rules.isNotEmpty()) {
        val names = smartRules().first().mapTo(hashSetOf()) { it.name }
        for (rule in rules) {
            saveRule(rule.copy(id = UUID.randomUUID().toString(), name = uniqueArchiveName(rule.name, names)))
        }
    }
    if (queues.isNotEmpty()) {
        val names = queues().first().mapTo(hashSetOf()) { it.title }
        for ((index, saved) in queues.withIndex()) {
            val next = saved.remap(zip.queueMembers(index, saved), mapping) ?: continue
            saveQueue(next.queue.copy(title = uniqueArchiveName(next.queue.title, names)))
            next.members.chunked(500).forEach { addMembers(it) }
        }
    }
}
