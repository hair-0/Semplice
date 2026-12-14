package app.semplice.player.plugins

import kotlin.coroutines.*

internal class AudioTransferProgress(val update: suspend (Long, Long) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AudioTransferProgress>
}
