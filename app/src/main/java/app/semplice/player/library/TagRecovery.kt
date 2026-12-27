package app.semplice.player.library

import java.io.File
import java.io.InputStream

/**
 * FileTags writes from offset zero without truncating until the last byte is copied.
 * An interrupted write can only leave an edited prefix followed by the untouched original
 * tail, or a growing edited prefix past the original end. Reject any unexplained byte.
 * The caller verifies both workspace files and checks the live digest again on the write fd.
 */
internal fun matchesInterruptedWrite(live: InputStream, original: File, edited: File): Boolean {
    val originalSize = original.length()
    val editedSize = edited.length()
    if (originalSize <= 0 || editedSize <= 0) return false
    val block = ByteArray(64 * 1024)
    val prior = ByteArray(block.size)
    val replacement = ByteArray(block.size)
    var atTail = false
    var position = 0L
    var changed = false
    original.inputStream().use { before ->
        edited.inputStream().use { after ->
            while (true) {
                val n = live.read(block)
                if (n == -1) return changed && position >= originalSize
                if (n <= 0 || position + n > maxOf(originalSize, editedSize)) return false
                val oldBytes = (originalSize - position).coerceIn(0, n.toLong()).toInt()
                val newBytes = (editedSize - position).coerceIn(0, n.toLong()).toInt()
                if (!before.readBlock(prior, oldBytes) || !after.readBlock(replacement, newBytes)) return false
                for (i in 0 until n) {
                    if (i >= newBytes || block[i] != replacement[i]) atTail = true
                    if (i >= oldBytes || block[i] != prior[i]) {
                        if (atTail) return false
                        changed = true
                    }
                }
                position += n
            }
        }
    }
}

private fun InputStream.readBlock(buffer: ByteArray, count: Int): Boolean {
    var total = 0
    while (total < count) {
        val n = read(buffer, total, count - total)
        if (n <= 0) return false
        total += n
    }
    return true
}
