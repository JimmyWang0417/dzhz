package com.xjtu.toolbox.platform

import kotlinx.coroutines.*

/** UI-thread confined, like BitmapLruCache. Only anonymous resources may share this queue. */
class PublicImageLoads<T> {
    private class Flight<T>(val task: Deferred<T>) {
        var readers = 0
    }

    private val downloads = mutableMapOf<String, Flight<ByteArray?>>()
    private val decodes = mutableMapOf<String, Flight<T?>>()

    suspend fun read(
        url: String,
        variant: String,
        load: suspend (String) -> ByteArray?,
        decode: suspend (ByteArray) -> T?,
    ): T? = decodes.join("$variant:$url") {
        downloads.join(url) { load(url) }?.let { decode(it) }
    }

    private suspend fun <R> MutableMap<String, Flight<R>>.join(key: String, block: suspend () -> R): R {
        val context = currentCoroutineContext()
        context.ensureActive()
        // The first cell may scroll away before its neighbours. The last reader owns cancellation.
        val flight = getOrPut(key) {
            Flight(CoroutineScope(context.minusKey(Job)).async(start = CoroutineStart.LAZY) { block() })
        }
        flight.readers++
        try {
            return flight.task.await()
        } finally {
            if (--flight.readers == 0) {
                remove(key)
                flight.task.cancel()
            }
        }
    }
}
