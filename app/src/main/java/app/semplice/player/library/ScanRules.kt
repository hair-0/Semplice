package app.semplice.player.library

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import app.semplice.player.data.ScanExclusion
import java.util.Locale
import kotlinx.serialization.json.Json

internal val presetExclusions = listOf("Notification", "Notifications", "Ringtones", "Alarms").map {
    ScanExclusion("preset:" + it.lowercase(Locale.ROOT), it)
}

internal fun effectiveExclusions(saved: List<ScanExclusion>): List<ScanExclusion> {
    val byKey = saved.associateBy { it.key }
    return presetExclusions.map { byKey[it.key] ?: it } + saved.filterNot { it.key.startsWith("preset:") }
}

internal fun excludedPath(path: String, segments: Set<String>): Boolean =
    path.split('/').any { it.trim().lowercase(Locale.ROOT) in segments }

internal class ScanRules(rules: List<ScanExclusion>, private val resolver: ContentResolver) {
    private val segments = effectiveExclusions(rules).filter { it.enabled && it.key.startsWith("preset:") }
        .mapTo(hashSetOf()) { it.key.removePrefix("preset:") }
    private val trees = rules.filter { it.enabled }.mapNotNull { rule ->
        treeKey(Uri.parse(rule.key))?.let { Triple(it.first, it.second, Uri.parse(rule.key)) }
    }

    private fun underExternalFolder(root: String, id: String): Boolean {
        val folder = externalStorageId(root.trimEnd('/')) ?: return false
        val path = externalStorageId(id) ?: return false
        val prefix = if (folder.substringAfter(':').isEmpty()) folder else "$folder/"
        return path.equals(folder, true) || path.startsWith(prefix, true)
    }

    fun blocks(path: String, authority: String? = null, ids: List<String> = emptyList(), document: Uri? = null): Boolean {
        if (excludedPath(path, segments)) return true
        val externalStorage = authority == EXTERNAL_STORAGE_DOCUMENTS
        if (externalStorage && ids.any { excludedPath(it.substringAfter(':', ""), segments) }) return true
        return trees.any { (provider, rootId, tree) ->
            provider == authority && (
                ids.any { it == rootId || (externalStorage && underExternalFolder(rootId, it)) } ||
                    (document != null && !externalStorage && (
                        runCatching { rootId in DocumentsContract.findDocumentPath(resolver, document)?.path.orEmpty() }
                            .getOrDefault(false) ||
                            runCatching { DocumentsContract.isChildDocument(resolver,
                                DocumentsContract.buildDocumentUriUsingTree(tree, rootId), document) }.getOrDefault(false)
                    ))
            )
        }
    }
}

internal fun ancestorIds(encoded: String): List<String> =
    if (encoded.isEmpty()) emptyList() else runCatching { Json.decodeFromString<List<String>>(encoded) }.getOrDefault(emptyList())
internal fun documentId(uri: Uri): String? = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()

internal class ExcludedAudio : IllegalArgumentException()
